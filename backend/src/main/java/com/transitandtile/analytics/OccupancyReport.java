package com.transitandtile.analytics;

import java.math.*;
import java.time.*;
import java.util.*;

/** Dated occupancy based on actual arrivals/departures, not paid or reserved nights. */
final class OccupancyReport {
    record Room(long id,long hotel,String zone,boolean roomOpen,boolean hotelOpen) {}
    record Capacity(long room,LocalDate from,int units) {}
    record Block(long room,LocalDate from,LocalDate until,int units) {}
    record Stay(long room,LocalDate start,LocalDate end,LocalDateTime arrivedUtc,LocalDateTime departedUtc,
                String status,boolean legacy,String frozenZone) {}
    record Day(long occupied,long sellable,int known,int expected,boolean observed,boolean exact) {}
    record Totals(Long occupiedRoomNights,Long sellableRoomNights,BigDecimal occupancyPercent,
                  int knownCategoryNights,int expectedCategoryNights,boolean complete) {}

    private OccupancyReport(){}

    static Map<LocalDate,Day> calendar(List<Room> rooms,List<Capacity> capacity,List<Block> blocks,List<Stay> stays,PublicationCoverage publication,
                                      LocalDate from,LocalDate until,Instant now){
        var periods=new HashMap<Long,NavigableMap<LocalDate,Integer>>();
        for(var row:capacity)periods.computeIfAbsent(row.room,k->new TreeMap<>()).put(row.from,row.units);
        var closures=new HashMap<Long,List<Block>>();
        for(var row:blocks)closures.computeIfAbsent(row.room,k->new ArrayList<>()).add(row);
        var arrangements=new HashMap<Long,List<Stay>>();
        for(var row:stays)arrangements.computeIfAbsent(row.room,k->new ArrayList<>()).add(row);

        var byDay=new TreeMap<LocalDate,Day>();
        for(var day=from;day.isBefore(until);day=day.plusDays(1)){
            int known=0,expected=0;
            long occupied=0,sellable=0;
            boolean numeratorExact=true;
            for(var room:rooms){
                ZoneId zone=ZoneId.of(room.zone);
                var offering=publication.night(room,day.atStartOfDay(zone).toInstant(),day.plusDays(1).atStartOfDay(zone).toInstant());
                if(offering==PublicationCoverage.State.ABSENT)continue;
                ++expected;
                if(!day.isBefore(now.atZone(zone).toLocalDate())){numeratorExact=false;continue;}
                int actual=0;
                boolean occupiedKnown=true;
                for(var stay:arrangements.getOrDefault(room.id,List.of())){
                    if(day.isBefore(stay.start)||!day.isBefore(stay.end))continue;
                    if(stay.legacy&&stay.arrivedUtc==null){
                        // Pre-history confirmed records cannot establish whether a guest actually stayed.
                        occupiedKnown=false;
                        continue;
                    }
                    if(!"CHECKED_IN".equals(stay.status)&&!"CHECKED_OUT".equals(stay.status))continue;
                    if(stay.arrivedUtc==null||("CHECKED_OUT".equals(stay.status)&&stay.departedUtc==null)){
                        occupiedKnown=false;continue;
                    }
                    var agreed=stay.frozenZone==null?zone:ZoneId.of(stay.frozenZone);
                    LocalDate in=stay.arrivedUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(agreed).toLocalDate();
                    LocalDate out=stay.departedUtc==null?now.atZone(agreed).toLocalDate():
                            stay.departedUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(agreed).toLocalDate();
                    if(!day.isBefore(in)&&day.isBefore(out))actual++;
                }
                occupied+=actual;
                if(offering==PublicationCoverage.State.UNKNOWN||offering==PublicationCoverage.State.CLOSED&&actual>0){
                    numeratorExact&=occupiedKnown;continue;
                }
                if(offering==PublicationCoverage.State.CLOSED){known++;numeratorExact&=occupiedKnown;continue;}
                var period=periods.getOrDefault(room.id,Collections.emptyNavigableMap()).floorEntry(day);
                if(period==null){numeratorExact&=occupiedKnown;continue;}
                long physical=period.getValue();
                for(var block:closures.getOrDefault(room.id,List.of()))
                    if(!day.isBefore(block.from)&&day.isBefore(block.until))physical-=block.units;
                if(physical<0||actual>physical){numeratorExact=false;continue;}
                sellable+=physical;known++;
                numeratorExact&=occupiedKnown;
            }
            byDay.put(day,new Day(occupied,sellable,known,expected,known>0,numeratorExact));
        }
        return byDay;
    }

    static Totals summarize(Collection<Day> days){
        long occupied=0,sellable=0;int known=0,expected=0;boolean numerator=true;
        for(var day:days){occupied+=day.occupied;sellable+=day.sellable;known+=day.known;expected+=day.expected;numerator&=day.exact;}
        boolean coverage=expected>0&&known==expected;
        BigDecimal percent=coverage&&numerator&&sellable>0?BigDecimal.valueOf(occupied).movePointRight(2)
                .divide(BigDecimal.valueOf(sellable),1,RoundingMode.HALF_UP):null;
        return new Totals(numerator&&expected>0?occupied:null,coverage?sellable:null,percent,known,expected,coverage&&numerator);
    }

    static long actualNights(Stay stay,ZoneId fallback){
        if(stay.arrivedUtc==null||stay.departedUtc==null)return 0;
        var zone=stay.frozenZone==null?fallback:ZoneId.of(stay.frozenZone);
        LocalDate arrived=stay.arrivedUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate();
        LocalDate departed=stay.departedUtc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate();
        var start=arrived.isBefore(stay.start)?stay.start:arrived;
        var end=departed.isAfter(stay.end)?stay.end:departed;
        return Math.max(0,java.time.temporal.ChronoUnit.DAYS.between(start,end));
    }
}
