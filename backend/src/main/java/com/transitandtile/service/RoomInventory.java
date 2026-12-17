package com.transitandtile.service;

import com.transitandtile.entity.BookingStatus;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.projection.StayDates;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.NavigableMap;
import java.util.TreeMap;

@Component
public class RoomInventory {

    private final BookingRepository bookingRepository;

    public RoomInventory(BookingRepository bookingRepository) {
        this.bookingRepository = bookingRepository;
    }

    /**
     * Find the greatest number of occupied rooms on any night in the requested stay.
     * Check-in is included and check-out is excluded. Only confirmed bookings use inventory.
     */
    public int peakBookedRooms(Long roomTypeId, LocalDate checkIn, LocalDate checkOut) {
        NavigableMap<LocalDate, Integer> occupancyChanges = new TreeMap<>();
        for (StayDates stay : bookingRepository.findOverlappingStays(
                roomTypeId, BookingStatus.CONFIRMED, checkIn, checkOut)) {
            LocalDate start = stay.checkIn().isBefore(checkIn) ? checkIn : stay.checkIn();
            LocalDate end = stay.checkOut().isAfter(checkOut) ? checkOut : stay.checkOut();
            occupancyChanges.merge(start, 1, Integer::sum);
            occupancyChanges.merge(end, -1, Integer::sum);
        }

        int occupied = 0;
        int peak = 0;
        // Combine arrivals and departures on the same date before measuring that night's occupancy.
        // This also skips dates where occupancy did not change.
        for (int change : occupancyChanges.values()) {
            occupied += change;
            peak = Math.max(peak, occupied);
        }
        return peak;
    }
}
