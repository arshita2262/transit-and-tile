package com.transitandtile.stay;

import com.transitandtile.entity.Booking;
import com.transitandtile.entity.BookingStatus;
import java.sql.*;
import java.time.*;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
public class StayStore {
    record Replay(String digest, BookingStatusHistory receipt) {}

    private static final String POLICY_COLUMNS =
            "SELECT policy_id, policy_name, policy_kind, notice_hours, supersedes_id FROM cancellation_policy_version";
    private final JdbcTemplate jdbc;
    private final com.transitandtile.notification.NotificationEvents notifications;
    StayStore(JdbcTemplate jdbc,com.transitandtile.notification.NotificationEvents notifications) {
        this.jdbc=jdbc;this.notifications=notifications;
    }

    public PolicyVersion policy(long id) {
        if (id == PolicyVersion.STANDARD.id()) return PolicyVersion.STANDARD;
        return jdbc.query(POLICY_COLUMNS + " WHERE policy_id=?", this::policyRow, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Cancellation policy version not found."));
    }

    List<PolicyVersion> policies(Long before) {
        return jdbc.query(POLICY_COLUMNS + " WHERE policy_id<? ORDER BY policy_id DESC LIMIT 51",
                this::policyRow, before == null ? Long.MAX_VALUE : before);
    }

    private PolicyVersion policyRow(ResultSet rs, int row) throws SQLException {
        return new PolicyVersion(rs.getLong(1), rs.getString(2), PolicyVersion.Kind.valueOf(rs.getString(3)),
                rs.getObject(4, Integer.class), rs.getObject(5, Long.class));
    }

    PolicyVersion publish(String name, PolicyVersion.Kind kind, Integer notice, Long supersedes, long staff, LocalDateTime now) {
        if (supersedes != null) policy(supersedes);
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var sql = connection.prepareStatement("""
                INSERT INTO cancellation_policy_version (policy_name,policy_kind,notice_hours,published_by,published_at,supersedes_id)
                VALUES (?,?,?,?,?,?)
                """, Statement.RETURN_GENERATED_KEYS);
            sql.setString(1, name.strip());
            sql.setString(2, kind.name());
            sql.setObject(3, notice, Types.INTEGER);
            sql.setLong(4, staff);
            sql.setObject(5, now);
            sql.setObject(6, supersedes, Types.BIGINT);
            return sql;
        }, key);
        return new PolicyVersion(key.getKey().longValue(), name.strip(), kind, notice, supersedes);
    }

    public List<BookingStatusHistory> timeline(long booking) {
        return jdbc.query("""
                SELECT from_status,to_status,event_version,actor_kind,event_at,inventory_end
                FROM booking_status_history WHERE booking_id=? ORDER BY event_version
                """, (rs,n) -> event(rs), booking);
    }

    private static BookingStatusHistory event(ResultSet rs) throws SQLException {
        LocalDateTime at = rs.getObject(5, LocalDateTime.class);
        String previous = rs.getString(1);
        return new BookingStatusHistory(previous == null ? null : BookingStatus.valueOf(previous),
                BookingStatus.valueOf(rs.getString(2)), rs.getInt(3), rs.getString(4),
                at == null ? null : at.toInstant(ZoneOffset.UTC), rs.getObject(6, LocalDate.class));
    }

    Replay replay(long booking, String eventKey) {
        return jdbc.query("""
                SELECT from_status,to_status,event_version,actor_kind,event_at,inventory_end,request_digest
                FROM booking_status_history WHERE booking_id=? AND event_key=?
                """, (rs,n) -> new Replay(rs.getString(7), event(rs)), booking, eventKey).stream().findFirst().orElse(null);
    }

    public void append(Booking booking, BookingStatus previous, String actor, Long actorId,
                       String key, String digest, Instant at, String reason) {
        jdbc.update("""
            INSERT INTO booking_status_history
                (booking_id,from_status,to_status,event_version,event_key,request_digest,actor_kind,actor_id,event_at,reason,inventory_end)
            VALUES (?,?,?,?,?,?,?,?,?,?,?)
            """, booking.getId(), previous == null ? null : previous.name(), booking.getStatus().name(),
                booking.getEventVersion(), key, digest, actor, actorId, LocalDateTime.ofInstant(at, ZoneOffset.UTC),
                reason, booking.getInventoryEnd());
        jdbc.update("""
            INSERT INTO stay_notification_intent (booking_id,event_version,notification_type,recorded_at)
            VALUES (?,?,?,?)
            """, booking.getId(), booking.getEventVersion(), booking.getStatus().name(),
                LocalDateTime.ofInstant(at, ZoneOffset.UTC));
        notifications.stay(booking,at);
    }
}
