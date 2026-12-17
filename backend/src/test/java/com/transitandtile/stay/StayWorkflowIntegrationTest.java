package com.transitandtile.stay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@ActiveProfiles("ci")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StayWorkflowIntegrationTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    private static final LocalDate TODAY = LocalDate.of(2032, 7, 9);
    private static final String STAFF = "phase4-staff@example.test";
    private static final String PASSWORD = "Disposable phase four fixture 4127!";
    record Browser(MockHttpSession session, String csrf, String email) {}
    record HotelRoom(long hotel, long room) {}

    @TestConfiguration static class FixedTime {
        @Bean @Primary AdjustableClock stayTestClock() { return new AdjustableClock(); }
    }
    static final class AdjustableClock extends Clock {
        final AtomicReference<Instant> time = new AtomicReference<>(TODAY.atStartOfDay(ZONE).toInstant());
        final ZoneId zone;
        AdjustableClock() { zone = ZoneOffset.UTC; }
        AdjustableClock(ZoneId zone, Instant time) { this.zone = zone; this.time.set(time); }
        @Override public Instant instant() { return time.get(); }
        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new AdjustableClock(zone, instant()); }
        void set(LocalDate day, LocalTime timeOfDay) { time.set(day.atTime(timeOfDay).atZone(ZONE).toInstant()); }
    }

    @Autowired AdjustableClock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;

    @DynamicPropertySource static void database(DynamicPropertyRegistry props) {
        String mysqlUrl = System.getenv("TT_CI_MYSQL_FRESH_URL");
        boolean mysql = mysqlUrl != null && mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_test_db\\?.*");
        if (mysqlUrl != null && !mysql) throw new IllegalStateException("Expected the isolated MySQL test database.");
        String url = mysql ? mysqlUrl : "jdbc:h2:mem:phase4_stays;MODE=MySQL;DB_CLOSE_DELAY=-1";
        String user = mysql ? "transit_ci" : "sa", password = mysql ? "transit_ci_local_only" : "";
        props.add("spring.datasource.url", () -> url);
        props.add("spring.datasource.driver-class-name", () -> mysql ? "com.mysql.cj.jdbc.Driver" : "org.h2.Driver");
        props.add("spring.datasource.username", () -> user); props.add("spring.datasource.password", () -> password);
        props.add("spring.flyway.user", () -> user); props.add("spring.flyway.password", () -> password);
        props.add("spring.jpa.properties.hibernate.dialect", () -> mysql
                ? "org.hibernate.dialect.MySQLDialect" : "org.hibernate.dialect.H2Dialect");
    }

    @BeforeAll void admin() {
        jdbc.update("INSERT INTO users(email_key,display_name,password_hash,role) VALUES (?,?,?,'PLATFORM_ADMIN')",
                STAFF, "Fixture front desk", passwords.encode(PASSWORD));
    }
    @BeforeEach void before() { clock.set(TODAY, LocalTime.NOON); }

    @ParameterizedTest @CsvSource({"-1,200","0,200","1,409"})
    void ownerCancellationUsesTheStoredCutoffDownToTheSecond(int offset, int expected) throws Exception {
        var target = property();
        var owner = customer();
        LocalDate arrival = TODAY.plusDays(4);
        String ref = reserve(owner, target.room, arrival, arrival.plusDays(2), null, 201).path("bookingReference").asText();
        clock.time.set(arrival.atTime(14,0).atZone(ZONE).toInstant().minusSeconds(86_400).plusSeconds(offset));
        owner = login(owner.email);
        send(post("/api/v1/bookings/{ref}/cancel", ref).header("Idempotency-Key", key()), owner,
                Map.of("version", 0, "acceptedFee", 0), expected);
        var after = read(http.perform(get("/api/v1/bookings/{ref}",ref).session(owner.session)).andExpect(status().isOk()).andReturn());
        assertThat(after.path("status").asText()).isEqualTo(expected == 200 ? "CANCELLED" : "CONFIRMED");
        assertThat(after.path("timeline").size()).isEqualTo(expected == 200 ? 2 : 1);
    }

    @Test void deskUsesRealArrivalAndKeepsOccupiedNightsWhenTheGuestChecksOutEarly() throws Exception {
        var target = property();
        var owner = customer();
        LocalDate arrival = TODAY.plusDays(4), early = arrival.plusDays(1), end = arrival.plusDays(3);
        String reference = reserve(owner,target.room,arrival,end,null,201).path("bookingReference").asText();
        var outsider = customer();
        http.perform(get("/api/v1/bookings/{ref}",reference).session(outsider.session)).andExpect(status().isNotFound());
        http.perform(get("/api/v1/admin/stays").param("day",arrival.toString()).session(outsider.session)).andExpect(status().isForbidden());
        var earlyStaff=login(STAFF);
        change(earlyStaff,reference,"CHECK_IN",0,true,key(),409);
        clock.set(arrival,LocalTime.of(14,0));
        var staff=login(STAFF);
        var found=read(http.perform(get("/api/v1/admin/stays").param("day",arrival.toString())
                .param("hotelId",Long.toString(target.hotel)).session(staff.session)).andExpect(status().isOk()).andReturn());
        assertThat(found.path("items").get(0).path("allowedActions").toString()).contains("CHECK_IN");
        change(staff,reference,"CHECK_IN",0,false,key(),400);
        String inKey=key();
        change(staff,reference,"CHECK_IN",0,true,inKey,200);
        assertThat(change(staff,reference,"CHECK_IN",0,true,inKey,200).path("timeline").size()).isEqualTo(2);
        assertThat(change(staff,reference,"CHECK_IN",1,true,key(),409).path("code").asText()).isEqualTo("BOOKING_STATE_CONFLICT");
        var full=calendar(staff,target.room,arrival,end);
        assertThat(full.path("nights").get(0).path("reserved").asInt()).isOne();
        assertThat(full.path("nights").get(2).path("free").asInt()).isZero();
        var leave=read(http.perform(get("/api/v1/admin/overview").param("day",end.toString())
                .param("hotelId",Long.toString(target.hotel)).session(staff.session)).andExpect(status().isOk()).andReturn());
        assertThat(leave.path("departures").asInt()).isOne();
        owner=login(owner.email);
        send(post("/api/v1/bookings/{ref}/cancel",reference),owner,Map.of("version",1,"acceptedFee",0),409);
        clock.set(early, LocalTime.of(9,0));
        staff=login(STAFF);
        String outKey=key();
        var out=change(staff,reference,"CHECK_OUT",1,false,outKey,200);
        assertThat(out.path("booking").path("status").asText()).isEqualTo("CHECKED_OUT");
        assertThat(out.path("timeline").get(2).path("releasedFrom").asText()).isEqualTo(early.toString());
        assertThat(change(staff,reference,"CHECK_OUT",1,false,outKey,200).path("timeline").size()).isEqualTo(3);
        change(staff,reference,"CHECK_OUT",2,false,key(),409);
        var previousReceipt = change(staff,reference,"CHECK_IN",0,true,inKey,200);
        assertThat(previousReceipt.path("booking").path("status").asText()).isEqualTo("CHECKED_OUT");
        assertThat(previousReceipt.path("appliedTransition").path("status").asText()).isEqualTo("CHECKED_IN");
        assertThat(previousReceipt.path("timeline").size()).isEqualTo(3);
        var calendar=calendar(staff,target.room,arrival,end).path("nights");
        assertThat(calendar.get(0).path("reserved").asInt()).isOne();
        assertThat(calendar.get(1).path("free").asInt()).isOne();
        assertThat(calendar.get(2).path("free").asInt()).isOne();
        owner=login(owner.email);
        var after=read(http.perform(get("/api/v1/bookings/{ref}",reference).session(owner.session)).andExpect(status().isOk()).andReturn());
        assertThat(after.path("checkOut").asText()).isEqualTo(end.toString());
        assertThat(after.path("timeline").size()).isEqualTo(3);
        assertThat(after.path("allowedActions").isEmpty()).isTrue();
    }

    @Test void noShowRequiresTheGracePeriodAndReleasesUnusedNights() throws Exception {
        var target=property(); var owner=customer();
        LocalDate arrival=TODAY.plusDays(6), departure=arrival.plusDays(2);
        String ref=reserve(owner,target.room,arrival,departure,null,201).path("bookingReference").asText();
        clock.set(arrival,LocalTime.of(20,0)); // arrival at 14:00 and grace of six hours; no-show starts only after the boundary.
        change(login(STAFF),ref,"NO_SHOW",0,false,key(),409);
        clock.set(arrival,LocalTime.of(20,0,1));
        var staff=login(STAFF);
        var afterGrace = read(http.perform(get("/api/v1/admin/stays/{ref}",ref).session(staff.session))
                .andExpect(status().isOk()).andReturn());
        assertThat(afterGrace.path("booking").path("allowedActions").toString()).contains("CHECK_IN","NO_SHOW");
        var noShow=change(staff,ref,"NO_SHOW",0,false,key(),200);
        assertThat(noShow.path("booking").path("status").asText()).isEqualTo("NO_SHOW");
        assertThat(noShow.path("timeline").get(1).path("releasedFrom").asText()).isEqualTo(arrival.toString());
        change(staff,ref,"CHECK_IN",1,true,key(),409);
        assertThat(calendar(staff,target.room,arrival,departure).path("nights").get(1).path("free").asInt()).isOne();
    }

    @Test void contractedDepartureDayIsAllowedButAnUnrecordedLateCheckoutIsNotBackdated() throws Exception {
        var normal=property(); var late=property(); var owner=customer();
        LocalDate arrival=TODAY.plusDays(8), departure=arrival.plusDays(2);
        String ref=reserve(owner, normal.room, arrival, departure, null, 201).path("bookingReference").asText();
        String missed=reserve(owner, late.room, arrival, departure, null, 201).path("bookingReference").asText();
        clock.set(arrival,LocalTime.of(15,0));
        var staff=login(STAFF);
        change(staff,ref,"CHECK_IN",0,true,key(),200);
        change(staff,missed,"CHECK_IN",0,true,key(),200);
        clock.set(departure,LocalTime.of(11,0));
        change(login(STAFF),ref,"CHECK_OUT",1,false,key(),200);
        clock.set(departure.plusDays(1),LocalTime.of(11,0));
        var blocked=change(login(STAFF),missed,"CHECK_OUT",1,false,key(),409);
        assertThat(blocked.path("currentStatus").asText()).isEqualTo("CHECKED_IN");
        assertThat(eventCount(missed)).isEqualTo(2L);
    }

    @Test void changingCategoryPolicyDoesNotRewriteExistingReservationsAndNewTermsNeedReview() throws Exception {
        var target=property(); var owner=customer(); var staff=login(STAFF);
        LocalDate arrival=TODAY.plusDays(10);
        var previous=reserve(owner,target.room,arrival,arrival.plusDays(2),1L,201);
        var policy=send(post("/api/v1/admin/policies"),staff,
                Map.of("name","Fixture inflexible policy "+key(),"kind","NO_CANCELLATION","reason","Policy fixture"),201);
        long id=policy.path("id").asLong();
        var room=read(http.perform(get("/api/v1/admin/rooms/{id}/policy",target.room).session(staff.session))
                .andExpect(status().isOk()).andReturn());
        var body=Map.of("policyId",id,"version",room.path("version").asLong(),"reason","Future bookings at this category");
        send(put("/api/v1/admin/rooms/{id}/policy",target.room), staff, body,200);
        send(put("/api/v1/admin/rooms/{id}/policy",target.room), staff, body,409);
        var current=read(http.perform(get("/api/v1/rooms/{id}/availability",target.room)
                        .param("checkIn",arrival.plusDays(3).toString()).param("checkOut",arrival.plusDays(4).toString()))
                        .andExpect(status().isOk()).andReturn());
        assertThat(current.path("cancellationPolicyVersion").asLong()).isEqualTo(id);
        assertThat(current.path("availability").path("cancellationDeadline").isNull()).isTrue();
        reserve(owner,target.room,arrival.plusDays(3),arrival.plusDays(4),1L,409);
        var added=reserve(owner,target.room,arrival.plusDays(3),arrival.plusDays(4),id,201);
        assertThat(added.path("cancellable").asBoolean()).isFalse();
        var old=read(http.perform(get("/api/v1/bookings/{r}",previous.path("bookingReference").asText()).session(owner.session))
                .andExpect(status().isOk()).andReturn());
        assertThat(old.path("cancellationDeadline").asText()).isEqualTo(previous.path("cancellationDeadline").asText());
        assertThat(old.path("cancellable").asBoolean()).isTrue();
        assertThat(old.path("cancellationPolicyVersion").asLong()).isOne();
    }

    @Test @EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_FRESH_URL",matches=".+")
    void concurrentDeskCheckInsWriteOneArrivalAndDoNotConsumeAnExtraRoom() throws Exception {
        var target=property(); var owner=customer(); LocalDate start=TODAY.plusDays(17);
        String reference=reserve(owner,target.room,start,start.plusDays(2),null,201).path("bookingReference").asText();
        clock.set(start,LocalTime.of(15,0));
        var one=login(STAFF);var two=login(STAFF);
        var startRace=new CountDownLatch(1);
        var workers=Executors.newFixedThreadPool(2);
        try {
            var a=workers.submit(()->{startRace.await();return http.perform(changeRequest(one,reference,"CHECK_IN",0,true,key())).andReturn().getResponse().getStatus();});
            var b=workers.submit(()->{startRace.await();return http.perform(changeRequest(two,reference,"CHECK_IN",0,true,key())).andReturn().getResponse().getStatus();});
            startRace.countDown();
            assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        } finally { workers.shutdownNow(); }
        assertThat(eventCount(reference)).isEqualTo(2L);
        assertThat(calendar(one,target.room,start,start.plusDays(2)).path("nights").get(0).path("reserved").asInt()).isOne();
    }

    private long eventCount(String ref) {
        return jdbc.queryForObject("""
            SELECT count(*) FROM booking_status_history h JOIN booking b ON h.booking_id=b.booking_id
            WHERE b.booking_reference=?
            """,Long.class,ref);
    }

    private HotelRoom property() {
        String name="Fixture lifecycle hotel "+key();
        jdbc.update("""
            INSERT INTO hotel(name,location,description,amenities,rating,image_urls,check_in_time,check_out_time,cancellation_policy,city,hotel_zone,active)
            VALUES (?, 'Mumbai', 'Synthetic isolated hotel', '[]',3.0,'[]','14:00:00','11:00:00','Default','Mumbai','Asia/Kolkata',TRUE)
            """,name);
        long hotel=jdbc.queryForObject("SELECT hotel_id FROM hotel WHERE name=?",Long.class,name);
        jdbc.update("""
            INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms,active)
            VALUES (?,'Fixture Suite','Synthetic room',6000,2,1,TRUE)
            """,hotel);
        long room=jdbc.queryForObject("SELECT room_type_id FROM room_type WHERE hotel_id=?",Long.class,hotel);
        return new HotelRoom(hotel,room);
    }

    private Browser customer() throws Exception {
        String email="stay-"+key()+"@example.test";
        send(post("/api/v1/auth/register"),open(null),Map.of("name","Fixture traveller","email",email,"password",PASSWORD),201);
        return login(email);
    }

    private Browser login(String address) throws Exception {
        var pre=open(null);
        var result=http.perform(write(post("/api/v1/auth/login"),pre,Map.of("email",address,"password",PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        var boot = open((MockHttpSession)result.getRequest().getSession(false));
        return new Browser(boot.session, boot.csrf, address);
    }

    private Browser open(MockHttpSession session) throws Exception {
        var request=get("/api/v1/session");
        if(session!=null) request.session(session);
        var result=http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession)result.getRequest().getSession(false),read(result).path("csrfToken").asText(), null);
    }

    private JsonNode reserve(Browser owner,long room,LocalDate from,LocalDate to,Long policy,int status) throws Exception {
        Map<String,Object> body=new HashMap<>(Map.of("roomTypeId",room,"customerName","Fixture guest",
                "email","p4-booking@example.test","phone","9876500234","checkIn",from,"checkOut",to,"partySize",2));
        if(policy!=null) body.put("cancellationPolicyVersion",policy);
        var reviewed=com.transitandtile.pricing.QuoteTestSupport.reviewed(http,json,owner.session,owner.csrf,body);
        return send(post("/api/v1/bookings").header("Idempotency-Key",key()),owner,reviewed,status);
    }

    private JsonNode calendar(Browser staff,long room,LocalDate start,LocalDate end) throws Exception {
        return read(http.perform(get("/api/v1/admin/rooms/{id}/calendar",room).session(staff.session)
                .param("from",start.toString()).param("to",end.toString())).andExpect(status().isOk()).andReturn());
    }

    private JsonNode change(Browser staff,String ref,String action,int version,boolean verified,String key,int expected) throws Exception {
        return read(http.perform(changeRequest(staff,ref,action,version,verified,key)).andExpect(status().is(expected)).andReturn());
    }

    private MockHttpServletRequestBuilder changeRequest(Browser staff,String ref,String action,int version,boolean verified,String key) throws Exception {
        return write(post("/api/v1/admin/stays/{ref}/transitions",ref).header("Idempotency-Key",key),staff,
                Map.of("action",action,"version",version,"guestVerified",verified,"reason","Fixture front-desk evidence","acceptedFee",0));
    }

    private JsonNode send(MockHttpServletRequestBuilder request,Browser as,Object body,int status) throws Exception {
        return read(http.perform(write(request,as,body)).andExpect(status().is(status)).andReturn());
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request,Browser as,Object body) throws Exception {
        return request.session(as.session).header("X-CSRF-TOKEN",as.csrf).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
    }

    private JsonNode read(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsByteArray()); }
    private static String key() { return UUID.randomUUID().toString(); }
}
