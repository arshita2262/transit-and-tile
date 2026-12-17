package com.transitandtile.payment;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import com.transitandtile.pricing.QuoteTestSupport;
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
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties={"transit.payments.sandbox-enabled=true","transit.payments.worker-enabled=false",
        "transit.notify-worker-enabled=false","transit.mail-enabled=false","server.address=127.0.0.1"})
@ActiveProfiles({"local","ci"})
@AutoConfigureMockMvc
class SandboxCheckoutWorkflowTest {

    static final String PASSWORD="Fictional local sandbox phrase 5357!";
    static final String STAFF="sandbox-desk-fixture@example.test";
    static final Instant NOW=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
    static final ZoneId ZONE=ZoneId.of("Asia/Kolkata");
    record Browser(MockHttpSession session,String csrf,String email){}
    record Room(long id,long hotel,String city){}
    record Draft(Browser who,Map<String,Object> body,String key){}
    record Booking(String reference,long id,Instant hold){}

    @TestConfiguration static class TimeSetup {
        @Bean @Primary TestClock testClock(){return new TestClock();}
    }
    static class TestClock extends Clock{
        private final AtomicReference<Instant> now=new AtomicReference<>(NOW);
        void set(Instant at){now.set(at);}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return Clock.fixed(instant(),zone);}
        @Override public Instant instant(){return now.get();}
    }

    @DynamicPropertySource static void testDatabase(DynamicPropertyRegistry props){
        String mysql=System.getenv("TT_CI_MYSQL_PAYMENT_URL");
        if(mysql!=null&&!mysql.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_payment_test_db\\?(?:sslMode=DISABLED|allowPublicKeyRetrieval=true)(?:&(?:sslMode=DISABLED|allowPublicKeyRetrieval=true))*"))
            throw new IllegalStateException("Expected a dedicated disposable payment schema.");
        var selected=mysql!=null;
        props.add("spring.datasource.url",()->selected?mysql:"jdbc:h2:mem:phase8_checkout;MODE=MySQL;DB_CLOSE_DELAY=-1");
        props.add("spring.datasource.driver-class-name",()->selected?"com.mysql.cj.jdbc.Driver":"org.h2.Driver");
        props.add("spring.datasource.username",()->selected?"transit_ci":"sa");
        props.add("spring.datasource.password",()->selected?"transit_ci_local_only":"");
        props.add("spring.flyway.user",()->selected?"transit_ci":"sa");
        props.add("spring.flyway.password",()->selected?"transit_ci_local_only":"");
        props.add("spring.jpa.properties.hibernate.dialect",()->selected?"org.hibernate.dialect.MySQLDialect":"org.hibernate.dialect.H2Dialect");
    }

    @Autowired MockMvc http;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired TestClock time;
    @Autowired CheckoutService checkout;
    @Autowired CheckoutLedger ledger;
    @SpyBean LocalFixtureGateway fixture;
    @Autowired PaymentVerifier verifier;
    @Autowired SandboxSignatures signatures;
    @Autowired PasswordEncoder encoder;

    @BeforeEach void resetTime(){time.set(NOW);}

    @Test void ownerHoldTestCaptureAndCancellationHaveOneInvoiceAndOneVerifiedRefund()throws Exception{
        var owner=customer();var stranger=customer();var room=room();
        var request=draft(owner,room);
        var hold=reserve(request,201);
        assertThat(read(http.perform(write(post("/api/v1/bookings").header("Idempotency-Key",request.key),owner,request.body))
                .andExpect(status().isOk()).andReturn()).path("bookingReference").asText()).isEqualTo(hold.reference);
        assertThat(bookingState(hold)).isEqualTo("PENDING");
        assertThat(hold.hold).isEqualTo(NOW.plusSeconds(600));
        http.perform(get("/api/v1/bookings/{ref}/confirmation-document",hold.reference).session(owner.session)).andExpect(status().isConflict());
        http.perform(get("/api/v1/bookings/{ref}/sandbox-invoice",hold.reference).session(owner.session)).andExpect(status().isNotFound());
        http.perform(get("/api/v1/bookings/{ref}/sandbox-payment",hold.reference).session(stranger.session)).andExpect(status().isNotFound());
        http.perform(post("/api/v1/bookings/{ref}/sandbox-payment/order",hold.reference).session(owner.session)).andExpect(status().isForbidden());

        var current=action(hold,owner,"order",Map.of(),200);
        String attempt=latest(current);
        assertThat(latest(action(hold,owner,"order",Map.of(),200))).isEqualTo(attempt);
        var verified=action(hold,owner,"simulate",Map.of("attempt",attempt,"fixture","APPROVE"),200);
        assertThat(verified.path("bookingStatus").asText()).isEqualTo("CONFIRMED");
        assertThat(verified.path("invoiceAvailable").asBoolean()).isTrue();
        for(int i=0;i<2;i++)action(hold,owner,"verify",Map.of(),200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_payment_event WHERE attempt_id=? AND result_state='CAPTURED'",Long.class,attempt)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking_status_history WHERE booking_id=? AND to_status='CONFIRMED'",Long.class,hold.id)).isOne();

        var invoice=read(http.perform(get("/api/v1/bookings/{ref}/sandbox-invoice",hold.reference).session(owner.session))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store"))).andReturn());
        assertThat(invoice.path("amount").decimalValue()).isEqualByComparingTo("2900");
        assertThat(invoice.path("fixtureNumber").asText()).startsWith("TEST-");
        assertThat(invoice.toString()).doesNotContain(owner.email,"9876500747");
        http.perform(get("/api/v1/bookings/{ref}/sandbox-invoice",hold.reference).session(stranger.session)).andExpect(status().isNotFound());
        var pdf=http.perform(get("/api/v1/bookings/{ref}/sandbox-invoice",hold.reference).param("pdf","true").session(owner.session))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF)).andReturn();
        assertThat(pdf.getResponse().getContentAsByteArray()).startsWith(new byte[]{37,80,68,70,45});
        var cancel=write(post("/api/v1/bookings/{ref}/cancel",hold.reference).header("Idempotency-Key",UUID.randomUUID().toString()),
                owner,Map.of("version",1,"acceptedFee",BigDecimal.ZERO));
        http.perform(cancel).andExpect(status().isOk());
        assertThat(paymentStatus(hold,owner).path("refunds").get(0).path("status").asText()).isEqualTo("REQUESTED");
        checkout.reconcileLocalBatch();
        time.set(NOW.plusSeconds(3));
        checkout.reconcileLocalBatch();checkout.reconcileLocalBatch();
        var refunded=paymentStatus(hold,owner).path("refunds");
        assertThat(refunded.size()).isOne();
        assertThat(refunded.get(0).path("amount").decimalValue()).isEqualByComparingTo("2900");
        assertThat(refunded.get(0).path("status").asText()).isEqualTo("SETTLED");
        assertThat(read(http.perform(get("/api/v1/bookings/{ref}/sandbox-invoice",hold.reference).session(owner.session))
                .andExpect(status().isOk()).andReturn())).isEqualTo(invoice);
        var order=ledger.order(hold.id).orElseThrow();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_provider_refund WHERE order_id=?",Long.class,order.id())).isOne();
        assertThatThrownBy(()->fixture.refund(UUID.randomUUID().toString(),order.id(),1,GatewayAdapter.CURRENCY))
                .isInstanceOf(IllegalStateException.class); // The complete test refund already used the entire captured balance.
    }

    @Test void liveHoldBlocksLastRoomButExactCutoffFreesItBeforeSweepAndLateCaptureCannotReviveIt()throws Exception{
        var room=room();
        var guest=open(null,"phase8-guest-fixture@example.test");
        var customer=customer();
        var first=draft(guest,room);var competing=draft(customer,room);
        var original=reserve(first,201);
        http.perform(write(post("/api/v1/bookings").header("Idempotency-Key",competing.key),customer,competing.body))
                .andExpect(status().isConflict());
        http.perform(get("/api/v1/bookings/{ref}/sandbox-payment",original.reference)).andExpect(status().isNotFound());
        String attempt=latest(action(original,guest,"order",Map.of(),200));
        assertThat(action(original,guest,"simulate",Map.of("attempt",attempt,"fixture","DELAY"),200).path("state").asText()).isEqualTo("PROCESSING");

        time.set(original.hold);
        var next=reserve(draft(customer,room),201); // before the expired-hold sweeper ran.
        assertThat(bookingState(original)).isEqualTo("PENDING");
        var late=action(original,guest,"simulate",Map.of("attempt",attempt,"fixture","APPROVE"),200);
        assertThat(late.path("bookingStatus").asText()).isEqualTo("EXPIRED");
        assertThat(late.path("state").asText()).isEqualTo("CAPTURED");
        assertThat(late.path("invoiceAvailable").asBoolean()).isFalse();
        assertThat(late.path("refunds").get(0).path("type").asText()).isEqualTo("LATE_CAPTURE");
        assertThat(bookingState(next)).isEqualTo("PENDING");
        checkout.reconcileLocalBatch();
        time.set(original.hold.plusSeconds(3));
        checkout.reconcileLocalBatch();checkout.reconcileLocalBatch();
        assertThat(paymentStatus(original,guest).path("refunds").get(0).path("status").asText()).isEqualTo("SETTLED");
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM sandbox_payment_exception e JOIN sandbox_payment_order o ON o.order_id=e.order_id
                WHERE o.booking_id=? AND reason_code='LATE_CAPTURE' AND resolved_at IS NOT NULL
                """,Long.class,original.id)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking_status_history WHERE booking_id=? AND to_status='CONFIRMED'",Long.class,original.id)).isZero();
        http.perform(get("/api/v1/bookings/{ref}/sandbox-invoice",original.reference).session(guest.session)).andExpect(status().isNotFound());
    }

    @Test void declineCanRetryAndLocalProviderWillOnlyEverCaptureOneAttempt()throws Exception{
        var owner=customer();var hold=reserve(draft(owner,room()),201);
        String one=latest(action(hold,owner,"order",Map.of(),200));
        var rejected=action(hold,owner,"simulate",Map.of("attempt",one,"fixture","DECLINE"),200);
        assertThat(rejected.path("bookingStatus").asText()).isEqualTo("PENDING");
        assertThat(rejected.path("state").asText()).isEqualTo("FAILED");
        String two=latest(action(hold,owner,"order",Map.of(),200));
        assertThat(two).isNotEqualTo(one);
        action(hold,owner,"simulate",Map.of("attempt",one,"fixture","APPROVE"),404);
        action(hold,owner,"simulate",Map.of("attempt",two,"fixture","APPROVE"),200);
        var order=ledger.order(hold.id).orElseThrow();
        var extra=ledger.addAttempt(order,3,NOW);
        fixture.simulate(extra.intent(order),GatewayAdapter.Scenario.APPROVE); // exercise the provider's own invariant, not a public control.
        var evidence=verifier.verify(fixture.signedResult(extra.id()));
        assertThat(evidence.event().result()).isEqualTo(GatewayAdapter.Result.FAILED);
        checkout.accept(hold.reference,fixture.signedResult(extra.id())); // older/other evidence cannot regress a capture.
        assertThat(bookingState(hold)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_provider_capture WHERE order_id=?",Long.class,order.id())).isOne();
        assertThatThrownBy(()->verifier.verify(new SandboxSignatures.Envelope(NOW.getEpochSecond(),new byte[]{42},"0".repeat(64))))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var trusted=fixture.signedResult(two);
        checkout.accept(hold.reference,trusted);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_payment_event WHERE attempt_id=? AND result_state='CAPTURED'",Long.class,two)).isOne();
    }

    @Test void staffExceptionAccessAndSyntheticReleaseRespectAuthorization()throws Exception{
        var owner=customer();var hold=reserve(draft(owner,room()),201);
        action(hold,owner,"release",Map.of(),200);
        assertThat(bookingState(hold)).isEqualTo("EXPIRED");
        action(hold,owner,"order",Map.of(),409);
        var timed=reserve(draft(owner,room()),201);
        String unprocessed=latest(action(timed,owner,"order",Map.of(),200));
        time.set(timed.hold);
        action(timed,owner,"simulate",Map.of("attempt",unprocessed,"fixture","APPROVE"),409);
        assertThat(bookingState(timed)).isEqualTo("EXPIRED"); // Rejecting the request must not roll back expiry.
        http.perform(get("/api/v1/admin/sandbox-payments").session(owner.session)).andExpect(status().isForbidden());
        if(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email_key=?",Long.class,STAFF)==0)
            jdbc.update("INSERT INTO users(email_key,display_name,password_hash,role) VALUES (?,?,?,'PLATFORM_ADMIN')",
                    STAFF,"Fictional checkout staff",encoder.encode(PASSWORD));
        var admin=login(STAFF);
        http.perform(get("/api/v1/admin/sandbox-payments").session(admin.session)).andExpect(status().isOk());
        time.set(time.instant().plusSeconds(301));
        http.perform(write(post("/api/v1/admin/sandbox-payments/reconcile"),admin,Map.of("reason","Workshop fixture verification")))
                .andExpect(status().isForbidden());
        http.perform(write(post("/api/v1/admin/reauthenticate"),admin,Map.of("password",PASSWORD))).andExpect(status().isNoContent());
        http.perform(write(post("/api/v1/admin/sandbox-payments/reconcile"),admin,Map.of("reason","Workshop fixture verification")))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action='RECONCILE_SANDBOX'",Long.class)).isOne();
    }

    @Test void aLostRefundAcknowledgementRecoversFromTheSameIndependentReceipt()throws Exception{
        var owner=customer();var hold=reserve(draft(owner,room()),201);
        var attempt=latest(action(hold,owner,"order",Map.of(),200));
        action(hold,owner,"simulate",Map.of("attempt",attempt,"fixture","APPROVE"),200);
        http.perform(write(post("/api/v1/bookings/{ref}/cancel",hold.reference).header("Idempotency-Key",UUID.randomUUID().toString()),
                owner,Map.of("version",1,"acceptedFee",BigDecimal.ZERO))).andExpect(status().isOk());
        var order=ledger.order(hold.id).orElseThrow();
        var refund=ledger.refunds(order.id()).get(0);
        org.mockito.Mockito.doAnswer(invocation->{
            invocation.callRealMethod(); // provider persisted the receipt, but the application lost the response.
            throw new IllegalStateException("Synthetic lost acknowledgement.");
        }).when(fixture).refund(refund.id(),order.id(),refund.minor(),GatewayAdapter.CURRENCY);
        checkout.reconcileLocalBatch();
        time.set(NOW.plusSeconds(3));checkout.reconcileLocalBatch();
        assertThat(ledger.refund(refund.id()).orElseThrow().state()).isEqualTo(CheckoutLedger.RefundState.PROCESSING);
        assertThat(ledger.refund(refund.id()).orElseThrow().attempts()).isOne();
        checkout.reconcileLocalBatch(); // the persisted due time prevents a hot loop
        assertThat(ledger.refund(refund.id()).orElseThrow().attempts()).isOne();
        time.set(NOW.plusSeconds(9));checkout.reconcileLocalBatch();checkout.reconcileLocalBatch();
        assertThat(ledger.refund(refund.id()).orElseThrow().state()).isEqualTo(CheckoutLedger.RefundState.SETTLED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sandbox_provider_refund WHERE order_id=?",Long.class,order.id())).isOne();
        org.mockito.Mockito.verify(fixture,org.mockito.Mockito.times(1)).refund(refund.id(),order.id(),refund.minor(),GatewayAdapter.CURRENCY);
    }

    @Test @EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_PAYMENT_URL",matches=".+")
    void realMySqlCreatesOnlyOneLiveHoldAcrossSimultaneousCheckoutRequests()throws Exception{
        var room=room();var a=draft(customer(),room);var b=draft(customer(),room);
        var go=new CountDownLatch(1);var workers=Executors.newFixedThreadPool(2);
        try{
            var results=new ArrayList<Future<Integer>>();
            for(var intent:List.of(a,b))results.add(workers.submit(()->{
                go.await();
                return http.perform(write(post("/api/v1/bookings").header("Idempotency-Key",intent.key),intent.who,intent.body)).andReturn().getResponse().getStatus();
            }));
            go.countDown();
            assertThat(List.of(results.get(0).get(15,TimeUnit.SECONDS),results.get(1).get(15,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201,409);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE room_type_id=? AND status='PENDING'",Long.class,room.id)).isOne();
        }finally{workers.shutdownNow();}
    }

    @Test @EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_PAYMENT_URL",matches=".+")
    void realMySqlKeepsLastRoomWithTheNewHoldWhenTheOldDelayedResultRacesAtExpiry()throws Exception{
        var room=room();var owner=customer();var traveller=customer();
        var old=reserve(draft(owner,room),201);
        String attempt=latest(action(old,owner,"order",Map.of(),200));
        action(old,owner,"simulate",Map.of("attempt",attempt,"fixture","DELAY"),200);
        time.set(old.hold);
        var next=draft(traveller,room);var releases=new CountDownLatch(1);var threads=Executors.newFixedThreadPool(2);
        try {
            var after=threads.submit(()->{releases.await();return reserve(next,201);});
            var late=threads.submit(()->{releases.await();return action(old,owner,"simulate",Map.of("attempt",attempt,"fixture","APPROVE"),200);});
            releases.countDown();
            var newHold=after.get(15,TimeUnit.SECONDS);
            assertThat(late.get(15,TimeUnit.SECONDS).path("bookingStatus").asText()).isEqualTo("EXPIRED");
            assertThat(bookingState(newHold)).isEqualTo("PENDING");
            assertThat(bookingState(old)).isEqualTo("EXPIRED");
            assertThat(ledger.refunds(ledger.order(old.id).orElseThrow().id())).hasSize(1);
        } finally {threads.shutdownNow();}
    }

    private Room room(){
        String city="Workshop"+UUID.randomUUID().toString().substring(0,9);
        jdbc.update("""
                INSERT INTO hotel(name,location,description,hotel_zone,check_in_time,check_out_time,cancellation_policy,active,stars,rating,city)
                VALUES (? ,?,'Fictional test property','Asia/Kolkata','14:00','11:00','Test free cancellation',TRUE,4,4.1,?)
                """,city,city,city);
        long hotel=jdbc.queryForObject("SELECT hotel_id FROM hotel WHERE name=?",Long.class,city);
        jdbc.update("""
                INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms,active)
                VALUES (?,'Fictional one-room category','Payment fixture only',1450.00,2,1,TRUE)
                """,hotel);
        long room=jdbc.queryForObject("SELECT room_type_id FROM room_type WHERE hotel_id=?",Long.class,hotel);
        return new Room(room,hotel,city);
    }
    private Draft draft(Browser who,Room room)throws Exception{
        LocalDate from=NOW.atZone(ZONE).toLocalDate().plusDays(12);
        var body=QuoteTestSupport.reviewed(http,json,who.session,who.csrf,Map.of("roomTypeId",room.id,
                "customerName","Fictional Sandbox Traveller","email",who.email,"phone","9876500747",
                "checkIn",from.toString(),"checkOut",from.plusDays(2).toString(),"partySize",2));
        assertThat(body).containsKey("quoteToken");
        return new Draft(who,body,UUID.randomUUID().toString());
    }
    private Booking reserve(Draft draft,int expected)throws Exception{
        var received=read(http.perform(write(post("/api/v1/bookings").header("Idempotency-Key",draft.key),draft.who,draft.body))
                .andExpect(status().is(expected)).andReturn());
        String ref=received.path("bookingReference").asText();
        return new Booking(ref,jdbc.queryForObject("SELECT booking_id FROM booking WHERE booking_reference=?",Long.class,ref),
                Instant.parse(received.path("holdExpiresAt").asText()));
    }
    private String bookingState(Booking booking){return jdbc.queryForObject("SELECT status FROM booking WHERE booking_id=?",String.class,booking.id);}
    private JsonNode paymentStatus(Booking hold,Browser who)throws Exception{
        return read(http.perform(get("/api/v1/bookings/{ref}/sandbox-payment",hold.reference).session(who.session))
                .andExpect(status().isOk()).andReturn());
    }
    private JsonNode action(Booking hold,Browser who,String path,Map<String,Object> body,int expected)throws Exception{
        return read(http.perform(write(post("/api/v1/bookings/{ref}/sandbox-payment/"+path,hold.reference),who,body))
                .andExpect(status().is(expected)).andReturn());
    }
    private static String latest(JsonNode result){return result.path("attempts").get(0).path("id").asText();}
    private Browser customer()throws Exception{
        String email="test-"+UUID.randomUUID()+"@example.test";
        http.perform(write(post("/api/v1/auth/register"),open(null,email),
                Map.of("name","Fictional Payment Traveller","email",email,"password",PASSWORD))).andExpect(status().isCreated());
        return login(email);
    }
    private Browser login(String email)throws Exception{
        var result=http.perform(write(post("/api/v1/auth/login"),open(null,email),Map.of("email",email,"password",PASSWORD)))
                .andExpect(status().isOk()).andReturn();
        return open((MockHttpSession)result.getRequest().getSession(false),email);
    }
    private Browser open(MockHttpSession sess,String email)throws Exception{
        var request=get("/api/v1/session");if(sess!=null)request.session(sess);
        var result=http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession)result.getRequest().getSession(false),read(result).path("csrfToken").asText(),email);
    }
    private JsonNode read(MvcResult result)throws Exception{return json.readTree(result.getResponse().getContentAsByteArray());}
    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request,Browser who,Object body)throws Exception{
        return request.session(who.session).header("X-CSRF-TOKEN",who.csrf).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
    }
}
