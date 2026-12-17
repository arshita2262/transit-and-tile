package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.transitandtile.entity.BookedTerms;
import com.transitandtile.entity.BookedTermsConverter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** Expand readers first, preserve previously sold terms, then unlock multiple categories. */
public class V3_1__Preserve_existing_stays_and_enable_room_categories extends BaseJavaMigration {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final BookedTermsConverter TERMS = new BookedTermsConverter();

    @Override
    public Integer getChecksum() {
        return 2026121703;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection c = context.getConnection();
        String engine = c.getMetaData().getDatabaseProductName();
        boolean h2 = "H2".equals(engine);
        if (!h2 && !"MySQL".equalsIgnoreCase(engine)) {
            throw new SQLException("Unsupported Phase 2 migration database: " + engine);
        }
        String roomTable = h2 ? "ROOM_TYPE" : "room_type";
        String catalog = c.getCatalog();
        String schema = h2 ? c.getSchema() : null;
        String single = findLegacyUniqueIndex(c, catalog, schema, roomTable);
        String h2Constraint = h2 ? h2ConstraintName(c, schema, single) : null;

        migrateHotelLists(c);
        preserveStayTerms(c);
        assertCopiedAllStays(c);

        // idx_room_hotel_active and uk_hotel_room_name were added in V3 before the old unique key is removed.
        // Never change child rows, inventory or the original booking columns. H2 retains a unique
        // index shared with an FK, so the disposable H2 migration explicitly rebinds that FK.
        String toDrop = h2 ? h2Constraint : single;
        if (!toDrop.matches("[A-Za-z0-9_]+")) throw new SQLException("Unexpected legacy constraint name.");
        try (Statement write = c.createStatement()) {
            if (h2) write.executeUpdate("ALTER TABLE room_type DROP CONSTRAINT FK_ROOM_TYPE_HOTEL");
            write.executeUpdate("ALTER TABLE room_type DROP " + (h2 ? "CONSTRAINT " : "INDEX ") + toDrop);
            if (h2) write.executeUpdate("ALTER TABLE room_type ADD CONSTRAINT FK_ROOM_TYPE_HOTEL "
                    + "FOREIGN KEY (hotel_id) REFERENCES hotel(hotel_id)");
        }
        try (ResultSet foreign = c.getMetaData().getImportedKeys(catalog, schema, roomTable)) {
            boolean stillLinked = false;
            while (foreign.next()) {
                stillLinked |= "hotel_id".equalsIgnoreCase(foreign.getString("FKCOLUMN_NAME"))
                        && "hotel".equalsIgnoreCase(foreign.getString("PKTABLE_NAME"))
                        && "hotel_id".equalsIgnoreCase(foreign.getString("PKCOLUMN_NAME"));
            }
            if (!stillLinked) throw new SQLException("Room category foreign key failed post-migration validation.");
        }
    }

    private static String findLegacyUniqueIndex(Connection c, String catalog, String schema, String table)
            throws SQLException {
        Map<String, List<String>> uniques = new LinkedHashMap<>();
        boolean replacement = false;
        try (ResultSet rs = c.getMetaData().getIndexInfo(catalog, schema, table, false, false)) {
            while (rs.next()) {
                String name = rs.getString("INDEX_NAME");
                String column = rs.getString("COLUMN_NAME");
                if (name == null || column == null) continue;
                if (name.equalsIgnoreCase("idx_room_hotel_active") && rs.getInt("ORDINAL_POSITION") == 1
                        && "hotel_id".equalsIgnoreCase(column)) replacement = true;
                if (!rs.getBoolean("NON_UNIQUE")) {
                    uniques.computeIfAbsent(name, ignored -> new ArrayList<>()).add(column.toLowerCase(Locale.ROOT));
                }
            }
        }
        if (!replacement) throw new SQLException("Missing newer FK-supporting index; legacy unique key was not touched.");
        var matches = uniques.entrySet().stream().filter(e -> e.getValue().equals(List.of("hotel_id"))).toList();
        if (matches.size() != 1) throw new SQLException("Expected exactly one legacy unique hotel_id index.");
        return matches.get(0).getKey();
    }

