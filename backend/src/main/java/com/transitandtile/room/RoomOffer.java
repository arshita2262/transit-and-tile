package com.transitandtile.room;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record RoomOffer(long id, String name, String description, int capacity, int totalRooms, String bedConfiguration,
        BigDecimal areaM2, BigDecimal pricePerNight, List<String> amenities, List<Photo> photos,
        boolean partyFits, DatedAvailability availability, String cancellationPolicy, long cancellationPolicyVersion) {
    public record Photo(String url, String alt) {}
    public record DatedAvailability(LocalDate checkIn, LocalDate checkOut, long nights, int availableRooms,
            boolean bookable, BigDecimal estimatedTotalPrice, boolean freeCancellation, OffsetDateTime cancellationDeadline, String timeZone, com.transitandtile.pricing.PriceEngine.Breakdown priceBreakdown, boolean priceUnavailable) {}
}
