package com.transitandtile.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class OccupancyReportTest {
    private static final LocalDate FIRST=LocalDate.of(2026,8,1);
    private static final Instant AS_OF=Instant.parse("2026-08-10T14:00:00Z");
    private static final String ZONE="Asia/Kolkata";

    @Test void actualRoomNightsUseRecordedClosuresAndNeverCountDraftCapacityOrReservedNights(){
        var rooms=List.of(room(1,false),room(2,false),room(3,true));
        var history=new PublicationCoverage(rooms,List.of(
                change(true,10,-1,true,true), change(false,1,-1,true,true),change(false,2,-1,true,false),
                change(false,1,1,false,false),change(false,3,2,true,true)));
        var data=OccupancyReport.calendar(rooms,List.of(capacity(1,4),capacity(2,80),new OccupancyReport.Capacity(3,FIRST.plusDays(2),2)),
                List.of(new OccupancyReport.Block(1,FIRST,FIRST.plusDays(1),1)),
                List.of(stay(1,"CHECKED_OUT",false,0,1),stay(1,"CONFIRMED",false,null,null)),history,FIRST,FIRST.plusDays(4),AS_OF);

        assertThat(data.values()).extracting(OccupancyReport.Day::sellable).containsExactly(3L,4L,2L,2L);
        assertThat(data.values()).extracting(OccupancyReport.Day::occupied).containsExactly(1L,0L,0L,0L);
        var totals=OccupancyReport.summarize(data.values());
        assertThat(totals.complete()).isTrue();
        assertThat(totals.expectedCategoryNights()).isEqualTo(10); // third category did not yet exist before day 2
        assertThat(totals.sellableRoomNights()).isEqualTo(11);
        assertThat(totals.occupancyPercent()).isEqualByComparingTo("9.1");
    }

    @Test void unknownOrZeroHistoricalSellabilityDoesNotInventAnOccupancyRate(){
        var rooms=List.of(room(1,true),room(2,false));
        var history=new PublicationCoverage(rooms,List.of(change(true,10,-1,true,true),change(false,2,-1,true,false)));
        var incomplete=OccupancyReport.summarize(OccupancyReport.calendar(rooms,List.of(capacity(1,5),capacity(2,90)),List.of(),
                List.of(stay(1,"CONFIRMED",true,null,null)),history,FIRST,FIRST.plusDays(2),AS_OF).values());
        assertThat(incomplete.complete()).isFalse();
        assertThat(incomplete.occupiedRoomNights()).isNull();
        assertThat(incomplete.sellableRoomNights()).isNull();
        assertThat(incomplete.occupancyPercent()).isNull();

        var draft=List.of(room(2,false));
        var knownClosed=OccupancyReport.summarize(OccupancyReport.calendar(draft,List.of(capacity(2,90)),List.of(),
                List.of(),new PublicationCoverage(draft,List.of(change(true,10,-1,true,true),change(false,2,-1,true,false))),
                FIRST,FIRST.plusDays(2),AS_OF).values());
        assertThat(knownClosed.complete()).isTrue();
        assertThat(knownClosed.sellableRoomNights()).isZero();
        assertThat(knownClosed.occupancyPercent()).isNull();
    }

    @Test void anOccupiedNightDuringClosureKeepsKnownActualCountButMarksRateUnavailable(){
        var rooms=List.of(room(1,false));
        var history=new PublicationCoverage(rooms,List.of(change(true,10,-1,true,true),change(false,1,-1,true,true),change(false,1,-1,false,false)));
        var result=OccupancyReport.summarize(OccupancyReport.calendar(rooms,List.of(capacity(1,5)),List.of(),
                List.of(stay(1,"CHECKED_OUT",false,0,1)),history,FIRST,FIRST.plusDays(1),AS_OF).values());
        assertThat(result.occupiedRoomNights()).isEqualTo(1);
        assertThat(result.sellableRoomNights()).isNull();
        assertThat(result.occupancyPercent()).isNull();
    }

    private static OccupancyReport.Room room(long id,boolean active){return new OccupancyReport.Room(id,10,ZONE,active,true);}
    private static OccupancyReport.Capacity capacity(long id,int rooms){return new OccupancyReport.Capacity(id,FIRST.minusDays(1),rooms);}
    private static PublicationCoverage.Change change(boolean hotel,long id,int days,boolean created,boolean active){
        Instant at=FIRST.plusDays(days).atTime(created?9:15,0).atZone(ZoneId.of(ZONE)).toInstant();
        return new PublicationCoverage.Change(hotel,id,at,created,active);
    }
    private static OccupancyReport.Stay stay(long room,String status,boolean legacy,Integer arrived,Integer departed){
        return new OccupancyReport.Stay(room,FIRST,FIRST.plusDays(3),
                arrived==null?null:FIRST.plusDays(arrived).atTime(9,0),
                departed==null?null:FIRST.plusDays(departed).atTime(6,0),status,legacy,ZONE);
    }
}
