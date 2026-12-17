package com.transitandtile.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.entity.BookedTerms;
import com.transitandtile.inventory.InventoryStore;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class AdminCatalogService {
    public record HotelForm(@NotBlank @Size(max=150) String name,@NotBlank @Size(max=100) String city,
            @NotBlank @Size(max=100) String region,@Size(max=300) String address,@NotBlank @Size(max=32) String propertyType,
            @NotBlank @Size(max=64) String timeZone,@NotNull LocalTime checkIn,@NotNull LocalTime checkOut,
            @NotBlank @Size(max=5000) String description,@Min(1) @Max(5) Integer stars,
            @DecimalMin("-90") @DecimalMax("90") @Digits(integer=2,fraction=6) BigDecimal latitude,
            @DecimalMin("-180") @DecimalMax("180") @Digits(integer=3,fraction=6) BigDecimal longitude,
            @NotNull @Size(max=24) List<@NotBlank @Size(max=100) String> amenities,
            @NotBlank @Size(max=300) String reason,@PositiveOrZero Long version,Boolean active) {}
    public record RoomForm(@NotBlank @Size(max=100) String name,@NotBlank @Size(max=5000) String description,
            @NotBlank @Size(max=80) String bed,@Min(1) @Max(30) int guestCapacity,
            @Positive @Max(10000) Integer initialUnits,@NotNull @Positive @Digits(integer=8,fraction=2) BigDecimal nightlyPrice,
            @Positive @Digits(integer=5,fraction=2) BigDecimal areaM2,
            @NotNull @Size(max=24) List<@NotBlank @Size(max=100) String> amenities,
            @NotBlank @Size(max=300) String reason,@PositiveOrZero Long version,Boolean active) {}
    public record HotelLine(long id,String name,String city,String region,boolean active,long version) {}
    public record HotelView(long id,String name,String city,String region,String address,String propertyType,String timeZone,
            LocalTime checkIn,LocalTime checkOut,String description,Integer stars,BigDecimal latitude,BigDecimal longitude,
            boolean active,long version,List<String> amenities,List<RoomView> rooms,long reservedStays) {}
    public record RoomView(long id,long hotelId,String name,String description,String bed,int guestCapacity,int initialUnits,
            BigDecimal nightlyPrice,BigDecimal areaM2,boolean active,long version,List<String> amenities) {}
    public record Page<T>(List<T> items,int page,int size,long total) {}
    public record Summary(LocalDate day,long hotels,long activeHotels,long categories,long activeCategories,long confirmed,
            long cancelled,long arrivals,long departures,BigDecimal confirmedBookingValue) {}
    public record UserRow(long id,String name,String maskedEmail,String state,long version,long bookings) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AuditWriter audit;
    private final Clock clock;
    private final InventoryStore stock;
    private final com.transitandtile.pricing.PricingBounds pricing;

    AdminCatalogService(JdbcTemplate jdbc,ObjectMapper json,AuditWriter audit,Clock clock,InventoryStore stock,com.transitandtile.pricing.PricingBounds pricing) {
        this.jdbc=jdbc;this.json=json;this.audit=audit;this.clock=clock;this.stock=stock;
        this.pricing=pricing;
    }

    @Transactional(readOnly=true)
    public Page<HotelLine> hotels(String query,Boolean active,int page,int size) {
        pagination(query,page,size);
        var params=new ArrayList<Object>();
        var filter=new StringBuilder(" WHERE 1=1");
        if(query!=null&&!query.isBlank()) {
            filter.append(" AND (LOWER(h.name) LIKE ? ESCAPE '!' OR LOWER(h.location) LIKE ? ESCAPE '!')");
            params.add(like(query));params.add(like(query));
        }
        if(active!=null){filter.append(" AND h.active=?");params.add(active);}
        long total=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM hotel h"+filter,Long.class,params.toArray()));
        params.add(size);params.add(page*size);
        var rows=jdbc.query("SELECT h.hotel_id,h.name,h.city,h.region,h.active,h.version FROM hotel h"+filter+
                " ORDER BY h.name,h.hotel_id LIMIT ? OFFSET ?",(rs,i)->new HotelLine(rs.getLong(1),rs.getString(2),
                rs.getString(3),rs.getString(4),rs.getBoolean(5),rs.getLong(6)),params.toArray());
        return new Page<>(rows,page,size,total);
    }

    @Transactional(readOnly=true)
    public HotelView hotel(long id) {return findHotel(id);}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public HotelView createHotel(long actor,HotelForm form) {
        validateHotel(form);
        long id=insert("""
            INSERT INTO hotel(name,location,description,amenities,rating,image_urls,check_in_time,check_out_time,
                              cancellation_policy,city,region,address,property_type,hotel_zone,stars,latitude,longitude,active)
            VALUES (?,?,?, ?,0,'[]',?,?, ?,?,?,?,?,?,?,?,?,FALSE)
            ""","hotel_id",form.name().strip(),location(form),form.description().strip(),encode(form.amenities()),
                form.checkIn(),form.checkOut(),BookedTerms.LEGACY_24_HOUR_POLICY,form.city().strip(),form.region().strip(),
                trimmed(form.address()),form.propertyType().strip(),form.timeZone(),form.stars(),form.latitude(),form.longitude());
        replaceAmenities("hotel_id",id,form.amenities());
        var next=findHotel(id);
        audit.write(actor,"CREATE_HOTEL","HOTEL",Long.toString(id),null,next,form.reason());
        return next;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public HotelView editHotel(long actor,long id,HotelForm form) {
        validateHotel(form);
        long version=lockHotel(id);
        expected(version,form.version());
        // Booking creation locks only its category and then reads the hotel. Hold all current category locks until this edit commits.
        jdbc.queryForList("SELECT room_type_id FROM room_type WHERE hotel_id=? ORDER BY room_type_id FOR UPDATE",Long.class,id);
        var before=findHotel(id);
        boolean nextActive=form.active()==null?before.active():form.active();
        boolean addressMissing=form.address()==null||form.address().isBlank();
        boolean existingAddress=before.address()!=null&&!before.address().isBlank();
        if(nextActive && (before.rooms().stream().noneMatch(RoomView::active)
                || (addressMissing && (!before.active()||existingAddress)))) {
            throw AdminErrors.conflict("Add an address and activate at least one complete room category before opening this property.");
        }
        jdbc.update("""
            UPDATE hotel SET name=?,location=?,description=?,amenities=?,check_in_time=?,check_out_time=?,city=?,region=?,
              address=?,property_type=?,hotel_zone=?,stars=?,latitude=?,longitude=?,active=?,version=version+1 WHERE hotel_id=?
            """,form.name().strip(),location(form),form.description().strip(),encode(form.amenities()),form.checkIn(),
                form.checkOut(),form.city().strip(),form.region().strip(),trimmed(form.address()),form.propertyType().strip(),
                form.timeZone(),form.stars(),form.latitude(),form.longitude(),nextActive,id);
        replaceAmenities("hotel_id",id,form.amenities());
        var updated=findHotel(id);
        audit.write(actor,"EDIT_HOTEL","HOTEL",Long.toString(id),before,updated,form.reason());
        return updated;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public RoomView createRoom(long actor,long hotelId,RoomForm form) {
        long version=lockHotel(hotelId);
        expected(version,form.version());
        if(form.initialUnits()==null) throw AdminErrors.invalid("Enter an initial physical room count.");
        ensureUnique(hotelId,form.name(),0);
        long id=insert("""
            INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms,bed_configuration,area_m2,active)
            VALUES (?,?,?,?,?,?,?,?,FALSE)
            ""","room_type_id",hotelId,form.name().strip(),form.description().strip(),form.nightlyPrice(),form.guestCapacity(),
                form.initialUnits(),form.bed().strip(),form.areaM2());
        String zone=jdbc.queryForObject("SELECT hotel_zone FROM hotel WHERE hotel_id=?",String.class,hotelId);
        stock.setCapacity(id,clock.instant().atZone(ZoneId.of(zone)).toLocalDate(),form.initialUnits(),actor);
        replaceAmenities("room_type_id",id,form.amenities());
        jdbc.update("UPDATE hotel SET version=version+1 WHERE hotel_id=?",hotelId);
        var next=findRoom(id);
        audit.write(actor,"CREATE_ROOM","ROOM",Long.toString(id),null,next,form.reason());
        return next;
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public RoomView editRoom(long actor,long id,RoomForm form) {
        long hotelId=roomHotel(id);
        lockHotel(hotelId);
        long version=lockRoom(id);
        expected(version,form.version());
        var before=findRoom(id);
        if(form.initialUnits()!=null&&form.initialUnits()!=before.initialUnits())
            throw AdminErrors.invalid("Change dated inventory in the capacity calendar.");
        ensureUnique(hotelId,form.name(),id);
        pricing.checkBase(id,form.nightlyPrice());
        boolean active=form.active()==null?before.active():form.active();
        if(!active&&before.active()&&count("SELECT COUNT(*) FROM hotel WHERE hotel_id=? AND active=TRUE",hotelId)>0
                &&count("SELECT COUNT(*) FROM room_type WHERE hotel_id=? AND room_type_id<>? AND active=TRUE",hotelId,id)==0)
            throw AdminErrors.conflict("Close the property to new bookings before deactivating its last active category.");
        // Existing reservations cannot lose their promised party fit or captured terms after this edit.
        if(form.guestCapacity()<before.guestCapacity()) {
            Long affected=jdbc.queryForObject("""
                SELECT COUNT(*) FROM booking b JOIN room_type r ON b.room_type_id=r.room_type_id
                JOIN hotel h ON r.hotel_id=h.hotel_id
                WHERE b.room_type_id=? AND (b.status='CHECKED_IN' OR (b.status='CONFIRMED' AND b.check_out>?)
                        OR (b.status='PENDING' AND b.hold_expires_at>?))
                AND (b.guest_count IS NULL OR b.guest_count>?)
                """,Long.class,id,todayForHotel(hotelId),java.time.LocalDateTime.ofInstant(clock.instant(),java.time.ZoneOffset.UTC),form.guestCapacity());
            if(affected!=null&&affected>0) throw AdminErrors.conflict("An existing stay requires the current guest capacity.");
        }
        jdbc.update("""
            UPDATE room_type SET room_name=?,description=?,price_per_night=?,capacity=?,bed_configuration=?,
              area_m2=?,active=?,version=version+1 WHERE room_type_id=?
            """,form.name().strip(),form.description().strip(),form.nightlyPrice(),form.guestCapacity(),
                form.bed().strip(),form.areaM2(),active,id);
        replaceAmenities("room_type_id",id,form.amenities());
        var updated=findRoom(id);
        audit.write(actor,"EDIT_ROOM","ROOM",Long.toString(id),before,updated,form.reason());
        return updated;
    }

    @Transactional(readOnly=true)
    public Summary overview(Long hotel,LocalDate day) {
        if(hotel!=null&&day==null) day=todayForHotel(hotel);
        if(day==null) day=clock.instant().atZone(ZoneId.of("Asia/Kolkata")).toLocalDate();
        if(hotel!=null) findHotel(hotel);
        var named=hotel==null?new Object[]{}:new Object[]{hotel};
        String hf=hotel==null?"":" WHERE hotel_id=?";
        String rf=hotel==null?"":" WHERE r.hotel_id=?";
        String bf=hotel==null?"":" AND r.hotel_id=?";
        var summary=jdbc.queryForMap("""
            SELECT SUM(CASE WHEN b.status='CONFIRMED' THEN 1 ELSE 0 END) confirmed,
                   SUM(CASE WHEN b.status='CANCELLED' THEN 1 ELSE 0 END) cancelled,
                   SUM(CASE WHEN b.status='CONFIRMED' AND b.check_in=? THEN 1 ELSE 0 END) arrivals,
                   SUM(CASE WHEN b.status IN ('CONFIRMED','CHECKED_IN') AND b.check_out=? THEN 1 ELSE 0 END) departures,
                   COALESCE(SUM(CASE WHEN b.status='CONFIRMED' THEN b.total_amount ELSE 0 END),0) booking_value
            FROM booking b JOIN room_type r ON b.room_type_id=r.room_type_id WHERE 1=1
            """+bf,hotel==null?new Object[]{day,day}:new Object[]{day,day,hotel});
        long allHotels=count("SELECT COUNT(*) FROM hotel"+hf,named);
        long activeHotels=count("SELECT COUNT(*) FROM hotel WHERE active=TRUE"+(hotel==null?"":" AND hotel_id=?"),named);
        long allRooms=count("SELECT COUNT(*) FROM room_type r"+rf,named);
        long openRooms=count("SELECT COUNT(*) FROM room_type r JOIN hotel h ON r.hotel_id=h.hotel_id WHERE r.active=TRUE AND h.active=TRUE"+bf,named);
        return new Summary(day,allHotels,activeHotels,allRooms,openRooms,asNumber(summary.get("confirmed")),
                asNumber(summary.get("cancelled")),asNumber(summary.get("arrivals")),asNumber(summary.get("departures")),
                new BigDecimal(summary.get("booking_value").toString()));
    }

    @Transactional(readOnly=true)
    public Page<UserRow> users(String query,String state,int page,int size) {
        pagination(query,page,size);
        if(state!=null&&!Set.of("ACTIVE","DISABLED").contains(state)) throw AdminErrors.invalid("Choose a valid account state.");
        var params=new ArrayList<Object>();
        var filter=new StringBuilder(" WHERE u.role='CUSTOMER'");
        if(query!=null&&!query.isBlank()){
            String key=query.strip();
            if(key.matches("[0-9]{1,18}")){
                filter.append(" AND (LOWER(u.display_name) LIKE ? ESCAPE '!' OR u.user_id=?)");
                params.add(like(key));params.add(Long.parseLong(key));
            }else{
                filter.append(" AND LOWER(u.display_name) LIKE ? ESCAPE '!'");
                params.add(like(key));
            }
        }
        if(state!=null){filter.append(" AND u.state=?");params.add(state);}
        long total=count("SELECT COUNT(*) FROM users u"+filter,params.toArray());
        params.add(size);params.add(size*page);
        return new Page<>(jdbc.query(userSelect()+filter+" ORDER BY u.user_id DESC LIMIT ? OFFSET ?",
                AdminCatalogService::user,params.toArray()),page,size,total);
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public UserRow userState(long actor,long id,long version,String state,String reason) {
        if(id==actor||!Set.of("ACTIVE","DISABLED").contains(state)) throw AdminErrors.invalid("Choose a valid customer status change.");
        var target=jdbc.query("SELECT role,state,version FROM users WHERE user_id=? FOR UPDATE", (rs,i)->
                Map.of("role",rs.getString(1),"state",rs.getString(2),"version",rs.getLong(3)),id).stream().findFirst()
                .orElseThrow(()->AdminErrors.missing("Customer"));
        if(!"CUSTOMER".equals(target.get("role"))) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.FORBIDDEN,"Staff accounts cannot be edited here.");
        expected((Long)target.get("version"),version);
        if(state.equals(target.get("state"))) throw AdminErrors.conflict("This customer already has that status.");
        jdbc.update("UPDATE users SET state=?,session_epoch=session_epoch+1,version=version+1 WHERE user_id=?",state,id);
        audit.write(actor,"SET_CUSTOMER_STATE","USER",Long.toString(id),Map.of("state",target.get("state")),Map.of("state",state),reason);
        return jdbc.query(userSelect()+" WHERE u.user_id=?",AdminCatalogService::user,id).get(0);
    }

    private HotelView findHotel(long id) {
        var categories=jdbc.query("SELECT room_type_id FROM room_type WHERE hotel_id=? ORDER BY room_type_id",
                (rs,i)->rs.getLong(1),id).stream().map(this::findRoom).toList();
        var amenities=amenities("hotel_id",id);
        long reserved=count("SELECT COUNT(*) FROM booking b JOIN room_type r ON b.room_type_id=r.room_type_id WHERE r.hotel_id=?",id);
        return jdbc.query("SELECT * FROM hotel WHERE hotel_id=?",(rs,i)->new HotelView(id,rs.getString("name"),
                rs.getString("city"),rs.getString("region"),rs.getString("address"),rs.getString("property_type"),
                rs.getString("hotel_zone"),rs.getObject("check_in_time",LocalTime.class),rs.getObject("check_out_time",LocalTime.class),
                rs.getString("description"),rs.getObject("stars",Integer.class),rs.getBigDecimal("latitude"),rs.getBigDecimal("longitude"),
                rs.getBoolean("active"),rs.getLong("version"),
                amenities.isEmpty()?legacyAmenities(rs.getString("amenities")):amenities,categories,reserved),id)
                .stream().findFirst().orElseThrow(()->AdminErrors.missing("Hotel"));
    }

    private RoomView findRoom(long id) {
        var amenities=amenities("room_type_id",id);
        return jdbc.query("SELECT * FROM room_type WHERE room_type_id=?",(rs,i)->new RoomView(id,rs.getLong("hotel_id"),
                rs.getString("room_name"),rs.getString("description"),rs.getString("bed_configuration"),rs.getInt("capacity"),
                rs.getInt("total_rooms"),rs.getBigDecimal("price_per_night"),rs.getBigDecimal("area_m2"),
                rs.getBoolean("active"),rs.getLong("version"),amenities),id)
                .stream().findFirst().orElseThrow(()->AdminErrors.missing("Room"));
    }

    private List<String> legacyAmenities(String text) {
        if(text==null||text.isBlank()) return List.of();
        try{return json.readValue(text,new com.fasterxml.jackson.core.type.TypeReference<List<String>>(){});}
        catch(JsonProcessingException invalid){throw AdminErrors.conflict("This property's older amenity data needs review before editing.");}
    }

    private List<String> amenities(String column,long id) {
        return jdbc.queryForList("SELECT label FROM amenity_link WHERE "+column+"=? ORDER BY label",String.class,id);
    }

    private void replaceAmenities(String column,long id,List<String> labels) {
        jdbc.update("DELETE FROM amenity_link WHERE "+column+"=?",id); // Editable links only; bookings and assets are never deleted.
        Set<String> seen=new HashSet<>();
        for(String label:labels){
            String normalized=label.strip().toLowerCase(Locale.ROOT);
            if(!seen.add(normalized)) continue;
            String key=UUID.nameUUIDFromBytes(normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            jdbc.update("INSERT INTO amenity_link("+column+",code,label) VALUES (?,?,?)",id,key,label.strip());
        }
    }

    long lockHotel(long id) {return locked("hotel","hotel_id",id);}
    long lockRoom(long id) {return locked("room_type","room_type_id",id);}
    private long locked(String table,String pk,long id) {
        return jdbc.query("SELECT version FROM "+table+" WHERE "+pk+"=? FOR UPDATE",(rs,i)->rs.getLong(1),id)
                .stream().findFirst().orElseThrow(()->AdminErrors.missing("Catalogue resource"));
    }
    private long roomHotel(long id) {
        return jdbc.queryForList("SELECT hotel_id FROM room_type WHERE room_type_id=?",Long.class,id).stream()
                .findFirst().orElseThrow(()->AdminErrors.missing("Room"));
    }
    private void ensureUnique(long hotel,String name,long room) {
        if(count("SELECT COUNT(*) FROM room_type WHERE hotel_id=? AND LOWER(room_name)=? AND room_type_id<>?",
                hotel,name.strip().toLowerCase(Locale.ROOT),room)>0) throw AdminErrors.conflict("This hotel already has a category with that name.");
    }
    private long count(String sql,Object...args){return Objects.requireNonNull(jdbc.queryForObject(sql,Long.class,args));}
    private long insert(String sql,String primary,Object...args) {
        try {
            var holder=new GeneratedKeyHolder();
            jdbc.update(connection->{var ps=connection.prepareStatement(sql,new String[]{primary});
                for(int i=0;i<args.length;i++)ps.setObject(i+1,args[i]);return ps;},holder);
            return holder.getKey().longValue();
        } catch(DuplicateKeyException duplicate) {throw AdminErrors.conflict("This catalogue record already exists.");}
    }
    private LocalDate todayForHotel(long hotel) {
        String zone=jdbc.queryForList("SELECT hotel_zone FROM hotel WHERE hotel_id=?",String.class,hotel).stream()
                .findFirst().orElseThrow(()->AdminErrors.missing("Hotel"));
        return clock.instant().atZone(ZoneId.of(zone)).toLocalDate();
    }
    static void expected(long found,Long version) {if(version==null||version!=found)throw AdminErrors.stale();}
    private static void validateHotel(HotelForm form){
        if((form.latitude()==null)!=(form.longitude()==null))throw AdminErrors.invalid("Enter both coordinates or neither.");
        try {
            if(!ZoneId.getAvailableZoneIds().contains(form.timeZone()))throw new DateTimeException("zone");
            ZoneId.of(form.timeZone());
        } catch(DateTimeException ex){throw AdminErrors.invalid("Enter a valid location time zone, such as Asia/Kolkata.");}
        if(location(form).length()>150)throw AdminErrors.invalid("City and state are too long when combined.");
    }
    private static void pagination(String q,int page,int size) {
        if(page<0||page>10_000||size<1||size>50||(q!=null&&q.length()>120))throw AdminErrors.invalid("Invalid list filter.");
    }
    private static String like(String value){return "%"+value.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
    private static String location(HotelForm form){return form.city().strip()+", "+form.region().strip();}
    private static String trimmed(String s){return s==null||s.isBlank()?null:s.strip();}
    private static long asNumber(Object value){return value instanceof Number n?n.longValue():0;}
    private String encode(List<String> labels){
        try{return json.writeValueAsString(labels.stream().map(String::strip).distinct().toList());}
        catch(JsonProcessingException failure){throw new IllegalArgumentException("Invalid amenities list.",failure);}
    }
    private static String userSelect(){return """
        SELECT u.user_id,u.display_name,u.email_key,u.state,u.version,
        (SELECT COUNT(*) FROM booking b WHERE b.user_id=u.user_id) total_bookings FROM users u
        """;}
    private static UserRow user(ResultSet rs,int ignored)throws SQLException {
        String email=rs.getString("email_key");
        return new UserRow(rs.getLong("user_id"),rs.getString("display_name"),
                email==null||email.isEmpty()?"Hidden":email.substring(0,1)+"•••",
                rs.getString("state"),rs.getLong("version"),rs.getLong("total_bookings"));
    }
}
