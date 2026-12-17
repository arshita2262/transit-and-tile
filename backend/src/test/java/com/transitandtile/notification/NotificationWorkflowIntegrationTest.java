package com.transitandtile.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import com.transitandtile.pricing.QuoteTestSupport;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("ci")
class NotificationWorkflowIntegrationTest {
    static final String PASS="Synthetic notices workshop 6314!";
    static final String STAFF="phase7-test-staff@example.test";
    static final Instant NOW=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    static final ZoneId ZONE=ZoneId.of("Asia/Kolkata");

    @TestConfiguration static class TestClock {
        @Bean @Primary AdjustableClock fixtureClock(){return new AdjustableClock();}
    }
    static final class AdjustableClock extends Clock {
        final AtomicReference<Instant> value=new AtomicReference<>(NOW);
        @Override public Instant instant(){return value.get();}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return Clock.fixed(instant(),zone);}
    }
    record Browser(MockHttpSession session,String csrf,long id,String email){}
    record Booking(long id,String ref){}
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired NotificationWorker worker;
    @Autowired AdjustableClock time;
    @Autowired PasswordEncoder encoder;

    @DynamicPropertySource static void isolatedDatabase(DynamicPropertyRegistry properties){
        String fromCi=System.getenv("TT_CI_MYSQL_NOTICE_URL");
        if(fromCi!=null&&!fromCi.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_notice_test_db\\?.*"))
            throw new IllegalStateException("Expected the isolated CI notice fixture schema.");
        boolean mysql=fromCi!=null;
        String url=mysql?fromCi:"jdbc:h2:mem:phase7_notice;MODE=MySQL;DB_CLOSE_DELAY=-1";
        String user=mysql?"transit_ci":"sa",secret=mysql?"transit_ci_local_only":"";
        properties.add("spring.datasource.url",()->url);
        properties.add("spring.datasource.driver-class-name",()->mysql?"com.mysql.cj.jdbc.Driver":"org.h2.Driver");
        properties.add("spring.datasource.username",()->user);properties.add("spring.datasource.password",()->secret);
        properties.add("spring.flyway.user",()->user);properties.add("spring.flyway.password",()->secret);
        properties.add("spring.jpa.properties.hibernate.dialect",()->mysql?"org.hibernate.dialect.MySQLDialect":"org.hibernate.dialect.H2Dialect");
    }

    @BeforeEach void reset(){
        time.value.set(NOW);
        // A uniquely named disposable schema used only by this test class.
        jdbc.update("DELETE FROM notification_job");
    }

    @Test void ownersAndScopedGuestsGetPrivateDocumentsWhileAnotherBrowserDoesNot()throws Exception{
        var owner=customer();var another=customer();
        var stay=book(owner,"different-checkout@example.test",null);
        var list=read(http.perform(get("/api/v1/me/notifications").session(owner.session))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn());
        assertThat(list.path("unread").asInt()).isEqualTo(2);
        var notice=list.path("items").get(0);
        assertThat(notice.path("bookingReference").asText()).isEqualTo(stay.ref);
        long id=notice.path("id").asLong();
        http.perform(write(post("/api/v1/me/notifications/{id}/read",id),another,Map.of())).andExpect(status().isNotFound());
        for(int i=0;i<2;i++)http.perform(write(post("/api/v1/me/notifications/{id}/read",id),owner,Map.of())).andExpect(status().isNoContent());
        assertThat(read(http.perform(get("/api/v1/me/notifications").session(owner.session)).andReturn()).path("unread").asLong()).isOne();

        assertPdf(owner,stay.ref);
        http.perform(get("/api/v1/bookings/{ref}/confirmation-document",stay.ref).session(another.session)).andExpect(status().isNotFound());
        var guest=open(null,0,null);
        var unowned=book(guest,"temporary-visitor@example.test",null);
        assertPdf(guest,unowned.ref);
        http.perform(get("/api/v1/bookings/{ref}/confirmation-document",unowned.ref)).andExpect(status().isNotFound());
        http.perform(get("/api/v1/me/notifications")).andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/admin/analytics").session(owner.session)).andExpect(status().isForbidden());
        var mailing=new ArrayList<NotificationWorker.Message>();
        for(int i=0;i<2;i++)worker.runDue(msg->{mailing.add(msg);return accepted(msg);},true);
        assertThat(mailing.stream().filter(m->m.text().contains(stay.ref)).map(NotificationWorker.Message::recipient))
                .containsExactly(owner.email);
        time.value.set(NOW.plusSeconds(1));
        var staff=staff();
        var report=read(http.perform(get("/api/v1/admin/analytics").session(staff.session)
                .param("from",NOW.atZone(ZONE).toLocalDate().toString()).param("to",NOW.atZone(ZONE).toLocalDate().plusDays(1).toString())
                .param("granularity","MONTH")).andExpect(status().isOk()).andReturn());
        assertThat(report.path("firstConfirmations").asLong()).isGreaterThanOrEqualTo(2);
        assertThat(report.path("bookedValue").decimalValue().signum()).isPositive();
        assertThat(report.path("occupancy").path("occupancyPercent").isNull()).isTrue();
        assertThat(report.toString()).doesNotContain(owner.email,stay.ref,"Fictional long traveller");
    }

    @Test void staffReportsReconcileASavedStayAndBlockAgainstClosedAndDraftDatedStock()throws Exception{
        var owner=customer();var staff=staff();
        var stayed=book(owner,owner.email,null);var reservationCancelled=book(owner,owner.email,null);
        long primary=jdbc.queryForObject("SELECT room_type_id FROM booking WHERE booking_id=?",Long.class,stayed.id);
        long draft=jdbc.queryForObject("SELECT room_type_id FROM booking WHERE booking_id=?",Long.class,reservationCancelled.id);
        long hotel=jdbc.queryForObject("SELECT hotel_id FROM room_type WHERE room_type_id=?",Long.class,primary);
        jdbc.update("UPDATE room_type SET hotel_id=?,active=FALSE,room_name='Draft workshop room' WHERE room_type_id=?",hotel,draft);
        jdbc.update("UPDATE room_type SET active=FALSE WHERE room_type_id=?",primary);
        var from=NOW.atZone(ZONE).toLocalDate().minusDays(5);
        var end=from.plusDays(3);
        time.value.set(NOW.plusSeconds(1));
        for(long room:List.of(primary,draft))jdbc.update("INSERT INTO capacity_period(room_type_id,effective_from,units) VALUES (?,?,?)",
                room,from.minusDays(1),room==primary?3:10);
        jdbc.update("INSERT INTO inventory_block(room_type_id,start_date,end_date,units,reason,actor_id) VALUES (?,?,?,?,?,?)",
                primary,from,from.plusDays(1),1,"Fixture maintenance only",staff.id);
        audit(staff.id,"HOTEL",hotel,"CREATE_HOTEL",from.minusDays(2),9,true);
        audit(staff.id,"ROOM",primary,"CREATE_ROOM",from.minusDays(1),9,true);
        audit(staff.id,"ROOM",primary,"EDIT_ROOM",from,22,false);
        audit(staff.id,"ROOM",draft,"CREATE_ROOM",from.minusDays(1),9,false);
        jdbc.update("UPDATE booking SET check_in=?,check_out=?,status='CHECKED_OUT',arrived_at=?,departed_at=? WHERE booking_id=?",
                from,from.plusDays(2),atUtc(from,14),atUtc(from.plusDays(1),11),stayed.id);
        jdbc.update("UPDATE booking SET room_type_id=?,check_in=?,check_out=?,status='CANCELLED',cancelled_at=? WHERE booking_id=?",
                primary,from,from.plusDays(2),atUtc(from.plusDays(1),8),reservationCancelled.id);
        jdbc.update("UPDATE booking_status_history SET event_at=? WHERE booking_id IN (?,?) AND event_version=0",
                atUtc(from,1),stayed.id,reservationCancelled.id);

        var report=read(http.perform(get("/api/v1/admin/analytics").session(staff.session).param("hotelId",Long.toString(hotel))
                .param("from",from.toString()).param("to",end.toString())).andExpect(status().isOk()).andReturn());
        var actual=report.path("occupancy");
        assertThat(actual.path("complete").asBoolean()).isTrue();
        assertThat(actual.path("knownCategoryNights").asInt()).isEqualTo(6);
        assertThat(actual.path("occupiedRoomNights").asLong()).isOne();
        assertThat(actual.path("sellableRoomNights").asLong()).isEqualTo(2);
        assertThat(actual.path("occupancyPercent").decimalValue()).isEqualByComparingTo("50.0");
        assertThat(report.path("firstConfirmations").asLong()).isEqualTo(2);
        assertThat(report.path("cancelledFromCohort").asLong()).isOne();
        assertThat(report.path("bookedValue").decimalValue()).isEqualByComparingTo("5800");
        assertThat(report.path("cancelledBookedValue").decimalValue()).isEqualByComparingTo("2900");
        assertThat(report.path("retainedBookedValue").decimalValue()).isEqualByComparingTo("2900");
        assertThat(report.path("averageActualLength").decimalValue()).isEqualByComparingTo("1.0");
        assertThat(report.path("series").findValues("firstConfirmations")).extracting(JsonNode::asInt).containsExactly(2,0,0);

        var overview=read(http.perform(get("/api/v1/admin/overview").session(staff.session).param("hotelId",Long.toString(hotel))
                .param("includeVerified","true").param("day",end.toString())).andExpect(status().isOk()).andReturn());
        assertThat(overview.path("verifiedMetrics").path("from").asText()).isEqualTo(end.minusDays(7).toString());
        // The longer overview includes one additional earlier open night with three sellable rooms.
        assertThat(overview.path("verifiedMetrics").path("occupancyPercent").decimalValue()).isEqualByComparingTo("20.0");

        // Removing one category’s publication history must not reinterpret it using today's active=false.
        jdbc.update("DELETE FROM audit_log WHERE resource='ROOM' AND resource_key=?",Long.toString(draft));
        var incomplete=read(http.perform(get("/api/v1/admin/analytics").session(staff.session).param("hotelId",Long.toString(hotel))
                .param("from",from.toString()).param("to",end.toString())).andExpect(status().isOk()).andReturn());
        assertThat(incomplete.path("occupancy").path("complete").asBoolean()).isFalse();
        assertThat(incomplete.path("occupancy").path("occupancyPercent").isNull()).isTrue();
    }

    private static LocalDateTime atUtc(LocalDate date,int hour){
        return date.atTime(hour,0).atZone(ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }
    private void audit(long author,String resource,long scope,String action,LocalDate date,int hour,boolean active){
        jdbc.update("""
                INSERT INTO audit_log(actor_id,action,resource,resource_key,before_after,reason,trace_id,created_at)
                VALUES (?,?,?,?,?,'Synthetic dated fixture',?,?)
                """,author,action,resource,Long.toString(scope),"{\"after\":{\"active\":"+active+"}}",UUID.randomUUID().toString(),atUtc(date,hour));
    }

    @Test void safeRetryAndLostHandoffNeverCreateDuplicateNotices()throws Exception{
        var owner=customer();
        var emitted=new ArrayList<NotificationWorker.Message>();
        NotificationWorker.Transport retry=msg->{emitted.add(msg);return new NotificationWorker.Receipt(NotificationWorker.Delivery.RETRYABLE,null);};
        worker.runDue(retry,true);
        assertThat(emitted).hasSize(1);
        assertThat(state(owner.id,"REGISTERED","EMAIL")).isEqualTo("QUEUED");
        worker.runDue(retry,true);
        assertThat(emitted).hasSize(1);
        NotificationWorker.Transport accepted=msg->{emitted.add(msg);return accepted(msg);};
        time.value.set(NOW.plusSeconds(61));
        worker.runDue(accepted,true);
        worker.runDue(accepted,true);
        assertThat(emitted).hasSize(2);
        assertThat(emitted.get(0).stableReference()).isEqualTo(emitted.get(1).stableReference());
        assertThat(state(owner.id,"REGISTERED","EMAIL")).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking_notice WHERE recipient_user_id=?",Long.class,owner.id)).isOne();

        jdbc.update("""
                UPDATE notification_job SET delivery_state='LEASED',lease_token='handoff-already-started',
                    leased_until=?,dispatch_started=TRUE WHERE recipient_user_id=? AND notice_kind='REGISTERED'
                """,NotificationEvents.utc(time.instant().minusSeconds(1)),owner.id);
        worker.runDue(accepted,true);
        assertThat(state(owner.id,"REGISTERED","EMAIL")).isEqualTo("UNCERTAIN");
        assertThat(emitted).hasSize(2);
    }

    @Test void remindersUseLatestPreferenceAndStatusForBothChannels()throws Exception{
        var cancelled=customer();var optedOut=customer();var ready=customer();
        var a=book(cancelled,cancelled.email,null);book(optedOut,optedOut.email,null);book(ready,ready.email,null);
        http.perform(write(patch("/api/v1/me"),cancelled,Map.of("name","Fictional Workshop Traveller","preArrivalReminders",true))).andExpect(status().isOk());
        http.perform(write(patch("/api/v1/me"),ready,Map.of("name","Fictional Workshop Traveller","preArrivalReminders",true))).andExpect(status().isOk());
        http.perform(write(patch("/api/v1/me"),optedOut,Map.of("name","Fictional Workshop Traveller","preArrivalReminders",true))).andExpect(status().isOk());
        http.perform(write(patch("/api/v1/me"),optedOut,Map.of("name","Fictional Workshop Traveller","version",1,"preArrivalReminders",false))).andExpect(status().isOk());
        http.perform(write(post("/api/v1/bookings/{ref}/cancel",a.ref),cancelled,Map.of("version",0,"acceptedFee",0))
                .header("Idempotency-Key",UUID.randomUUID().toString())).andExpect(status().isOk());
        // Process immediately due welcome/confirmation first without moving beyond their TTL.
        var emitted=new ArrayList<NotificationWorker.Message>();
        NotificationWorker.Transport accepted=msg->{emitted.add(msg);return accepted(msg);};
        for(int i=0;i<3;i++)worker.runDue(accepted,true);
        LocalDateTime due=jdbc.queryForObject("SELECT MIN(scheduled_at) FROM notification_job WHERE notice_kind='PRE_ARRIVAL'",LocalDateTime.class);
        time.value.set(due.toInstant(ZoneOffset.UTC).plusSeconds(1));
        worker.runDue(accepted,true);
        worker.runDue(accepted,true);
        assertThat(emitted.stream().filter(m->m.subject().contains("reminder")).map(NotificationWorker.Message::recipient))
                .containsExactly(ready.email);
        for(var user:List.of(cancelled,optedOut)){
            assertThat(state(user.id,"PRE_ARRIVAL","IN_APP")).isEqualTo("SUPPRESSED");
            assertThat(state(user.id,"PRE_ARRIVAL","EMAIL")).isEqualTo("SUPPRESSED");
        }
        assertThat(state(ready.id,"PRE_ARRIVAL","IN_APP")).isEqualTo("SENT");
        assertThat(state(ready.id,"PRE_ARRIVAL","EMAIL")).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking_notice WHERE notice_kind='PRE_ARRIVAL' AND recipient_user_id=?",Long.class,ready.id)).isOne();
    }

    @Test void malformedJobCannotStopAHealthyNoticeInTheSameBatch()throws Exception{
        var owner=customer();
        var malformed=book(owner,owner.email,null);
        var healthy=book(owner,owner.email,null);
        jdbc.update("UPDATE booking SET booked_terms=? WHERE booking_id=?","{\"not_supported_here\":true}",malformed.id);
        var emitted=new ArrayList<NotificationWorker.Message>();
        worker.runDue(msg->{emitted.add(msg);return accepted(msg);},true);
        assertThat(emitted).hasSize(2); // welcome and healthy booking, in a single tick
        assertThat(emitted.get(1).text()).contains(healthy.ref).doesNotContain(malformed.ref);
        assertThat(jdbc.queryForObject("SELECT last_result FROM notification_job WHERE booking_id=? AND notice_kind='CONFIRMED'",
                String.class,malformed.id)).isEqualTo("INTERNAL_PRE_HANDOFF");
    }

    private static NotificationWorker.Receipt accepted(NotificationWorker.Message msg){
        return new NotificationWorker.Receipt(NotificationWorker.Delivery.ACCEPTED,msg.stableReference());
    }
    private String state(long user,String kind,String channel){
        return jdbc.queryForObject("SELECT delivery_state FROM notification_job WHERE recipient_user_id=? AND notice_kind=? AND delivery_channel=?",
                String.class,user,kind,channel);
    }
    private void assertPdf(Browser scope,String reference)throws Exception{
        var result=http.perform(get("/api/v1/bookings/{ref}/confirmation-document",reference).session(scope.session))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("private")))
                .andExpect(header().string("Content-Disposition","attachment; filename=stay-confirmation.pdf")).andReturn();
        var pdf=new String(result.getResponse().getContentAsByteArray(),StandardCharsets.ISO_8859_1);
        assertThat(pdf).startsWith("%PDF-1.4").contains("/ActualText <FEFF","%%EOF").doesNotContain("example.test","9876500319");
    }
    private Booking book(Browser browser,String email,String key)throws Exception{
        String name="Workshop "+UUID.randomUUID().toString().substring(0,8);
        jdbc.update("""
                INSERT INTO hotel(name,location,description,hotel_zone,check_in_time,check_out_time,cancellation_policy,active,stars,rating)
                VALUES (?,'Fictional coast','Fixture lobby','Asia/Kolkata','14:00','11:00','Fixture baseline',TRUE,4,4.1)
                """,name);
        Long hotel=jdbc.queryForObject("SELECT hotel_id FROM hotel WHERE name=?",Long.class,name);
        jdbc.update("""
                INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms,active)
                VALUES (?,'Sample workshop room','Fixture room',1450.00,2,3,TRUE)
                """,hotel);
        Long room=jdbc.queryForObject("SELECT room_type_id FROM room_type WHERE hotel_id=?",Long.class,hotel);
        LocalDate from=NOW.atZone(ZONE).toLocalDate().plusDays(7);
        var booking=QuoteTestSupport.reviewed(http,json,browser.session,browser.csrf,Map.of("roomTypeId",room,
                "customerName","Fictional long traveller for this synthetic booking only","email",email,"phone","9876500319",
                "checkIn",from.toString(),"checkOut",from.plusDays(2).toString(),"partySize",2));
        String intent=key==null?UUID.randomUUID().toString():key;
        var reply=read(http.perform(write(post("/api/v1/bookings"),browser,booking).header("Idempotency-Key",intent))
                .andExpect(status().isCreated()).andReturn());
        String ref=reply.path("bookingReference").asText();
        var replay=read(http.perform(write(post("/api/v1/bookings"),browser,booking).header("Idempotency-Key",intent))
                .andExpect(status().isOk()).andReturn());
        assertThat(replay.path("bookingReference").asText()).isEqualTo(ref);
        return new Booking(jdbc.queryForObject("SELECT booking_id FROM booking WHERE booking_reference=?",Long.class,ref),ref);
    }
    private Browser customer()throws Exception{
        String email="test-"+UUID.randomUUID()+"@example.test";
        http.perform(write(post("/api/v1/auth/register"),open(null,0,null),
                Map.of("name","Fictional Workshop Traveller","email",email,"password",PASS))).andExpect(status().isCreated());
        return login(email);
    }
    private Browser staff()throws Exception{
        if(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email_key=?",Long.class,STAFF)==0)
            jdbc.update("INSERT INTO users(email_key,display_name,password_hash,role) VALUES (?,?,?,'PLATFORM_ADMIN')",
                    STAFF,"Fictional reporting desk",encoder.encode(PASS));
        return login(STAFF);
    }
    private Browser login(String email)throws Exception{
        var response=http.perform(write(post("/api/v1/auth/login"),open(null,0,null),Map.of("email",email,"password",PASS)))
                .andExpect(status().isOk()).andReturn();
        return open((MockHttpSession)response.getRequest().getSession(false),read(response).path("id").asLong(),email);
    }
    private Browser open(MockHttpSession sess,long id,String email)throws Exception{
        var request=get("/api/v1/session");if(sess!=null)request.session(sess);
        var result=http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession)result.getRequest().getSession(false),read(result).path("csrfToken").asText(),id,email);
    }
    private JsonNode read(MvcResult result)throws Exception{return json.readTree(result.getResponse().getContentAsByteArray());}
    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request,Browser browser,Object body)throws Exception{
        return request.session(browser.session).header("X-CSRF-TOKEN",browser.csrf).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body));
    }
}
