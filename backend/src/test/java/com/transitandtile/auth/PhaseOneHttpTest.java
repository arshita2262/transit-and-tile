package com.transitandtile.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("ci")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PhaseOneHttpTest {
    record Browser(MockHttpSession session, String csrf) {}
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource database;
    @Autowired GuestCodeCrypto localSink;
    @org.springframework.boot.test.mock.mockito.SpyBean
    com.transitandtile.service.BookingReferenceGenerator referenceGenerator;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        String mysqlUrl = System.getenv("TT_CI_MYSQL_FRESH_URL");
        boolean mysql = mysqlUrl != null && mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_test_db\\?.*");
        if (mysqlUrl != null && !mysql) throw new IllegalStateException("Expected the isolated CI MySQL database.");
        String url = mysql ? mysqlUrl : "jdbc:h2:mem:phase1_http;DB_CLOSE_DELAY=-1;MODE=MySQL";
        String username = mysql ? "transit_ci" : "sa";
        String password = mysql ? "transit_ci_local_only" : "";
        properties.add("spring.datasource.url", () -> url);
        properties.add("spring.datasource.driver-class-name", () -> mysql ? "com.mysql.cj.jdbc.Driver" : "org.h2.Driver");
        properties.add("spring.datasource.username", () -> username);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.flyway.user", () -> username);
        properties.add("spring.flyway.password", () -> password);
        properties.add("spring.jpa.properties.hibernate.dialect", () -> mysql
                ? "org.hibernate.dialect.MySQLDialect" : "org.hibernate.dialect.H2Dialect");
    }

    @BeforeAll void fixtures() {
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(database);
    }

    @Test void customerOwnsOnlyNewAccountBookingsAndCanEditARestrictedProfile() throws Exception {
        Browser one = signup("one@example.test", "One Example");
        Browser two = signup("two@example.test", "Two Example");
        var booking = reserve(one, "other-contact@example.test", "own-history-intent-003", 21);
        String reference = value(booking, "bookingReference");
        assertThat(jdbc.queryForObject("SELECT user_id FROM booking WHERE booking_reference=?", Long.class, reference)).isNotNull();
        http.perform(get("/api/v1/me/bookings").session(one.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].bookingReference").value(reference))
                .andExpect(header().string("Cache-Control", "no-store"));
        http.perform(get("/api/v1/me/bookings").session(two.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        http.perform(get("/api/v1/bookings/" + reference).session(two.session())).andExpect(status().isNotFound());
        http.perform(post("/api/v1/bookings/" + reference + "/cancel").session(two.session()).header("X-CSRF-TOKEN", two.csrf()))
                .andExpect(status().isNotFound());
        http.perform(post("/api/v1/bookings/" + reference + "/cancel").session(one.session()))
                .andExpect(status().isForbidden());
        http.perform(patch("/api/v1/me").session(one.session()).header("X-CSRF-TOKEN", one.csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("name", "Updated Example",
                        "phone", "9876500000", "version", 0, "role", "PLATFORM_ADMIN", "email", "changed@example.test"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated Example"))
                .andExpect(jsonPath("$.role").value("CUSTOMER")).andExpect(jsonPath("$.email").value("one@example.test"));
        http.perform(post("/api/v1/bookings/" + reference + "/cancel").session(one.session()).header("X-CSRF-TOKEN", one.csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        http.perform(get("/api/v1/me/bookings").param("bucket","cancelled").session(one.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].bookingReference").value(reference));
        http.perform(post("/api/v1/auth/logout").session(one.session()).header("X-CSRF-TOKEN", one.csrf()))
                .andExpect(status().isNoContent());
        assertThat(one.session().isInvalid()).isTrue();
        http.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
    }

    @Test void anonymousBookingReplaysOnceAndIsNotClaimedWhenEmailMatches() throws Exception {
        Browser guest = open(null);
        var first = reserve(guest, "matching@example.test", "repeat-booking-intent", 30);
        String reference = value(first, "bookingReference");
        var same = http.perform(write(post("/api/v1/bookings"), guest, withQuote(guest, payload("matching@example.test", 30)))
                .header("Idempotency-Key", "repeat-booking-intent")).andExpect(status().isOk()).andReturn();
        assertThat(value(same, "bookingReference")).isEqualTo(reference);
        http.perform(write(post("/api/v1/bookings"), guest, withQuote(guest, payload("matching@example.test", 31)))
                .header("Idempotency-Key", "repeat-booking-intent")).andExpect(status().isConflict());
        http.perform(get("/api/v1/bookings/" + reference).session(guest.session())).andExpect(status().isOk());
        http.perform(get("/api/v1/bookings/" + reference)).andExpect(status().isNotFound());
        Browser registered = signup("matching@example.test", "Same Address");
        http.perform(get("/api/v1/me/bookings").session(registered.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(0));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE booking_reference=?", Integer.class, reference)).isOne();
    }

    @Test void guestNeedsMailboxProofInANewSessionAndFreshProofToCancel() throws Exception {
        Browser guest = open(null);
        String email = "guest-smoke@example.test";
        String reference = value(reserve(guest, email, "guest-booking-intent-04", 45), "bookingReference");
        Browser deviceTwo = open(null);
        Browser unrelated = open(null);
        http.perform(post("/api/bookings/lookup").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("bookingReference", reference,"email", email))))
                .andExpect(status().isGone());
        http.perform(patch("/api/bookings/" + reference + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email)))).andExpect(status().isGone());
        http.perform(post("/api/v1/bookings/" + reference + "/cancel").session(guest.session())
                .header("X-CSRF-TOKEN", guest.csrf())).andExpect(status().isForbidden());

        String unknown = challenge(deviceTwo, reference, "mismatch@example.test", "ACCESS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM guest_challenge WHERE public_id=?", Integer.class, unknown)).isZero();
        String access = challenge(deviceTwo, reference, email, "ACCESS");
        String accessCode = outboxCode(access);
        http.perform(write(post("/api/v1/guest/verify"), unrelated, Map.of("challengeId", access, "code", accessCode)))
                .andExpect(status().isUnauthorized());
        http.perform(write(post("/api/v1/guest/verify"), deviceTwo, Map.of("challengeId", access, "code", accessCode)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.booking.bookingReference").value(reference));
        http.perform(write(post("/api/v1/guest/verify"), deviceTwo, Map.of("challengeId", access, "code", accessCode)))
                .andExpect(status().isUnauthorized());
        http.perform(post("/api/v1/bookings/" + reference + "/cancel").session(deviceTwo.session())
                .header("X-CSRF-TOKEN", deviceTwo.csrf())).andExpect(status().isForbidden());
        String cancel = challenge(deviceTwo, reference, email, "CANCEL");
        http.perform(write(post("/api/v1/guest/verify"), deviceTwo, Map.of("challengeId", cancel, "code", outboxCode(cancel))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cancelVerified").value(true));
        http.perform(post("/api/v1/bookings/" + reference + "/cancel").session(deviceTwo.session())
                .header("X-CSRF-TOKEN", deviceTwo.csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE booking_reference=?", String.class, reference))
                .isEqualTo("CANCELLED");
    }

    @Test void aSignedInCustomerStillNeedsSeparateCancellationProofForAGuestStay() throws Exception {
        var original = open(null);
        String guestEmail = "phase4-mixed-guest@example.test";
        String reference = value(reserve(original, guestEmail, "phase4-mixed-session-booking", 102), "bookingReference");
        var signedInBrowser = signup("phase4-mixed-customer@example.test", "Signed in customer");
        String access = challenge(signedInBrowser, reference, guestEmail, "ACCESS");
        http.perform(write(post("/api/v1/guest/verify"), signedInBrowser, Map.of("challengeId", access, "code", outboxCode(access))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cancelVerified").value(false));
        http.perform(get("/api/v1/bookings/{reference}", reference).session(signedInBrowser.session()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.allowedActions[0]").value("CANCEL"));
        String key = "phase4-guest-mixed-change";
        var cancel = Map.of("version", 0, "acceptedFee", 0);
        http.perform(write(post("/api/v1/bookings/{reference}/cancel", reference), signedInBrowser, cancel).header("Idempotency-Key", key))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE booking_reference=?", String.class, reference))
                .isEqualTo("CONFIRMED");

        String verified = challenge(signedInBrowser, reference, guestEmail, "CANCEL");
        http.perform(write(post("/api/v1/guest/verify"), signedInBrowser,
                Map.of("challengeId", verified, "code", outboxCode(verified))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.cancelVerified").value(true));
        for (int i=0;i<2;i++) {
            http.perform(write(post("/api/v1/bookings/{reference}/cancel", reference), signedInBrowser, cancel).header("Idempotency-Key", key))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.timeline.length()").value(2))
                    .andExpect(jsonPath("$.timeline[1].actor").value("GUEST"))
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM stay_notification_intent n JOIN booking b ON n.booking_id=b.booking_id
                WHERE b.booking_reference=? AND n.notification_type='CANCELLED'
                """, Integer.class, reference)).isOne();
    }

    @Test void checkoutReplayDoesNotExtendExpiredGuestAccess() throws Exception {
        var anonymous = open(null);
        String email = "expired-replay@example.test";
        String key = "test-expired-guest-intent";
        String reference = value(reserve(anonymous, email, key, 60), "bookingReference");
        jdbc.update("UPDATE booking SET created_at=? WHERE booking_reference=?",
                java.time.LocalDateTime.now(ZoneId.of("Asia/Kolkata")).minusHours(2), reference);
        var response = http.perform(write(post("/api/v1/bookings"), anonymous, withQuote(anonymous, payload(email, 60)))
                .header("Idempotency-Key", key)).andExpect(status().isConflict()).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain(reference, email);
    }

    @Test void wrongOrExpiredVerificationStaysDeniedWithoutChangingTheReservation() throws Exception {
        var browser = open(null);
        String email = "expired-proof@example.test";
        String reference = value(reserve(browser, email, "test-expired-proof-intent", 70), "bookingReference");
        String challenge = challenge(browser, reference, email, "ACCESS");
        String code = outboxCode(challenge);
        String wrong = code.equals("192837") ? "837291" : "192837";
        for (int attempt=0; attempt<5; attempt++) {
            http.perform(write(post("/api/v1/guest/verify"), browser, Map.of("challengeId",challenge,"code",wrong)))
                    .andExpect(status().isUnauthorized());
        }
        http.perform(write(post("/api/v1/guest/verify"), browser, Map.of("challengeId",challenge,"code",code)))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT attempts FROM guest_challenge WHERE public_id=?", Integer.class, challenge))
                .isEqualTo(5);
        String cancel = challenge(browser, reference, email, "CANCEL");
        String cancelCode = outboxCode(cancel);
        jdbc.update("UPDATE guest_challenge SET expires_at=? WHERE public_id=?",
                java.time.LocalDateTime.now(java.time.Clock.systemUTC()).minusMinutes(1), cancel);
        http.perform(write(post("/api/v1/guest/verify"), browser, Map.of("challengeId",cancel,"code",cancelCode)))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE booking_reference=?", String.class, reference))
                .isEqualTo("CONFIRMED");
    }

    @Test void failedMailIsRetriedWithoutTouchingTheBooking() throws Exception {
        var browser = open(null);
        String email = "mail-retry@example.test";
        String reference = value(reserve(browser, email, "test-smtp-retry-intent-5", 82), "bookingReference");
        String challenge = challenge(browser, reference, email, "ACCESS");
        var failingTransport = new org.springframework.mail.javamail.JavaMailSenderImpl() {
            @Override public void send(org.springframework.mail.SimpleMailMessage... messages) {
                throw new org.springframework.mail.MailSendException("Synthetic transport failure");
            }
        };
        new GuestMailWorker(jdbc, failingTransport, localSink, java.time.Clock.systemUTC(), true, "fixture@example.test").deliver();
        assertThat(jdbc.queryForObject("""
            SELECT o.state FROM guest_mail_outbox o JOIN guest_challenge g ON o.challenge_id=g.challenge_id WHERE g.public_id=?
            """, String.class, challenge)).isEqualTo("QUEUED");
        assertThat(jdbc.queryForObject("""
            SELECT o.attempts FROM guest_mail_outbox o JOIN guest_challenge g ON o.challenge_id=g.challenge_id WHERE g.public_id=?
            """, Integer.class, challenge)).isOne();
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE booking_reference=?", String.class, reference))
                .isEqualTo("CONFIRMED");
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="TT_CI_MYSQL_FRESH_URL", matches=".+")
    void mysqlRetriesOnlyTheReferenceConflictInAFreshBookingTransaction() throws Exception {
        var browser = open(null);
        String collision = "TT-JAI-C0111510A00000000000";
        String replacement = "TT-JAI-A1111111111111111111";
        String firstEmail = "first-collision-test@example.test";
        var existing = reserve(browser, firstEmail, "mysql-seed-collision-0001", 91);
        jdbc.update("UPDATE booking SET booking_reference=? WHERE booking_reference=?", collision, value(existing,"bookingReference"));
        org.mockito.Mockito.doReturn(collision, replacement).when(referenceGenerator).generate(org.mockito.ArgumentMatchers.anyString());
        var reserved = reserve(browser, "second-collision-test@example.test", "mysql-actual-collision-0001", 92);
        assertThat(value(reserved,"bookingReference")).isEqualTo(replacement);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE booking_reference IN (?,?)",Integer.class,collision,replacement))
                .isEqualTo(2);
    }

    @Test void registrationRequiresCsrfAndRejectsDuplicateNormalizedEmail() throws Exception {
        var browser = open(null);
        var account = Map.of("name", "Signup Example", "email", "unique@example.test", "password", "Local fixture b1g passphrase!");
        http.perform(post("/api/v1/auth/register").session(browser.session()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(account))).andExpect(status().isForbidden());
        http.perform(write(post("/api/v1/auth/register"), browser, account)).andExpect(status().isCreated());
        http.perform(write(post("/api/v1/auth/register"), browser,
                Map.of("name","Another","email","UNIQUE@example.test","password","Local fixture b1g passphrase!")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT password_hash FROM users WHERE email_key=?", String.class, "unique@example.test"))
                .startsWith("$2a$12$").doesNotContain("Local fixture");
    }

    private Browser open(MockHttpSession existing) throws Exception {
        var request = get("/api/v1/session");
        if (existing != null) request.session(existing);
        var result = http.perform(request).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) result.getRequest().getSession(false), value(result, "csrfToken"));
    }

    private Browser signup(String email, String name) throws Exception {
        var browser = open(null);
        String password = "Local fixture passphrase " + email;
        http.perform(write(post("/api/v1/auth/register"), browser, Map.of("name", name, "email", email, "password", password)))
                .andExpect(status().isCreated());
        var login = http.perform(write(post("/api/v1/auth/login"), browser, Map.of("email", email, "password", password)))
                .andExpect(status().isOk()).andReturn();
        return open((MockHttpSession) login.getRequest().getSession(false));
    }

    private MvcResult reserve(Browser browser, String email, String key, int offset) throws Exception {
        return http.perform(write(post("/api/v1/bookings"), browser, withQuote(browser, payload(email, offset)))
                .header("Idempotency-Key", key)).andExpect(status().isCreated()).andReturn();
    }

    private Map<String,Object> withQuote(Browser browser,Map<String,Object> values) throws Exception {
        return com.transitandtile.pricing.QuoteTestSupport.reviewed(http,json,browser.session(),browser.csrf(),values);
    }

    private Map<String,Object> payload(String email, int offset) {
        LocalDate start = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(offset);
        return Map.of("roomTypeId", 1, "customerName", "Test Guest", "email", email,
                "phone", "9876500000", "checkIn", start, "checkOut", start.plusDays(2));
    }

    private String challenge(Browser browser, String reference, String email, String purpose) throws Exception {
        var response = http.perform(write(post("/api/v1/guest/challenges"), browser, Map.of("reference", reference,
                "email", email, "purpose", purpose))).andExpect(status().isAccepted()).andReturn();
        var id = value(response, "challengeId");
        assertThat(UUID.fromString(id)).isNotNull();
        return id;
    }

    private String outboxCode(String challenge) {
        byte[] envelope = jdbc.queryForObject("""
            SELECT o.envelope FROM guest_mail_outbox o
            JOIN guest_challenge g ON g.challenge_id=o.challenge_id WHERE g.public_id=?
            """, byte[].class, challenge);
        return localSink.decrypt(challenge, envelope);
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder request, Browser browser, Object input)
            throws Exception {
        return request.session(browser.session()).header("X-CSRF-TOKEN", browser.csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input));
    }

    private String value(MvcResult result, String key) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray()).path(key).asText();
    }
}
