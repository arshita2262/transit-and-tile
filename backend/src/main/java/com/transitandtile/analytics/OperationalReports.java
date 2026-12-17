package com.transitandtile.analytics;

import com.transitandtile.entity.BookedTermsConverter;
import java.math.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OperationalReports {
    public enum Grain { DAY, MONTH }
    public record Scope(LocalDate from,LocalDate to,Long hotelId,Long roomId,Grain granularity,String zone) {}
    public record Trend(LocalDate period,long firstConfirmations,long cancelledFromCohort,
                        BigDecimal bookedValue,OccupancyReport.Totals occupancy) {}
    public record Popular(String name,long retainedBookings) {}
    public record Overview(LocalDate from,LocalDate to,long firstConfirmations,BigDecimal bookedValue,BigDecimal occupancyPercent,
                           int knownCategoryNights,int expectedCategoryNights,boolean complete) {}
    public record Report(Scope filters,Instant asOf,long properties,long activeProperties,long categories,long activeCategories,
                         long firstConfirmations,long cancelledFromCohort,BigDecimal cancellationPercent,
                         BigDecimal bookedValue,BigDecimal cancelledBookedValue,BigDecimal retainedBookedValue,BigDecimal averageRetainedBookedValue,
                         int legacyRecordsExcluded,long upcomingArrivals,long upcomingDepartures,
                         long completedStays,BigDecimal averageActualLength,
                         long newCustomerAccounts,BigDecimal returningCustomerPercent,
                         long dueLocalEmailJobs,long acceptedLocalEmailJobs,
                         OccupancyReport.Totals occupancy,List<Trend> series,List<Popular> popularHotels,
                         List<Popular> popularDestinations,List<Popular> popularCategories) {
        public Overview overview(){
            return new Overview(filters.from(),filters.to(),firstConfirmations,bookedValue,occupancy.occupancyPercent(),
                    occupancy.knownCategoryNights(),occupancy.expectedCategoryNights(),occupancy.complete());
        }
    }
    record Cohort(long room,Long user,Instant confirmedAt,Instant cancelledAt,BigDecimal total,String status,
                  String frozenHotel,String frozenDestination,String frozenRoom) {}
    record DatedStay(OccupancyReport.Stay data,LocalDateTime endUtc) {}
    record Upcoming(long room,String status,LocalDate in,LocalDate out) {}
    record Due(long count,long accepted) {}
    private static final int LIMIT=30000;
    private static final ZoneId STANDARD=ZoneId.of("Asia/Kolkata");
    private static final BigDecimal ZERO=new BigDecimal("0.00");
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final boolean enabled;
    OperationalReports(NamedParameterJdbcTemplate jdbc,Clock clock,com.fasterxml.jackson.databind.ObjectMapper json,@Value("${transit.analytics.enabled:true}") boolean enabled){
        this.jdbc=jdbc;this.clock=clock;this.enabled=enabled;this.json=json;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=12)
    public Report report(LocalDate start,LocalDate end,Long hotel,Long room,Grain grain,String reportingZone){
        if(!enabled)throw unavailable("Staff reports are paused.");
        Instant now=clock.instant();
        ZoneId reporting=zone(reportingZone);
        LocalDate today=now.atZone(reporting).toLocalDate();
        if(start==null&&end==null){start=today.minusDays(30);end=today;}
        if(start==null||end==null||!end.isAfter(start)||java.time.temporal.ChronoUnit.DAYS.between(start,end)>366
                ||start.getYear()<1900||end.getYear()>2200||hotel!=null&&hotel<1||room!=null&&room<1)
            throw bad("Choose valid property or room IDs and a half-open date range of up to 366 days.");
        var scope=new Scope(start,end,hotel,room,grain==null?Grain.DAY:grain,reporting.getId());
        var rooms=jdbc.query("""
                SELECT r.room_type_id,r.hotel_id,h.hotel_zone,r.active,h.active
                FROM room_type r JOIN hotel h ON h.hotel_id=r.hotel_id
                WHERE (:hotel=0 OR h.hotel_id=:hotel) AND (:room=0 OR r.room_type_id=:room)
                ORDER BY r.room_type_id LIMIT 1001
                """,Map.of("hotel",hotel==null?0L:hotel,"room",room==null?0L:room),
                (rs,n)->new OccupancyReport.Room(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getBoolean(4),rs.getBoolean(5)));
        if(rooms.size()>1000)throw unavailable("Select a smaller property or category scope to verify the full report.");
        if((hotel!=null||room!=null)&&rooms.isEmpty())throw bad("No categories match the selected property and room.");
        var roomIds=rooms.isEmpty()?List.of(-1L):rooms.stream().map(OccupancyReport.Room::id).toList();
        var byId=rooms.stream().collect(Collectors.toMap(OccupancyReport.Room::id,Function.identity()));
        Instant reportFrom=start.atStartOfDay(reporting).toInstant();
        Instant reportTo=end.atStartOfDay(reporting).toInstant();
        Instant reportEnd=reportTo.isBefore(now)?reportTo:now;
        var args=new HashMap<String,Object>();
        args.put("ids",roomIds);args.put("from",start);args.put("to",end);
        args.put("since",utc(reportFrom));args.put("until",utc(reportEnd));args.put("asOf",utc(now));
        args.put("legacyFrom",reportFrom.atZone(STANDARD).toLocalDateTime());
        args.put("legacyTo",reportEnd.atZone(STANDARD).toLocalDateTime());
        args.put("coarseToday",today.minusDays(2));args.put("coarseSoon",today.plusDays(10));
        args.put("global",hotel==null&&room==null);

        var cohort=bounded("""
                SELECT b.room_type_id,b.user_id,h.event_at,b.cancelled_at,b.total_amount,b.status,b.booked_terms,
                       p.name,p.location,r.room_name
                FROM booking_status_history h JOIN booking b ON b.booking_id=h.booking_id
                JOIN room_type r ON r.room_type_id=b.room_type_id JOIN hotel p ON p.hotel_id=r.hotel_id
                WHERE h.event_version=0 AND h.to_status='CONFIRMED' AND h.event_at>=:since AND h.event_at<:until
                AND b.room_type_id IN (:ids)
                """,args,this::cohort);
        int legacy=jdbc.queryForObject("""
                SELECT COUNT(*) FROM booking b LEFT JOIN booking_status_history h ON h.booking_id=b.booking_id AND h.event_version=0
                WHERE b.room_type_id IN (:ids) AND h.event_at IS NULL AND b.created_at>=:legacyFrom AND b.created_at<:legacyTo
                """,args,Integer.class);

        var actual=bounded("""
                SELECT b.room_type_id,b.check_in,b.check_out,b.arrived_at,b.departed_at,b.status,b.booked_terms,h.actor_kind
                FROM booking b LEFT JOIN booking_status_history h ON h.booking_id=b.booking_id AND h.event_version=0
                WHERE b.room_type_id IN (:ids) AND b.check_in<:to AND b.check_out>:from
                AND (b.status IN ('CHECKED_IN','CHECKED_OUT') OR (b.status='CONFIRMED' AND (h.actor_kind='IMPORTED' OR h.actor_kind IS NULL)))
                """,args,(rs,n)->stay(rs));
        var periods=bounded("""
                SELECT room_type_id,effective_from,units FROM capacity_period
                WHERE room_type_id IN (:ids) AND effective_from<:to ORDER BY room_type_id,effective_from
                """,args,(rs,n)->new OccupancyReport.Capacity(rs.getLong(1),rs.getObject(2,LocalDate.class),rs.getInt(3)));
        var blocks=bounded("""
                SELECT room_type_id,start_date,COALESCE(release_from,end_date),units FROM inventory_block
                WHERE room_type_id IN (:ids) AND start_date<:to AND COALESCE(release_from,end_date)>:from
                """,args,(rs,n)->new OccupancyReport.Block(rs.getLong(1),rs.getObject(2,LocalDate.class),rs.getObject(3,LocalDate.class),rs.getInt(4)));
        var done=bounded("""
                SELECT b.room_type_id,b.check_in,b.check_out,b.arrived_at,b.departed_at,b.status,b.booked_terms,'VERIFIED'
                FROM booking b WHERE b.room_type_id IN (:ids) AND b.status='CHECKED_OUT'
                AND b.arrived_at IS NOT NULL AND b.departed_at>=:since AND b.departed_at<:until
                """,args,(rs,n)->stay(rs));
        var agenda=bounded("""
                SELECT room_type_id,status,check_in,check_out FROM booking WHERE room_type_id IN (:ids)
                AND ((status='CONFIRMED' AND check_in>=:coarseToday AND check_in<:coarseSoon)
                  OR (status='CHECKED_IN' AND check_out>=:coarseToday AND check_out<:coarseSoon))
                """,args,(rs,n)->new Upcoming(rs.getLong(1),rs.getString(2),rs.getObject(3,LocalDate.class),rs.getObject(4,LocalDate.class)));
        var due=jdbc.queryForObject("""
                SELECT COUNT(*),SUM(CASE WHEN delivery_state='SENT' AND last_result='SMTP_ACCEPTED' THEN 1 ELSE 0 END)
                FROM notification_job j LEFT JOIN booking b ON j.booking_id=b.booking_id
                WHERE delivery_channel='EMAIL' AND scheduled_at>=:since AND scheduled_at<:until
                  AND (b.room_type_id IN (:ids) OR (:global=TRUE AND j.booking_id IS NULL))
                """,args,(rs,n)->new Due(rs.getLong(1),rs.getLong(2)));

        args.put("roomKeys",roomIds.stream().map(String::valueOf).toList());
        args.put("hotelKeys",rooms.isEmpty()?List.of("-1"):rooms.stream().map(r->Long.toString(r.hotel())).distinct().toList());
        var visibility=bounded("""
                SELECT resource,resource_key,action,created_at,before_after FROM audit_log
                WHERE (resource='HOTEL' AND resource_key IN (:hotelKeys) AND action IN ('CREATE_HOTEL','EDIT_HOTEL'))
                   OR (resource='ROOM' AND resource_key IN (:roomKeys) AND action IN ('CREATE_ROOM','EDIT_ROOM'))
                ORDER BY created_at,audit_id
                """,args,this::publication);
        var cal=OccupancyReport.calendar(rooms,periods,blocks,actual.stream().map(DatedStay::data).toList(),
                new PublicationCoverage(rooms,visibility),start,end,now);
        var daily=new TreeMap<LocalDate,List<OccupancyReport.Day>>();
        for(var item:cal.entrySet())daily.computeIfAbsent(period(item.getKey(),scope.granularity),k->new ArrayList<>()).add(item.getValue());
        var cohortDays=cohort.stream().collect(Collectors.groupingBy(c->period(c.confirmedAt.atZone(reporting).toLocalDate(),scope.granularity)));
        var series=daily.entrySet().stream().map(entry->{
            var entries=cohortDays.getOrDefault(entry.getKey(),List.of());
            return new Trend(entry.getKey(),entries.size(),entries.stream().filter(r->cancelled(r,now)).count(),
                    entries.stream().map(Cohort::total).reduce(ZERO,BigDecimal::add),OccupancyReport.summarize(entry.getValue()));
        }).toList();

        long arrived=0,departure=0;
        for(var upcoming:agenda){
            LocalDate at=now.atZone(ZoneId.of(byId.get(upcoming.room).zone())).toLocalDate();
            boolean isArrival=upcoming.status.equals("CONFIRMED");LocalDate day=isArrival?upcoming.in:upcoming.out;
            if(day.isBefore(at)||!day.isBefore(at.plusDays(7)))continue;
            if(isArrival)arrived++;else departure++;
        }
        var bookedValue=cohort.stream().map(Cohort::total).reduce(ZERO,BigDecimal::add);
        var cancelledValue=cohort.stream().filter(c->cancelled(c,now)).map(Cohort::total).reduce(ZERO,BigDecimal::add);
        long cancelled=cohort.stream().filter(c->cancelled(c,now)).count();
        var retained=bookedValue.subtract(cancelledValue);
        long customers=jdbc.queryForObject("""
                SELECT COUNT(*) FROM booking_notice WHERE notice_kind='REGISTERED' AND notice_at>=:since AND notice_at<:until
                """,args,Long.class);
        var bookers=cohort.stream().map(Cohort::user).filter(Objects::nonNull).collect(Collectors.toSet());
        BigDecimal repeat=null;
        if(!bookers.isEmpty()){
            var reArgs=new HashMap<>(args);reArgs.put("users",bookers);
            var previous=jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT b.user_id) FROM booking b JOIN booking_status_history h ON h.booking_id=b.booking_id
                    WHERE h.event_version=0 AND h.to_status='CONFIRMED' AND h.event_at<:since AND b.user_id IN (:users)
                    """,reArgs,Long.class);
            var unknown=jdbc.queryForObject("""
                    SELECT COUNT(DISTINCT b.user_id) FROM booking b LEFT JOIN booking_status_history h ON h.booking_id=b.booking_id
                        AND h.event_version=0 AND h.to_status='CONFIRMED'
                    WHERE h.event_at IS NULL AND b.created_at<:legacyFrom AND b.user_id IN (:users)
                    """,reArgs,Long.class);
            if(unknown==0)repeat=percent(previous,bookers.size());
        }
        BigDecimal length=done.isEmpty()?null:BigDecimal.valueOf(done.stream().mapToLong(item->
                    OccupancyReport.actualNights(item.data(),ZoneId.of(byId.get(item.data().room()).zone()))).sum())
                .divide(BigDecimal.valueOf(done.size()),1,RoundingMode.HALF_UP);
        var retainedCohort=cohort.stream().filter(x->!cancelled(x,now)&&!"NO_SHOW".equals(x.status)).toList();
        long properties=rooms.stream().map(OccupancyReport.Room::hotel).distinct().count();
        long activeHotels=rooms.stream().filter(OccupancyReport.Room::hotelOpen).map(OccupancyReport.Room::hotel).distinct().count();
        if(hotel==null&&room==null){
            properties=jdbc.queryForObject("SELECT COUNT(*) FROM hotel",Map.of(),Long.class);
            activeHotels=jdbc.queryForObject("SELECT COUNT(*) FROM hotel WHERE active=TRUE",Map.of(),Long.class);
        }
        return new Report(scope,now,properties,activeHotels,rooms.size(),rooms.stream().filter(r->r.hotelOpen()&&r.roomOpen()).count(),
                cohort.size(),cancelled,percent(cancelled,cohort.size()),bookedValue,cancelledValue,retained,
                cohort.size()==cancelled?null:retained.divide(BigDecimal.valueOf(cohort.size()-cancelled),2,RoundingMode.HALF_UP),
                legacy,arrived,departure,done.size(),length,customers,repeat,due.count,due.accepted,OccupancyReport.summarize(cal.values()),
                series,popular(retainedCohort,Cohort::frozenHotel),popular(retainedCohort,Cohort::frozenDestination),popular(retainedCohort,Cohort::frozenRoom));
    }

    private PublicationCoverage.Change publication(ResultSet rs,int n)throws SQLException{
        Boolean active=null;
        try {
            var field=json.readTree(rs.getString(5)).path("after").path("active");
            if(field.isBoolean())active=field.asBoolean();
        } catch(com.fasterxml.jackson.core.JsonProcessingException missing){
            // An unreadable record leaves a gap in the dated publication history.
        }
        return new PublicationCoverage.Change(rs.getString(1).equals("HOTEL"),Long.parseLong(rs.getString(2)),
                instant(rs,4),rs.getString(3).startsWith("CREATE"),active);
    }

    private Cohort cohort(ResultSet rs,int n)throws SQLException{
        var snapshot=new BookedTermsConverter().convertToEntityAttribute(rs.getString(7));
        return new Cohort(rs.getLong(1),rs.getObject(2,Long.class),instant(rs,3),instant(rs,4),rs.getBigDecimal(5),rs.getString(6),
                snapshot==null?rs.getString(8):snapshot.hotelName(),snapshot==null?rs.getString(9):snapshot.hotelLocation(),
                snapshot==null?rs.getString(10):snapshot.roomName());
    }
    private static DatedStay stay(ResultSet rs)throws SQLException{
        var snapshot=new BookedTermsConverter().convertToEntityAttribute(rs.getString(7));
        var out=rs.getObject(5,LocalDateTime.class);
        return new DatedStay(new OccupancyReport.Stay(rs.getLong(1),rs.getObject(2,LocalDate.class),rs.getObject(3,LocalDate.class),
                rs.getObject(4,LocalDateTime.class),out,rs.getString(6),rs.getString(8)==null||"IMPORTED".equals(rs.getString(8)),
                snapshot==null?null:snapshot.timeZone()),out);
    }
    private <T> List<T> bounded(String sql,Map<String,Object> args,RowMapper<T> mapper){
        var rows=jdbc.query(sql+" LIMIT "+(LIMIT+1),args,mapper);
        if(rows.size()>LIMIT)throw unavailable("Choose a shorter range or fewer properties to verify the complete report.");
        return rows;
    }
    private static List<Popular> popular(List<Cohort> bookings,Function<Cohort,String> name){
        return bookings.stream().map(name).filter(Objects::nonNull).collect(Collectors.groupingBy(Function.identity(),Collectors.counting()))
                .entrySet().stream().map(p->new Popular(p.getKey(),p.getValue()))
                .sorted(Comparator.comparingLong(Popular::retainedBookings).reversed().thenComparing(Popular::name)).limit(8).toList();
    }
    private static LocalDate period(LocalDate date,Grain grain){return grain==Grain.MONTH?date.withDayOfMonth(1):date;}
    private static boolean cancelled(Cohort c,Instant now){return c.cancelledAt!=null&&!c.cancelledAt.isAfter(now);}
    private static BigDecimal percent(long n,long d){return d==0?null:BigDecimal.valueOf(n).movePointRight(2)
            .divide(BigDecimal.valueOf(d),1,RoundingMode.HALF_UP);}
    private static Instant instant(ResultSet rs,int field)throws SQLException{
        var time=rs.getObject(field,LocalDateTime.class);return time==null?null:time.toInstant(ZoneOffset.UTC);
    }
    private static LocalDateTime utc(Instant value){return LocalDateTime.ofInstant(value,ZoneOffset.UTC);}
    private static ZoneId zone(String input){
        if(input==null||input.isBlank())return STANDARD;
        try{return ZoneId.of(input);}catch(DateTimeException e){throw bad("Choose a valid reporting time zone.");}
    }
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    private static ResponseStatusException unavailable(String message){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,message);}
}
