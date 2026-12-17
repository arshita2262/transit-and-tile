package com.transitandtile.service;

import com.transitandtile.entity.BookingStatus;
import com.transitandtile.entity.RoomType;
import com.transitandtile.inventory.InventoryStore;
import com.transitandtile.repository.BookingRepository;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** One inventory calculation for checkout, public reads, and the staff calendar. */
@Component
public class RoomInventory {
    public record Night(LocalDate date,int capacity,int reserved,int blocked,int free,boolean capacityRecorded) {}
    private record Delta(int reserved,int blocked,Integer capacity) {
        Delta merge(Delta other) {
            return new Delta(reserved+other.reserved,blocked+other.blocked,other.capacity!=null?other.capacity:capacity);
        }
    }
    private static final Delta EMPTY = new Delta(0,0,null);
    private final BookingRepository bookings;
    private final InventoryStore store;
    private final Clock clock;

    @Autowired
    public RoomInventory(BookingRepository bookings,InventoryStore store,Clock clock) { this.bookings=bookings;this.store=store;this.clock=clock; }
    // Existing domain unit tests exercise the unchanged no-period/no-block case.
    RoomInventory(BookingRepository bookings) { this(bookings,null,Clock.systemUTC()); }

    public int peakBookedRooms(Long roomTypeId,LocalDate start,LocalDate end) {
        return reservations(roomTypeId,start,end,0).stream().mapToInt(Night::reserved).max().orElse(0);
    }

    public Night tightest(RoomType room, LocalDate start, LocalDate end) {
        return reservations(room.getId(),start,end,room.getTotalRooms()).stream()
                .min(Comparator.comparingInt(Night::free)).orElseThrow();
    }

    public LocalDate latestCommittedEnd(long room,LocalDate minimum) {
        LocalDate found=bookings.latestStayEnd(room,BookingStatus.CONFIRMED);
        LocalDate tracking=bookings.latestStayEnd(room,BookingStatus.CHECKED_IN);
        if(tracking!=null&&(found==null||tracking.isAfter(found))) found=tracking;
        LocalDate pending=bookings.latestPendingEnd(room,LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        if(pending!=null&&(found==null||pending.isAfter(found))) found=pending;
        LocalDate block=store.latestBlockEnd(room);
        LocalDate until=found!=null&&found.isAfter(minimum)?found:minimum;
        return block!=null&&block.isAfter(until)?block:until;
    }

    public List<Night> calendar(RoomType room,LocalDate from,LocalDate to) {
        var window=reservations(room.getId(),from,to,room.getTotalRooms());
        var nights=new ArrayList<Night>();
        int next=0;
        for(LocalDate date=from;date.isBefore(to);date=date.plusDays(1)) {
            while(next+1<window.size()&&!window.get(next+1).date().isAfter(date)) next++;
            Night n=window.get(next);
            nights.add(new Night(date,n.capacity,n.reserved,n.blocked,n.free,n.capacityRecorded));
        }
        return nights;
    }

    public record BlockedStay(LocalDate from,LocalDate until,int units) {}

    private List<Night> reservations(long room, LocalDate from, LocalDate to,int original) {
        var stays = store == null ? bookings.findOverlappingStays(room, BookingStatus.CONFIRMED, from, to)
                : bookings.findOccupiedNights(room, from, to, BookingStatus.CONFIRMED, BookingStatus.CHECKED_IN,
                        LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        return timeline(from,to,original,stays,store==null?List.of():store.periods(room),
                store==null?List.of():store.blocks(room,from,to).stream()
                        .map(block->new BlockedStay(block.start(),block.effectiveEnd(),block.units())).toList());
    }

    public static Night tightestBatch(LocalDate from,LocalDate to,int original,
            List<com.transitandtile.repository.projection.StayDates> stays,List<InventoryStore.Period> periods,List<BlockedStay> blocks) {
        return timeline(from,to,original,stays,periods,blocks).stream().min(Comparator.comparingInt(Night::free)).orElseThrow();
    }

    private static List<Night> timeline(LocalDate from, LocalDate to,int original,
            List<com.transitandtile.repository.projection.StayDates> stays,List<InventoryStore.Period> periods,List<BlockedStay> blocks) {
        TreeMap<LocalDate,Delta> events=new TreeMap<>();
        events.put(from,EMPTY);
        for(var stay:stays) add(events,from,to,stay.checkIn(),stay.checkOut(),1,0);
        int capacity=original;
        boolean recorded=false;
        for(var period:periods) {
            if(!period.effectiveFrom().isAfter(from)) {capacity=period.units();recorded=true;}
            else if(period.effectiveFrom().isBefore(to))
                events.merge(period.effectiveFrom(),new Delta(0,0,period.units()),Delta::merge);
        }
        for(var block:blocks) add(events,from,to,block.from(),block.until(),0,block.units());
        var output=new ArrayList<Night>();
        int reserved=0,blocked=0;
        for(var entry:events.entrySet()) {
            if(!entry.getKey().isBefore(to)) break;
            Delta change=entry.getValue();
            if(change.capacity!=null){capacity=change.capacity;recorded=true;}
            reserved+=change.reserved;
            blocked+=change.blocked;
            output.add(new Night(entry.getKey(),capacity,reserved,blocked,capacity-reserved-blocked,recorded));
        }
        return output;
    }

    private static void add(TreeMap<LocalDate,Delta> events,LocalDate from,LocalDate to,LocalDate a,LocalDate b,int booked,int blocked) {
        LocalDate lo=a.isBefore(from)?from:a;
        LocalDate hi=b.isAfter(to)?to:b;
        if(!hi.isAfter(lo)) return;
        events.merge(lo,new Delta(booked,blocked,null),Delta::merge);
        events.merge(hi,new Delta(-booked,-blocked,null),Delta::merge);
    }
}
