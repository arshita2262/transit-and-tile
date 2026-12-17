package com.transitandtile.payment;

import com.transitandtile.entity.Booking;
import com.transitandtile.notification.NotificationEvents;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.RoomTypeRepository;
import java.time.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RefundService {
    static final String LATE="LATE_CAPTURE",CANCELLATION="CANCELLATION";
    private final CheckoutLedger ledger;
    private final BookingRepository bookings;
    private final RoomTypeRepository rooms;
    private final GatewayAdapter gateway;
    private final NotificationEvents notifications;
    private final SandboxPaymentMode mode;
    private final Clock clock;
    private final TransactionTemplate tx;

    RefundService(CheckoutLedger ledger,BookingRepository bookings,RoomTypeRepository rooms,GatewayAdapter gateway,NotificationEvents notifications,
                  SandboxPaymentMode mode,Clock clock,PlatformTransactionManager manager){
        this.ledger=ledger;this.bookings=bookings;this.rooms=rooms;this.gateway=gateway;this.notifications=notifications;this.mode=mode;this.clock=clock;
        tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void cancelled(Booking booking,Instant when){
        ledger.order(booking.getId()).ifPresent(unlocked->{
            var order=ledger.byId(unlocked.id(),true).orElseThrow();
            long fee=booking.getCancellationFee()==null?0:CheckoutLedger.minor(booking.getCancellationFee());
            request(order,CANCELLATION,Math.max(0,fee),when);
        });
    }

    void request(CheckoutLedger.Order order,String purpose,long fee,Instant at){
        if(order.state()!=CheckoutLedger.State.CAPTURED)return;
        var prior=ledger.refunds(order.id());
        if(prior.stream().anyMatch(r->r.purpose().equals(purpose)))return;
        // A flagged/uncertain receipt still reserves its budget; a second request must not spend it.
        long assigned=prior.stream().mapToLong(CheckoutLedger.Refund::minor).sum();
        long amount=Math.max(0,Math.min(order.minor()-assigned,order.minor()-fee));
        if(amount>0)ledger.requestRefund(order.id(),purpose,amount,at);
        else if(purpose.equals(LATE)&&order.minor()==0)ledger.resolveLate(order.id(),at);
    }

    void processDue(){
        if(!mode.sandbox())return;
        for(var id:ledger.dueRefunds(clock.instant())){
            try{process(id);}catch(RuntimeException deferred){
                // Independent refund rows must not prevent the next operation from being reconciled.
                // No contact, event bytes, provider keys, or details from the request are logged.
            }
        }
    }

    private static final int[] BACKOFF_SECONDS={5,15,45,120,300};

    private void process(String id){
        var ready=tx.execute(s->{
            var hint=ledger.refund(id).orElse(null);if(hint==null)return null;
            var order=ledger.byId(hint.order(),true).orElseThrow();
            var refund=ledger.refund(id).orElseThrow();
            var now=clock.instant();
            if(order.state()!=CheckoutLedger.State.CAPTURED||refund.due().isAfter(now))return null;
            if(refund.state()==CheckoutLedger.RefundState.REQUESTED){
                ledger.refundState(refund,CheckoutLedger.RefundState.PROCESSING,0,now.plusSeconds(2),now,"AWAITING_PROVIDER");return null;
            }
            if(refund.state()!=CheckoutLedger.RefundState.PROCESSING)return null;
            if(refund.attempts()>=BACKOFF_SECONDS.length){
                // An abandoned worker might have handed off immediately before its final lease timed out.
                ledger.refundState(refund,CheckoutLedger.RefundState.FAILED,refund.attempts(),now,now,"REVIEW_REQUIRED");
                ledger.exception(order.id(),"REFUND_REVIEW",now);
                return null;
            }
            int attempt=refund.attempts()+1;
            ledger.refundState(refund,CheckoutLedger.RefundState.PROCESSING,attempt,now.plusSeconds(BACKOFF_SECONDS[attempt-1]),now,"CHECKING");
            return refund;
        });
        if(ready==null)return;
        // Every attempt checks the same durable provider receipt before retrying the same refund ID.
        // No second request or different provider operation is generated for an uncertain handoff.
        var receipt=gateway.receipt(ready.id()).orElseGet(()->gateway.refund(ready.id(),ready.order(),ready.minor(),GatewayAdapter.CURRENCY));
        confirm(id,receipt);
    }
    void recoverReceipts(){
        for(var id:ledger.lateRefundEvidence())try{gateway.receipt(id).ifPresent(receipt->confirm(id,receipt));}
        catch(RuntimeException deferred){/* Independent recorded evidence remains discoverable for review. */}
    }
    private void confirm(String id,GatewayAdapter.RefundReceipt receipt){
        tx.executeWithoutResult(s->{
            var hint=ledger.refund(id).orElseThrow();
            var preview=ledger.byId(hint.order(),false).orElseThrow();
            // Booking-status updates take category -> booking -> payment; refund notices need the same parent locks.
            String reference=bookings.findReferenceById(preview.booking()).orElseThrow();
            long category=bookings.findCategoryId(reference).orElseThrow();
            rooms.findByIdWithLock(category).orElseThrow();
            var booking=bookings.findByReferenceWithLock(reference).orElseThrow();
            var order=ledger.byId(hint.order(),true).orElseThrow();
            var refund=ledger.refund(id).orElseThrow();
            if(refund.state()!=CheckoutLedger.RefundState.PROCESSING&&refund.state()!=CheckoutLedger.RefundState.FAILED)return;
            var now=clock.instant();
            if(receipt==null||!GatewayAdapter.MERCHANT.equals(receipt.merchant())||!id.equals(receipt.refund())
                    ||!refund.order().equals(receipt.order())||receipt.minor()!=refund.minor()
                    ||!GatewayAdapter.CURRENCY.equals(receipt.currency())||receipt.settledAt()==null||receipt.settledAt().isAfter(now.plusSeconds(30))){
                ledger.refundState(refund,CheckoutLedger.RefundState.FAILED,refund.attempts(),now,now,"MISMATCHED_RECEIPT");
                ledger.exception(order.id(),"REFUND_REVIEW",now);
                return;
            }
            ledger.refundState(refund,CheckoutLedger.RefundState.SETTLED,refund.attempts(),now,now,"RECEIPT_VERIFIED");
            ledger.resolveRefundReview(order.id(),now);
            if(refund.purpose().equals(LATE))ledger.resolveLate(order.id(),now);
            notifications.sandboxPayment(booking,"refund:"+refund.id(),NotificationEvents.Kind.SANDBOX_REFUNDED,now);
        });
    }
}
