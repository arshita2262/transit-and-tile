package com.transitandtile.room;

import com.transitandtile.entity.Hotel;
import com.transitandtile.entity.RoomType;
import com.transitandtile.exception.InvalidDateRangeException;
import com.transitandtile.exception.ResourceNotFoundException;
import com.transitandtile.repository.HotelRepository;
import com.transitandtile.repository.RoomTypeRepository;
import com.transitandtile.service.CancellationPolicy;
import com.transitandtile.service.RoomInventory;
import com.transitandtile.service.StayDateRules;
import java.net.URI;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class RoomCatalogService {
    public record Comparison(long hotelId, int partySize, LocalDate checkIn, LocalDate checkOut, List<RoomOffer> rooms) {}

    private final HotelRepository hotels;
    private final RoomTypeRepository roomTypes;
    private final RoomInventory inventory;
    private final CancellationPolicy cancellation;
    private final JdbcTemplate jdbc;
    private final StayDateRules dates;
    private final com.transitandtile.stay.StayStore stays;
    private final com.transitandtile.pricing.QuoteService quotes;

    RoomCatalogService(HotelRepository hotels, RoomTypeRepository roomTypes, RoomInventory inventory,
                       CancellationPolicy cancellation, JdbcTemplate jdbc, StayDateRules dates, com.transitandtile.stay.StayStore stays, com.transitandtile.pricing.QuoteService quotes) {
        this.hotels = hotels;
        this.roomTypes = roomTypes;
        this.inventory = inventory;
        this.cancellation = cancellation;
        this.jdbc = jdbc;
        this.dates = dates;
        this.stays = stays;
        this.quotes = quotes;
    }

    public Comparison compare(long hotelId, LocalDate arrival, LocalDate departure, int partySize) {
        if (hotelId <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid hotel ID.");
        Hotel hotel = hotels.findById(hotelId).filter(Hotel::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Hotel", hotelId));
        validate(hotel, arrival, departure, partySize);
        return new Comparison(hotelId, partySize, arrival, departure, roomTypes.findByHotelIdAndActiveTrueOrderByIdAsc(hotelId)
                .stream().map(room -> offer(room, hotel, arrival, departure, partySize)).toList());
    }

    public RoomOffer availability(long roomId, LocalDate arrival, LocalDate departure, int partySize) {
        if (roomId <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid room category ID.");
        var room = roomTypes.findById(roomId).filter(RoomType::isActive).filter(r -> r.getHotel().isActive())
                .orElseThrow(() -> new ResourceNotFoundException("Room type", roomId));
        if (arrival == null || departure == null) throw new InvalidDateRangeException("Both stay dates are required.");
        validate(room.getHotel(), arrival, departure, partySize);
        return offer(room, room.getHotel(), arrival, departure, partySize);
    }

    private RoomOffer offer(RoomType room, Hotel hotel, LocalDate arrival, LocalDate departure, int guests) {
        var amenities = jdbc.queryForList(
                "SELECT label FROM amenity_link WHERE room_type_id = ? ORDER BY label, amenity_id", String.class, room.getId());
        var photos = jdbc.query("""
                SELECT object_key, alt_text FROM catalog_asset WHERE room_type_id = ? AND active = TRUE
                ORDER BY position, asset_id
                """, (rs, n) -> new RoomOffer.Photo(rs.getString(1), rs.getString(2)), room.getId())
                .stream().filter(photo -> isPublicHttps(photo.url())).toList();
        var policy = stays.policy(room.getCancellationPolicyId());
        var zone = ZoneId.of(hotel.getHotelZone());
        boolean fits = guests <= room.getCapacity();
        RoomOffer.DatedAvailability dated = null;
        if (arrival != null) {
            long nights = ChronoUnit.DAYS.between(arrival, departure);
            int free = Math.max(0, inventory.tightest(room, arrival, departure).free());
            com.transitandtile.pricing.PriceEngine.Breakdown price;
            try { price = quotes.preview(room, arrival, departure); }
            catch(com.transitandtile.pricing.PriceEngine.InvalidAmount unpriceable) { price = null; }
            var deadline = policy.deadline(arrival, hotel.getCheckInTime(), zone);
            dated = new RoomOffer.DatedAvailability(arrival, departure, nights, free, fits && free > 0 && price != null,
                    price == null ? null : price.total(), deadline != null && cancellation.isWithinWindow(deadline), deadline, hotel.getHotelZone(), price, price == null);
        }
        return new RoomOffer(room.getId(), room.getRoomName(), room.getDescription(), room.getCapacity(),
                room.getTotalRooms(), room.getBedConfiguration(), room.getAreaM2(), room.getPricePerNight(),
                amenities, photos, fits, dated, policy.description(zone), policy.id());
    }

    private void validate(Hotel hotel, LocalDate arrival, LocalDate departure, int partySize) {
        if (partySize < 1 || partySize > 30) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose between 1 and 30 guests.");
        if (arrival == null && departure == null) return;
        dates.validate(arrival, departure, ZoneId.of(hotel.getHotelZone()));
    }

    private static boolean isPublicHttps(String url) {
        try {
            if (url.matches("^/api/v1/catalog-media/[a-f0-9]{32}$")) return true;
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null;
        } catch (IllegalArgumentException invalid) { return false; }
    }
}
