package com.transitandtile.stay;

import com.transitandtile.admin.AuditWriter;
import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import com.transitandtile.exception.BookingNotFoundException;
import com.transitandtile.exception.ResourceNotFoundException;
import com.transitandtile.repository.BookingRepository;
import com.transitandtile.repository.RoomTypeRepository;
import java.time.*;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Service
class StayDeskService {
    record Row(String bookingReference, String guestName, String hotelName, String roomName, String zone,
               LocalDate checkIn, LocalDate checkOut, BookingStatus status, int version,
               String agreedCheckInTime, String agreedCheckOutTime, List<StayRules.Action> allowedActions) {}
    record Queue(List<Row> items, int page, int totalPages) {}
    record Detail(Row booking, List<BookingStatusHistory> timeline, BookingStatusHistory appliedTransition) {}
    record PolicyList(List<PolicyVersion> items, Long nextBefore) {}
    record RoomPolicy(long roomId, long version, PolicyVersion policy) {}

    private final BookingRepository bookings;
    private final RoomTypeRepository rooms;
    private final TransitionService transitions;
    private final StayStore store;
    private final AuditWriter audit;
    private final Clock clock;

    StayDeskService(BookingRepository bookings, RoomTypeRepository rooms, TransitionService transitions,
                    StayStore store, AuditWriter audit, Clock clock) {
        this.bookings = bookings; this.rooms = rooms; this.transitions = transitions;
        this.store = store; this.audit = audit; this.clock = clock;
    }

    @Transactional(readOnly=true)
    Queue queue(LocalDate date, Long hotel, String reference, int page, int size) {
        if (date == null || (hotel != null && hotel <= 0) || page < 0 || page > 10_000 || size < 1 || size > 50)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a stay date and valid page.");
        String ref = reference == null || reference.isBlank() ? null : reference(reference);
        var found = bookings.findDeskStays(date, hotel, ref, PageRequest.of(page, size, Sort.by("checkIn", "id")));
        return new Queue(found.getContent().stream().map(this::row).toList(), found.getNumber(), found.getTotalPages());
    }

    @Transactional(readOnly=true)
    Detail detail(String reference) {
        return details(bookings.findByBookingReference(reference(reference)).orElseThrow(BookingNotFoundException::new));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    Detail transition(String reference, long staff, TransitionService.Change form, String changeKey) {
        var result = transitions.apply(reference(reference), TransitionService.Actor.staff(staff),
                form, changeKey, true, booking -> {});
        return new Detail(row(result.booking()),store.timeline(result.booking().getId()),result.receipt());
    }

    @Transactional(readOnly=true)
    PolicyList policies(Long before) {
        var all = store.policies(before);
        var page = all.size() > 50 ? List.copyOf(all.subList(0, 50)) : all;
        return new PolicyList(page, all.size() > 50 ? page.get(49).id() : null);
    }

    @Transactional
    PolicyVersion publish(long staff, String name, PolicyVersion.Kind kind, Integer notice, Long previous, String reason) {
        transitions.requireStaffWrites();
        if (kind == PolicyVersion.Kind.FREE_UNTIL && (notice == null || notice < 1 || notice > 720)
                || kind == PolicyVersion.Kind.NO_CANCELLATION && notice != null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Free cancellation needs 1–720 hours' notice. A no-cancellation policy has no deadline.");
        var policy = store.publish(name, kind, notice, previous, staff, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
        audit.write(staff, "PUBLISH_CANCELLATION_POLICY", "POLICY", Long.toString(policy.id()), null, policy, reason);
        return policy;
    }

    @Transactional(readOnly=true)
    RoomPolicy roomPolicy(long id) {
        var room = rooms.findById(id).orElseThrow(() -> new ResourceNotFoundException("Room category", id));
        return new RoomPolicy(id, room.getVersion(), store.policy(room.getCancellationPolicyId()));
    }

    @Transactional(isolation=Isolation.READ_COMMITTED)
    RoomPolicy assign(long staff, long id, long version, long policyId, String reason) {
        transitions.requireStaffWrites();
        var room = rooms.findByIdWithLock(id).orElseThrow(() -> new ResourceNotFoundException("Room category", id));
        if (room.getVersion() != version)
            throw new org.springframework.orm.ObjectOptimisticLockingFailureException("Room category", id);
        var policy = store.policy(policyId);
        long previous = room.getCancellationPolicyId();
        if (previous == policyId) return new RoomPolicy(id, version, policy);
        room.setCancellationPolicyId(policyId);
        rooms.saveAndFlush(room);
        audit.write(staff, "ASSIGN_CANCELLATION_POLICY", "ROOM", Long.toString(id),
                Map.of("policyVersion", previous), Map.of("policyVersion", policyId), reason);
        return new RoomPolicy(id, room.getVersion(), policy);
    }

    private Detail details(Booking booking) { return new Detail(row(booking), store.timeline(booking.getId()), null); }

    private Row row(Booking booking) {
        var terms = booking.getBookedTerms();
        var room = booking.getRoomType();
        var hotel = room.getHotel();
        return new Row(booking.getBookingReference(), booking.getCustomerName(), terms == null ? hotel.getName() : terms.hotelName(),
                terms == null ? room.getRoomName() : terms.roomName(), StayRules.zone(booking).getId(), booking.getCheckIn(),
                booking.getCheckOut(), booking.getStatus(), booking.getEventVersion(),
                terms == null ? hotel.getCheckInTime().toString() : terms.checkInTime(),
                terms == null ? hotel.getCheckOutTime().toString() : terms.checkOutTime(), transitions.actions(booking,true));
    }

    private static String reference(String input) {
        String result = input.strip().toUpperCase(Locale.ROOT);
        if (!result.matches("TT-[A-Z0-9]+-[A-Z0-9]+") || result.length() > 30)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid booking reference.");
        return result;
    }
}
