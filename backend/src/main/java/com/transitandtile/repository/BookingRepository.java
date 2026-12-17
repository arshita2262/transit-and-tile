package com.transitandtile.repository;

import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.repository.projection.StayDates;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface BookingRepository extends JpaRepository<Booking, Long> {
    @Query("SELECT MAX(b.checkOut) FROM Booking b WHERE b.roomType.id = :roomId AND b.status = :status")
    LocalDate latestStayEnd(@Param("roomId") Long roomId, @Param("status") BookingStatus status);


    /**
     * Find booking by unique reference code.
     */
    Optional<Booking> findByBookingReference(String bookingReference);
    Optional<Booking> findByRequestKey(String requestKey);
    Optional<Booking> findByBookingReferenceAndOwnerIdIsNull(String reference);

    @Query("""
        SELECT b FROM Booking b WHERE b.ownerId = :owner
        AND (:bucket = 'all'
         OR (:bucket = 'cancelled' AND b.status = :cancelled)
         OR (:bucket = 'upcoming' AND b.status = :confirmed AND b.checkOut > :today)
         OR (:bucket = 'past' AND b.status = :confirmed AND b.checkOut <= :today))
        """)
    org.springframework.data.domain.Page<Booking> findOwnerHistory(
        @Param("owner") Long owner, @Param("bucket") String bucket, @Param("today") LocalDate today,
        @Param("confirmed") BookingStatus confirmed, @Param("cancelled") BookingStatus cancelled,
        org.springframework.data.domain.Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.bookingReference = :reference")
    Optional<Booking> findByReferenceWithLock(@Param("reference") String reference);


    /**
     * Find booking by reference and case-insensitive email for secure verification.
     */
    Optional<Booking> findByBookingReferenceAndEmailIgnoreCase(String bookingReference, String email);

    /** Lock the reservation row so two cancellation requests cannot both change its status. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.bookingReference = :reference AND LOWER(b.email) = LOWER(:email)")
    Optional<Booking> findForCancellation(@Param("reference") String reference, @Param("email") String email);

    /**
     * List all bookings for a room category.
     */
    List<Booking> findByRoomTypeId(Long roomTypeId);

    /**
     * Load just the date intervals of matching bookings for the requested room category.
     * Stays overlap when: existing.checkIn < requestedCheckOut AND existing.checkOut > requestedCheckIn.
     */
    @Query("SELECT new com.transitandtile.repository.projection.StayDates(b.checkIn, b.checkOut) " +
           "FROM Booking b WHERE b.roomType.id = :roomTypeId " +
           "AND b.status = :status " +
           "AND b.checkIn < :requestedCheckOut " +
           "AND b.checkOut > :requestedCheckIn")
    List<StayDates> findOverlappingStays(
        @Param("roomTypeId") Long roomTypeId,
        @Param("status") BookingStatus status,
        @Param("requestedCheckIn") LocalDate requestedCheckIn,
        @Param("requestedCheckOut") LocalDate requestedCheckOut
    );
}
