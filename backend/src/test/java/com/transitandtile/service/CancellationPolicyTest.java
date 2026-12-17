package com.transitandtile.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CancellationPolicyTest {

    @Test
    void cutoffUsesHotelLocalTimeAndIncludesExactDeadline() {
        Instant cutoff = Instant.parse("2027-01-09T11:00:00Z");
        ZoneId otherTimeZone = ZoneId.of("America/Los_Angeles");
        CancellationPolicy atCutoff = new CancellationPolicy(Clock.fixed(cutoff, otherTimeZone));
        OffsetDateTime deadline = atCutoff.deadline(LocalDate.of(2027, 1, 10), LocalTime.of(16, 30));

        assertEquals(OffsetDateTime.parse("2027-01-09T16:30:00+05:30"), deadline);
        assertTrue(new CancellationPolicy(Clock.fixed(cutoff.minusNanos(1), otherTimeZone))
                .isWithinWindow(deadline));
        assertTrue(atCutoff.isWithinWindow(deadline));
        assertFalse(new CancellationPolicy(Clock.fixed(cutoff.plusNanos(1), otherTimeZone))
                .isWithinWindow(deadline));
    }
}
