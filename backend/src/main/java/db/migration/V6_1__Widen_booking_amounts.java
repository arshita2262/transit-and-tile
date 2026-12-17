package db.migration;

import java.sql.SQLException;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V6_1__Widen_booking_amounts extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 2026121706; }
    @Override public void migrate(Context ctx) throws SQLException {
        String database = ctx.getConnection().getMetaData().getDatabaseProductName();
        boolean mysql = database.equals("MySQL");
        if (!mysql && !database.equals("H2")) throw new SQLException("Unsupported pricing migration database: " + database);
        try (var sql = ctx.getConnection().createStatement()) {
            for (var column : new String[][] {
                    {"room_type", "price_per_night", " NOT NULL"},
                    {"booking", "price_per_night_at_booking", " NOT NULL"},
                    {"booking", "total_amount", " NOT NULL"},
                    {"booking", "cancellation_fee", ""}}) {
                String change = mysql ? " MODIFY COLUMN " + column[1] + " DECIMAL(14,2)" + column[2]
                        : " ALTER COLUMN " + column[1] + " SET DATA TYPE DECIMAL(14,2)";
                sql.execute("ALTER TABLE " + column[0] + change);
            }
        }
    }
}
