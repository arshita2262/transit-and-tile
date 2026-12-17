package com.transitandtile.auth;

import static org.assertj.core.api.Assertions.assertThat;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class PhaseOneMigrationTest {
    @Test void upgradingADisposableLegacySchemaKeepsUnownedBookingAndOriginalAmount() {
        String url = "jdbc:h2:mem:phase1_legacy_migration;MODE=MySQL;DB_CLOSE_DELAY=-1";
        String mysqlUrl = System.getenv("TT_CI_MYSQL_UPGRADE_URL");
        if (mysqlUrl != null && !mysqlUrl.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/transit_and_tile_upgrade_test_db\\?.*"))
            throw new IllegalStateException("Expected an isolated CI upgrade database.");
        var ds = mysqlUrl == null ? new DriverManagerDataSource(url, "sa", "")
                : new DriverManagerDataSource(mysqlUrl, "transit_ci", "transit_ci_local_only");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"), new ClassPathResource("data.sql")).execute(ds);
        var jdbc = new JdbcTemplate(ds);
        jdbc.update("""
            INSERT INTO booking (room_type_id, booking_reference, customer_name, email, phone, check_in,
                                 check_out, price_per_night_at_booking, total_amount, status)
            VALUES (1,'TT-JAI-6555','Legacy fixture','legacy@example.test','9876500000',?,?,6500,13000,'CONFIRMED')
            """, LocalDate.now().plusDays(10), LocalDate.now().plusDays(12));
        var flyway = Flyway.configure().dataSource(ds).baselineVersion("1").baselineOnMigrate(false).load();
        flyway.baseline(); // The fixture was just built from the exact audited legacy DDL above.
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM room_type", Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT total_amount FROM booking WHERE booking_reference='TT-JAI-6555'", BigDecimal.class))
                .isEqualByComparingTo("13000");
        assertThat(jdbc.queryForObject("SELECT user_id FROM booking WHERE booking_reference='TT-JAI-6555'", Long.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE booking_reference='TT-JAI-6555'", String.class))
                .isEqualTo("CONFIRMED");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
}
