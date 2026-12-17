package com.transitandtile.controller;

import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.entity.Hotel;
import com.transitandtile.entity.RoomType;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.HotelRepository;
import com.transitandtile.repository.RoomTypeRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end integration test exercising the full slice:
 * HTTP Request -> Controller -> Service -> Repository -> Database -> DTO -> JSON
 */
@SpringBootTest
@org.springframework.test.context.jdbc.Sql(scripts="classpath:data.sql", executionPhase=org.springframework.test.context.jdbc.Sql.ExecutionPhase.BEFORE_TEST_CLASS)
@AutoConfigureMockMvc(addFilters = false)
@TestPropertySource(properties = {
    "spring.flyway.user=sa",
    "spring.flyway.password=",
    "spring.profiles.active=ci",
    "spring.datasource.url=jdbc:h2:mem:hotel_integration_db;DB_CLOSE_DELAY=-1;MODE=MySQL",
    "spring.datasource.driver-class-name=org.h2.Driver",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=none",
    "spring.jpa.defer-datasource-initialization=false",
    "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
    "spring.sql.init.mode=never",
    "spring.sql.init.schema-locations=classpath:schema.sql",
    "spring.sql.init.data-locations=classpath:data.sql",
    "DB_USERNAME=sa",
    "DB_PASSWORD="
})
class HotelControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RoomTypeRepository roomTypeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private HotelRepository hotelRepository;

    @Test
    @DisplayName("GET /api/hotels should return all 5 seeded hotels")
    void shouldReturnAllSeededHotels() throws Exception {
        mockMvc.perform(get("/api/hotels")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[0].name", is("The Grand Heritage Haveli")))
                .andExpect(jsonPath("$[0].pricePerNight", is(6500.00)))
                .andExpect(jsonPath("$[1].name", is("Azure Sands Beach Resort")))
                .andExpect(jsonPath("$[1].pricePerNight", is(5200.00)));
    }

    @Test
    @DisplayName("GET /api/hotels?location=Goa should filter by destination")
    void shouldFilterHotelsByDestination() throws Exception {
        mockMvc.perform(get("/api/hotels")
                        .param("location", "Goa")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].name", is("Azure Sands Beach Resort")))
                .andExpect(jsonPath("$[0].location", containsString("Goa")))
                .andExpect(jsonPath("$[0].roomName", is("Deluxe Ocean Vista Suite")));
    }

    @Test
    @DisplayName("GET /api/hotels/1 should return full hotel and room details")
    void shouldReturnHotelDetailsById() throws Exception {
        mockMvc.perform(get("/api/hotels/1")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellationPolicy", containsString("at least 24 hours")))
                .andExpect(jsonPath("$.id", is(1)))
                .andExpect(jsonPath("$.name", is("The Grand Heritage Haveli")))
                .andExpect(jsonPath("$.location", is("Jaipur, Rajasthan")))
                .andExpect(jsonPath("$.rating", is(4.8)))
                .andExpect(jsonPath("$.amenities", hasItem("Free High-Speed Wi-Fi")))
                .andExpect(jsonPath("$.roomType.roomName", is("Royal Deluxe Haveli Room")))
                .andExpect(jsonPath("$.roomType.pricePerNight", is(6500.00)))
                .andExpect(jsonPath("$.roomType.capacity", is(2)))
                .andExpect(jsonPath("$.roomType.totalRooms", is(8)));
    }

    @Test
    @DisplayName("GET /api/hotels/999 should return HTTP 404 with consistent ErrorResponse")
    void shouldReturn404ForNonexistentHotel() throws Exception {
        mockMvc.perform(get("/api/hotels/999")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status", is(404)))
                .andExpect(jsonPath("$.code", is("HOTEL_NOT_FOUND")))
                .andExpect(jsonPath("$.message", containsString("Hotel not found with id: 999")))
                .andExpect(jsonPath("$.timestamp", notNullValue()));
    }

    @Test
    @DisplayName("GET /api/hotels/1/availability with valid dates returns accurate availability from database")
    void shouldReturnAvailabilityFromDatabase() throws Exception {
        LocalDate in = LocalDate.now().plusDays(20);
        LocalDate out = in.plusDays(3);

        mockMvc.perform(get("/api/hotels/1/availability")
                        .param("checkIn", in.toString())
                        .param("checkOut", out.toString())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.hotelId", is(1)))
                .andExpect(jsonPath("$.hotelName", is("The Grand Heritage Haveli")))
                .andExpect(jsonPath("$.nights", is(3)))
                .andExpect(jsonPath("$.totalRooms", is(8)))
                .andExpect(jsonPath("$.bookedRooms", is(0)))
                .andExpect(jsonPath("$.availableRooms", is(8)))
                .andExpect(jsonPath("$.available", is(true)))
                .andExpect(jsonPath("$.status", is("Available")))
                .andExpect(jsonPath("$.pricePerNight", is(6500.00)))
                .andExpect(jsonPath("$.estimatedTotalPrice", is(19500.00)));
    }

    @Test
    @DisplayName("GET /api/hotels/2/availability: reflects booked rooms, sold out status, cancelled exclusions, and boundary dates")
    void shouldReflectBookingsAccuratelyInAvailability() throws Exception {
        RoomType roomType = roomTypeRepository.findByHotelId(2L).orElseThrow();
        LocalDate stayStart = LocalDate.now().plusDays(40);
        LocalDate stayEnd = stayStart.plusDays(3); // 3 nights

        // Create 2 CONFIRMED bookings for hotel 2 (which has 10 total rooms)
        bookingRepository.save(new Booking(
                roomType, "TT-INT-2001", "Guest One", "guest1@example.com", "+919876543211",
                stayStart, stayEnd, roomType.getPricePerNight(),
                roomType.getPricePerNight().multiply(BigDecimal.valueOf(3)),
                BookingStatus.CONFIRMED, LocalDateTime.now()
        ));
        bookingRepository.save(new Booking(
                roomType, "TT-INT-2002", "Guest Two", "guest2@example.com", "+919876543212",
                stayStart, stayEnd, roomType.getPricePerNight(),
                roomType.getPricePerNight().multiply(BigDecimal.valueOf(3)),
                BookingStatus.CONFIRMED, LocalDateTime.now()
        ));

        // Create 1 CANCELLED booking overlapping the same dates (must NOT reduce inventory)
        bookingRepository.save(new Booking(
                roomType, "TT-INT-2003", "Guest Cancelled", "cancel@example.com", "+919876543213",
                stayStart, stayEnd, roomType.getPricePerNight(),
                roomType.getPricePerNight().multiply(BigDecimal.valueOf(3)),
                BookingStatus.CANCELLED, LocalDateTime.now()
        ));

        // Create 1 booking ending exactly on stayStart (adjacent boundary: checkout day available for new guest)
        bookingRepository.save(new Booking(
                roomType, "TT-INT-2004", "Guest Prior", "prior@example.com", "+919876543214",
                stayStart.minusDays(2), stayStart, roomType.getPricePerNight(),
                roomType.getPricePerNight().multiply(BigDecimal.valueOf(2)),
                BookingStatus.CONFIRMED, LocalDateTime.now()
        ));

        // Total: 10, Booked: 2 (2 confirmed overlapping; cancelled & adjacent excluded) -> Available: 8
        mockMvc.perform(get("/api/hotels/2/availability")
                        .param("checkIn", stayStart.toString())
                        .param("checkOut", stayEnd.toString())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hotelId", is(2)))
                .andExpect(jsonPath("$.hotelName", is("Azure Sands Beach Resort")))
                .andExpect(jsonPath("$.totalRooms", is(10)))
                .andExpect(jsonPath("$.bookedRooms", is(2)))
                .andExpect(jsonPath("$.availableRooms", is(8)))
                .andExpect(jsonPath("$.available", is(true)))
                .andExpect(jsonPath("$.status", is("Available")))
                .andExpect(jsonPath("$.pricePerNight", is(5200.00)))
                .andExpect(jsonPath("$.estimatedTotalPrice", is(15600.00)));
    }

    @Test
    @DisplayName("GET /api/hotels/1/availability returns 400 when checkOut <= checkIn")
    void shouldReturn400WhenInvalidDateRange() throws Exception {
        LocalDate in = LocalDate.now().plusDays(10);
        LocalDate out = in.minusDays(1);

        mockMvc.perform(get("/api/hotels/1/availability")
                        .param("checkIn", in.toString())
                        .param("checkOut", out.toString())
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("INVALID_DATE_RANGE")))
                .andExpect(jsonPath("$.message", containsString("Check-out date must be strictly after check-in date.")));
    }

    @Test
    @DisplayName("GET /api/hotels/1/availability returns 400 when date format is malformed")
    void shouldReturn400WhenDateFormatMalformed() throws Exception {
        mockMvc.perform(get("/api/hotels/1/availability")
                        .param("checkIn", "2026/12/01")
                        .param("checkOut", "2026-12-05")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("INVALID_REQUEST_PARAMETER")))
                .andExpect(jsonPath("$.message", containsString("Expected format: YYYY-MM-DD")));
    }

    @Test
    @Transactional
    @DisplayName("A two-night stay can be booked when different guests occupy one room each night")
    void shouldBookMultiNightStayWhenCapacityRemainsEveryNight() {
        RoomType room = createTwoRoomFixture();
        LocalDate first = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(80);
        LocalDate second = first.plusDays(1);
        LocalDate checkout = first.plusDays(2);
        saveInventoryBooking(room, "TT-TEST-7001", first, second, BookingStatus.CONFIRMED);
        saveInventoryBooking(room, "TT-TEST-7002", second, checkout, BookingStatus.CONFIRMED);
        saveInventoryBooking(room, "TT-TEST-7003", first, checkout, BookingStatus.CANCELLED);
        saveInventoryBooking(room, "TT-TEST-7004", first.minusDays(1), first, BookingStatus.CONFIRMED);
        saveInventoryBooking(room, "TT-TEST-7005", checkout, checkout.plusDays(1), BookingStatus.CONFIRMED);

        assertAll(
                () -> assertInventory(room, first, checkout, 1, 1, true),
                () -> mockMvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bookingBody(room, first, checkout)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status", is("CONFIRMED")))
        );
    }

    @Test
    @Transactional
    @DisplayName("One sold-out night blocks the whole stay until cancellation releases inventory")
    void shouldRejectMultiNightStayWhenEvenOneNightIsFull() throws Exception {
        RoomType room = createTwoRoomFixture();
        LocalDate first = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(90);
        LocalDate second = first.plusDays(1);
        LocalDate checkout = first.plusDays(2);
        saveInventoryBooking(room, "TT-TEST-7011", second, checkout, BookingStatus.CONFIRMED);
        saveInventoryBooking(room, "TT-TEST-7012", second, checkout, BookingStatus.CONFIRMED);

        assertInventory(room, first, checkout, 2, 0, false);
        mockMvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingBody(room, first, checkout)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("NO_ROOMS_AVAILABLE")));

        mockMvc.perform(patch("/api/bookings/TT-TEST-7012/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"inventory-fixture@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("CANCELLED")));
        assertInventory(room, first, checkout, 1, 1, true);
        mockMvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingBody(room, first, checkout)))
                .andExpect(status().isCreated());
    }

    private RoomType createTwoRoomFixture() {
        Hotel hotel = hotelRepository.save(new Hotel(
                "Availability Test Hotel", "Inventory Test", "Two-room test fixture",
                List.of(), new BigDecimal("4.0"), List.of(),
                LocalTime.of(14, 0), LocalTime.of(11, 0), "Test policy"
        ));
        return roomTypeRepository.save(new RoomType(
                hotel, "Inventory Test Room", "Two identical rooms",
                new BigDecimal("3000.00"), 2, 2
        ));
    }

    private void saveInventoryBooking(RoomType room, String reference, LocalDate from, LocalDate to,
                                      BookingStatus status) {
        bookingRepository.saveAndFlush(new Booking(
                room, reference, "Inventory Test Guest", "inventory-fixture@example.com", "+910000000000",
                from, to, new BigDecimal("3000.00"), new BigDecimal("3000.00"), status, LocalDateTime.now()
        ));
    }

    private void assertInventory(RoomType room, LocalDate from, LocalDate to, int booked, int available,
                                 boolean canBook) throws Exception {
        mockMvc.perform(get("/api/hotels/{hotelId}/availability", room.getHotel().getId())
                        .param("checkIn", from.toString())
                        .param("checkOut", to.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookedRooms", is(booked)))
                .andExpect(jsonPath("$.availableRooms", is(available)))
                .andExpect(jsonPath("$.available", is(canBook)));
    }

    private String bookingBody(RoomType room, LocalDate from, LocalDate to) {
        return """
                {
                  "roomTypeId": %d,
                  "customerName": "Inventory Review Guest",
                  "email": "inventory-request@example.com",
                  "phone": "+910000000000",
                  "checkIn": "%s",
                  "checkOut": "%s"
                }
                """.formatted(room.getId(), from, to);
    }

}
