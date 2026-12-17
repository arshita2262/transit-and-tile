package com.transitandtile.notification;

import com.transitandtile.entity.Booking;
import java.time.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;

@Component
public class NotificationEvents {
    public enum Kind {
        REGISTERED("Welcome to Transit & Tile"),
        CONFIRMED("Booking confirmed"), CANCELLED("Booking cancelled"), CHECKED_IN("Checked in"),
        CHECKED_OUT("Checked out"), NO_SHOW("Marked as a no-show"), PRE_ARRIVAL("Upcoming stay reminder"),
        SANDBOX_PAID("Test payment recorded"), SANDBOX_REFUNDED("Test refund recorded"),
        SANDBOX_LATE("Test payment received after hold ended");
        public final String title;
        Kind(String title){this.title=title;}
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;
    NotificationEvents(JdbcTemplate jdbc,Clock clock){this.jdbc=jdbc;this.clock=clock;}

    @Transactional(propagation=Propagation.MANDATORY)
    public void registered(long user,String email){
        Instant time=clock.instant();
        String key="account:"+user+":welcome";
        notice(jdbc,key,Kind.REGISTERED,user,null,time);
        if(synthetic(email))queue(key,"EMAIL",Kind.REGISTERED,user,null,time,time.plus(Duration.ofDays(2)));
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void stay(Booking booking,Instant time){
        String status=booking.getStatus().name();
        if(!java.util.Set.of("CONFIRMED","CANCELLED","CHECKED_IN","CHECKED_OUT","NO_SHOW").contains(status))return;
        Kind kind=Kind.valueOf(status);
        String key="stay:"+booking.getId()+":"+booking.getEventVersion()+":"+kind;
        Long user=booking.getOwnerId();
        if(user!=null)notice(jdbc,key,kind,user,booking.getId(),time);
        String destination=user==null?booking.getEmail():jdbc.queryForObject(
                "SELECT email_key FROM users WHERE user_id=?",String.class,user);
        if(synthetic(destination))queue(key,"EMAIL",kind,user,booking.getId(),time,time.plus(Duration.ofDays(2)));
        if(kind!=Kind.CONFIRMED||user==null||booking.getBookedTerms()==null)return;
        var terms=booking.getBookedTerms();
        Instant arrival=booking.getCheckIn().atTime(LocalTime.parse(terms.checkInTime())).atZone(ZoneId.of(terms.timeZone())).toInstant();
        Instant due=arrival.minus(Duration.ofHours(24));
        if(!due.isAfter(time))return;
        String reminder="stay:"+booking.getId()+":arrival-reminder";
        queue(reminder,"IN_APP",Kind.PRE_ARRIVAL,user,booking.getId(),due,arrival);
        if(synthetic(destination))queue(reminder,"EMAIL",Kind.PRE_ARRIVAL,user,booking.getId(),due,arrival);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void sandboxPayment(Booking booking,String key,Kind kind,Instant time){
        if(kind!=Kind.SANDBOX_PAID&&kind!=Kind.SANDBOX_REFUNDED&&kind!=Kind.SANDBOX_LATE)
            throw new IllegalArgumentException("Choose a local payment update.");
        if(booking.getOwnerId()!=null)notice(jdbc,"test-payment:"+key,kind,booking.getOwnerId(),booking.getId(),time);
    }

    private void queue(String key,String channel,Kind kind,Long user,Long booking,Instant due,Instant expires){
        jdbc.update("""
                INSERT INTO notification_job(event_key,delivery_channel,notice_kind,recipient_user_id,booking_id,scheduled_at,expires_at,next_attempt_at)
                VALUES (?,?,?,?,?,?,?,?)
                """,key,channel,kind.name(),user,booking,utc(due),utc(expires),utc(due));
    }

    static void notice(JdbcTemplate jdbc,String key,Kind kind,long user,Long booking,Instant at){
        jdbc.update("""
                INSERT INTO booking_notice(event_key,recipient_user_id,booking_id,notice_kind,notice_at)
                VALUES (?,?,?,?,?)
                """,key,user,booking,kind.name(),utc(at));
    }

    static boolean synthetic(String address){
        return address!=null&&address.length()<=254&&address.matches("(?i)[a-z0-9][a-z0-9._+-]*@[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.test");
    }

    static LocalDateTime utc(Instant at){return LocalDateTime.ofInstant(at,ZoneOffset.UTC);}
}
