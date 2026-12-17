package com.transitandtile.payment;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import static com.transitandtile.payment.LocalFixtureGateway.utc;

@Repository
class CheckoutLedger {
    enum State { CREATED, PROCESSING, FAILED, EXPIRED, CAPTURED }
    enum RefundState { REQUESTED, PROCESSING, SETTLED, FAILED }

    record Order(String id,long booking,long minor,String currency,State state,String capturedAttempt,Instant capturedAt) {}
    record Attempt(String id,String order,int number,State state,Instant createdAt) {
        GatewayAdapter.Intent intent(Order o){return new GatewayAdapter.Intent(id,order,o.minor,o.currency);}
    }
    record Refund(String id,String order,String purpose,long minor,RefundState state,int attempts,Instant due) {}
    record Work(String ref,String attempt) {}
    record ExceptionRow(String id,String reason,Instant createdAt,Instant resolvedAt) {}
    record Totals(long capturedMinor,long settledRefundMinor,long pendingRefundMinor,long unresolved) {}

    private final JdbcTemplate jdbc;
    CheckoutLedger(JdbcTemplate jdbc){this.jdbc=jdbc;}

    Optional<Order> order(long booking){
        return jdbc.query("""
                SELECT order_id,booking_id,amount_minor,currency,capture_state,capture_attempt_id,captured_at
                FROM sandbox_payment_order WHERE booking_id=?
                """,this::readOrder,booking).stream().findFirst();
    }
    Optional<Order> byId(String id,boolean lock){
        return jdbc.query("""
                SELECT order_id,booking_id,amount_minor,currency,capture_state,capture_attempt_id,captured_at
                FROM sandbox_payment_order WHERE order_id=?
                """+(lock?" FOR UPDATE":""),this::readOrder,id).stream().findFirst();
    }
    private Order readOrder(ResultSet rs,int row)throws SQLException{
        return new Order(rs.getString(1),rs.getLong(2),rs.getLong(3),rs.getString(4),State.valueOf(rs.getString(5)),rs.getString(6),instant(rs,7));
    }
    Order addOrder(long booking,BigDecimal total,Instant at){
        String id=UUID.randomUUID().toString();
        long minor=minor(total);
        jdbc.update("""
                INSERT INTO sandbox_payment_order(order_id,booking_id,amount_minor,currency,capture_state,created_at)
                VALUES (?,?,?,?,'CREATED',?)
                """,id,booking,minor,GatewayAdapter.CURRENCY,utc(at));
        return new Order(id,booking,minor,GatewayAdapter.CURRENCY,State.CREATED,null,null);
    }

    List<Attempt> attempts(String order){
        return jdbc.query("""
                SELECT attempt_id,order_id,ordinal,attempt_state,created_at FROM sandbox_payment_attempt
                WHERE order_id=? ORDER BY ordinal DESC LIMIT 10
                """,this::readAttempt,order);
    }
    Optional<Attempt> attempt(String id){
        return jdbc.query("""
                SELECT attempt_id,order_id,ordinal,attempt_state,created_at FROM sandbox_payment_attempt WHERE attempt_id=?
                """,this::readAttempt,id).stream().findFirst();
    }
    private Attempt readAttempt(ResultSet rs,int row)throws SQLException{
        return new Attempt(rs.getString(1),rs.getString(2),rs.getInt(3),State.valueOf(rs.getString(4)),instant(rs,5));
    }
    Attempt addAttempt(Order order,int sequence,Instant at){
        String id=UUID.randomUUID().toString();
        jdbc.update("INSERT INTO sandbox_payment_attempt(attempt_id,order_id,ordinal,attempt_state,created_at) VALUES (?,?,?,'CREATED',?)",
                id,order.id,sequence,utc(at));
        changeOrder(order.id,State.CREATED);
        return new Attempt(id,order.id,sequence,State.CREATED,at);
    }
    void changeAttempt(String id,State state,Instant at){
        jdbc.update("UPDATE sandbox_payment_attempt SET attempt_state=?,checked_at=? WHERE attempt_id=?",state.name(),utc(at),id);
    }
    void changeOrder(String order,State state){
        jdbc.update("UPDATE sandbox_payment_order SET capture_state=? WHERE order_id=? AND capture_attempt_id IS NULL",state.name(),order);
    }
    void capture(Order order,Attempt attempt,Instant at){
        if(jdbc.update("""
            UPDATE sandbox_payment_order SET capture_state='CAPTURED',capture_attempt_id=?,captured_at=?
            WHERE order_id=? AND capture_attempt_id IS NULL
            """,attempt.id,utc(at),order.id)!=1)throw new IllegalStateException("The captured order changed during reconciliation.");
        changeAttempt(attempt.id,State.CAPTURED,at);
    }

