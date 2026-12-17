package com.transitandtile.stay;

import com.transitandtile.entity.BookingStatus;
import java.time.Instant;
import java.time.LocalDate;

public record BookingStatusHistory(BookingStatus previous, BookingStatus status, int version, String actor,
                                   Instant at, LocalDate releasedFrom) {}
