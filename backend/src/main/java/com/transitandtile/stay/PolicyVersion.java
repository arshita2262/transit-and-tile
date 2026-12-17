package com.transitandtile.stay;

import com.transitandtile.service.CancellationPolicy;
import java.time.*;

public record PolicyVersion(long id, String name, Kind kind, Integer noticeHours, Long supersedesId) {
    public enum Kind { FREE_UNTIL, NO_CANCELLATION }
    public static final PolicyVersion STANDARD = new PolicyVersion(1, "Standard free cancellation", Kind.FREE_UNTIL, 24, null);

    public OffsetDateTime deadline(LocalDate arrival, LocalTime checkIn, ZoneId zone) {
        return kind == Kind.NO_CANCELLATION ? null : ZonedDateTime.of(arrival, checkIn, zone).minusHours(noticeHours).toOffsetDateTime();
    }

    public String description(ZoneId zone) {
        if (id == 1) return CancellationPolicy.descriptionFor(zone);
        if (kind == Kind.NO_CANCELLATION)
            return "This room offer cannot be cancelled after booking. No payment is collected in this demo.";
        return "Cancel at least " + noticeHours + " hours before the property’s check-in time (" + zone
                + ") at no charge. Cancellation is unavailable after that deadline. No payment is collected in this demo.";
    }
}
