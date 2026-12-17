package com.transitandtile.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * JPA entity representing the BOOKING domain table.
 * Includes price_per_night_at_booking for historical price preservation.
 */
@Entity
@Table(name = "booking", indexes = {
    @Index(name = "idx_booking_reference", columnList = "booking_reference", unique = true),
    @Index(name = "idx_booking_availability", columnList = "room_type_id, status, check_in, check_out"),
    @Index(name = "idx_booking_email", columnList = "email")
})
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "booking_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_type_id", nullable = false)
    private RoomType roomType;

    @Column(name = "booking_reference", nullable = false, unique = true, length = 30)
    private String bookingReference;

    @Column(name = "customer_name", nullable = false, length = 120)
    private String customerName;

    @Column(name = "email", nullable = false, length = 254)
    private String email;

    @Column(name = "phone", nullable = false, length = 25)
    private String phone;

    @Column(name = "check_in", nullable = false)
    private LocalDate checkIn;

    @Column(name = "check_out", nullable = false)
    private LocalDate checkOut;

    @Column(name = "price_per_night_at_booking", nullable = false, precision = 14, scale = 2)
    private BigDecimal pricePerNightAtBooking;

    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private BookingStatus status;

    @Column(name = "cancellation_policy_id", nullable = false, updatable = false)
    private long cancellationPolicyId = 1;
    @Column(name = "event_version", nullable = false)
    private int eventVersion;
    @Column(name = "inventory_end")
    private LocalDate inventoryEnd;
    @Column(name = "arrived_at")
    private LocalDateTime arrivedAt;
    @Column(name = "departed_at")
    private LocalDateTime departedAt;
    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;
    @Column(name = "cancellation_reason", length = 40)
    private String cancellationReason;
    @Column(name = "cancellation_fee", precision = 14, scale = 2)
    private BigDecimal cancellationFee;

    public long getCancellationPolicyId() { return cancellationPolicyId; }
    public void freezeCancellationPolicy(long id) { this.cancellationPolicyId = id; }
    public int getEventVersion() { return eventVersion; }
    public LocalDate getInventoryEnd() { return inventoryEnd; }
    public LocalDateTime getArrivedAt() { return arrivedAt; }
    public LocalDateTime getDepartedAt() { return departedAt; }
    public LocalDateTime getCancelledAt() { return cancelledAt; }
    public String getCancellationReason() { return cancellationReason; }
    public BigDecimal getCancellationFee() { return cancellationFee; }

    /** The transition service calls this only while holding the category and booking write locks. */
    public void recordTransition(BookingStatus next, LocalDateTime nowUtc, LocalDate releaseFrom, String cancellationSource) {
        eventVersion++;
        status = next;
        inventoryEnd = releaseFrom;
        if (next == BookingStatus.CHECKED_IN) arrivedAt = nowUtc;
        if (next == BookingStatus.CHECKED_OUT) departedAt = nowUtc;
        if (next == BookingStatus.CANCELLED) {
            cancelledAt = nowUtc;
            cancellationReason = cancellationSource;
            cancellationFee = BigDecimal.ZERO;
        }
    }

    @Column(name = "hold_expires_at", updatable = false)
    private LocalDateTime holdExpiresAt;
    public LocalDateTime getHoldExpiresAt() { return holdExpiresAt; }
    public void beginSandboxHold(LocalDateTime expiresAtUtc) {
        if (id != null || holdExpiresAt != null || expiresAtUtc == null) throw new IllegalStateException("The hold already exists.");
        status = BookingStatus.PENDING;
        holdExpiresAt = expiresAtUtc;
    }

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "user_id")
    private Long ownerId;

    @Column(name = "request_key", length = 64)
    private String requestKey;

    @Column(name = "request_hash", length = 64)
    private String requestHash;

    public Long getOwnerId() { return ownerId; }
    public String getRequestHash() { return requestHash; }

    public void setAccessMetadata(Long owner, String key, String digest) {
        this.ownerId = owner;
        this.requestKey = key;
        this.requestHash = digest;
    }

    @Column(name = "guest_count")
    private Integer guestCount;
    @Convert(converter = BookedTermsConverter.class)
    @Column(name = "booked_terms", columnDefinition = "TEXT")
    private BookedTerms bookedTerms;

    public Integer getGuestCount() { return guestCount; }
    public BookedTerms getBookedTerms() { return bookedTerms; }

    public void captureAgreement(int guestCount, BookedTerms terms) {
        if (bookedTerms != null) throw new IllegalStateException("Booked terms cannot be updated.");
        this.guestCount = guestCount;
        this.bookedTerms = terms;
    }

    public Booking() {
    }

    public Booking(RoomType roomType, String bookingReference, String customerName,
                   String email, String phone, LocalDate checkIn, LocalDate checkOut,
                   BigDecimal pricePerNightAtBooking, BigDecimal totalAmount,
                   BookingStatus status, LocalDateTime createdAt) {
        this.roomType = roomType;
        this.bookingReference = bookingReference;
        this.customerName = customerName;
        this.email = email;
        this.phone = phone;
        this.checkIn = checkIn;
        this.checkOut = checkOut;
        this.pricePerNightAtBooking = pricePerNightAtBooking;
        this.totalAmount = totalAmount;
        this.status = status;
        this.createdAt = createdAt != null ? createdAt : LocalDateTime.now();
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public RoomType getRoomType() {
        return roomType;
    }

    public void setRoomType(RoomType roomType) {
        this.roomType = roomType;
    }

    public String getBookingReference() {
        return bookingReference;
    }

    public void setBookingReference(String bookingReference) {
        this.bookingReference = bookingReference;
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

    public BigDecimal getPricePerNightAtBooking() {
        return pricePerNightAtBooking;
    }

    public void setPricePerNightAtBooking(BigDecimal pricePerNightAtBooking) {
        this.pricePerNightAtBooking = pricePerNightAtBooking;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public void setStatus(BookingStatus status) {
        this.status = status;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
