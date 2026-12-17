package com.transitandtile.notification;

import java.time.*;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BookingInbox {
    public record Notice(long id,String type,String title,String bookingReference,Instant createdAt,Instant readAt) {}
    public record Page(List<Notice> items,long unread,int page,boolean hasNext) {}
    private final JdbcTemplate jdbc;
    private final Clock clock;
    BookingInbox(JdbcTemplate jdbc,Clock clock){this.jdbc=jdbc;this.clock=clock;}

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page list(long user,int page,int size){
        if(page<0||page>10000||size<1||size>40)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a valid inbox page.");
        long unread=jdbc.queryForObject("SELECT COUNT(*) FROM booking_notice WHERE recipient_user_id=? AND read_at IS NULL",Long.class,user);
        var rows=jdbc.query("""
                SELECT n.notice_id,n.notice_kind,b.booking_reference,n.notice_at,n.read_at
                FROM booking_notice n LEFT JOIN booking b ON b.booking_id=n.booking_id AND b.user_id=n.recipient_user_id
                WHERE n.recipient_user_id=? ORDER BY n.notice_id DESC LIMIT ? OFFSET ?
                """,(rs,n)->{
            var kind=NotificationEvents.Kind.valueOf(rs.getString(2));
            var read=rs.getObject(5,LocalDateTime.class);
            return new Notice(rs.getLong(1),kind.name(),kind.title,rs.getString(3),
                    rs.getObject(4,LocalDateTime.class).toInstant(ZoneOffset.UTC),read==null?null:read.toInstant(ZoneOffset.UTC));
        },user,size+1,page*size);
        return new Page(rows.size()>size?List.copyOf(rows.subList(0,size)):rows,unread,page,rows.size()>size);
    }

    @Transactional
    public void read(long user,long id){
        int found=jdbc.update("UPDATE booking_notice SET read_at=COALESCE(read_at,?) WHERE recipient_user_id=? AND notice_id=?",
                NotificationEvents.utc(clock.instant()),user,id);
        if(found==0&&jdbc.queryForObject("SELECT COUNT(*) FROM booking_notice WHERE recipient_user_id=? AND notice_id=?",
                Long.class,user,id)==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Notice not found.");
    }
}
