package com.transitandtile.engagement;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.admin.AuditWriter;
import com.transitandtile.entity.Booking;
import com.transitandtile.exception.*;
import com.transitandtile.repository.BookingRepository;
import java.math.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
public class EngagementService {
    public record FavoritePage(List<Favorite> items,long total,int totalPages,int page) {}
    public record FavoriteStatus(List<Long> savedIds) {}
    public enum ReviewState { PUBLISHED, HIDDEN, WITHDRAWN }
    public record OwnedReview(long id,int score,String text,ReviewState state,long version,Instant updatedAt) {}
    public record Eligibility(boolean eligible,OwnedReview review) {}
    public record ReviewSummary(BigDecimal average,long count) {}
    public record PublicReview(long id,int score,String text,Instant createdAt) {}
    public record PublicPage(ReviewSummary rating,List<PublicReview> items,int totalPages,int page) {}
    public record ModerationReview(long id,String hotelName,int score,String text,ReviewState state,long version,Instant updatedAt) {}
    public record ModerationPage(List<ModerationReview> items,long total,int totalPages,int page) {}

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final BookingRepository bookings;
    private final Clock clock;
    private final AuditWriter audit;
    private final ObjectMapper json;
    private final boolean favoriteWrites,reviewWrites;

    EngagementService(JdbcTemplate jdbc,NamedParameterJdbcTemplate named,BookingRepository bookings,Clock clock,AuditWriter audit,
                      ObjectMapper json,@Value("${transit.engagement.favorite-writes:true}") boolean favoriteWrites,
                      @Value("${transit.engagement.review-writes:true}") boolean reviewWrites){
        this.jdbc=jdbc;this.named=named;this.bookings=bookings;this.clock=clock;this.audit=audit;this.json=json;
        this.favoriteWrites=favoriteWrites;this.reviewWrites=reviewWrites;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public FavoritePage favorites(long user,int page,int size){
        checkPage(page,size);
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM favorite_hotel WHERE user_id=?",Long.class,user);
        var items=jdbc.query("""
                SELECT f.hotel_id,h.name,h.location,h.active,h.image_urls,f.saved_at FROM favorite_hotel f
                JOIN hotel h ON h.hotel_id=f.hotel_id WHERE f.user_id=?
                ORDER BY f.saved_at DESC,f.hotel_id ASC LIMIT ? OFFSET ?
                """,(rs,n)->new Favorite(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getBoolean(4),photos(rs.getString(5)),instant(rs,6)),
                user,size,page*size);
        return new FavoritePage(items,count,totalPages(count,size),page);
    }

    @Transactional(readOnly=true)
    public FavoriteStatus favoritesAt(long user,List<Long> ids){
        if(ids==null||ids.isEmpty()||ids.size()>25||ids.stream().anyMatch(id->id==null||id<1))throw bad("Choose up to 25 valid hotels.");
        var saved=named.queryForList("SELECT hotel_id FROM favorite_hotel WHERE user_id=:user AND hotel_id IN (:ids)",
                Map.of("user",user,"ids",new LinkedHashSet<>(ids)),Long.class);
        return new FavoriteStatus(List.copyOf(saved));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public void favorite(long user,long epoch,long hotel,boolean desired){
        if(!favoriteWrites)throw paused();
        lockCustomer(user,epoch);
        if(!desired){
            jdbc.update("DELETE FROM favorite_hotel WHERE user_id=? AND hotel_id=?",user,hotel);
            return;
        }
        if(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_hotel WHERE user_id=? AND hotel_id=?",Long.class,user,hotel)>0)return;
        requireActiveHotel(hotel);
        jdbc.update("INSERT INTO favorite_hotel(user_id,hotel_id,saved_at) VALUES (?,?,?)",user,hotel,now());
    }

    @Transactional(readOnly=true)
    public Eligibility review(long user,String reference){
        var booking=bookings.findByBookingReferenceAndOwnerId(reference,user).orElseThrow(BookingNotFoundException::new);
        ReviewPolicy.owner(booking,user);
        var current=find(booking.getId(),false);
        return new Eligibility(ReviewPolicy.eligible(booking)&&(current==null||current.state()!=ReviewState.WITHDRAWN),current);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public OwnedReview saveReview(long user,long epoch,String reference,Integer score,String text,Long version){
        if(!reviewWrites)throw paused();
        lockCustomer(user,epoch);
        String normalized=ReviewPolicy.checkedText(score,text);
        var booking=bookings.findByBookingReferenceAndOwnerId(reference,user).orElseThrow(BookingNotFoundException::new);
        ReviewPolicy.owner(booking,user);
        if(!ReviewPolicy.eligible(booking))throw conflict("Only the owner of a completed stay can leave a verified review.");
        var before=find(booking.getId(),true);
        if(before==null){
            if(version!=null)throw stale();
            long hotel=booking.getRoomType().getHotel().getId();
            jdbc.update("""
                    INSERT INTO verified_review (booking_id,hotel_id,author_id,score,review_text,review_state,created_at,updated_at)
                    VALUES (?,?,?,?,?,'PUBLISHED',?,?)
                    """,booking.getId(),hotel,user,score,normalized,now(),now());
        } else {
            if(before.state()==ReviewState.WITHDRAWN)throw conflict("This review was withdrawn and can’t be republished.");
            if(version==null||before.version()!=version)throw stale();
            if(before.score()==score&&before.text().equals(normalized))return before;
            // Editing never undoes a staff hide. The author only controls their own score and text.
            jdbc.update("UPDATE verified_review SET score=?,review_text=?,updated_at=?,version=version+1 WHERE review_id=?",
                    score,normalized,now(),before.id());
        }
        return find(booking.getId(),false);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public OwnedReview withdraw(long user,long epoch,String reference,long version){
        if(!reviewWrites)throw paused();
        lockCustomer(user,epoch);
        var booking=bookings.findByBookingReferenceAndOwnerId(reference,user).orElseThrow(BookingNotFoundException::new);
        ReviewPolicy.owner(booking,user);
        var before=find(booking.getId(),true);
        if(before==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"No review exists for this stay.");
        if(before.state()==ReviewState.WITHDRAWN)return before;
        if(before.version()!=version)throw stale();
        jdbc.update("UPDATE verified_review SET review_state='WITHDRAWN',updated_at=?,version=version+1 WHERE review_id=?",now(),before.id());
        return find(booking.getId(),false);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PublicPage publicReviews(long hotel,int page,int size){
        checkPage(page,size);requireActiveHotel(hotel);
        var rating=jdbc.queryForObject("""
                SELECT COUNT(*),SUM(score) FROM verified_review WHERE hotel_id=? AND review_state='PUBLISHED'
                """,(rs,i)->new ReviewSummary(rs.getLong(1)==0?null:BigDecimal.valueOf(rs.getLong(2))
                    .divide(BigDecimal.valueOf(rs.getLong(1)),1,RoundingMode.HALF_UP),rs.getLong(1)),hotel);
        var items=jdbc.query("""
                SELECT review_id,score,review_text,created_at FROM verified_review WHERE hotel_id=? AND review_state='PUBLISHED'
                ORDER BY review_id DESC LIMIT ? OFFSET ?
                """,(rs,n)->new PublicReview(rs.getLong(1),rs.getInt(2),rs.getString(3),instant(rs,4)),hotel,size,page*size);
        return new PublicPage(rating,items,totalPages(rating.count(),size),page);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ModerationPage moderation(ReviewState state,int page,int size){
        checkPage(page,size);
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM verified_review WHERE review_state=?",Long.class,state.name());
        var items=jdbc.query("""
                SELECT v.review_id,h.name,v.score,v.review_text,v.review_state,v.version,v.updated_at
                FROM verified_review v JOIN hotel h ON h.hotel_id=v.hotel_id
                WHERE v.review_state=? ORDER BY v.review_id DESC LIMIT ? OFFSET ?
                """,this::staffRow,state.name(),size,page*size);
        return new ModerationPage(items,count,totalPages(count,size),page);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ModerationReview moderate(long actor,long id,long version,boolean hidden,String reason){
        if(!reviewWrites)throw paused();
        var current=staffReview(id,true);
        if(current.version()!=version)throw stale();
        if(current.state()==ReviewState.WITHDRAWN)throw conflict("A review withdrawn by its author cannot be restored by staff.");
        var target=hidden?ReviewState.HIDDEN:ReviewState.PUBLISHED;
        if(target==current.state())return current;
        jdbc.update("UPDATE verified_review SET review_state=?,updated_at=?,version=version+1 WHERE review_id=?",target.name(),now(),id);
        var after=staffReview(id,false);
        audit.write(actor,hidden?"HIDE_REVIEW":"RESTORE_REVIEW","REVIEW",Long.toString(id),
                Map.of("state",current.state(),"version",current.version()),Map.of("state",after.state(),"version",after.version()),reason);
        return after;
    }

    private ModerationReview staffReview(long id,boolean lock){
        return jdbc.query("""
                SELECT v.review_id,h.name,v.score,v.review_text,v.review_state,v.version,v.updated_at
                FROM verified_review v JOIN hotel h ON h.hotel_id=v.hotel_id WHERE review_id=?
                """+(lock?" FOR UPDATE":""),this::staffRow,id).stream().findFirst()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND,"Review not found."));
    }

    private ModerationReview staffRow(ResultSet rs,int n)throws SQLException{
        return new ModerationReview(rs.getLong(1),rs.getString(2),rs.getInt(3),rs.getString(4),
                ReviewState.valueOf(rs.getString(5)),rs.getLong(6),instant(rs,7));
    }

    private OwnedReview find(long bookingId,boolean lock){
        return jdbc.query("""
                SELECT review_id,score,review_text,review_state,version,updated_at FROM verified_review WHERE booking_id=?
                """+(lock?" FOR UPDATE":""),(rs,n)->new OwnedReview(rs.getLong(1),rs.getInt(2),rs.getString(3),
                ReviewState.valueOf(rs.getString(4)),rs.getLong(5),instant(rs,6)),bookingId).stream().findFirst().orElse(null);
    }

    private void lockCustomer(long user,long epoch){
        if(jdbc.queryForList("""
                SELECT user_id FROM users WHERE user_id=? AND role='CUSTOMER' AND state='ACTIVE' AND session_epoch=? FOR UPDATE
                """,Long.class,user,epoch).isEmpty())throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in again.");
    }

    private void requireActiveHotel(long hotel){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM hotel WHERE hotel_id=? AND active=TRUE",Long.class,hotel)==0)
            throw new ResourceNotFoundException("Hotel",hotel);
    }

    private List<String> photos(String raw){
        if(raw==null||raw.isBlank())return List.of();
        try{return json.readValue(raw,new TypeReference<List<String>>(){}).stream().filter(s->s!=null
                &&(s.startsWith("https://")||s.startsWith("/img/")||s.matches("/api/v1/catalog-media/[a-f0-9]{32}"))).toList();}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){return List.of();}
    }

    private LocalDateTime now(){return LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);}
    private static Instant instant(ResultSet rs,int column)throws SQLException{return rs.getObject(column,LocalDateTime.class).toInstant(ZoneOffset.UTC);}
    private static int totalPages(long rows,int pageSize){return (int)((rows+pageSize-1)/pageSize);}
    private static void checkPage(int page,int size){if(page<0||page>10_000||size<1||size>50)throw bad("Invalid page or page size.");}
    private static ResponseStatusException bad(String text){return new ResponseStatusException(HttpStatus.BAD_REQUEST,text);}
    private static ResponseStatusException conflict(String text){return new ResponseStatusException(HttpStatus.CONFLICT,text);}
    private static ResponseStatusException paused(){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"These changes are temporarily paused.");}
    private static org.springframework.orm.ObjectOptimisticLockingFailureException stale(){
        return new org.springframework.orm.ObjectOptimisticLockingFailureException("Review",0);
    }
}
