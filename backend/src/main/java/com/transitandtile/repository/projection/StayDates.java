package com.transitandtile.repository.projection;

import java.time.LocalDate;

/** The date interval of a reservation, without loading guest or billing details. */
public record StayDates(LocalDate checkIn, LocalDate checkOut) {
}
