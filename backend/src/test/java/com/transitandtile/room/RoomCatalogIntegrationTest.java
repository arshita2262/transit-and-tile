package com.transitandtile.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.entity.Hotel;
import com.transitandtile.entity.RoomType;
import com.transitandtile.repository.HotelRepository;
import com.transitandtile.repository.RoomTypeRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("ci")
class RoomCatalogIntegrationTest {
    record Property(long hotel, long small, long large) {}
    record Browser(MockHttpSession session, String csrf) {}
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired HotelRepository hotels;
    @Autowired RoomTypeRepository rooms;
    @Autowired JdbcTemplate jdbc;

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry properties) {
        String mysqlUrl = System.getenv("TT_CI_MYSQL_FRESH_URL");
        boolean mysql = mysqlUrl != null && mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_test_db\\?.*");
        if (mysqlUrl != null && !mysql) throw new IllegalStateException("Expected a disposable MySQL CI fixture.");
        String url = mysql ? mysqlUrl : "jdbc:h2:mem:phase2_catalog;DB_CLOSE_DELAY=-1;MODE=MySQL";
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

    @Test
    void categoriesStayIndependentAcrossSoldOutMiddleNightAndAdjacentTurnover() throws Exception {
        var hotel = fixture("Stock");
        var day = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(15);
        var early = day.minusDays(1);
        var late = day.plusDays(1);

        expectCreated(reserve(open(), hotel.small(), 2, day, late));
        http.perform(get("/api/v1/hotels/" + hotel.hotel() + "/rooms")
                .param("checkIn", early.toString()).param("checkOut", late.plusDays(1).toString()).param("guests", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rooms.length()").value(2))
                .andExpect(jsonPath("$.rooms[0].availability.availableRooms").value(0))
                .andExpect(jsonPath("$.rooms[0].availability.bookable").value(false))
                .andExpect(jsonPath("$.rooms[1].availability.availableRooms").value(2))
                .andExpect(jsonPath("$.rooms[1].availability.bookable").value(true));
        assertThat(reserve(open(), hotel.small(), 1, early, late.plusDays(1)).getResponse().getStatus()).isEqualTo(409);
        expectCreated(reserve(open(), hotel.large(), 4, early, late.plusDays(1)));
        expectCreated(reserve(open(), hotel.small(), 2, late, late.plusDays(1)));
        http.perform(get("/api/hotels/" + hotel.hotel()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roomType.id").value(hotel.small()));
        http.perform(get("/api/hotels/" + hotel.hotel() + "/availability")
                .param("checkIn", day.toString()).param("checkOut", late.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roomTypeId").value(hotel.small()))
                .andExpect(jsonPath("$.available").value(false));
    }

    @Test
    void partyFitIsEnforcedOnReadAndFinalReservation() throws Exception {
        var hotel = fixture("Party");
        var day = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(21);
        var next = day.plusDays(1);
        http.perform(get("/api/v1/rooms/" + hotel.small() + "/availability")
                .param("checkIn", day.toString()).param("checkOut", next.toString()).param("guests", "4"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.partyFits").value(false))
                .andExpect(jsonPath("$.availability.availableRooms").value(1))
                .andExpect(jsonPath("$.availability.bookable").value(false));
        assertThat(reserve(open(), hotel.small(), 4, day, next).getResponse().getStatus()).isEqualTo(409);
        assertThat(reserve(open(), hotel.large(), 0, day, next).getResponse().getStatus()).isEqualTo(400);
        var accepted = reserve(open(), hotel.large(), 4, day, next);
        expectCreated(accepted);
        assertThat(json.readTree(accepted.getResponse().getContentAsByteArray()).path("partySize").asInt()).isEqualTo(4);
        http.perform(get("/api/v1/hotels/" + hotel.hotel() + "/rooms").param("checkIn", day.toString()))
                .andExpect(status().isBadRequest());
        http.perform(get("/api/v1/hotels/" + hotel.hotel() + "/rooms").param("guests", "31"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aCatalogRenameRateChangeAndRetirementDoNotRewriteTheBookedAgreement() throws Exception {
        var hotel = fixture("Snapshot");
        var day = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(30);
        var guest = open();
        var created = reserve(guest, hotel.large(), 3, day, day.plusDays(2));
        expectCreated(created);
        var before = json.readTree(created.getResponse().getContentAsByteArray());
        var ref = before.path("bookingReference").asText();

        jdbc.update("UPDATE hotel SET name='Renamed after booking', check_in_time='21:00:00', active=FALSE WHERE hotel_id=?", hotel.hotel());
        jdbc.update("UPDATE room_type SET room_name='New category name', price_per_night=20000.00, active=FALSE WHERE room_type_id=?", hotel.large());
        http.perform(get("/api/v1/bookings/" + ref).session(guest.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hotelName").value(before.path("hotelName").asText()))
                .andExpect(jsonPath("$.roomName").value("Family Room"))
                .andExpect(jsonPath("$.agreedCheckInTime").value("14:00"))
                .andExpect(jsonPath("$.cancellationDeadline").value(before.path("cancellationDeadline").asText()))
                .andExpect(jsonPath("$.totalAmount").value(17800.0))
                .andExpect(jsonPath("$.legacyTermsReconstructed").value(false));
        http.perform(get("/api/v1/hotels/" + hotel.hotel() + "/rooms")).andExpect(status().isNotFound());
        assertThat(reserve(open(), hotel.large(), 3, day, day.plusDays(2)).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void omittedAndExplicitOneGuestAreTheSameBookingIntent() throws Exception {
        var hotel = fixture("Intent");
        var day = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(41);
        var browser = open();
        String key = UUID.randomUUID().toString();
        var old = reserveWithKey(browser, hotel.small(), null, day, day.plusDays(1), key);
        expectCreated(old);
        var replay = reserveWithKey(browser, hotel.small(), 1, day, day.plusDays(1), key);
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat(json.readTree(old.getResponse().getContentAsByteArray()).path("bookingReference"))
                .isEqualTo(json.readTree(replay.getResponse().getContentAsByteArray()).path("bookingReference"));
        assertThat(reserveWithKey(browser, hotel.small(), 2, day, day.plusDays(1), key).getResponse().getStatus())
                .isEqualTo(409);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TT_CI_MYSQL_FRESH_URL", matches = ".+")
    void parallelCallsCannotOversellOneCategoryAndDoNotExhaustItsSibling() throws Exception {
        var hotel = fixture("Lock");
        var day = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(70);
        var end = day.plusDays(2);
        ExecutorService workers = Executors.newFixedThreadPool(6);
        try {
            var tasks = new java.util.ArrayList<Callable<Integer>>();
            for (int i=0; i<6; i++) {
                var browser = open();
                tasks.add(() -> reserve(browser,hotel.small(), 2, day, end).getResponse().getStatus());
            }
            var siblingBrowser = open();
            tasks.add(() -> reserve(siblingBrowser,hotel.large(), 3, day, end).getResponse().getStatus());
            var results = workers.invokeAll(tasks, 30, TimeUnit.SECONDS);
            var statuses = new java.util.ArrayList<Integer>();
            for (var result : results) statuses.add(result.get());
            assertThat(statuses.subList(0,6)).containsExactlyInAnyOrder(201,409,409,409,409,409);
            assertThat(statuses.get(6)).isEqualTo(201);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE room_type_id=?", Integer.class, hotel.small())).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE room_type_id=?", Integer.class, hotel.large())).isEqualTo(1);
        } finally {
            workers.shutdownNow();
        }
    }

    private Property fixture(String label) {
        Hotel h = hotels.save(new Hotel(label + " Phase 2 fixture", "Mumbai, Maharashtra", "Disposable test property",
                List.of(), new BigDecimal("4.5"), List.of(), LocalTime.of(14,0), LocalTime.of(11,0), "Demo"));
        RoomType standard = rooms.save(new RoomType(h, "Standard Room", "One king bed", new BigDecimal("6500"), 2, 1));
        RoomType family = rooms.save(new RoomType(h, "Family Room", "A larger room", new BigDecimal("8900"), 4, 2));
        return new Property(h.getId(), standard.getId(), family.getId());
    }

    private Browser open() throws Exception {
        var result = http.perform(get("/api/v1/session")).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) result.getRequest().getSession(false),
                json.readTree(result.getResponse().getContentAsByteArray()).path("csrfToken").asText());
    }

    private MvcResult reserve(Browser browser, long room, int guests, LocalDate first, LocalDate last) throws Exception {
        return reserveWithKey(browser,room,guests,first,last,UUID.randomUUID().toString());
    }

    private MvcResult reserveWithKey(Browser browser, long room, Integer guests, LocalDate first, LocalDate last, String key)
            throws Exception {
        Map<String,Object> data = new java.util.HashMap<>(Map.of(
                "roomTypeId", room, "checkIn", first, "checkOut", last,
                "customerName", "Fixture guest", "email", "room-phase2@example.test", "phone", "9876500099"));
        if (guests != null) data.put("partySize", guests);
        data = com.transitandtile.pricing.QuoteTestSupport.reviewed(http,json,browser.session(),browser.csrf(),data);
        return http.perform(post("/api/v1/bookings").session(browser.session())
                .header("X-CSRF-TOKEN", browser.csrf()).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(data))).andReturn();
    }

    private static void expectCreated(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus())
                .withFailMessage(result.getResponse().getContentAsString()).isEqualTo(201);
    }
}
