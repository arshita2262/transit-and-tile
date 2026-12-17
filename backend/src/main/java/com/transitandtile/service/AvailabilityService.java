package com.transitandtile.service;

import com.transitandtile.dto.response.AvailabilityResponse;
import com.transitandtile.entity.Hotel;
import com.transitandtile.entity.RoomType;
import com.transitandtile.exception.ResourceNotFoundException;
import com.transitandtile.repository.HotelRepository;
import com.transitandtile.repository.RoomTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@Service
@Transactional(readOnly = true)
public class AvailabilityService {

    public static final ZoneId LOCAL_ZONE = ZoneId.of("Asia/Kolkata");

    private final HotelRepository hotelRepository;
    private final RoomTypeRepository roomTypeRepository;
    private final RoomInventory roomInventory;
    private final StayDateRules dates;
    private final com.transitandtile.pricing.QuoteService quotes;

    AvailabilityService(HotelRepository hotelRepository,RoomTypeRepository roomTypeRepository,
                        RoomInventory roomInventory,StayDateRules dates) {
        this(hotelRepository,roomTypeRepository,roomInventory,dates,null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AvailabilityService(HotelRepository hotelRepository,
                               RoomTypeRepository roomTypeRepository,
                               RoomInventory roomInventory, StayDateRules dates, com.transitandtile.pricing.QuoteService quotes) {
        this.hotelRepository = hotelRepository;
        this.roomTypeRepository = roomTypeRepository;
        this.roomInventory = roomInventory;
        this.dates = dates;
        this.quotes = quotes;
    }

    /**
     * Checks availability for a specific hotel and date window.
     *
     * Overlap rule:
     * existing.checkIn < requested.checkOut AND existing.checkOut > requested.checkIn
     *
     * Check-out day is available for another guest's check-in (half-open interval).
     * Room availability is determined by the busiest night among CONFIRMED bookings.
     *
     * @param hotelId  ID of the hotel to check
     * @param checkIn  requested check-in date
     * @param checkOut requested check-out date
     * @return AvailabilityResponse with accurate counts and calculated pricing
     */
    public AvailabilityResponse checkAvailability(Long hotelId, LocalDate checkIn, LocalDate checkOut) {
        StayDateRules.ordered(checkIn, checkOut);

        Hotel hotel = hotelRepository.findById(hotelId)
                .filter(Hotel::isActive).orElseThrow(() -> new ResourceNotFoundException("Hotel", hotelId));

        dates.validate(checkIn, checkOut, ZoneId.of(hotel.getHotelZone()));
        RoomType roomType = hotel.getRoomType();
        if (roomType == null) {
            roomType = roomTypeRepository.findByHotelId(hotelId)
                    .orElseThrow(() -> new ResourceNotFoundException("Room type for hotel", hotelId));
        }

        long nights = ChronoUnit.DAYS.between(checkIn, checkOut);
        var tightest = roomInventory.tightest(roomType, checkIn, checkOut);
        int totalRooms = tightest.capacity();
        int bookedRooms = tightest.reserved();
        int availableRooms = Math.max(0, tightest.free());
        boolean isAvailable = availableRooms >= 1;
        String status = isAvailable ? "Available" : "Sold Out";

        BigDecimal pricePerNight = roomType.getPricePerNight();
        var priced=quotes==null?null:quotes.preview(roomType,checkIn,checkOut);
        BigDecimal estimatedTotalPrice = priced!=null?priced.total():pricePerNight
                .multiply(BigDecimal.valueOf(nights))
                .setScale(2, RoundingMode.HALF_UP);

        var response = new AvailabilityResponse(
                hotel.getId(),
                hotel.getName(),
                roomType.getId(),
                roomType.getRoomName(),
                roomType.getCapacity(),
                checkIn,
                checkOut,
                nights,
                totalRooms,
                bookedRooms,
                availableRooms,
                isAvailable,
                status,
                pricePerNight,
                estimatedTotalPrice
        );
        response.setPriceBreakdown(priced);
        response.setBlockedRooms(tightest.blocked());
        return response;
    }

    /**
     * Validates stay dates according to the authoritative business rules:
     * - Dates must be non-null.
     * - Check-in cannot be before current date in local date context.
     * - Check-out must be strictly after check-in.
     */
}
