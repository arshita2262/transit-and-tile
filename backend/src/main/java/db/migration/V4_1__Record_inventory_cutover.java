package db.migration;

import java.sql.*;
import java.time.Instant;
import java.time.ZoneId;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V4_1__Record_inventory_cutover extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 2026121704; }

    @Override public void migrate(Context context) throws SQLException {
        var now = Instant.now();
        try (Statement statement = context.getConnection().createStatement();
             ResultSet rooms = statement.executeQuery("""
                SELECT r.room_type_id, r.total_rooms, h.hotel_zone FROM room_type r
                JOIN hotel h ON r.hotel_id=h.hotel_id ORDER BY r.room_type_id
                """);
             PreparedStatement insert = context.getConnection().prepareStatement("""
                INSERT INTO capacity_period (room_type_id,effective_from,units) VALUES (?,?,?)
                """)) {
            while (rooms.next()) {
                insert.setLong(1, rooms.getLong(1));
                insert.setObject(2, now.atZone(ZoneId.of(rooms.getString(3))).toLocalDate());
                insert.setInt(3, rooms.getInt(2));
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }
}