    private static String h2ConstraintName(Connection c, String schema, String index) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("""
                    SELECT constraint_name FROM information_schema.table_constraints
                    WHERE table_schema = ? AND table_name = 'ROOM_TYPE'
                    AND constraint_type = 'UNIQUE' AND index_name = ?
                    """)) {
            p.setString(1, schema);
            p.setString(2, index);
            try (ResultSet rs = p.executeQuery()) {
                if (!rs.next()) throw new SQLException("Could not resolve the legacy H2 uniqueness constraint.");
                return rs.getString(1);
            }
        }
    }

    private static void preserveStayTerms(Connection c) throws SQLException {
        try (PreparedStatement read = c.prepareStatement("""
                    SELECT b.booking_id, b.check_in, h.name, h.location, h.hotel_zone,
                           h.check_in_time, h.check_out_time, r.room_name, r.capacity
                    FROM booking b JOIN room_type r ON b.room_type_id = r.room_type_id
                    JOIN hotel h ON r.hotel_id = h.hotel_id
                    WHERE b.booked_terms IS NULL AND b.booking_id > ? ORDER BY b.booking_id LIMIT 500
                    """);
             PreparedStatement write = c.prepareStatement("UPDATE booking SET booked_terms = ? WHERE booking_id = ? AND booked_terms IS NULL")) {
            long cursor = 0;
            while (true) {
                int count = 0;
                read.setLong(1, cursor);
                try (ResultSet rs = read.executeQuery()) {
                    while (rs.next()) {
                        cursor = rs.getLong(1);
                        var zone = rs.getString(5);
                        var checkIn = rs.getObject(2, LocalDate.class);
                        var opens = rs.getObject(6, LocalTime.class);
                        var closes = rs.getObject(7, LocalTime.class);
                        var deadline = checkIn.atTime(opens).atZone(ZoneId.of(zone)).minusHours(24).toOffsetDateTime();
                        var captured = new BookedTerms(rs.getString(3), rs.getString(4), rs.getString(8), zone,
                                opens.toString(), closes.toString(), BookedTerms.LEGACY_24_HOUR_POLICY,
                                deadline.toString(), rs.getInt(9), true);
                        write.setString(1, TERMS.convertToDatabaseColumn(captured));
                        write.setLong(2, cursor);
                        write.addBatch();
                        count++;
                    }
                }
                if (count == 0) return;
                write.executeBatch();
            }
        }
    }

    private static void assertCopiedAllStays(Connection c) throws SQLException {
        try (Statement statement = c.createStatement(); ResultSet rs = statement.executeQuery(
                "SELECT COUNT(*) FROM booking WHERE booked_terms IS NULL")) {
            if (!rs.next() || rs.getLong(1) != 0) throw new SQLException("Some existing bookings could not be preserved.");
        }
    }

    private static void migrateHotelLists(Connection c) throws Exception {
        try (Statement reads = c.createStatement(); ResultSet hotels = reads.executeQuery(
                   "SELECT hotel_id, name, location, amenities, image_urls FROM hotel");
             PreparedStatement place = c.prepareStatement("UPDATE hotel SET city = ?, region = ? WHERE hotel_id = ?");
             PreparedStatement amenity = c.prepareStatement("INSERT INTO amenity_link (hotel_id, code, label) VALUES (?, ?, ?)");
             PreparedStatement asset = c.prepareStatement(
                   "INSERT INTO catalog_asset (hotel_id, object_key, alt_text, position) VALUES (?, ?, ?, ?)")) {
            while (hotels.next()) {
                long id = hotels.getLong("hotel_id");
                var where = hotels.getString("location").split(",", 2);
                place.setString(1, within(where[0].trim(), 100));
                place.setString(2, where.length == 2 ? within(where[1].trim(), 100) : null);
                place.setLong(3, id);
                place.addBatch();
                Set<String> seen = new HashSet<>();
                for (String label : stringList(hotels.getString("amenities"), id)) {
                    if (label.isBlank() || !seen.add(label.strip().toLowerCase(Locale.ROOT))) continue;
                    String normalized = label.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
                    var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(label.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)));
                    amenity.setLong(1, id);
                    amenity.setString(2, within(normalized, 43) + "-" + digest.substring(0, 12));
                    amenity.setString(3, within(label.strip(), 100));
                    amenity.addBatch();
                }
                int position = 0;
                for (String url : stringList(hotels.getString("image_urls"), id)) {
                    if (!isHttpsImage(url)) continue;
                    asset.setLong(1, id);
                    asset.setString(2, url);
                    asset.setString(3, within(hotels.getString("name") + " photo " + (position+1), 180));
                    asset.setInt(4, position++);
                    asset.addBatch();
                }
            }
            place.executeBatch();
            amenity.executeBatch();
            asset.executeBatch();
        }
    }

    private static List<String> stringList(String value, long id) throws SQLException {
        if (value == null || value.isBlank()) return List.of();
        try {
            var node = JSON.readTree(value);
            if (!node.isArray()) throw new IllegalArgumentException();
            var list = new ArrayList<String>();
            for (var item : node) {
                if (!item.isTextual()) throw new IllegalArgumentException();
                list.add(item.asText());
            }
            return list;
        } catch (Exception invalid) {
            throw new SQLException("Review imported catalog lists for hotel ID " + id + " before continuing.");
        }
    }

    private static boolean isHttpsImage(String url) {
        if (url.length() > 512) return false;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException invalid) { return false; }
    }

    private static String within(String value, int size) {
        return value.length() <= size ? value : value.substring(0, size);
    }
}
