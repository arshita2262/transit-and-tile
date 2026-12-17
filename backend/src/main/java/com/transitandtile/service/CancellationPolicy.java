package com.transitandtile.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

@Component
public class CancellationPolicy {

    public static final ZoneId HOTEL_ZONE = ZoneId.of("Asia/Kolkata");
    private static final long NOTICE_HOURS = 24;
    public static final String DESCRIPTION = "Cancel at least " + NOTICE_HOURS
            + " hours before the hotel's check-in time (IST) at no charge. "
            + "Online cancellation is unavailable after that deadline. No payment is collected in this demo.";

    public static String descriptionFor(ZoneId zone) {
        return HOTEL_ZONE.equals(zone) ? DESCRIPTION : DESCRIPTION.replace("(IST)", "(" + zone.getId() + ")");
    }

    private final Clock clock;

    public CancellationPolicy(Clock clock) {
        this.clock = clock;
    }

    public OffsetDateTime deadline(LocalDate checkIn, LocalTime hotelCheckInTime) {
        return deadline(checkIn, hotelCheckInTime, HOTEL_ZONE);
    }

    public OffsetDateTime deadline(LocalDate checkIn, LocalTime hotelCheckInTime, ZoneId zone) {
        return ZonedDateTime.of(checkIn, hotelCheckInTime, zone)
                .minusHours(NOTICE_HOURS)
                .toOffsetDateTime();
    }

    /** A request processed at the exact deadline is still within the cancellation window. */
    public boolean isWithinWindow(OffsetDateTime deadline) {
        return !clock.instant().isAfter(deadline.toInstant());
    }
}
