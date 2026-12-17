package com.transitandtile.entity;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The agreement shown to the guest. Never updated by a catalog edit. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record BookedTerms(String hotelName, String hotelLocation, String roomName,
        String timeZone, String checkInTime, String checkOutTime, String cancellationPolicy,
        String cancellationDeadline, Integer roomCapacity, boolean reconstructed) {
    // Captured at the migration boundary so a future policy wording change cannot rewrite old history.
    public static final String LEGACY_24_HOUR_POLICY =
        "Cancel at least 24 hours before the hotel's check-in time (IST) at no charge. "
        + "Online cancellation is unavailable after that deadline. No payment is collected in this demo.";
}
