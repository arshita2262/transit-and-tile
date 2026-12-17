package com.transitandtile.service;

import com.transitandtile.exception.InvalidDateRangeException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.stereotype.Component;

@Component
public class StayDateRules {
    public static final int MAX_STAY_NIGHTS = 366;
    private final Clock clock;
    public StayDateRules(Clock clock) { this.clock = clock; }

    public static void ordered(LocalDate checkIn, LocalDate checkOut) {
        if (checkIn == null || checkOut == null)
            throw new InvalidDateRangeException("Both check-in and check-out dates are required.");
        if (!checkOut.isAfter(checkIn))
            throw new InvalidDateRangeException("Check-out date must be strictly after check-in date.");
        if (java.time.temporal.ChronoUnit.DAYS.between(checkIn,checkOut)>MAX_STAY_NIGHTS)
            throw new InvalidDateRangeException("Choose a stay of at most "+MAX_STAY_NIGHTS+" nights.");
    }

    public void validate(LocalDate checkIn, LocalDate checkOut, ZoneId hotelZone) {
        ordered(checkIn, checkOut);
        if (checkIn.isBefore(clock.instant().atZone(hotelZone).toLocalDate()))
            throw new InvalidDateRangeException("Check-in date cannot be in the past at the property.");
    }
}
