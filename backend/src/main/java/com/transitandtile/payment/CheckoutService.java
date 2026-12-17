package com.transitandtile.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.entity.*;
import com.transitandtile.exception.BookingNotFoundException;
import com.transitandtile.notification.NotificationEvents;
import com.transitandtile.pricing.PriceStore;
import com.transitandtile.repository.*;
import com.transitandtile.stay.StayStore;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static com.transitandtile.payment.LocalFixtureGateway.utc;
import static com.transitandtile.payment.CheckoutLedger.*;

@Service
public class CheckoutService {
    public enum Fixture { APPROVE, DECLINE, DELAY }
    public record AttemptView(String id,int attempt,String status,Instant createdAt) {}
    public record RefundView(String type,BigDecimal amount,String status) {}
    public record Checkout(String reference,String bookingStatus,String state,Instant expiresAt,Instant serverTime,BigDecimal total,
                           List<AttemptView> attempts,List<RefundView> refunds,boolean canStart,boolean canRelease,boolean canSimulate,
                           boolean invoiceAvailable) {}
    public record StaffIssue(String id,String reason,Instant openedAt,Instant resolvedAt) {}
    public record StaffReport(BigDecimal simulatedCaptures,BigDecimal simulatedRefunds,BigDecimal refundsInProgress,long unresolved,
                              List<StaffIssue> exceptions) {}
    public record Invoice(String fixtureNumber,Instant issuedAt,String reference,String traveller,String hotel,String room,
                          LocalDate checkIn,LocalDate checkOut,BigDecimal amount,List<String> lines) {}
    private record Binding(Order order,Attempt attempt) {}

