package com.transitandtile.auth;

import com.transitandtile.repository.BookingRepository;
import jakarta.validation.constraints.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GuestChallengeService {
    enum Purpose { ACCESS, CANCEL }
    record Request(@NotBlank @Size(max=30) String reference, @NotBlank @Email @Size(max=254) String email,
                   @NotNull Purpose purpose) {}
    record Proof(@NotNull UUID challengeId, @NotBlank @Pattern(regexp="[0-9]{6}") String code) {}
    record Challenge(String challengeId, Instant expiresAt, int resendSeconds) {}
    record Verified(String reference, Purpose purpose) {}
    private record Attempt(long id, long bookingId, Purpose purpose, String binding,
                           byte[] mac, LocalDateTime expires, int attempts) {}

    private final JdbcTemplate jdbc;
    private final BookingRepository bookings;
    private final GuestCodeCrypto crypto;
    private final Clock clock;
    private final boolean mailAvailable;
    GuestChallengeService(JdbcTemplate jdbc, BookingRepository bookings, GuestCodeCrypto crypto, Clock clock,
                          @Value("${transit.mail-enabled:false}") boolean mail, Environment environment) {
        this.jdbc = jdbc;
        this.bookings = bookings;
        this.crypto = crypto;
        this.clock = clock;
        this.mailAvailable = mail || environment.acceptsProfiles(Profiles.of("ci"));
    }

    @Transactional
    Challenge issue(Request request, String binding) {
        if (!mailAvailable) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Booking verification is temporarily unavailable. Please try again later.");
        String reference = request.reference().strip().toUpperCase(Locale.ROOT);
        String email = AccountService.normalize(request.email());
        String id = UUID.randomUUID().toString();
        Instant expires = clock.instant().plusSeconds(600);
        var response = new Challenge(id, expires, 60);
        // Serialize issuance for this stay across users/instances. Never issue against an account-owned stay.
        var booking = bookings.findByReferenceWithLock(reference).orElse(null);
        if (booking == null || booking.getOwnerId() != null || !email.equalsIgnoreCase(booking.getEmail()))
            return response;
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        Integer recent = jdbc.queryForObject("""
                SELECT COUNT(*) FROM guest_challenge WHERE booking_id = ? AND purpose = ? AND created_at > ?
                """, Integer.class, booking.getId(), request.purpose().name(), now.minusMinutes(1));
        if (recent != null && recent > 0) return response;
        jdbc.update("UPDATE guest_challenge SET used_at = ? WHERE booking_id = ? AND purpose = ? AND used_at IS NULL",
                now, booking.getId(), request.purpose().name());
        String code = crypto.code();
        String sessionBinding = GuestCodeCrypto.hash(binding);
        jdbc.update("""
                    INSERT INTO guest_challenge (booking_id, public_id, purpose, binding_hash, code_mac, expires_at, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, booking.getId(), id, request.purpose().name(), sessionBinding,
                    crypto.digest(id, sessionBinding, code), LocalDateTime.ofInstant(expires, ZoneOffset.UTC), now);
        Long rowId = jdbc.queryForObject("SELECT challenge_id FROM guest_challenge WHERE public_id = ?", Long.class, id);
        jdbc.update("INSERT INTO guest_mail_outbox (challenge_id, envelope, next_attempt_at) VALUES (?, ?, ?)",
                rowId, crypto.encrypt(id, code), now);
        return response;
    }

    @Transactional
    Verified verify(Proof proof, String binding) {
        String id = proof.challengeId().toString();
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var matches = jdbc.query("""
                SELECT g.challenge_id, g.booking_id, g.purpose, g.binding_hash, g.code_mac,
                       g.expires_at, g.attempts FROM guest_challenge g
                WHERE g.public_id = ? AND g.used_at IS NULL FOR UPDATE
                """, (rs, ignored) -> new Attempt(rs.getLong(1), rs.getLong(2), Purpose.valueOf(rs.getString(3)),
                        rs.getString(4), rs.getBytes(5), rs.getObject(6, LocalDateTime.class), rs.getInt(7)), id);
        if (matches.isEmpty()) return null;
        var attempt = matches.get(0);
        String sessionBinding = GuestCodeCrypto.hash(binding);
        if (attempt.attempts() >= 5 || !now.isBefore(attempt.expires()) || !sessionBinding.equals(attempt.binding()))
            return null;
        if (!MessageDigest.isEqual(attempt.mac(), crypto.digest(id, sessionBinding, proof.code()))) {
            jdbc.update("UPDATE guest_challenge SET attempts = attempts + 1 WHERE challenge_id = ?", attempt.id());
            return null;
        }
        jdbc.update("UPDATE guest_challenge SET used_at = ? WHERE challenge_id = ?", now, attempt.id());
        return bookings.findById(attempt.bookingId()).filter(b -> b.getOwnerId() == null)
                .map(b -> new Verified(b.getBookingReference(), attempt.purpose())).orElse(null);
    }
}
