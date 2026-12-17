package com.transitandtile.notification;

import static com.transitandtile.notification.NotificationEvents.utc;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import com.transitandtile.entity.BookedTermsConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class NotificationWorker {
    public enum Delivery { ACCEPTED, RETRYABLE, PERMANENT, UNCERTAIN }
    public record Message(String recipient,String subject,String text,String stableReference) {}
    public record Receipt(Delivery result,String providerReference) {}
    @FunctionalInterface public interface Transport { Receipt send(Message message); }

    private record Job(long id,String key,String channel,NotificationEvents.Kind kind,Long user,Long booking,
                       int attempts,LocalDateTime expiry,boolean enabledUser,boolean emailOpted,boolean reminderOpted,
                       String address,String guest,String reference,String status,LocalDate checkIn,LocalDate checkOut,
                       String frozen,java.math.BigDecimal bookedValue) {}
    private record Candidate(long id,String channel) {}
    private static final int[] BACKOFF_MINUTES={1,5,15,60,240};
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final LoopbackNotificationTransport transport;
    private final TransactionTemplate tx;
    private final boolean enabled;

    NotificationWorker(JdbcTemplate jdbc,Clock clock,LoopbackNotificationTransport transport,
                       org.springframework.transaction.PlatformTransactionManager manager,
                       @Value("${transit.notify-worker-enabled:true}") boolean enabled){
        this.jdbc=jdbc;this.clock=clock;this.transport=transport;this.tx=new TransactionTemplate(manager);
        this.tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.enabled=enabled;
    }

    @Scheduled(initialDelay=2200,fixedDelay=2500,scheduler="stayNotificationScheduler")
    void scheduled(){if(enabled)runDue(transport,transport.available());}

    /** Processing is outside the booking transaction. The transport supplied by the app has only loopback authority. */
    void runDue(Transport sender,boolean emailAvailable){
        Instant now=clock.instant();
        jdbc.update("""
                UPDATE notification_job SET delivery_state='UNCERTAIN',last_result='LEASE_AFTER_HANDOFF',lease_token=NULL,leased_until=NULL
                WHERE delivery_state='LEASED' AND leased_until<=? AND dispatch_started=TRUE
                """,utc(now));
        var candidates=jdbc.query("""
                SELECT job_id,delivery_channel FROM notification_job
                WHERE (delivery_state='QUEUED' OR (delivery_state='LEASED' AND leased_until<=? AND dispatch_started=FALSE))
                AND next_attempt_at<=? AND (delivery_channel='IN_APP' OR (?=TRUE) OR expires_at<=?)
                ORDER BY next_attempt_at,job_id LIMIT 12
                """,(rs,n)->new Candidate(rs.getLong(1),rs.getString(2)),utc(now),utc(now),emailAvailable,utc(now));
        int mailRemaining=3;
        for(var candidate:candidates){
            if(candidate.channel().equals("EMAIL")&&mailRemaining--<=0)continue;
            String lease=UUID.randomUUID().toString();
            Instant claimTime=clock.instant();
            if(jdbc.update("""
                    UPDATE notification_job SET delivery_state='LEASED',lease_token=?,leased_until=?,dispatch_started=FALSE
                    WHERE job_id=? AND next_attempt_at<=? AND (delivery_state='QUEUED' OR
                    (delivery_state='LEASED' AND leased_until<=? AND dispatch_started=FALSE))
                    """,lease,utc(claimTime.plusSeconds(60)),candidate.id(),utc(claimTime),utc(claimTime))!=1)continue;
            try{
                if(candidate.channel().equals("IN_APP"))tx.executeWithoutResult(txStatus->deliverInbox(candidate.id(),lease));
                else deliverMail(candidate.id(),lease,sender,emailAvailable);
            }catch(RuntimeException malformed){
                // One malformed job cannot stop the batch. If transport may have started, never retry automatically.
                jdbc.update("""
                    UPDATE notification_job SET delivery_state=CASE WHEN dispatch_started THEN 'UNCERTAIN' ELSE 'FAILED' END,
                      last_result=CASE WHEN dispatch_started THEN 'UNKNOWN_HANDOFF' ELSE 'INTERNAL_PRE_HANDOFF' END,
                      lease_token=NULL,leased_until=NULL WHERE job_id=? AND delivery_state='LEASED' AND lease_token=?
                    """,candidate.id(),lease);
            }
        }
    }

    private void deliverInbox(long id,String lease){
        var job=lockedEligibility(id,lease);
        if(job==null)return;
        if(obsolete(job)||job.user()==null){finish(id,lease,"SUPPRESSED","OBSOLETE_OR_OPTED_OUT",null);return;}
        if(finish(id,lease,"SENT","IN_APP",null)==1)NotificationEvents.notice(jdbc,job.key(),job.kind(),job.user(),job.booking(),clock.instant());
    }

    private record Handoff(Message outgoing,int attemptsSoFar) {}

    private Job lockedEligibility(long id,String lease) {
        var first=load(id,lease);
        if(first==null)return null;
        // The transition service takes the booking before recording an actor. Keep this short lock order.
        if(first.booking()!=null)jdbc.queryForList("SELECT booking_id FROM booking WHERE booking_id=? FOR UPDATE",Long.class,first.booking());
        if(first.user()!=null)jdbc.queryForList("SELECT user_id FROM users WHERE user_id=? FOR UPDATE",Long.class,first.user());
        return load(id,lease); // READ COMMITTED, after either cancellation or preference changes finish.
    }

    private void deliverMail(long id,String lease,Transport sender,boolean available){
        Handoff handoff=tx.execute(txStatus->{
            var job=lockedEligibility(id,lease);
            if(job==null)return null;
            if(obsolete(job)||!job.emailOpted()||!NotificationEvents.synthetic(job.address())){
                finish(id,lease,"SUPPRESSED","OBSOLETE_OR_OPTED_OUT",null);return null;
            }
            if(!available){
                finish(id,lease,"SUPPRESSED","NOT_DELIVERABLE",null);return null;
            }
            var outgoing=message(job);
            if(jdbc.update("""
                    UPDATE notification_job SET dispatch_started=TRUE,attempts=attempts+1
                    WHERE job_id=? AND delivery_state='LEASED' AND lease_token=? AND leased_until>?
                    """,id,lease,utc(clock.instant()))!=1)return null;
            // This commit is the irreversible handoff marker. SMTP happens only after the locks are released.
            return new Handoff(outgoing,job.attempts());
        });
        if(handoff==null)return;
        Receipt receipt;
        try{receipt=Objects.requireNonNull(sender.send(handoff.outgoing()));}
        catch(RuntimeException failed){receipt=new Receipt(Delivery.UNCERTAIN,null);}
        switch(receipt.result()){
            case ACCEPTED -> finish(id,lease,"SENT","SMTP_ACCEPTED",receipt.providerReference());
            case UNCERTAIN -> finish(id,lease,"UNCERTAIN","UNKNOWN_HANDOFF",null);
            case PERMANENT -> finish(id,lease,"FAILED","PERMANENT",null);
            case RETRYABLE -> {
                int completed=handoff.attemptsSoFar();
                if(completed>=BACKOFF_MINUTES.length)finish(id,lease,"FAILED","RETRIES_EXHAUSTED",null);
                else jdbc.update("""
                    UPDATE notification_job SET delivery_state='QUEUED',last_result='RETRYABLE',next_attempt_at=?,
                                                 lease_token=NULL,leased_until=NULL,dispatch_started=FALSE
                    WHERE job_id=? AND delivery_state='LEASED' AND lease_token=?
                    """,utc(clock.instant().plusSeconds(60L*BACKOFF_MINUTES[completed])),id,lease);
            }
        }
    }

    private boolean obsolete(Job job){
        if(!job.expiry().isAfter(utc(clock.instant()))||!job.enabledUser())return true;
        if(job.kind()==NotificationEvents.Kind.PRE_ARRIVAL)return !job.reminderOpted()||!"CONFIRMED".equals(job.status());
        return job.kind()==NotificationEvents.Kind.CONFIRMED&&"CANCELLED".equals(job.status());
    }

    private Job load(long id,String lease){
        return jdbc.query("""
                SELECT j.job_id,j.event_key,j.delivery_channel,j.notice_kind,j.recipient_user_id,j.booking_id,j.attempts,j.expires_at,
                       u.state,u.stay_email_updates,u.pre_arrival_reminders,
                       CASE WHEN j.recipient_user_id IS NULL THEN b.email ELSE u.email_key END,COALESCE(b.customer_name,u.display_name),b.booking_reference,b.status,
                       b.check_in,b.check_out,b.booked_terms,b.total_amount
                FROM notification_job j LEFT JOIN users u ON j.recipient_user_id=u.user_id
                LEFT JOIN booking b ON b.booking_id=j.booking_id
                WHERE j.job_id=? AND j.delivery_state='LEASED' AND j.lease_token=? AND j.leased_until>?
                """,(rs,n)->job(rs),id,lease,utc(clock.instant())).stream().findFirst().orElse(null);
    }

    private Job job(ResultSet rs)throws SQLException{
        Long user=rs.getObject(5,Long.class);
        return new Job(rs.getLong(1),rs.getString(2),rs.getString(3),NotificationEvents.Kind.valueOf(rs.getString(4)),user,
                rs.getObject(6,Long.class),rs.getInt(7),rs.getObject(8,LocalDateTime.class),
                user==null||"ACTIVE".equals(rs.getString(9)),user==null||rs.getBoolean(10),rs.getBoolean(11),
                rs.getString(12),rs.getString(13),rs.getString(14),rs.getString(15),
                rs.getObject(16,LocalDate.class),rs.getObject(17,LocalDate.class),rs.getString(18),rs.getBigDecimal(19));
    }

    private int finish(long id,String lease,String state,String result,String reference){
        return jdbc.update("""
                UPDATE notification_job SET delivery_state=?,last_result=?,provider_reference=?,lease_token=NULL,leased_until=NULL
                WHERE job_id=? AND delivery_state='LEASED' AND lease_token=?
                """,state,result,reference,id,lease);
    }

    private static Message message(Job job){
        StringBuilder text=new StringBuilder("Hello ").append(job.guest()).append(",\n\n").append(job.kind().title).append(".\n");
        if(job.booking()!=null){
            var terms=new BookedTermsConverter().convertToEntityAttribute(job.frozen());
            if(terms!=null){
                if(terms.hotelName()==null||terms.roomName()==null||terms.cancellationPolicy()==null)
                    throw new IllegalArgumentException("The saved terms for this notice are incomplete.");
                text.append(terms.hotelName()).append(" / ").append(terms.roomName()).append("\n");
                if(terms.cancellationDeadline()!=null)text.append("Saved cancellation cutoff: ").append(terms.cancellationDeadline()).append("\n");
                else text.append(terms.cancellationPolicy()).append("\n");
            }
            text.append("Booking reference: ").append(job.reference()).append("\n")
                .append("Stay dates: ").append(job.checkIn()).append(" to ").append(job.checkOut()).append("\n")
                .append("Booked value: INR ").append(job.bookedValue()).append(" (not a payment receipt)\n");
        }
        text.append("\nIn the local demo, open Manage booking at http://127.0.0.1:5173/my-bookings. ")
            .append("Sign in or verify the guest booking to see any private details.");
        try{
            String key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(job.key().getBytes(StandardCharsets.UTF_8)));
            return new Message(job.address(),"Transit & Tile: "+job.kind().title,text.toString(),"<"+key+"@transitandtile.test>");
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
