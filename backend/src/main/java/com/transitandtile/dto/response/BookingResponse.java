package com.transitandtile.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/**
 * Outbound DTO for POST /api/bookings.
 * Contains backend-authoritative booking confirmation details.
 * Never exposes JPA entities directly.
 */
public class BookingResponse {
    private com.transitandtile.pricing.PriceEngine.Breakdown priceBreakdown;
    public com.transitandtile.pricing.PriceEngine.Breakdown getPriceBreakdown() { return priceBreakdown; }
    public void setPriceBreakdown(com.transitandtile.pricing.PriceEngine.Breakdown value) { priceBreakdown = value; }

    private java.time.Instant holdExpiresAt;
    public java.time.Instant getHoldExpiresAt() { return holdExpiresAt; }
    public void setHoldExpiresAt(LocalDateTime timeUtc) {
        holdExpiresAt = timeUtc == null ? null : timeUtc.toInstant(java.time.ZoneOffset.UTC);
    }

    private int version;
    private long cancellationPolicyVersion = 1;
    private BigDecimal cancellationFee;
    private String cancellationReason;
    private java.time.Instant cancelledAt;
    private java.util.List<String> allowedActions = java.util.List.of();
    private java.util.List<com.transitandtile.stay.BookingStatusHistory> timeline = java.util.List.of();

    public int getVersion() { return version; }
    public long getCancellationPolicyVersion() { return cancellationPolicyVersion; }
    public BigDecimal getCancellationFee() { return cancellationFee; }
    public String getCancellationReason() { return cancellationReason; }
    public java.time.Instant getCancelledAt() { return cancelledAt; }
    public java.util.List<String> getAllowedActions() { return allowedActions; }
    public java.util.List<com.transitandtile.stay.BookingStatusHistory> getTimeline() { return timeline; }
    public void setTimeline(java.util.List<com.transitandtile.stay.BookingStatusHistory> timeline) { this.timeline = timeline; }

    public void setLifecycle(int version, long policyVersion, BigDecimal fee, String reason, LocalDateTime when) {
        this.version = version;
        this.cancellationPolicyVersion = policyVersion;
        this.cancellationFee = fee;
        this.cancellationReason = reason;
        this.cancelledAt = when == null ? null : when.toInstant(java.time.ZoneOffset.UTC);
    }

    private Integer partySize;
    private String propertyTimeZone;
    private String agreedCheckInTime;
    private String agreedCheckOutTime;
    private boolean legacyTermsReconstructed;

    public Integer getPartySize() { return partySize; }
    public String getPropertyTimeZone() { return propertyTimeZone; }
    public String getAgreedCheckInTime() { return agreedCheckInTime; }
    public String getAgreedCheckOutTime() { return agreedCheckOutTime; }
    public boolean isLegacyTermsReconstructed() { return legacyTermsReconstructed; }

    public void setStayTerms(Integer partySize, String timeZone, String checkIn, String checkOut, boolean legacy) {
        this.partySize = partySize;
        this.propertyTimeZone = timeZone;
        this.agreedCheckInTime = checkIn;
        this.agreedCheckOutTime = checkOut;
        this.legacyTermsReconstructed = legacy;
    }


    private String bookingReference;
    private String status;
    private Long hotelId;
    private String hotelName;
    private String hotelLocation;
    private Long roomTypeId;
    private String roomName;
    private String customerName;
    private String email;
    private String phone;
    private LocalDate checkIn;
    private LocalDate checkOut;
    private long nights;
    private BigDecimal pricePerNight;
    private BigDecimal totalAmount;
    private LocalDateTime createdAt;
    private OffsetDateTime cancellationDeadline;
    private boolean cancellable;
    private String cancellationPolicy;

    public BookingResponse() {
    }

    public BookingResponse(String bookingReference, String status,
                           Long hotelId, String hotelName, String hotelLocation,
                           Long roomTypeId, String roomName,
                           String customerName, String email, String phone,
                           LocalDate checkIn, LocalDate checkOut,
                           long nights, BigDecimal pricePerNight,
                           BigDecimal totalAmount, LocalDateTime createdAt) {
        this.bookingReference = bookingReference;
        this.status = status;
        this.hotelId = hotelId;
        this.hotelName = hotelName;
        this.hotelLocation = hotelLocation;
        this.roomTypeId = roomTypeId;
        this.roomName = roomName;
        this.customerName = customerName;
        this.email = email;
        this.phone = phone;
        this.checkIn = checkIn;
        this.checkOut = checkOut;
        this.nights = nights;
        this.pricePerNight = pricePerNight;
        this.totalAmount = totalAmount;
        this.createdAt = createdAt;
    }

    public String getBookingReference() {
        return bookingReference;
    }

    public void setBookingReference(String bookingReference) {
        this.bookingReference = bookingReference;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getHotelId() {
        return hotelId;
    }

    public void setHotelId(Long hotelId) {
        this.hotelId = hotelId;
    }

    public String getHotelName() {
        return hotelName;
    }

    public void setHotelName(String hotelName) {
        this.hotelName = hotelName;
    }

    public String getHotelLocation() {
        return hotelLocation;
    }

    public void setHotelLocation(String hotelLocation) {
        this.hotelLocation = hotelLocation;
    }

    public Long getRoomTypeId() {
        return roomTypeId;
    }

    public void setRoomTypeId(Long roomTypeId) {
        this.roomTypeId = roomTypeId;
    }

    public String getRoomName() {
        return roomName;
    }

    public void setRoomName(String roomName) {
        this.roomName = roomName;
    }

    public String getCustomerName() {
        return customerName;
    }

    public void setCustomerName(String customerName) {
        this.customerName = customerName;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public LocalDate getCheckIn() {
        return checkIn;
    }

    public void setCheckIn(LocalDate checkIn) {
        this.checkIn = checkIn;
    }

    public LocalDate getCheckOut() {
        return checkOut;
    }

    public void setCheckOut(LocalDate checkOut) {
        this.checkOut = checkOut;
    }

    public long getNights() {
        return nights;
    }

    public void setNights(long nights) {
        this.nights = nights;
    }

    public BigDecimal getPricePerNight() {
        return pricePerNight;
    }

    public void setPricePerNight(BigDecimal pricePerNight) {
        this.pricePerNight = pricePerNight;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getCancellationDeadline() {
        return cancellationDeadline;
    }

    public void setCancellationDeadline(OffsetDateTime cancellationDeadline) {
        this.cancellationDeadline = cancellationDeadline;
    }

    public boolean isCancellable() {
        return cancellable;
    }

    public void setCancellable(boolean cancellable) {
        this.cancellable = cancellable;
        this.allowedActions = cancellable ? java.util.List.of("CANCEL") : java.util.List.of();
    }

    public String getCancellationPolicy() {
        return cancellationPolicy;
    }

    public void setCancellationPolicy(String cancellationPolicy) {
        this.cancellationPolicy = cancellationPolicy;
    }
}
