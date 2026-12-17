package com.transitandtile.pricing;

import com.transitandtile.admin.AuditWriter;
import com.transitandtile.entity.RoomType;
import com.transitandtile.exception.ResourceNotFoundException;
import com.transitandtile.repository.RoomTypeRepository;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
class PricingAdminService {
    record Form(@NotNull @PositiveOrZero Long version, @NotNull PricingRule.Kind kind, @NotBlank @Size(max=100) String label,
                @NotNull LocalDate from, @NotNull LocalDate until, @NotNull @Min(0) @Max(999) Integer priority,
                @NotNull @DecimalMin("0.0001") @Digits(integer=12,fraction=4) BigDecimal value,
                @Size(max=32) String coupon, @NotNull @Min(1) @Max(366) Integer minimumNights,
                @Positive Long supersedes,@NotBlank @Size(max=300) String reason) {}
    record Change(@NotNull @PositiveOrZero Long version,@NotBlank @Size(max=300) String reason) {}
    record Weekend(@NotNull @PositiveOrZero Long version,@NotNull @Min(0) @Max(127) Integer mask,
                   @NotBlank @Size(max=300) String reason) {}
    record Property(long id,long version,int weekendMask) {}
    record ListView(long roomId,long version,List<PricingRule> items,Long nextBefore,Property property) {}
    record Saved(long version,PricingRule rule) {}

    private final RoomTypeRepository rooms;
    private final JdbcTemplate jdbc;
    private final PriceStore store;
    private final AuditWriter audit;
    private final Clock clock;
    private final boolean editable;

    PricingAdminService(RoomTypeRepository rooms,JdbcTemplate jdbc,PriceStore store,AuditWriter audit,Clock clock,
                       @Value("${transit.pricing.staff-writes:true}") boolean editable) {
        this.rooms=rooms;this.jdbc=jdbc;this.store=store;this.audit=audit;this.clock=clock;this.editable=editable;
    }

