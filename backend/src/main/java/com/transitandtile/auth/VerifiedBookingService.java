package com.transitandtile.auth;

import com.transitandtile.dto.request.BookingRequest;
import com.transitandtile.dto.response.BookingResponse;
import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.exception.BookingNotFoundException;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.service.BookingService;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class VerifiedBookingService {
    record Result(BookingResponse booking, boolean created, Instant guestGrantUntil) {}
    record Stay(String bookingReference, String hotelName, String roomName, LocalDate checkIn, LocalDate checkOut,
                String status, java.math.BigDecimal totalAmount) {}
    record History(List<Stay> items, int page, int totalPages, long totalItems) {}

    private final BookingRepository repository;
    private final BookingService core;
    private final Clock clock;
    private final com.transitandtile.pricing.QuoteService quotes;
    private final com.transitandtile.stay.TransitionService transitions;
    private final com.transitandtile.stay.StayStore stays;
    private final TransactionTemplate attempts;
    private final com.transitandtile.payment.SandboxPaymentMode paymentMode;
    VerifiedBookingService(BookingRepository repository, BookingService core, Clock clock,
            PlatformTransactionManager manager, com.transitandtile.stay.TransitionService transitions,
            com.transitandtile.stay.StayStore stays, com.transitandtile.pricing.QuoteService quotes,
            com.transitandtile.payment.SandboxPaymentMode paymentMode) {
        this.repository = repository;
        this.core = core;
        this.clock = clock;
        this.transitions = transitions;
        this.stays = stays;
        this.quotes = quotes;
        this.paymentMode = paymentMode;
        attempts = new TransactionTemplate(manager);
        attempts.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        attempts.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    Result create(BookingRequest request, AccountService.Actor actor, String session, String idempotencyKey) {
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{16,80}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid Idempotency-Key header is required.");
        String actorScope = actor != null ? "user:" + actor.id() : "guest:" + session;
        String token = GuestCodeCrypto.hash(actorScope + ":" + idempotencyKey);
        String body = requestDigest(request);
        for (int retry=0; retry<3; retry++) {
            try {
                return attempts.execute(status -> {
                    var replay = repository.findByRequestKey(token).orElse(null);
                    if (replay != null) return replay(replay, body, actor);
                    var booked = paymentMode.startNewHold()
                            ? core.createScopedBooking(request, actor == null ? null : actor.id(), token, body, clock)
                            : core.createScopedBooking(request, actor == null ? null : actor.id(), token, body);
                    return new Result(booked, true, actor == null ? guestExpiry(booked.getCreatedAt()) : null);
                });
            } catch (DataIntegrityViolationException violation) {
                if (constraint(violation, "uk_booking_request_key")) {
                    var replay = attempts.execute(status -> repository.findByRequestKey(token)
                            .map(found -> replay(found, body, actor)).orElse(null));
                    if (replay != null) return replay;
                }
                if (!constraint(violation, "booking_reference"))
                    throw violation;
            } catch (com.transitandtile.exception.RoomNotAvailableException soldOut) {
                // A parallel request for the same intent may have taken the last room.
                var replay = attempts.execute(status -> repository.findByRequestKey(token)
                        .map(found -> replay(found, body, actor)).orElse(null));
                if (replay != null) return replay;
                throw soldOut;
            }
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not finalize the booking. Retry.");
    }

    @Transactional(readOnly=true)
    BookingResponse read(String reference, AccountService.Actor actor, String guestReference) {
        var booking = repository.findByBookingReference(reference).orElseThrow(BookingNotFoundException::new);
        authorize(booking, actor, guestReference);
        return withTimeline(booking);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    BookingResponse cancel(String reference, AccountService.Actor actor, String guestReference, boolean freshGuestProof,
                           String internalSession, String changeKey, Integer version, java.math.BigDecimal acceptedFee) {
        var caller = actor == null || reference.equals(guestReference) ? com.transitandtile.stay.TransitionService.Actor.guest(internalSession)
                : com.transitandtile.stay.TransitionService.Actor.customer(actor.id());
        var booking = transitions.apply(reference, caller,
                new com.transitandtile.stay.TransitionService.Change(com.transitandtile.stay.StayRules.Action.CANCEL,
                        version, null, null, acceptedFee), changeKey, freshGuestProof,
                b -> authorize(b, actor, guestReference));
        return withTimeline(booking.booking());
    }

    private BookingResponse withTimeline(Booking booking) {
        var response = core.snapshot(booking);
        response.setTimeline(stays.timeline(booking.getId()));
        return response;
    }

    @Transactional(readOnly=true)
    History history(AccountService.Actor actor, String bucket, int page, int size) {
        if (!List.of("all", "upcoming", "past", "cancelled", "checkout", "postcards").contains(bucket)
                || page < 0 || page > 10_000 || size < 1 || size > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid booking-history filters.");
        }
        var today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Kolkata")));
        var result = repository.findOwnerHistory(actor.id(), bucket, today, BookingStatus.CONFIRMED,
                BookingStatus.CANCELLED, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "checkIn", "id")));
        return new History(result.getContent().stream().map(b ->
                new Stay(b.getBookingReference(),
                        b.getBookedTerms() == null ? b.getRoomType().getHotel().getName() : b.getBookedTerms().hotelName(),
                        b.getBookedTerms() == null ? b.getRoomType().getRoomName() : b.getBookedTerms().roomName(),
                        b.getCheckIn(), b.getCheckOut(), b.getStatus().name(), b.getTotalAmount())).toList(),
                result.getNumber(), result.getTotalPages(), result.getTotalElements());
    }

    private Result replay(Booking existing, String digest, AccountService.Actor actor) {
        if (!Objects.equals(existing.getOwnerId(), actor != null ? actor.id() : null))
            throw new BookingNotFoundException();
        if (!digest.equals(existing.getRequestHash()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This submission already used different details.");
        Instant expires = actor == null ? guestExpiry(existing.getCreatedAt()) : null;
        if (expires != null && !clock.instant().isBefore(expires)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This reservation already exists. Verify the booking email to reopen it.");
        }
        return new Result(core.snapshot(existing), false, expires);
    }

    private static Instant guestExpiry(java.time.LocalDateTime savedAt) {
        return savedAt.atZone(ZoneId.of("Asia/Kolkata")).toInstant().plusSeconds(30 * 60L);
    }

    private static boolean constraint(Throwable error, String name) {
        for (Throwable e=error; e!=null; e=e.getCause()) {
            if (e instanceof ConstraintViolationException invalid && invalid.getConstraintName()!=null) {
                String constraint = invalid.getConstraintName().replace("\"", "").replace("`", "").toLowerCase(Locale.ROOT);
                return constraint.equals(name) || constraint.endsWith("." + name);
            }
        }
        return false;
    }

    static void authorize(Booking booking, AccountService.Actor actor, String guestReference) {
        if (booking.getOwnerId() != null) {
            if (actor != null && booking.getOwnerId().equals(actor.id())) return;
        } else if (booking.getBookingReference().equals(guestReference)) return;
        throw new BookingNotFoundException();
    }

    private String requestDigest(BookingRequest request) {
        try {
            var buffer = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(buffer)) {
                out.writeLong(request.getRoomTypeId());
                out.writeUTF(request.getCustomerName().trim());
                out.writeUTF(AccountService.normalize(request.getEmail()));
                out.writeUTF(request.getPhone().trim());
                out.writeUTF(request.getCheckIn().toString());
                out.writeUTF(request.getCheckOut().toString());
                // An omitted value preserves the exact Phase 1 digest for legacy booking retries.
                if (request.getPartySize() != null && request.getPartySize() != 1) out.writeInt(request.getPartySize());
                if (request.getCancellationPolicyVersion() != null && request.getCancellationPolicyVersion() != 1) {
                    out.writeUTF("policy-version");
                    out.writeLong(request.getCancellationPolicyVersion());
                }
                String quote = quotes.intentFingerprint(request.getQuoteToken());
                if (quote != null) {
                    out.writeUTF("agreed-price");
                    out.writeUTF(quote);
                }
            }
            return GuestCodeCrypto.hash(java.util.Base64.getEncoder().encodeToString(buffer.toByteArray()));
        } catch (IOException e) {
            throw new IllegalStateException("Could not prepare reservation intent.", e);
        }
    }
}