    private final BookingRepository bookings;
    private final RoomTypeRepository rooms;
    private final StayStore stays;
    private final PriceStore prices;
    private final CheckoutLedger ledger;
    private final Clock clock;
    private final SandboxPaymentMode mode;
    private final GatewayAdapter gateway;
    private final PaymentVerifier verifier;
    private final RefundService refunds;
    private final NotificationEvents notices;
    private final com.transitandtile.admin.AuditWriter audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    CheckoutService(BookingRepository bookings,RoomTypeRepository rooms,StayStore stays,PriceStore prices,CheckoutLedger ledger,
                    Clock clock,SandboxPaymentMode mode,GatewayAdapter gateway,PaymentVerifier verifier,RefundService refunds,
                    NotificationEvents notices,ObjectMapper json,PlatformTransactionManager manager,com.transitandtile.admin.AuditWriter audit){
        this.bookings=bookings;this.rooms=rooms;this.stays=stays;this.prices=prices;this.ledger=ledger;this.clock=clock;
        this.mode=mode;this.gateway=gateway;this.verifier=verifier;this.refunds=refunds;this.notices=notices;this.json=json;this.audit=audit;
        tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Checkout status(String reference,Consumer<Booking> who){
        mode.require();
        return view(load(reference,who));
    }
    public Checkout start(String reference,Consumer<Booking> who){
        mode.require();
        var binding=tx.execute(s->{
            var booking=locked(reference,who);var now=clock.instant();
            if(!live(booking,now))throw conflict("This hold is no longer eligible for a new test attempt.");
            var order=ledger.order(booking.getId()).orElseGet(()->ledger.addOrder(booking.getId(),booking.getTotalAmount(),now));
            order=ledger.byId(order.id(),true).orElseThrow();
            var attempts=ledger.attempts(order.id());var latest=attempts.isEmpty()?null:attempts.get(0);
            if(latest!=null&&(latest.state()==State.CREATED||latest.state()==State.PROCESSING))return new Binding(order,latest);
            if(!mode.startNewHold())throw conflict("New test attempts are paused.");
            int number=latest==null?1:latest.number()+1;
            if(number>3||order.state()==State.CAPTURED)throw conflict("No additional test attempts are available for this hold.");
            return new Binding(order,ledger.addAttempt(order,number,now));
        });
        gateway.ensure(binding.attempt().intent(binding.order()));
        return tx.execute(s->view(load(reference,who)));
    }

    /** Only selects a local fixture; booking confirmation still requires independently verified ledger evidence. */
    public Checkout simulate(String reference,String attemptId,Fixture fixture,Consumer<Booking> who){
        mode.require();
        if(fixture==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a synthetic payment outcome.");
        var binding=tx.execute(s->{
            var booking=locked(reference,who);var order=ledger.order(booking.getId()).orElseThrow(BookingNotFoundException::new);
            var attempts=ledger.attempts(order.id());
            if(attempts.isEmpty()||!attempts.get(0).id().equals(attemptId))throw new BookingNotFoundException();
            var latest=attempts.get(0);
            if(booking.getStatus()==BookingStatus.PENDING&&!live(booking,clock.instant()))expire(booking,false,clock.instant());
            boolean delayed=ledger.fixtureProcessing(latest.id());
            if(!live(booking,clock.instant())&&!delayed&&latest.state()!=State.CAPTURED)return null;
            return new Binding(order,latest);
        });
        // Finish recording a timed-out hold even if the requested fixture cannot proceed.
        if(binding==null)throw conflict("This local test attempt is no longer active.");
        gateway.simulate(binding.attempt().intent(binding.order()),GatewayAdapter.Scenario.valueOf(fixture.name()));
        // Synthetic direct verification rather than trusting the browser's scenario or a success redirect.
        return verifyLatest(reference,who);
    }

    public Checkout verifyLatest(String reference,Consumer<Booking> who){
        mode.require();
        var attempt=tx.execute(s->{
            var booking=load(reference,who);
            return ledger.order(booking.getId()).flatMap(o->ledger.attempts(o.id()).stream().findFirst()).map(Attempt::id).orElse(null);
        });
        if(attempt!=null)reconcile(reference,attempt);
        return tx.execute(s->view(load(reference,who)));
    }

    public Checkout release(String reference,Consumer<Booking> who){
        mode.require();
        return tx.execute(s->{
            var booking=locked(reference,who);
            if(booking.getStatus()==BookingStatus.PENDING)expire(booking,true,clock.instant());
            else if(booking.getStatus()!=BookingStatus.EXPIRED)throw conflict("This booking is already confirmed or closed. Use Manage booking.");
            return view(booking);
        });
    }

    void sweepHolds(){
        if(!mode.sandbox())return;
        for(String ref:ledger.dueHolds(clock.instant()))try{
            tx.executeWithoutResult(s->{
                var booking=locked(ref,b->{});
                if(booking.getStatus()==BookingStatus.PENDING&&!live(booking,clock.instant()))expire(booking,false,clock.instant());
            });
        }catch(RuntimeException deferred){/* Retry independently without starving this batch. */}
    }
    public void reconcileLocalBatch(){
        mode.require();
        for(var work:ledger.needsReconciliation())try{
            reconcile(work.ref(),work.attempt());
        }catch(RuntimeException deferred){/* A different order may still be reconciled now. */}
        refunds.processDue();
        refunds.recoverReceipts();
    }

    private void reconcile(String reference,String attempt){
        var envelope=gateway.signedResult(attempt);
        if(envelope!=null)accept(reference,envelope);
    }

    // The callback boundary is in-process only. In a future hosted sandbox, real callback authentication and delivery require separate approval.
    void accept(String reference,SandboxSignatures.Envelope signed){
        mode.require();var verified=verifier.verify(signed);var event=verified.event();
        tx.executeWithoutResult(s->{
            var booking=locked(reference,b->{});
            var order=ledger.order(booking.getId()).orElseThrow(BookingNotFoundException::new);
            order=ledger.byId(order.id(),true).orElseThrow();
            var attempt=ledger.attempt(event.attempt()).orElseThrow(BookingNotFoundException::new);
            if(!order.id().equals(event.order())||!order.id().equals(attempt.order()))throw new BookingNotFoundException();
            Instant now=clock.instant();
            var prior=ledger.eventHash(event.id());
            if(prior.isPresent()){
                if(!prior.get().equals(verified.evidence()))ledger.exception(order.id(),"CONFLICTING_EVENT",now);
                return;
            }
            ledger.event(verified,now);
            if(event.minor()!=order.minor()||!order.currency().equals(event.currency())||event.occurredAt().isBefore(attempt.createdAt())){
                ledger.exception(order.id(),"UNMATCHED_FACTS",now);
                return;
            }
            if(order.capturedAttempt()!=null){
                if(event.result()==GatewayAdapter.Result.CAPTURED&&!attempt.id().equals(order.capturedAttempt()))
                    ledger.exception(order.id(),"ADDITIONAL_CAPTURE",now);
                return;
            }
            if(booking.getStatus()==BookingStatus.PENDING&&!live(booking,now))expire(booking,false,now);
            if(event.result()==GatewayAdapter.Result.CAPTURED){
                if(attempt.state()==State.FAILED){
                    ledger.exception(order.id(),"CONFLICTING_CAPTURE",now);return;
                }
                ledger.capture(order,attempt,event.occurredAt());
                if(live(booking,now)){
                    transition(booking,BookingStatus.CONFIRMED,now,"sandbox-capture","Verified local test payment");
                    createInvoice(booking,order,now);
                    notices.sandboxPayment(booking,"capture:"+attempt.id(),NotificationEvents.Kind.SANDBOX_PAID,now);
                }else{
                    ledger.exception(order.id(),"LATE_CAPTURE",now);
                    refunds.request(ledger.byId(order.id(),true).orElseThrow(),RefundService.LATE,0,now);
                    notices.sandboxPayment(booking,"late:"+attempt.id(),NotificationEvents.Kind.SANDBOX_LATE,now);
                }
            }else if(booking.getStatus()==BookingStatus.PENDING&&attempt.state()!=State.FAILED&&attempt.state()!=State.EXPIRED
                    &&ledger.attempts(order.id()).get(0).id().equals(attempt.id())){
                if(event.result()==GatewayAdapter.Result.FAILED){
                    ledger.changeAttempt(attempt.id(),State.FAILED,now);ledger.changeOrder(order.id(),State.FAILED);
                } else if(event.result()==GatewayAdapter.Result.PROCESSING&&attempt.state()==State.CREATED){
                    ledger.changeAttempt(attempt.id(),State.PROCESSING,now);ledger.changeOrder(order.id(),State.PROCESSING);
                }
            }
        });
    }

    private void createInvoice(Booking booking,Order order,Instant now){
        String number="TEST-"+UUID.randomUUID().toString();
        var terms=booking.getBookedTerms();
        var saved=prices.saved(booking.getId(),(int)java.time.temporal.ChronoUnit.DAYS.between(booking.getCheckIn(),booking.getCheckOut()),booking.getTotalAmount());
        var lines=saved==null?List.<String>of():saved.lines().stream().map(x->
                (x.night()==null?"":x.night()+" / ")+x.label()+" / INR "+x.amount().toPlainString()).toList();
        var record=new Invoice(number,now,booking.getBookingReference(),booking.getCustomerName(),terms.hotelName(),terms.roomName(),
                booking.getCheckIn(),booking.getCheckOut(),major(order.minor()),lines);
        try{ledger.invoice(order,number,json.writeValueAsString(record),now);}
        catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw new IllegalStateException("Could not save the local invoice.",invalid);}
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Invoice invoice(String reference,Consumer<Booking> who){
        mode.require();var booking=load(reference,who);
        try{
            return json.readValue(ledger.invoice(booking.getId()).orElseThrow(BookingNotFoundException::new),Invoice.class);
        }catch(com.fasterxml.jackson.core.JsonProcessingException malformed){throw new IllegalStateException("Could not read the local invoice.",malformed);}
    }

    public StaffReport staffReconcile(long actor,String reason){
        mode.require();
        tx.executeWithoutResult(s->audit.write(actor,"RECONCILE_SANDBOX","SANDBOX_PAYMENT","local",
                Map.of(),Map.of("requested",true),reason));
        sweepHolds();reconcileLocalBatch();
        return tx.execute(s->staffReport());
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public StaffReport staffReport(){
        mode.require();var totals=ledger.totals();
        return new StaffReport(major(totals.capturedMinor()),major(totals.settledRefundMinor()),major(totals.pendingRefundMinor()),totals.unresolved(),
                ledger.exceptions().stream().map(e->new StaffIssue(e.id(),e.reason(),e.createdAt(),e.resolvedAt())).toList());
    }

    private Checkout view(Booking b){
        Instant now=clock.instant(),expiry=b.getHoldExpiresAt().toInstant(ZoneOffset.UTC);
        boolean held=live(b,now), expired=b.getStatus()==BookingStatus.EXPIRED||b.getStatus()==BookingStatus.PENDING&&!held;
        var order=ledger.order(b.getId()).orElse(null);
        var rows=order==null?List.<Attempt>of():ledger.attempts(order.id());
        var placed=order==null?List.<Refund>of():ledger.refunds(order.id());
        var latest=rows.isEmpty()?null:rows.get(0);
        String state=order==null?(expired?"EXPIRED":"NOT_STARTED"):expired&&order.state()!=State.CAPTURED?"EXPIRED":order.state().name();
        boolean start=held&&mode.startNewHold()&&(latest==null||latest.state()==State.FAILED&&latest.number()<3);
        boolean simulate=latest!=null&&(held&&(latest.state()==State.CREATED||latest.state()==State.PROCESSING)
                ||expired&&order.state()!=State.CAPTURED&&ledger.fixtureProcessing(latest.id()));
        return new Checkout(b.getBookingReference(),expired?"EXPIRED":b.getStatus().name(),state,expiry,now,b.getTotalAmount(),
                rows.stream().map(a->new AttemptView(a.id(),a.number(),a.state().name(),a.createdAt())).toList(),
                placed.stream().map(r->new RefundView(r.purpose(),major(r.minor()),r.state().name())).toList(),
                start,held,simulate,ledger.invoice(b.getId()).isPresent());
    }

    private Booking load(String reference,Consumer<Booking> who){
        var b=bookings.findByBookingReference(reference).orElseThrow(BookingNotFoundException::new);
        who.accept(b);if(b.getHoldExpiresAt()==null)throw new BookingNotFoundException();
        return b;
    }
    private Booking locked(String reference,Consumer<Booking> who){
        long room=bookings.findCategoryId(reference).orElseThrow(BookingNotFoundException::new);
        rooms.findByIdWithLock(room).orElseThrow(BookingNotFoundException::new);
        var b=bookings.findByReferenceWithLock(reference).orElseThrow(BookingNotFoundException::new);
        who.accept(b);if(b.getHoldExpiresAt()==null)throw new BookingNotFoundException();
        return b;
    }
    private static boolean live(Booking b,Instant now){
        return b.getStatus()==BookingStatus.PENDING&&b.getHoldExpiresAt()!=null&&b.getHoldExpiresAt().isAfter(utc(now));
    }
    private void expire(Booking b,boolean released,Instant now){
        transition(b,BookingStatus.EXPIRED,now,"sandbox-expiry",released?"Released by the traveller":"The hold reached its cutoff");
        ledger.order(b.getId()).ifPresent(hint->{
            var order=ledger.byId(hint.id(),true).orElseThrow();
            ledger.changeOrder(order.id(),State.EXPIRED);
            ledger.attempts(order.id()).stream().filter(a->a.state()==State.CREATED||a.state()==State.PROCESSING)
                    .forEach(a->ledger.changeAttempt(a.id(),State.EXPIRED,now));
        });
    }
    private void transition(Booking b,BookingStatus status,Instant now,String key,String reason){
        var old=b.getStatus();b.recordTransition(status,utc(now),null,null);
        bookings.saveAndFlush(b);
        stays.append(b,old,"SANDBOX",null,key,null,now,reason);
    }
    private static ResponseStatusException conflict(String reason){return new ResponseStatusException(HttpStatus.CONFLICT,reason);}
}