    @Transactional(readOnly=true)
    ListView list(long roomId,Long before) {
        RoomType room=rooms.findById(roomId).orElseThrow(()->new ResourceNotFoundException("Room category",roomId));
        long cursor=before==null?Long.MAX_VALUE:before;
        if(cursor<=0) throw bad("Choose a valid rate rules page.");
        var all=store.all(roomId,cursor,51);
        var page=all.size()>50?List.copyOf(all.subList(0,50)):all;
        return new ListView(roomId,room.getVersion(),page,all.size()>50?page.get(page.size()-1).id():null,property(room.getHotel().getId(),false));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    Saved publish(long staff,long roomId,Form form) {
        requireEditable();
        var category=lock(roomId,form.version());
        var proposed=validate(roomId,form);
        PricingRule old=form.supersedes()==null?null:activeRule(roomId,form.supersedes());
        var existing=store.active(roomId);
        if(old==null && existing.size()>=100) throw conflict("Retire an unused rule before adding another.");
        for(var rule:existing) {
            if(old!=null&&rule.id()==old.id())continue;
            if(overlaps(proposed,rule)&&conflicts(proposed,rule))
                throw conflict("This rule overlaps an active rule of the same type and priority, or has the same coupon or charge label. Change its dates or supersede the old version.");
        }
        var proposedRules=new ArrayList<>(existing);
        if(old!=null)proposedRules.remove(old);
        proposedRules.add(proposed);
        PricingBounds.guard(category.getPricePerNight(),proposedRules);
        LocalDateTime now=now();
        if(old!=null)store.retire(roomId,old.id(),staff,now);
        long id=store.insert(proposed,staff,now);
        var result=store.get(roomId,id);
        audit.write(staff,old==null?"PUBLISH_PRICE_RULE":"SUPERSEDE_PRICE_RULE","PRICE_RULE",Long.toString(id),old,result,form.reason());
        return new Saved(bump(roomId,form.version()),result);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    Saved retire(long staff,long roomId,long id,Change form) {
        requireEditable();
        lock(roomId,form.version());
        var rule=activeRule(roomId,id);
        store.retire(roomId,id,staff,now());
        var changed=store.get(roomId,id);
        audit.write(staff,"RETIRE_PRICE_RULE","PRICE_RULE",Long.toString(id),rule,changed,form.reason());
        return new Saved(bump(roomId,form.version()),changed);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    Property changeWeekend(long staff,long hotel,Weekend form) {
        requireEditable();
        var before=property(hotel,true);
        if(before.version()!=form.version())throw stale("Property",hotel);
        jdbc.queryForList("SELECT room_type_id FROM room_type WHERE hotel_id=? ORDER BY room_type_id FOR UPDATE",Long.class,hotel);
        jdbc.update("UPDATE hotel SET weekend_mask=?,version=version+1 WHERE hotel_id=?",form.mask(),hotel);
        var after=property(hotel,false);
        audit.write(staff,"EDIT_PRICING_WEEKEND","HOTEL",Long.toString(hotel),before,after,form.reason());
        return after;
    }

    private Property property(long id,boolean lock) {
        String query="SELECT version,weekend_mask FROM hotel WHERE hotel_id=?"+(lock?" FOR UPDATE":"");
        return jdbc.query(query,(rs,n)->new Property(id,rs.getLong(1),rs.getInt(2)),id).stream().findFirst()
                .orElseThrow(()->new ResourceNotFoundException("Hotel",id));
    }

    private PricingRule validate(long room,Form candidate) {
        String code=QuoteService.canonicalCoupon(candidate.coupon());
        var kind=candidate.kind();
        if (candidate.from().getYear()<1900 || candidate.until().getYear()>9999 || !candidate.until().isAfter(candidate.from()) || candidate.until().isAfter(candidate.from().plusYears(3))
                || (kind==PricingRule.Kind.DATE_SPECIFIC&&!candidate.until().equals(candidate.from().plusDays(1))))
            throw bad("Choose positive dates up to three years apart. A date-specific rate applies to exactly one night.");
        if (kind.coupon()!=(code!=null)) throw bad("A code is required for coupon rules only.");
        if (kind.percent() && candidate.value().compareTo(new BigDecimal("100"))>0)
            throw bad("A percentage must be greater than zero and no greater than 100.");
        if (!kind.percent() && candidate.value().stripTrailingZeros().scale()>2)
            throw bad("An INR amount can have at most two decimal places.");
        if ((kind.base()||kind.tax()||kind==PricingRule.Kind.FEE_FIXED)&&candidate.minimumNights()!=1)
            throw bad("Minimum nights applies to coupons and automatic promotions only.");
        return new PricingRule(0,room,kind,candidate.label().strip(),candidate.from(),candidate.until(),candidate.priority(),
                candidate.value(),code,candidate.minimumNights(),candidate.supersedes(),false);
    }

    private static boolean overlaps(PricingRule a,PricingRule b) {
        return a.from().isBefore(b.until()) && b.from().isBefore(a.until());
    }

    private static boolean conflicts(PricingRule a,PricingRule b) {
        if(a.kind().base()&&b.kind().base())return a.kind()==b.kind()&&a.priority()==b.priority();
        if(a.kind().coupon()&&b.kind().coupon())return a.coupon().equals(b.coupon());
        if(a.kind().automatic()&&b.kind().automatic())return a.priority()==b.priority();
        return (a.kind().tax()&&b.kind().tax()||a.kind()==PricingRule.Kind.FEE_FIXED&&b.kind()==PricingRule.Kind.FEE_FIXED)
                &&a.label().equalsIgnoreCase(b.label());
    }

    private void requireEditable() {
        if(!editable)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Pricing edits are paused.");
    }

    private PricingRule activeRule(long room,long id) {
        var rule=store.get(room,id);
        if(rule==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Rate rule not found for this category.");
        if(rule.retired())throw conflict("This rate rule is already retired.");
        return rule;
    }

    private RoomType lock(long room,long version) {
        var locked=rooms.findByIdWithLock(room).orElseThrow(()->new ResourceNotFoundException("Room category",room));
        if(locked.getVersion()!=version)throw stale("Room category",room);
        return locked;
    }

    private long bump(long room,long version) {
        if(jdbc.update("UPDATE room_type SET version=version+1 WHERE room_type_id=? AND version=?",room,version)!=1)
            throw stale("Room category",room);
        return version+1;
    }

    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC); }
    private static ResponseStatusException bad(String detail) {return new ResponseStatusException(HttpStatus.BAD_REQUEST,detail);}
    private static ResponseStatusException conflict(String detail) {return new ResponseStatusException(HttpStatus.CONFLICT,detail);}
    private static org.springframework.orm.ObjectOptimisticLockingFailureException stale(String resource,long id) {
        return new org.springframework.orm.ObjectOptimisticLockingFailureException(resource,id);
    }
}
