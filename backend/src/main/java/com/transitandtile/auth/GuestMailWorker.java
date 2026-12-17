package com.transitandtile.auth;

import java.time.*;
import java.util.Arrays;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Configuration
@EnableScheduling
class GuestMailSchedule {}

@Component
class GuestMailWorker {
    private record Job(long id, String challengeId, String reference, String email, byte[] envelope,
                       int attempts, LocalDateTime expiry, LocalDateTime consumed) {}
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(GuestMailWorker.class);
    private final JdbcTemplate jdbc;
    private final JavaMailSender sender;
    private final GuestCodeCrypto crypto;
    private final Clock clock;
    private final boolean enabled;
    private final String from;

    GuestMailWorker(JdbcTemplate jdbc, JavaMailSender sender, GuestCodeCrypto crypto, Clock clock,
                    @Value("${transit.mail-enabled:false}") boolean enabled, @Value("${transit.mail-from}") String from) {
        this.jdbc = jdbc;
        this.sender = sender;
        this.crypto = crypto;
        this.clock = clock;
        this.enabled = enabled;
        this.from = from;
    }

    @Scheduled(initialDelay=1500, fixedDelay=2000)
    void deliver() {
        if (!enabled) return;
        LocalDateTime now = now();
        var jobs = jdbc.query("""
                SELECT o.challenge_id, g.public_id, b.booking_reference, b.email, o.envelope,
                       o.attempts, g.expires_at, g.used_at
                FROM guest_mail_outbox o JOIN guest_challenge g ON g.challenge_id=o.challenge_id
                JOIN booking b ON b.booking_id=g.booking_id
                WHERE o.state IN ('QUEUED','SENDING') AND o.next_attempt_at <= ?
                ORDER BY o.next_attempt_at LIMIT 10
                """, (rs, n) -> new Job(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBytes(5), rs.getInt(6), rs.getObject(7, LocalDateTime.class),
                rs.getObject(8, LocalDateTime.class)), now);
        for (var job : jobs) {
            LocalDateTime claimTime = now();
            if (jdbc.update("""
                    UPDATE guest_mail_outbox SET state='SENDING', attempts=attempts+1, next_attempt_at=?
                    WHERE challenge_id=? AND state IN ('QUEUED','SENDING') AND next_attempt_at <= ?
                    """, claimTime.plusSeconds(60), job.id(), claimTime) != 1) continue;
            if (!job.expiry().isAfter(claimTime) || job.consumed()!=null || job.envelope()==null) {
                finish(job.id(), "EXPIRED");
                continue;
            }
            try {
                var message = new SimpleMailMessage();
                message.setFrom(from);
                message.setTo(job.email());
                message.setSubject("Your Transit & Tile verification code");
                message.setText("Use this code to verify your booking " + job.reference() + ": "
                        + crypto.decrypt(job.challengeId(), job.envelope())
                        + "\nIt expires 10 minutes after you requested it. If you did not request it, ignore this message.");
                sender.send(message);
                finish(job.id(), "SENT");
            } catch (RuntimeException failure) {
                log.warn("Verification delivery did not complete ({}).", failure.getClass().getSimpleName());
                if (job.attempts() >= 2) finish(job.id(), "FAILED");
                else jdbc.update("UPDATE guest_mail_outbox SET state='QUEUED', next_attempt_at=? WHERE challenge_id=?",
                        now().plusSeconds(job.attempts() == 0 ? 15 : 60), job.id());
            } finally {
                if (job.envelope()!=null) Arrays.fill(job.envelope(), (byte) 0);
            }
        }
    }

    @Scheduled(initialDelay=60_000, fixedDelay=3_600_000)
    void prune() {
        var cutoff = now().minusDays(2);
        jdbc.update("""
                DELETE FROM guest_mail_outbox WHERE challenge_id IN
                (SELECT challenge_id FROM guest_challenge WHERE expires_at < ?)
                """, cutoff);
        jdbc.update("DELETE FROM guest_challenge WHERE expires_at < ?", cutoff);
    }

    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC); }
    private void finish(long id, String status) {
        jdbc.update("UPDATE guest_mail_outbox SET state=?, envelope=NULL WHERE challenge_id=?", status, id);
    }
}
