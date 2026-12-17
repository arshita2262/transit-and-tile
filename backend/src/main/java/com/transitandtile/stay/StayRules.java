package com.transitandtile.stay;

import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.service.CancellationPolicy;
import java.time.*;
import java.util.ArrayList;
import java.util.List;

public final class StayRules {
    public enum Action { CHECK_IN, CHECK_OUT, NO_SHOW, CANCEL }
    private StayRules() {}

    public static ZoneId zone(Booking booking) {
        var agreed = booking.getBookedTerms();
        return ZoneId.of(agreed == null ? booking.getRoomType().getHotel().getHotelZone() : agreed.timeZone());
    }

    static Instant arrival(Booking booking) {
        var agreed = booking.getBookedTerms();
        LocalTime time = agreed == null ? booking.getRoomType().getHotel().getCheckInTime() : LocalTime.parse(agreed.checkInTime());
        return booking.getCheckIn().atTime(time).atZone(zone(booking)).toInstant();
    }

    static Instant departure(Booking booking) {
        var agreed = booking.getBookedTerms();
        LocalTime time = agreed == null ? booking.getRoomType().getHotel().getCheckOutTime() : LocalTime.parse(agreed.checkOutTime());
        return booking.getCheckOut().atTime(time).atZone(zone(booking)).toInstant();
    }

    public static OffsetDateTime deadline(Booking booking, CancellationPolicy legacy) {
        var terms = booking.getBookedTerms();
        if (terms == null)
            return legacy.deadline(booking.getCheckIn(), booking.getRoomType().getHotel().getCheckInTime(), zone(booking));
        return terms.cancellationDeadline() == null ? null : OffsetDateTime.parse(terms.cancellationDeadline());
    }

    public static boolean canCancel(Booking booking, CancellationPolicy legacy, Instant now) {
        if (booking.getStatus() != BookingStatus.CONFIRMED) return false;
        var deadline = deadline(booking, legacy);
        return deadline != null && !now.isAfter(deadline.toInstant());
    }

    static List<Action> allowed(Booking booking, CancellationPolicy legacy, Instant now, Duration grace, boolean staff) {
        var actions = new ArrayList<Action>();
        if (canCancel(booking, legacy, now)) actions.add(Action.CANCEL);
        if (!staff) return List.copyOf(actions);
        LocalDate today = now.atZone(zone(booking)).toLocalDate();
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            var opens = arrival(booking);
            var graceEnds = opens.plus(grace);
            if (!now.isBefore(opens) && now.isBefore(departure(booking)))
                actions.add(Action.CHECK_IN);
            if (now.isAfter(graceEnds)) actions.add(Action.NO_SHOW);
        }
        if (booking.getStatus() == BookingStatus.CHECKED_IN && booking.getArrivedAt() != null
                && !now.isBefore(booking.getArrivedAt().toInstant(ZoneOffset.UTC)) && !today.isAfter(booking.getCheckOut()))
            actions.add(Action.CHECK_OUT);
        return List.copyOf(actions);
    }

    static LocalDate stockEnd(Booking booking, Action action, Instant now) {
        if (action == Action.CHECK_IN) return null;
        LocalDate today = now.atZone(zone(booking)).toLocalDate();
        if (today.isBefore(booking.getCheckIn())) return booking.getCheckIn();
        return today.isAfter(booking.getCheckOut()) ? booking.getCheckOut() : today;
    }
}
