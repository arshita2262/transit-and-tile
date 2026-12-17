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
        var flyway = Flyway.configure().dataSource(ds).target("2").baselineVersion("1").baselineOnMigrate(false).load();
        flyway.baseline(); // The fixture was just built from the exact audited legacy DDL above.
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM room_type", Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT total_amount FROM booking WHERE booking_reference='TT-JAI-6555'", BigDecimal.class))
                .isEqualByComparingTo("13000");
        assertThat(jdbc.queryForObject("SELECT user_id FROM booking WHERE booking_reference='TT-JAI-6555'", Long.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE booking_reference='TT-JAI-6555'", String.class))
                .isEqualTo("CONFIRMED");
        assertThat(flyway.migrate().migrationsExecuted).isZero();

        // Exercise Phase 2 against the already-populated V2 fixture, not against a fresh substitute.
        var newer = Flyway.configure().dataSource(ds).target("3.1").baselineOnMigrate(false).load();
        assertThat(newer.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT guest_count FROM booking WHERE booking_reference='TT-JAI-6555'", Integer.class)).isNull();
        String json = jdbc.queryForObject("SELECT booked_terms FROM booking WHERE booking_reference='TT-JAI-6555'", String.class);
        var terms = new com.transitandtile.entity.BookedTermsConverter().convertToEntityAttribute(json);
        assertThat(terms.reconstructed()).isTrue();
        assertThat(terms.hotelName()).isEqualTo("The Grand Heritage Haveli");
        assertThat(terms.roomName()).isEqualTo("Royal Deluxe Haveli Room");
        assertThat(jdbc.queryForObject("SELECT total_amount FROM booking WHERE booking_reference='TT-JAI-6555'", BigDecimal.class))
                .isEqualByComparingTo("13000");
        assertThat(jdbc.queryForObject("SELECT room_type_id FROM booking WHERE booking_reference='TT-JAI-6555'", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog_asset WHERE hotel_id=1", Integer.class)).isEqualTo(3);
        assertThat(jdbc.update("""
            INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms)
            VALUES (1,'Migrated Family Room','Isolated fixture',7500,4,2)
            """)).isEqualTo(1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms)
            VALUES (1,'Migrated Family Room','Duplicate fixture',7500,4,2)
            """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO room_type(hotel_id,room_name,description,price_per_night,capacity,total_rooms)
            VALUES (999999,'Orphan room','Rejected fixture',7500,4,2)
            """)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(newer.migrate().migrationsExecuted).isZero();

        // V4 must backfill current capacity on a populated schema without changing signed terms or stock.
        var latest = Flyway.configure().dataSource(ds).target("4.1").baselineOnMigrate(false).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM capacity_period", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("SELECT units FROM capacity_period WHERE room_type_id=1", Integer.class)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT booked_terms FROM booking WHERE booking_reference='TT-JAI-6555'", String.class))
                .isEqualTo(json);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inventory_block", Integer.class)).isZero();
        assertThat(latest.migrate().migrationsExecuted).isZero();
        var stay = Flyway.configure().dataSource(ds).target("5").baselineOnMigrate(false).load();
        assertThat(stay.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT to_status FROM booking_status_history WHERE event_key='baseline'", String.class))
                .isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking_status_history WHERE event_at IS NOT NULL", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE arrived_at IS NOT NULL OR departed_at IS NOT NULL OR cancelled_at IS NOT NULL", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT booked_terms FROM booking WHERE booking_reference='TT-JAI-6555'", String.class)).isEqualTo(json);
        assertThat(jdbc.queryForObject("SELECT cancellation_policy_id FROM booking WHERE booking_reference='TT-JAI-6555'", Long.class)).isEqualTo(1L);
        assertThat(stay.migrate().migrationsExecuted).isZero();
        var prices = Flyway.configure().dataSource(ds).target("6.1").baselineOnMigrate(false).load();
        assertThat(prices.migrate().migrationsExecuted).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT line_kind FROM booking_price_line", String.class)).isEqualTo("LEGACY_TOTAL");
        assertThat(jdbc.queryForObject("SELECT amount FROM booking_price_line", BigDecimal.class)).isEqualByComparingTo("13000.00");
        assertThat(jdbc.queryForObject("SELECT total_amount FROM booking WHERE booking_reference='TT-JAI-6555'", BigDecimal.class))
                .isEqualByComparingTo("13000.00");
        assertThat(jdbc.queryForObject("SELECT stay_night FROM booking_price_line", LocalDate.class)).isNull();
        assertThat(prices.migrate().migrationsExecuted).isZero();
        BigDecimal demoRating=jdbc.queryForObject("SELECT rating FROM hotel WHERE hotel_id=1",BigDecimal.class);
        var discovery=Flyway.configure().dataSource(ds).baselineOnMigrate(false).load();
        assertThat(discovery.migrate().migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM verified_review",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM favorite_hotel",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT rating FROM hotel WHERE hotel_id=1",BigDecimal.class)).isEqualByComparingTo(demoRating);
        assertThat(discovery.migrate().migrationsExecuted).isZero();
    }
}
