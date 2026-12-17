package com.transitandtile.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Separate durable simulated provider facts, not a browser-supplied payment result.
 * This adapter has no network client and cannot read a card, call an account or move money.
 */
@Component
class LocalFixtureGateway implements GatewayAdapter {
    private final JdbcTemplate jdbc;
    private final SandboxPaymentMode mode;
    private final Clock clock;
    private final SandboxSignatures signatures;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    LocalFixtureGateway(JdbcTemplate jdbc,SandboxPaymentMode mode,Clock clock,SandboxSignatures signatures,
                       ObjectMapper json,org.springframework.transaction.PlatformTransactionManager manager){
        this.jdbc=jdbc;this.mode=mode;this.clock=clock;this.signatures=signatures;this.json=json;
        this.tx=new TransactionTemplate(manager);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override public void ensure(Intent i){
        mode.require();
        if(i.minor()<0||!CURRENCY.equals(i.currency()))throw new IllegalArgumentException("Invalid local order.");
        try{
            tx.executeWithoutResult(s->{
                if(fact(i.attempt(),false).isEmpty())
                    jdbc.update("""
                        INSERT INTO sandbox_provider_result(attempt_id,order_id,merchant_id,amount_minor,currency,result_state,changed_at)
                        VALUES (?,?,?,?,?,'CREATED',?)
                        """,i.attempt(),i.order(),MERCHANT,i.minor(),i.currency(),utc(clock.instant()));
            });
        }catch(DuplicateKeyException simultaneous){
            // Another caller registered the same provider operation; the binding below must still match.
        }
        var saved=fact(i.attempt(),false).orElseThrow();
        if(!matches(i,saved))throw new IllegalStateException("Local order binding changed.");
    }

    @Override public void simulate(Intent i,Scenario scenario){
        ensure(i);
        tx.executeWithoutResult(s->{
            // The fake provider independently enforces a single capture across all attempts of one order.
            jdbc.queryForObject("SELECT order_id FROM sandbox_payment_order WHERE order_id=? FOR UPDATE",String.class,i.order());
            var old=fact(i.attempt(),true).orElseThrow();
            if(old.result()==Result.CAPTURED||old.result()==Result.FAILED)return;
            var next=switch(scenario){case APPROVE->Result.CAPTURED;case DECLINE->Result.FAILED;case DELAY->Result.PROCESSING;};
            if(next==Result.CAPTURED){
                if(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_provider_capture WHERE order_id=?",Long.class,i.order())>0)next=Result.FAILED;
                else jdbc.update("INSERT INTO sandbox_provider_capture(order_id,attempt_id) VALUES (?,?)",i.order(),i.attempt());
            }
            if(old.result()!=next)jdbc.update("UPDATE sandbox_provider_result SET result_state=?,changed_at=? WHERE attempt_id=?",
                    next.name(),utc(clock.instant()),i.attempt());
        });
    }

    @Override public SandboxSignatures.Envelope signedResult(String attempt){
        mode.require();
        return fact(attempt,false).map(event->{
            try{return signatures.sign(json.writeValueAsBytes(event));}
            catch(com.fasterxml.jackson.core.JsonProcessingException invalid){throw new IllegalStateException("Could not prepare the local event.",invalid);}
        }).orElse(null);
    }

    @Override public RefundReceipt refund(String refund,String order,long minor,String currency){
        mode.require();
        if(minor<=0||!CURRENCY.equals(currency))throw new IllegalArgumentException("Invalid synthetic refund.");
        try{
            tx.executeWithoutResult(s->{
                // Serialize all local refund receipts against the original fake capture.
                var captured=jdbc.query("""
                    SELECT p.amount_minor FROM sandbox_provider_capture c JOIN sandbox_provider_result p ON c.attempt_id=p.attempt_id
                    WHERE c.order_id=? AND p.result_state='CAPTURED' AND p.merchant_id=? AND p.currency=? FOR UPDATE
                    """,(rs,n)->rs.getLong(1),order,MERCHANT,CURRENCY);
                if(captured.size()!=1)throw new IllegalStateException("No single trusted sandbox capture.");
                if(receipt(refund).isPresent())return;
                long already=jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM sandbox_provider_refund WHERE order_id=?",Long.class,order);
                if(minor>captured.get(0)-already)throw new IllegalStateException("The local refund would exceed the capture.");
                jdbc.update("""
                    INSERT INTO sandbox_provider_refund(refund_id,order_id,amount_minor,currency,merchant_id,settled_at)
                    VALUES (?,?,?,?,?,?)
                    """,refund,order,minor,CURRENCY,MERCHANT,utc(clock.instant()));
            });
        }catch(DuplicateKeyException simultaneous){
            // Re-read the one independently recorded receipt.
        }
        return receipt(refund).orElseThrow();
    }

    private Optional<Event> fact(String attempt,boolean lock){
        return jdbc.query("""
                SELECT attempt_id,order_id,merchant_id,amount_minor,currency,result_state,changed_at
                FROM sandbox_provider_result WHERE attempt_id=?
                """+(lock?" FOR UPDATE":""),(rs,n)->{
            var state=Result.valueOf(rs.getString(6));
            return new Event("local-"+rs.getString(1)+"-"+state.name(),rs.getString(3),rs.getString(1),rs.getString(2),rs.getLong(4),
                    rs.getString(5),state,rs.getObject(7,LocalDateTime.class).toInstant(ZoneOffset.UTC));
        },attempt).stream().findFirst();
    }
    @Override public Optional<RefundReceipt> receipt(String refund){
        mode.require();
        return jdbc.query("""
                SELECT merchant_id,refund_id,order_id,amount_minor,currency,settled_at FROM sandbox_provider_refund WHERE refund_id=?
                """,(rs,n)->new RefundReceipt(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),rs.getString(5),
                        rs.getObject(6,LocalDateTime.class).toInstant(ZoneOffset.UTC)),refund).stream().findFirst();
    }
    private static boolean matches(Intent i,Event e){
        return MERCHANT.equals(e.merchant())&&i.attempt().equals(e.attempt())&&i.order().equals(e.order())
                && i.minor()==e.minor()&&i.currency().equals(e.currency());
    }
    static LocalDateTime utc(Instant now){return LocalDateTime.ofInstant(now,ZoneOffset.UTC);}
}
