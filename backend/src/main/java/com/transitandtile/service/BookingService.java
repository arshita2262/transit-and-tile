package com.transitandtile.service;

import com.transitandtile.dto.request.BookingCancelRequest;
import com.transitandtile.dto.request.BookingLookupRequest;
import com.transitandtile.dto.request.BookingRequest;
import com.transitandtile.dto.response.BookingResponse;
import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookedTerms;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.entity.Hotel;
import com.transitandtile.entity.RoomType;
import com.transitandtile.exception.BookingConflictException;
import com.transitandtile.exception.BookingNotFoundException;
import com.transitandtile.exception.CancellationWindowClosedException;
import com.transitandtile.exception.ResourceNotFoundException;
import com.transitandtile.exception.RoomNotAvailableException;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.RoomTypeRepository;
import com.transitandtile.stay.PolicyVersion;
import com.transitandtile.pricing.PriceEngine;
import com.transitandtile.pricing.PriceStore;
import com.transitandtile.pricing.QuoteService;
import com.transitandtile.stay.StayStore;
import com.transitandtile.stay.TransitionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * Service for creating bookings.
 *
 * Uses a pessimistic write lock on the ROOM_TYPE row to prevent overbooking.
 * All availability checks, price calculations, and inserts happen inside a single transaction.
 *
 * IMPORTANT: Pessimistic locking is only effective against MySQL/InnoDB in production.
 * H2 integration tests cover the logic path but do NOT prove InnoDB locking semantics.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);
    private static final ZoneId LOCAL_ZONE = ZoneId.of("Asia/Kolkata");
    private static final int MAX_REFERENCE_RETRIES = 5;

    private final RoomTypeRepository roomTypeRepository;
    private final BookingRepository bookingRepository;
    private final BookingReferenceGenerator referenceGenerator;
    private final RoomInventory roomInventory;
    private final CancellationPolicy cancellationPolicy;
    private final StayDateRules dates;
    private final StayStore stays;
    private final TransitionService transitions;
    private final QuoteService quotes;
    private final PriceStore prices;

    // Legacy standalone service tests have no persistent stay store.
    BookingService(RoomTypeRepository roomTypeRepository, BookingRepository bookingRepository,
                   BookingReferenceGenerator referenceGenerator, RoomInventory roomInventory,
                   CancellationPolicy cancellationPolicy, StayDateRules dates) {
        this(roomTypeRepository, bookingRepository, referenceGenerator, roomInventory, cancellationPolicy, dates, null, null, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public BookingService(RoomTypeRepository roomTypeRepository, BookingRepository bookingRepository,
                          BookingReferenceGenerator referenceGenerator, RoomInventory roomInventory,
                          CancellationPolicy cancellationPolicy, StayDateRules dates, StayStore stays, TransitionService transitions,
                          QuoteService quotes, PriceStore prices) {
        this.roomTypeRepository = roomTypeRepository;
        this.bookingRepository = bookingRepository;
        this.referenceGenerator = referenceGenerator;
        this.roomInventory = roomInventory;
        this.cancellationPolicy = cancellationPolicy;
        this.dates = dates;
        this.stays = stays;
        this.transitions = transitions;
        this.quotes = quotes;
        this.prices = prices;
    }

    /**
     * Creates a confirmed booking for one room.
     *
     * Transaction steps (all within a single @Transactional boundary):
     * 1. Validate dates.
     * 2. Acquire pessimistic write lock on ROOM_TYPE row.
     * 3. Recheck availability after acquiring the lock.
     * 4. Calculate nights and total amount using the database price (never client price).
     * 5. Generate a unique booking reference with bounded collision retry.
     * 6. Persist and return the booking DTO.
     *
     * @param request validated booking request DTO
     * @return BookingResponse with backend-authoritative confirmation details
     * @throws com.transitandtile.exception.InvalidDateRangeException if dates are invalid
     * @throws ResourceNotFoundException  if the room type does not exist
     * @throws RoomNotAvailableException  if no rooms are available for the requested dates
     */
    @Transactional
    public BookingResponse createBooking(BookingRequest request) {
        return create(request, null, null, null, null);
    }

    /** A single attempt. A failed flush is never reused by the HTTP booking flow. */
    @Transactional
    public BookingResponse createScopedBooking(BookingRequest request, Long owner, String key, String hash) {
        return create(request, owner, key, hash, null);
    }

    /** The sandbox has already gated the request; this keeps creation under the same category lock as normal stays. */
    @Transactional
    public BookingResponse createScopedBooking(BookingRequest request, Long owner, String key, String hash, java.time.Clock holdClock) {
        return create(request, owner, key, hash, holdClock);
    }

    private BookingResponse create(BookingRequest request, Long owner, String key, String hash, java.time.Clock holdClock) {
        StayDateRules.ordered(request.getCheckIn(), request.getCheckOut());

        // Acquire pessimistic write lock on the room type row.
        // This serializes competing booking requests for the same room type under InnoDB.
        RoomType roomType = roomTypeRepository.findByIdWithLock(request.getRoomTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Room type", request.getRoomTypeId()));

        Hotel hotel = roomType.getHotel();
        dates.validate(request.getCheckIn(), request.getCheckOut(), ZoneId.of(hotel.getHotelZone()));
        if (!hotel.isActive() || !roomType.isActive()) throw new ResourceNotFoundException("Room type", roomType.getId());
        int guests = request.getPartySize() == null ? 1 : request.getPartySize();
        if (guests < 1 || guests > roomType.getCapacity()) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                    "This room category accommodates at most " + roomType.getCapacity() + " guests.");
        }

        // Recheck availability while holding the lock.
        var tightest = roomInventory.tightest(roomType, request.getCheckIn(), request.getCheckOut());
        if (tightest.free() < 1) {
            throw new RoomNotAvailableException("No rooms are available for every night in the selected stay.");
        }

        long nights = ChronoUnit.DAYS.between(request.getCheckIn(), request.getCheckOut());
        BigDecimal pricePerNight = roomType.getPricePerNight().setScale(2, RoundingMode.HALF_UP);
        PriceEngine.Breakdown priced = null;
        if (quotes != null) {
            priced = key == null ? quotes.preview(roomType, request.getCheckIn(), request.getCheckOut())
                    : quotes.validateAccepted(roomType, request.getCheckIn(), request.getCheckOut(), guests, request.getQuoteToken());
        }
        Long acceptedPolicy = request.getCancellationPolicyVersion();
        if ((acceptedPolicy == null && roomType.getCancellationPolicyId() != 1)
                || (acceptedPolicy != null && acceptedPolicy != roomType.getCancellationPolicyId()))
            throw new BookingConflictException("The cancellation terms changed. Review this room again before booking.");

        BigDecimal totalAmount = priced == null ? pricePerNight.multiply(BigDecimal.valueOf(nights)).setScale(2, RoundingMode.HALF_UP)
                : priced.total();

        String normalizedEmail = request.getEmail().trim().toLowerCase(java.util.Locale.ROOT);

        Booking booking;
        if (key == null) {
            booking = persistBookingWithRetry(roomType, request, normalizedEmail, pricePerNight, totalAmount,
                    hotel.getLocation());
        } else {
            booking = draft(roomType, request, normalizedEmail, pricePerNight, totalAmount,
                    referenceGenerator.generate(hotel.getLocation()));
            booking.setAccessMetadata(owner, key, hash);
            if (holdClock != null) {
                var created = holdClock.instant();
                booking.setCreatedAt(LocalDateTime.ofInstant(created, LOCAL_ZONE));
                booking.beginSandboxHold(LocalDateTime.ofInstant(created.plus(com.transitandtile.payment.SandboxPaymentMode.HOLD),
                        java.time.ZoneOffset.UTC));
            }
            booking = bookingRepository.saveAndFlush(booking);
        }

        if (prices != null && priced != null) prices.freeze(booking.getId(),priced);
        if (transitions != null) transitions.confirmed(booking);
        log.info("Booking created");

        return toResponse(booking, hotel, roomType, nights);
    }

    /**
     * Retrieves a booking using booking reference and customer email.
     * Both must match for retrieval (security verification).
     *
     * @param request lookup request containing reference and email
     * @return BookingResponse
     * @throws ResourceNotFoundException if reference or email do not match
     */
    @Transactional(readOnly = true)
    public BookingResponse lookupBooking(BookingLookupRequest request) {
        String normalizedEmail = request.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
        Booking booking = bookingRepository.findByBookingReferenceAndEmailIgnoreCase(
                request.getBookingReference().trim(), normalizedEmail
        ).orElseThrow(BookingNotFoundException::new);

        RoomType roomType = booking.getRoomType();
        Hotel hotel = roomType.getHotel();
        long nights = ChronoUnit.DAYS.between(booking.getCheckIn(), booking.getCheckOut());

        return toResponse(booking, hotel, roomType, nights);
    }

    /**
     * Cancels a confirmed booking after verifying customer email.
     * Updates status to CANCELLED (does not delete row).
     * Releases room inventory for availability calculation.
     *
     * @param reference booking reference code
     * @param request cancel request containing email
     * @return updated BookingResponse
     * @throws BookingNotFoundException if reference/email not found
     * @throws BookingConflictException if booking is already cancelled
     * @throws CancellationWindowClosedException if the 24-hour cancellation deadline has passed
     */
    @Transactional
    public BookingResponse cancelBooking(String reference, BookingCancelRequest request) {
        String normalizedEmail = request.getEmail().trim().toLowerCase(java.util.Locale.ROOT);
        Booking booking = bookingRepository.findForCancellation(
                reference.trim(), normalizedEmail
        ).orElseThrow(BookingNotFoundException::new);

        return cancelAuthorized(booking);
    }

    /** Called from the verified booking transaction, after locking and checking ownership. */
    public BookingResponse cancelAuthorized(Booking booking) {
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            throw new BookingConflictException("Booking is already cancelled.");
        }

        RoomType roomType = booking.getRoomType();
        Hotel hotel = roomType.getHotel();
        OffsetDateTime deadline = savedDeadline(booking, hotel);
        if (deadline == null || !cancellationPolicy.isWithinWindow(deadline)) {
            throw new CancellationWindowClosedException();
        }

        booking.setStatus(BookingStatus.CANCELLED);
        Booking updated = bookingRepository.save(booking);
        long nights = ChronoUnit.DAYS.between(updated.getCheckIn(), updated.getCheckOut());

        log.info("Booking cancelled");
        return toResponse(updated, hotel, roomType, nights);
    }

    /**
     * Persists the booking, retrying on booking-reference collision (DataIntegrityViolationException).
     * Retries are bounded to MAX_REFERENCE_RETRIES to prevent infinite loops.
     */
    private Booking persistBookingWithRetry(RoomType roomType, BookingRequest request,
                                            String normalizedEmail, BigDecimal pricePerNight,
                                            BigDecimal totalAmount, String hotelLocation) {
        for (int attempt = 1; attempt <= MAX_REFERENCE_RETRIES; attempt++) {
            String reference = referenceGenerator.generate(hotelLocation);
            Booking booking = draft(roomType, request, normalizedEmail, pricePerNight, totalAmount, reference);
            try {
                return bookingRepository.saveAndFlush(booking);
            } catch (DataIntegrityViolationException e) {
                if (attempt == MAX_REFERENCE_RETRIES) {
                    log.error("Booking reference collision exhausted {} retries for location '{}'",
                            MAX_REFERENCE_RETRIES, hotelLocation);
                    throw new RoomNotAvailableException(
                            "Could not generate a unique booking reference. Please try again.");
                }
                log.warn("Booking reference retry {}", attempt);
            }
        }
        // Unreachable, but satisfies compiler
        throw new RoomNotAvailableException("Could not generate a unique booking reference. Please try again.");
    }

    /**
     * Maps a Booking entity plus its associated hotel and room to a BookingResponse DTO.
     * Never returns JPA entities to the controller.
     */
    private Booking draft(RoomType roomType, BookingRequest request, String email,
            BigDecimal price, BigDecimal total, String reference) {
        Booking booking = new Booking(roomType, reference, request.getCustomerName().trim(), email, request.getPhone().trim(),
                request.getCheckIn(), request.getCheckOut(), price, total, BookingStatus.CONFIRMED, LocalDateTime.now(LOCAL_ZONE));
        Hotel hotel = roomType.getHotel();
        long policyId = roomType.getCancellationPolicyId();
        PolicyVersion policy = stays == null ? PolicyVersion.STANDARD : stays.policy(policyId);
        ZoneId zone = ZoneId.of(hotel.getHotelZone());
        OffsetDateTime deadline = policyId == 1
                ? cancellationPolicy.deadline(request.getCheckIn(), hotel.getCheckInTime(), zone)
                : policy.deadline(request.getCheckIn(), hotel.getCheckInTime(), zone);
        booking.freezeCancellationPolicy(policy.id());
        booking.captureAgreement(request.getPartySize() == null ? 1 : request.getPartySize(),
                new BookedTerms(hotel.getName(), hotel.getLocation(), roomType.getRoomName(), hotel.getHotelZone(),
                        hotel.getCheckInTime().toString(), hotel.getCheckOutTime().toString(), policy.description(zone),
                        deadline == null ? null : deadline.toString(), roomType.getCapacity(), false));
        return booking;
    }

    public BookingResponse snapshot(Booking booking) {
        RoomType room = booking.getRoomType();
        return toResponse(booking, room.getHotel(), room, ChronoUnit.DAYS.between(booking.getCheckIn(), booking.getCheckOut()));
    }

    private BookingResponse toResponse(Booking booking, Hotel hotel, RoomType roomType, long nights) {
        BookedTerms terms = booking.getBookedTerms();
        BookingResponse response = new BookingResponse(
                booking.getBookingReference(),
                booking.getStatus().name(),
                hotel.getId(),
                terms == null ? hotel.getName() : terms.hotelName(),
                terms == null ? hotel.getLocation() : terms.hotelLocation(),
                roomType.getId(),
                terms == null ? roomType.getRoomName() : terms.roomName(),
                booking.getCustomerName(),
                booking.getEmail(),
                booking.getPhone(),
                booking.getCheckIn(),
                booking.getCheckOut(),
                nights,
                booking.getPricePerNightAtBooking(),
                booking.getTotalAmount(),
                booking.getCreatedAt()
        );
        OffsetDateTime deadline = savedDeadline(booking, hotel);
        response.setCancellationDeadline(deadline);
        response.setCancellable(booking.getStatus() == BookingStatus.CONFIRMED
                && deadline != null && cancellationPolicy.isWithinWindow(deadline));
        response.setCancellationPolicy(terms == null ? CancellationPolicy.descriptionFor(ZoneId.of(hotel.getHotelZone())) : terms.cancellationPolicy());
        response.setStayTerms(booking.getGuestCount(), terms == null ? null : terms.timeZone(),
                terms == null ? null : terms.checkInTime(), terms == null ? null : terms.checkOutTime(),
                terms != null && terms.reconstructed());
        if (prices != null && booking.getId() != null) {
            response.setPriceBreakdown(prices.saved(booking.getId(), (int)nights, booking.getTotalAmount()));
        }
        response.setHoldExpiresAt(booking.getHoldExpiresAt());
        response.setLifecycle(booking.getEventVersion(), booking.getCancellationPolicyId(),
                booking.getCancellationFee(), booking.getCancellationReason(), booking.getCancelledAt());
        return response;
    }

    /**
     * Validates stay dates using the same business rules as AvailabilityService.
     * - Both dates are required.
     * - Check-in cannot be in the past (India/Kolkata date context).
     * - Check-out must be strictly after check-in.
     */
    private OffsetDateTime savedDeadline(Booking booking, Hotel hotel) {
        BookedTerms terms = booking.getBookedTerms();
        return terms == null ? cancellationPolicy.deadline(booking.getCheckIn(), hotel.getCheckInTime(), ZoneId.of(hotel.getHotelZone()))
                : terms.cancellationDeadline() == null ? null : OffsetDateTime.parse(terms.cancellationDeadline());
    }

}
