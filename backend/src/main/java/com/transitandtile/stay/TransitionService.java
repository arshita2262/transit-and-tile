package com.transitandtile.stay;

import com.transitandtile.admin.AuditWriter;
import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.exception.BookingNotFoundException;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.RoomTypeRepository;
import com.transitandtile.service.CancellationPolicy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Category lock first, booking lock second. Booking, history and privileged audit commit together. */
@Service
public class TransitionService {
    public record Actor(String kind, Long id, String sessionKey) {
        public static Actor staff(long id) { return new Actor("STAFF", id, null); }
        public static Actor customer(long id) { return new Actor("CUSTOMER", id, null); }
        public static Actor guest(String session) { return new Actor("GUEST", null, session); }
        String scope() { return kind + ":" + (id == null ? sessionKey : id); }
    }

    public record Outcome(Booking booking, BookingStatusHistory receipt) {}

    public record Change(StayRules.Action action, Integer version, String reason, Boolean guestVerified, BigDecimal acceptedFee) {}
    public record ConflictData(int status, String code, String message, BookingStatus currentStatus,
                               int version, List<StayRules.Action> allowedActions) {}

    public static final class Conflict extends RuntimeException {
        private final ConflictData data;
        Conflict(ConflictData data) { super(data.message()); this.data = data; }
        public ConflictData data() { return data; }
    }

    private final Clock clock;
    private final Duration grace;
    private final boolean staffWrites;
    private final BookingRepository bookings;
    private final RoomTypeRepository rooms;
    private final StayStore store;
    private final AuditWriter audit;
    private final CancellationPolicy cancellation;
    private final com.transitandtile.payment.RefundService refunds;

    TransitionService(Clock clock, BookingRepository bookings, RoomTypeRepository rooms,
                      StayStore store, AuditWriter audit, CancellationPolicy cancellation, com.transitandtile.payment.RefundService refunds,
                      @Value("${transit.stay.arrival-grace-hours:6}") long graceHours,
                      @Value("${transit.stay.staff-writes:true}") boolean staffWrites) {
        if (graceHours < 1 || graceHours > 24) throw new IllegalArgumentException("Arrival grace must be 1–24 hours.");
        this.clock = clock; this.bookings = bookings; this.rooms = rooms; this.store = store;
        this.audit = audit; this.cancellation = cancellation; this.staffWrites = staffWrites; this.refunds = refunds;
        this.grace = Duration.ofHours(graceHours);
    }

    public void requireStaffWrites() {
        if (!staffWrites) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Staff stay changes are paused.");
    }

    public List<StayRules.Action> actions(Booking booking, boolean staff) {
        return staff && !staffWrites ? List.of() : StayRules.allowed(booking, cancellation, clock.instant(), grace, staff);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public void confirmed(Booking booking) {
        store.append(booking, null, booking.getOwnerId() == null ? "GUEST" : "CUSTOMER",
                booking.getOwnerId(), booking.getStatus() == BookingStatus.PENDING ? "hold-start" : "confirmation",
                null, clock.instant(), null);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public Outcome apply(String reference, Actor actor, Change change, String suppliedKey, boolean freshProof,
                         Consumer<Booking> verifyScope) {
        boolean staff = actor.kind.equals("STAFF");
        if (staff) requireStaffWrites();
        if (change == null || change.action == null || (!staff && change.action != StayRules.Action.CANCEL))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a permitted booking action.");
        String reason = change.reason == null ? "" : change.reason.strip();
        if (reason.length() > 300 || (staff && (reason.isBlank() || change.version == null)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Staff changes need a reason (1–300 characters) and the current version.");
        if (change.acceptedFee != null && change.acceptedFee.signum() != 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This demo cannot accept a payment or cancellation fee.");
        if ((staff || suppliedKey != null) && (suppliedKey == null || !suppliedKey.matches("[A-Za-z0-9_-]{16,80}")))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid Idempotency-Key is required for this change.");

        long category = bookings.findCategoryId(reference).orElseThrow(BookingNotFoundException::new);
        rooms.findByIdWithLock(category).orElseThrow(BookingNotFoundException::new);
        Booking booking = bookings.findByReferenceWithLock(reference).orElseThrow(BookingNotFoundException::new);
        verifyScope.accept(booking);

        String key = suppliedKey == null ? UUID.randomUUID().toString() : hash(actor.scope() + ":" + suppliedKey);
        String digest = hash(change.action + "|" + change.version + "|" + Boolean.TRUE.equals(change.guestVerified) + "|" + reason);
        if (suppliedKey != null) {
            var replay = store.replay(booking.getId(), key);
            if (replay != null) {
                if (!digest.equals(replay.digest()))
                    throw conflict(booking, staff, "BOOKING_STATE_CONFLICT", "This change key was used for a different request.");
                return new Outcome(booking, replay.receipt());
            }
        }
        if (!staff && booking.getOwnerId() == null && !freshProof)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Verify a new code before cancelling.");
        if (change.version != null && change.version != booking.getEventVersion())
            throw conflict(booking, staff, "BOOKING_STATE_CONFLICT", "This booking changed. Review the newly allowed actions.");
        if (change.action == StayRules.Action.CHECK_IN && !Boolean.TRUE.equals(change.guestVerified))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Verify the arriving guest before checking them in.");

        Instant now = clock.instant();
        var permitted = StayRules.allowed(booking, cancellation, now, grace, staff);
        var previous = booking.getStatus();
        if (!permitted.contains(change.action)) {
            String code = change.action == StayRules.Action.CANCEL && previous == BookingStatus.CONFIRMED
                    ? "CANCELLATION_WINDOW_CLOSED" : "BOOKING_STATE_CONFLICT";
            String message = code.equals("CANCELLATION_WINDOW_CLOSED") ? "The cancellation policy for this booking no longer allows cancellation."
                    : "This action is not allowed for the booking’s current status or time.";
            throw conflict(booking, staff, code, message);
        }
        var next = switch (change.action) {
            case CHECK_IN -> BookingStatus.CHECKED_IN;
            case CHECK_OUT -> BookingStatus.CHECKED_OUT;
            case NO_SHOW -> BookingStatus.NO_SHOW;
            case CANCEL -> BookingStatus.CANCELLED;
        };
        Instant recordedAt = now.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        booking.recordTransition(next, LocalDateTime.ofInstant(recordedAt, ZoneOffset.UTC),
                StayRules.stockEnd(booking, change.action, now), actor.kind);
        store.append(booking, previous, actor.kind, actor.id, key, digest, recordedAt, staff ? reason : "Traveller requested cancellation.");
        if (next == BookingStatus.CANCELLED && booking.getHoldExpiresAt()!=null) refunds.cancelled(booking,recordedAt);
        if (staff) audit.write(actor.id, "STAY_" + change.action, "BOOKING", Long.toString(booking.getId()),
                Map.of("status", previous, "version", booking.getEventVersion()-1),
                Map.of("status", next, "version", booking.getEventVersion()), reason);
        return new Outcome(booking, new BookingStatusHistory(previous, next, booking.getEventVersion(),
                actor.kind, recordedAt, booking.getInventoryEnd()));
    }

    private Conflict conflict(Booking booking, boolean staff, String code, String message) {
        return new Conflict(new ConflictData(409, code, message, booking.getStatus(), booking.getEventVersion(), actions(booking, staff)));
    }

    private static String hash(String source) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
