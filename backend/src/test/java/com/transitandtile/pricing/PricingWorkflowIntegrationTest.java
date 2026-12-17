package com.transitandtile.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
class PricingWorkflowIntegrationTest {
    private static final String STAFF="phase5-pricing-staff@example.test";
    private static final String PASSWORD="Synthetic price fixture 6247!";
    record Browser(MockHttpSession session,String csrf) {}
    record Offering(long hotel,long room,LocalDate from,LocalDate until) {}

    @TestConfiguration static class ClockFixture {
        @Bean @Primary AdjustableClock pricingTestClock() {return new AdjustableClock();}
    }
    static final class AdjustableClock extends Clock {
        final AtomicReference<Instant> now=new AtomicReference<>(Instant.now());
        @Override public Instant instant(){return now.get();}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return Clock.fixed(instant(),zone);}
    }
    @Autowired MockMvc http;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired AdjustableClock clock;
    @Autowired PasswordEncoder hashes;

    @DynamicPropertySource static void database(DynamicPropertyRegistry props) {
        String mysqlUrl=System.getenv("TT_CI_MYSQL_FRESH_URL");
        boolean mysql=mysqlUrl!=null&&mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_test_db\\?.*");
        if(mysqlUrl!=null&&!mysql)throw new IllegalStateException("Expected the isolated MySQL test database.");
        String url=mysql?mysqlUrl:"jdbc:h2:mem:phase5_pricing;MODE=MySQL;DB_CLOSE_DELAY=-1";
        String user=mysql?"transit_ci":"sa",password=mysql?"transit_ci_local_only":"";
        props.add("spring.datasource.url",()->url);
        props.add("spring.datasource.driver-class-name",()->mysql?"com.mysql.cj.jdbc.Driver":"org.h2.Driver");
        props.add("spring.datasource.username",()->user);props.add("spring.datasource.password",()->password);
        props.add("spring.flyway.user",()->user);props.add("spring.flyway.password",()->password);
        props.add("spring.jpa.properties.hibernate.dialect",()->mysql
                ?"org.hibernate.dialect.MySQLDialect":"org.hibernate.dialect.H2Dialect");
    }

    @BeforeAll void provision() {
        jdbc.update("INSERT INTO users(email_key,display_name,password_hash,role) VALUES (?,?,?,'PLATFORM_ADMIN')",
                STAFF,"Synthetic pricing operator",hashes.encode(PASSWORD));
    }
    @BeforeEach void reset() {clock.now.set(Instant.now());}

    @Test void priceChangesRequireNewReviewAndAnExistingBookingKeepsEveryAgreedLine() throws Exception {
        var staff=login(STAFF);var guest=open(null);var owner=customer();var offered=offering(2);
        var original=quote(owner,offered,null,200);
        assertThat(amount(original,"price")).isEqualByComparingTo("340.00");
        var first=reserve(owner,offered,original.path("token").asText(),2,key(),201);
        String firstRef=first.path("bookingReference").asText();
        int existing=bookingCount(offered);
        var before=quote(guest,offered,null,200);
        var dateRule=publish(staff,offered,"DATE_SPECIFIC","First night revision",offered.from,offered.from.plusDays(1),
                10,"210.00",null,null,201);
        long rule=dateRule.path("rule").path("id").asLong();
        var changed=reserve(guest,offered,before.path("token").asText(),2,"same-reviewed-guest-transaction",409);
        assertThat(changed.path("code").asText()).isEqualTo("PRICE_QUOTE_REVIEW");
        assertThat(amount(changed.path("quote"),"price")).isEqualByComparingTo("380.00");
        assertThat(bookingCount(offered)).isEqualTo(existing);
        var accepted=reserve(guest,offered,changed.path("quote").path("token").asText(),2,"same-reviewed-guest-transaction",201);
        assertThat(accepted.path("totalAmount").decimalValue()).isEqualByComparingTo("380.00");
        assertThat(ledgerTotal(accepted.path("bookingReference").asText())).isEqualByComparingTo("380.00");
        publish(staff,offered,"DATE_SPECIFIC","Future first night revision",offered.from,offered.from.plusDays(1),
                10,"240.00",null,rule,201);
        assertThat(amount(quote(open(null),offered,null,200),"price")).isEqualByComparingTo("410.00");
        var frozen=read(http.perform(get("/api/v1/bookings/{r}",firstRef).session(owner.session)).andExpect(status().isOk()).andReturn());
        assertThat(frozen.path("priceBreakdown")).isEqualTo(first.path("priceBreakdown"));
        assertThat(ledgerTotal(firstRef)).isEqualByComparingTo("340.00");
        var cancelled=send(post("/api/v1/bookings/{r}/cancel",firstRef),owner,Map.of("version",0,"acceptedFee",0),200);
        assertThat(cancelled.path("priceBreakdown")).isEqualTo(first.path("priceBreakdown"));
        assertThat(cancelled.path("cancellationFee").decimalValue()).isZero();
    }

    @Test void oneDiscountAndArrivalChargesProduceTheSameConfirmedTotalAsTheQuote() throws Exception {
        var staff=login(STAFF);var guest=open(null);var offered=offering(1);
        publish(staff,offered,"AUTO_PERCENT","Default special",offered.from,offered.until,10,"10",null,null,201);
        publish(staff,offered,"COUPON_FIXED","Travel credit",offered.from,offered.until,10,"25.01","FIXTURE",null,201);
        publish(staff,offered,"FEE_FIXED","Configured demo charge",offered.from,offered.from.plusDays(1),10,"8.20",null,null,201);
        publish(staff,offered,"TAX_NET_AND_FEES","Configured sample tax",offered.from,offered.until,10,"7.125",null,null,201);
        assertThat(quote(guest,offered,"WRONG",422).path("code").asText()).isEqualTo("COUPON_UNAVAILABLE");
        var coupon=quote(guest,offered,"fixture",200);
        assertThat(coupon.path("coupon").asText()).isEqualTo("FIXTURE");
        assertThat(coupon.path("price").path("discount").decimalValue()).isEqualByComparingTo("25.01");
        assertThat(coupon.path("price").path("fees").decimalValue()).isEqualByComparingTo("8.20");
        assertThat(coupon.path("price").path("taxes").decimalValue()).isEqualByComparingTo("23.03");
        var confirmed=reserve(guest,offered,coupon.path("token").asText(),2,key(),201);
        assertThat(confirmed.path("priceBreakdown")).isEqualTo(coupon.path("price"));
        assertThat(ledgerTotal(confirmed.path("bookingReference").asText())).isEqualByComparingTo("346.22");
    }

    @Test void anExpiredQuoteMustBeReviewedAndARefreshedRetryCannotDuplicateAConfirmedStay() throws Exception {
        var guest=open(null);var offered=offering(2);var before=quote(guest,offered,null,200);
        var originalKey="lost-response-idempotency-fixture";
        var accepted=reserve(guest,offered,before.path("token").asText(),2,originalKey,201);
        clock.now.set(Instant.parse(before.path("expiresAt").asText()));
        var newQuote=quote(guest,offered,null,200);
        assertThat(newQuote.path("token").asText()).isNotEqualTo(before.path("token").asText());
        var replay=reserve(guest,offered,newQuote.path("token").asText(),2,originalKey,200);
        assertThat(replay.path("bookingReference")).isEqualTo(accepted.path("bookingReference"));
        var expired=reserve(guest,offered,before.path("token").asText(),2,key(),409);
        assertThat(expired.path("message").asText()).contains("expired");
        assertThat(bookingCount(offered)).isOne();
        var newversion=login(STAFF);
        publish(newversion,offered,"DATE_SPECIFIC","Price after lost response",offered.from,offered.from.plusDays(1),
                7,"185.00",null,null,201);
        var newMaterial=quote(guest,offered,null,200);
        var conflict=reserve(guest,offered,newMaterial.path("token").asText(),2,originalKey,409);
        assertThat(conflict.path("message").asText()).contains("different details");
        assertThat(bookingCount(offered)).isOne();
    }

    @Test void theQuoteIsBoundToDatesPartyAndCancellationTerms() throws Exception {
        var staff=login(STAFF);var guest=open(null);var offered=offering(2);
        var signed=quote(guest,offered,null,200);
        reserve(guest,offered,null,2,key(),409);
        reserve(guest,offered,"not-a-reviewed-quote",2,key(),409);
        var partyChanged=reserve(guest,offered,signed.path("token").asText(),1,key(),409);
        assertThat(partyChanged.path("message").asText()).contains("different");
        var otherDates=new Offering(offered.hotel,offered.room,offered.from.plusDays(1),offered.until.plusDays(1));
        reserve(guest,otherDates,signed.path("token").asText(),2,key(),409);
        var policy=send(post("/api/v1/admin/policies"),staff,
                Map.of("name","Synthetic non-cancellable", "kind","NO_CANCELLATION","reason","Quote policy test"),201);
        long revision=rules(staff,offered).path("version").asLong();
        send(put("/api/v1/admin/rooms/{id}/policy",offered.room),staff,
                Map.of("version",revision,"policyId",policy.path("id").asLong(),"reason","Use for future bookings"),200);
        var result=reserve(guest,offered,signed.path("token").asText(),2,key(),409);
        assertThat(result.path("quote").path("terms").path("cancellationDeadline").isNull()).isTrue();
        assertThat(result.path("quote").path("terms").path("policyVersion").asLong()).isGreaterThan(1);
        assertThat(bookingCount(offered)).isZero();
    }

    @Test void staffRejectTiesAndUnpriceableRulesAndKeepUnchangedSiblingsAvailable() throws Exception {
        var staff=login(STAFF);var offered=offering(2);var customer=customer();
        http.perform(get("/api/v1/admin/rooms/{id}/pricing",offered.room).session(customer.session)).andExpect(status().isForbidden());
        publish(staff,offered,"SEASON","Approved date range",offered.from,offered.until,4,"175",null,null,201);
        publish(staff,offered,"SEASON","Overlapping tie",offered.from.plusDays(1),offered.until.plusDays(1),4,"180",null,null,409);
        publish(staff,offered,"SEASON","Higher priority",offered.from,offered.until,5,"180",null,null,201);
        publish(staff,offered,"SEASON","Unrepresentable upper bound",offered.from,offered.until,7,"900000000000",null,null,400);
        var tooLong=new Offering(offered.hotel,offered.room,offered.from,offered.from.plusDays(367));
        quote(customer,tooLong,null,400);
        assertThat(amount(quote(customer,offered,null,200),"price")).isEqualByComparingTo("360.00");
        // A preflight-defying import is represented by an ordinary disposable database fixture, not an app mutation.
        jdbc.update("UPDATE room_type SET price_per_night=? WHERE room_type_id=?",new BigDecimal("900000000000.00"),offered.room);
        // Use an uncovered date so the legacy base is exercised.
        jdbc.update("INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms,active) VALUES (?,'Sibling','Fixture sibling',100,2,2,TRUE)",
                offered.hotel);
        var comparison=read(http.perform(get("/api/v1/hotels/{hotel}/rooms",offered.hotel)
                .param("checkIn",offered.until.toString()).param("checkOut",offered.until.plusDays(2).toString())
                .param("partySize","2")).andExpect(status().isOk()).andReturn());
        assertThat(comparison.path("rooms").get(0).path("availability").path("priceUnavailable").asBoolean()).isTrue();
        assertThat(comparison.path("rooms").get(1).path("availability").path("bookable").asBoolean()).isTrue();
    }

    @Test @EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_FRESH_URL",matches=".+")
    void twoSignedQuotesNeverHoldOrDoubleBookTheLastRoomInMySql() throws Exception {
        var offering=offering(1);var a=open(null);var b=open(null);
        var first=quote(a,offering,null,200).path("token").asText();
        var second=quote(b,offering,null,200).path("token").asText();
        assertThat(bookingCount(offering)).isZero();
        var go=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
        try {
            var one=pool.submit(()->{go.await();return http.perform(reservation(a,offering,first,2,key())).andReturn().getResponse().getStatus();});
            var two=pool.submit(()->{go.await();return http.perform(reservation(b,offering,second,2,key())).andReturn().getResponse().getStatus();});
            go.countDown();assertThat(List.of(one.get(15,TimeUnit.SECONDS),two.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
        } finally {pool.shutdownNow();}
        assertThat(bookingCount(offering)).isOne();
    }

    private BigDecimal ledgerTotal(String reference) {
        return jdbc.queryForObject("SELECT SUM(l.amount) FROM booking_price_line l JOIN booking b ON b.booking_id=l.booking_id WHERE b.booking_reference=?",
                BigDecimal.class,reference);
    }

    private int bookingCount(Offering offer) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE room_type_id=?",Integer.class,offer.room);
    }

    private Offering offering(int stock) {
        String name="Synthetic rate fixture "+key();
        jdbc.update("""
            INSERT INTO hotel(name, location, description, amenities, rating, image_urls, check_in_time, check_out_time,cancellation_policy,city,hotel_zone,active)
            VALUES (?, 'Mumbai','Fictional pricing test', '[]',3,'[]','14:00','11:00','Default','Mumbai','Asia/Kolkata',TRUE)
            """,name);
        long id=jdbc.queryForObject("SELECT hotel_id FROM hotel WHERE name=?",Long.class,name);
        jdbc.update("""
            INSERT INTO room_type(hotel_id, room_name, description, price_per_night, capacity, total_rooms, active)
            VALUES (?,'Room pricing fixture','Disposable',170,2,?,TRUE)
            """,id,stock);
        long room=jdbc.queryForObject("SELECT room_type_id FROM room_type WHERE hotel_id=?",Long.class,id);
        LocalDate from=clock.instant().atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().plusDays(6);
        return new Offering(id,room,from,from.plusDays(2));
    }

    private JsonNode quote(Browser caller,Offering offering,String coupon,int expected) throws Exception {
        var data=new HashMap<>(Map.<String,Object>of("roomTypeId",offering.room,"checkIn",offering.from,"checkOut",offering.until,"partySize",2));
        if(coupon!=null)data.put("coupon",coupon);
        return send(post("/api/v1/quotes"),caller,data,expected);
    }

    private JsonNode publish(Browser staff,Offering offer,String kind,String label,LocalDate from,LocalDate until,int priority,
                             String value,String coupon,Long supersedes,int expected) throws Exception {
        var data=new HashMap<>(Map.<String,Object>of("version",rules(staff,offer).path("version").asLong(),
                "kind",kind,"label",label,"from",from,"until",until,"priority",priority,"value",value,
                "minimumNights",1,"reason","Staff pricing flow test"));
        if(coupon!=null)data.put("coupon",coupon);
        if(supersedes!=null)data.put("supersedes",supersedes);
        return send(post("/api/v1/admin/rooms/{id}/pricing",offer.room),staff,data,expected);
    }

    private JsonNode rules(Browser staff,Offering offer)throws Exception {
        return read(http.perform(get("/api/v1/admin/rooms/{id}/pricing",offer.room).session(staff.session))
                .andExpect(status().isOk()).andReturn());
    }

    private JsonNode reserve(Browser user,Offering offer,String token,int party,String key,int expected)throws Exception {
        return read(http.perform(reservation(user,offer,token,party,key)).andExpect(status().is(expected)).andReturn());
    }

    private MockHttpServletRequestBuilder reservation(Browser user,Offering offer,String token,int party,String key)throws Exception {
        var data=new HashMap<>(Map.<String,Object>of("roomTypeId",offer.room,"customerName","Fixture guest",
                "email","p5-quote@example.test","phone","9876500312","checkIn",offer.from,"checkOut",offer.until,"partySize",party,
                "totalAmount",1)); // Browser advisory totals are deliberately ignored.
        if(token!=null)data.put("quoteToken",token);
        return write(post("/api/v1/bookings").header("Idempotency-Key",key),user,data);
    }

    private Browser customer()throws Exception {
        String address="price-"+key()+"@example.test";
        send(post("/api/v1/auth/register"),open(null),Map.of("name","Synthetic traveller","email",address,"password",PASSWORD),201);
        return login(address);
    }

    private Browser login(String address)throws Exception {
        var result=http.perform(write(post("/api/v1/auth/login"),open(null),Map.of("email",address,"password",PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        return open((MockHttpSession)result.getRequest().getSession(false));
    }

    private Browser open(MockHttpSession session)throws Exception {
        var request=get("/api/v1/session");if(session!=null)request.session(session);
        var result=http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession)result.getRequest().getSession(false),read(result).path("csrfToken").asText());
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request,Browser caller,Object data)throws Exception {
        return request.session(caller.session).header("X-CSRF-TOKEN",caller.csrf).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(data));
    }

    private JsonNode send(MockHttpServletRequestBuilder request,Browser caller,Object data,int expected)throws Exception {
        return read(http.perform(write(request,caller,data)).andExpect(status().is(expected)).andReturn());
    }

    private JsonNode read(MvcResult result)throws Exception {return json.readTree(result.getResponse().getContentAsByteArray());}
    private static BigDecimal amount(JsonNode quote,String field) {return quote.path(field).path("total").decimalValue();}
    private static String key(){return UUID.randomUUID().toString();}
}
