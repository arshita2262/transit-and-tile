package com.transitandtile.service;

import com.transitandtile.exception.InvalidDateRangeException;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StayDateRulesTest {
    @Test void propertyLocalMidnightDeterminesWhetherArrivalIsAlreadyPast() {
        var sameInstant = Clock.fixed(Instant.parse("2026-12-18T20:00:00Z"), ZoneOffset.UTC);
        var arrival = LocalDate.parse("2026-12-18");
        var dates = new StayDateRules(sameInstant);
        assertThrows(InvalidDateRangeException.class,
                () -> dates.validate(arrival, arrival.plusDays(1), ZoneId.of("Asia/Kolkata")));
        assertDoesNotThrow(() -> dates.validate(arrival, arrival.plusDays(1), ZoneId.of("UTC")));
    }
}