    Optional<String> eventHash(String id){
        return jdbc.query("SELECT evidence_hash FROM sandbox_payment_event WHERE event_id=?",(rs,row)->rs.getString(1),id).stream().findFirst();
    }
    void event(PaymentVerifier.Verified v,Instant at){
        var e=v.event();
        jdbc.update("""
                INSERT INTO sandbox_payment_event(event_id,order_id,attempt_id,result_state,evidence_hash,received_at)
                VALUES (?,?,?,?,?,?)
                """,e.id(),e.order(),e.attempt(),e.result().name(),v.evidence(),utc(at));
    }

    List<Refund> refunds(String order){
        return jdbc.query("""
                SELECT refund_id,order_id,purpose,amount_minor,refund_state,attempts,next_attempt_at
                FROM sandbox_refund WHERE order_id=? ORDER BY created_at,refund_id
                """,this::readRefund,order);
    }
    Optional<Refund> refund(String id){
        return jdbc.query("""
                SELECT refund_id,order_id,purpose,amount_minor,refund_state,attempts,next_attempt_at FROM sandbox_refund WHERE refund_id=?
                """,this::readRefund,id).stream().findFirst();
    }
    private Refund readRefund(ResultSet rs,int row)throws SQLException{
        return new Refund(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),RefundState.valueOf(rs.getString(5)),rs.getInt(6),instant(rs,7));
    }
    void requestRefund(String order,String purpose,long amount,Instant at){
        jdbc.update("""
                INSERT INTO sandbox_refund(refund_id,order_id,purpose,amount_minor,refund_state,next_attempt_at,created_at,updated_at)
                VALUES (?,?,?,?,'REQUESTED',?,?,?)
                """,UUID.randomUUID().toString(),order,purpose,amount,utc(at),utc(at),utc(at));
    }
    List<String> dueRefunds(Instant now){
        return jdbc.query("""
                SELECT refund_id FROM sandbox_refund WHERE refund_state IN ('REQUESTED','PROCESSING')
                AND next_attempt_at<=? ORDER BY next_attempt_at LIMIT 30
                """,(rs,n)->rs.getString(1),utc(now));
    }
    void refundState(Refund refund,RefundState state,int attempts,Instant due,Instant at,String result){
        jdbc.update("UPDATE sandbox_refund SET refund_state=?,attempts=?,next_attempt_at=?,updated_at=?,last_result=? WHERE refund_id=?",
                state.name(),attempts,utc(due),utc(at),result,refund.id);
    }
    List<String> lateRefundEvidence(){
        return jdbc.query("""
                SELECT r.refund_id FROM sandbox_refund r JOIN sandbox_provider_refund p ON r.refund_id=p.refund_id
                WHERE r.refund_state='FAILED' AND r.last_result='REVIEW_REQUIRED' ORDER BY p.settled_at LIMIT 30
                """,(rs,n)->rs.getString(1));
    }
    void resolveRefundReview(String order,Instant at){
        jdbc.update("""
                UPDATE sandbox_payment_exception SET resolved_at=?
                WHERE order_id=? AND reason_code='REFUND_REVIEW' AND resolved_at IS NULL
                """,utc(at),order);
    }

    List<String> dueHolds(Instant now){
        return jdbc.query("""
                SELECT booking_reference FROM booking WHERE status='PENDING' AND hold_expires_at<=?
                ORDER BY hold_expires_at,booking_id LIMIT 30
                """,(rs,n)->rs.getString(1),utc(now));
    }
    boolean fixtureProcessing(String attempt){
        return jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_provider_result WHERE attempt_id=? AND result_state='PROCESSING'",
                Long.class,attempt)>0;
    }
    List<Work> needsReconciliation(){
        return jdbc.query("""
                SELECT b.booking_reference,a.attempt_id
                FROM sandbox_payment_attempt a
                JOIN sandbox_provider_result p ON p.attempt_id=a.attempt_id
                JOIN sandbox_payment_order o ON a.order_id=o.order_id JOIN booking b ON o.booking_id=b.booking_id
                WHERE p.result_state<>'CREATED' AND
                  (NOT EXISTS (SELECT 1 FROM sandbox_payment_event e
                    WHERE e.attempt_id=a.attempt_id AND e.result_state=p.result_state))
                ORDER BY p.changed_at,a.attempt_id LIMIT 30
                """,(rs,n)->new Work(rs.getString(1),rs.getString(2)));
    }

    void exception(String order,String code,Instant at){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_payment_exception WHERE order_id=? AND reason_code=?",
                Long.class,order,code)==0)jdbc.update("""
                INSERT INTO sandbox_payment_exception(exception_id,order_id,reason_code,created_at)
                VALUES (?,?,?,?)
                """,UUID.randomUUID().toString(),order,code,utc(at));
    }
    void resolveLate(String order,Instant at){
        jdbc.update("""
                UPDATE sandbox_payment_exception SET resolved_at=?
                WHERE order_id=? AND reason_code='LATE_CAPTURE' AND resolved_at IS NULL
                """,utc(at),order);
    }
    List<ExceptionRow> exceptions(){
        return jdbc.query("""
                SELECT exception_id,reason_code,created_at,resolved_at FROM sandbox_payment_exception
                ORDER BY CASE WHEN resolved_at IS NULL THEN 0 ELSE 1 END,created_at DESC LIMIT 40
                """,(rs,n)->new ExceptionRow(rs.getString(1),rs.getString(2),instant(rs,3),instant(rs,4)));
    }
    Totals totals(){
        long captured=jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM sandbox_payment_order WHERE capture_state='CAPTURED'",Long.class);
        long settled=jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM sandbox_refund WHERE refund_state='SETTLED'",Long.class);
        long pending=jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM sandbox_refund WHERE refund_state IN ('REQUESTED','PROCESSING')",Long.class);
        long exceptions=jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_payment_exception WHERE resolved_at IS NULL",Long.class);
        return new Totals(captured,settled,pending,exceptions);
    }

    void invoice(Order order,String invoice,String summary,Instant at){
        jdbc.update("INSERT INTO sandbox_invoice(invoice_id,order_id,booking_id,frozen_summary,issued_at) VALUES (?,?,?,?,?)",
                invoice,order.id,order.booking,summary,utc(at));
    }
    Optional<String> invoice(long booking){
        return jdbc.query("SELECT frozen_summary FROM sandbox_invoice WHERE booking_id=?",(rs,n)->rs.getString(1),booking)
                .stream().findFirst();
    }

    private static Instant instant(ResultSet rs,int col)throws SQLException{
        var dt=rs.getObject(col,LocalDateTime.class);return dt==null?null:dt.toInstant(ZoneOffset.UTC);
    }
    static long minor(BigDecimal amount){return amount.movePointRight(2).longValueExact();}
    static BigDecimal major(long minor){return BigDecimal.valueOf(minor,2);}
}
