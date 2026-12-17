package com.transitandtile.discovery;

import com.transitandtile.inventory.InventoryStore;
import com.transitandtile.repository.projection.StayDates;
import com.transitandtile.service.RoomInventory;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Repository;

@Repository
class DiscoveryReadStore {
    record Candidate(long hotel,String name,String location,String city,String region,String type,Integer stars,
                     String description,String amenities,String photos,BigDecimal demoRating,String zone,LocalTime arrival,
                     int weekendMask,long room,String roomName,int capacity,int units,BigDecimal baseRate,String policy,Integer noticeHours) {}
    record Rating(long count,long sum) {}
    record Amenity(String code,String label) {}
    record ByRoom<T>(long id,T value) {}
    record Stock(Map<Long,List<StayDates>> stays,Map<Long,List<InventoryStore.Period>> periods,
                 Map<Long,List<RoomInventory.BlockedStay>> blocks) {}
    private static final int ROW_BUDGET=20_000;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    DiscoveryReadStore(NamedParameterJdbcTemplate jdbc,Clock clock){this.jdbc=jdbc;this.clock=clock;}

    List<Candidate> candidates(DatedSearchService.Query q,int cap){
        var sql=new StringBuilder("""
            SELECT h.hotel_id,h.name,h.location,h.city,h.region,h.property_type,h.stars,h.description,h.amenities,
                   h.image_urls,h.rating,h.hotel_zone,h.check_in_time,h.weekend_mask,
                   r.room_type_id,r.room_name,r.capacity,r.total_rooms,r.price_per_night,p.policy_kind,p.notice_hours
            FROM hotel h JOIN room_type r ON h.hotel_id=r.hotel_id
            JOIN cancellation_policy_version p ON p.policy_id=r.cancellation_policy_id
            WHERE h.active=TRUE AND r.active=TRUE AND r.capacity>=:party
            """);
        var params=new MapSqlParameterSource().addValue("party",q.party()).addValue("cap",cap);
        if(!q.destination().isBlank()){
            int number=0;
            for(String term:q.destination().split(" ")){
                String key="word"+(++number);
                sql.append(" AND (LOWER(h.name) LIKE :"+key+" ESCAPE '!' OR LOWER(h.location) LIKE :"+key+" ESCAPE '!'"+
                        " OR LOWER(h.city) LIKE :"+key+" ESCAPE '!' OR LOWER(h.region) LIKE :"+key+" ESCAPE '!')");
                params.addValue(key,"%"+term.replace("!","!!").replace("%","!%").replace("_","!_")+"%");
            }
        }
        if(q.stars()!=null){sql.append(" AND h.stars=:stars");params.addValue("stars",q.stars());}
        if(!q.type().isBlank()){sql.append(" AND LOWER(h.property_type)=:type");params.addValue("type",q.type());}
        if(!q.category().isBlank()){sql.append(" AND LOWER(r.room_name)=:category");params.addValue("category",q.category());}
        sql.append(" ORDER BY h.hotel_id,r.room_type_id LIMIT :cap");
        return jdbc.query(sql.toString(),params,(rs,n)->new Candidate(
                rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),rs.getString(6),rs.getObject(7,Integer.class),
                rs.getString(8),rs.getString(9),rs.getString(10),rs.getBigDecimal(11),rs.getString(12),rs.getObject(13,LocalTime.class),
                rs.getInt(14),rs.getLong(15),rs.getString(16),rs.getInt(17),rs.getInt(18),rs.getBigDecimal(19),rs.getString(20),rs.getObject(21,Integer.class)));
    }

    Map<Long,Rating> ratings(Set<Long> hotels){
        return map("""
            SELECT hotel_id,COUNT(*) AS votes,SUM(score) AS score_sum
            FROM verified_review WHERE review_state='PUBLISHED' AND hotel_id IN (:ids) GROUP BY hotel_id
            """,Map.of("ids",hotels),(rs,n)->new ByRoom<>(rs.getLong(1),new Rating(rs.getLong(2),rs.getLong(3))));
    }

    Map<Long,Long> popularity(Set<Long> hotels,LocalDateTime after){
        return map("""
            SELECT r.hotel_id,COUNT(*)
            FROM booking b JOIN room_type r ON r.room_type_id=b.room_type_id
            WHERE r.hotel_id IN (:ids) AND b.status IN ('CONFIRMED','CHECKED_IN','CHECKED_OUT') AND b.created_at>=:after
            GROUP BY r.hotel_id
            """,Map.of("ids",hotels,"after",after),(rs,n)->new ByRoom<>(rs.getLong(1),rs.getLong(2)));
    }

    Map<Long,List<Amenity>> amenities(Set<Long> ids,boolean property){
        String key=property?"hotel_id":"room_type_id";
        return group("SELECT "+key+",code,label FROM amenity_link WHERE "+key+" IN (:ids) ORDER BY label,amenity_id",
                Map.of("ids",ids),(rs,n)->new ByRoom<>(rs.getLong(1),new Amenity(rs.getString(2),rs.getString(3))));
    }

    Map<Long,List<String>> photos(Set<Long> hotels) {
        return group("""
                SELECT hotel_id,object_key FROM catalog_asset WHERE active=TRUE AND hotel_id IN (:ids) ORDER BY position,asset_id
                """,Map.of("ids",hotels),(rs,n)->new ByRoom<>(rs.getLong(1),rs.getString(2)));
    }

    Stock stock(List<Long> rooms,LocalDate from,LocalDate until){
        var args=Map.of("ids",rooms,"from",from,"until",until,"now",LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        Map<Long,List<StayDates>> booked=group("""
                SELECT room_type_id,check_in,COALESCE(inventory_end,check_out)
                FROM booking WHERE room_type_id IN (:ids)
                AND (status IN ('CONFIRMED','CHECKED_IN') OR inventory_end IS NOT NULL OR (status='PENDING' AND hold_expires_at>:now))
                AND check_in<:until AND COALESCE(inventory_end,check_out)>:from
                """,args,(rs,n)->new ByRoom<>(rs.getLong(1),new StayDates(rs.getObject(2,LocalDate.class),rs.getObject(3,LocalDate.class))));
        Map<Long,List<InventoryStore.Period>> periods=group("""
                SELECT p.room_type_id,p.effective_from,p.units FROM capacity_period p
                WHERE p.room_type_id IN (:ids) AND p.effective_from<:until
                AND (p.effective_from>:from OR p.effective_from=(
                    SELECT MAX(previous.effective_from) FROM capacity_period previous
                    WHERE previous.room_type_id=p.room_type_id AND previous.effective_from<=:from))
                ORDER BY p.room_type_id,p.effective_from
                """,args,(rs,n)->new ByRoom<>(rs.getLong(1),new InventoryStore.Period(rs.getObject(2,LocalDate.class),rs.getInt(3))));
        Map<Long,List<RoomInventory.BlockedStay>> blocks=group("""
                SELECT room_type_id,start_date,COALESCE(release_from,end_date),units FROM inventory_block
                WHERE room_type_id IN (:ids) AND start_date<:until AND COALESCE(release_from,end_date)>:from
                """,args,(rs,n)->new ByRoom<>(rs.getLong(1),new RoomInventory.BlockedStay(rs.getObject(2,LocalDate.class),
                        rs.getObject(3,LocalDate.class),rs.getInt(4))));
        return new Stock(booked,periods,blocks);
    }

    private <T> Map<Long,List<T>> group(String sql,Map<String,?> args,RowMapper<ByRoom<T>> read){
        var rows=jdbc.query(sql+" LIMIT "+(ROW_BUDGET+1),args,read);
        if(rows.size()>ROW_BUDGET)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "This dated search has too many matching data rows to check safely. Narrow the dates or destination and retry.");
        return rows.stream().collect(Collectors.groupingBy(ByRoom::id,Collectors.mapping(ByRoom::value,Collectors.toList())));
    }

    private <T> Map<Long,T> map(String sql,Map<String,?> args,RowMapper<ByRoom<T>> read){
        return jdbc.query(sql,args,read).stream().collect(Collectors.toMap(ByRoom::id,ByRoom::value));
    }
}
