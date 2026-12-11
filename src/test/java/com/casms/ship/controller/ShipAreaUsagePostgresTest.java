package com.casms.ship.controller;

import com.casms.common.exception.BusinessException;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Ship;
import com.casms.ship.repository.ShipModelRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Executes the controller's SQL against an isolated PostgreSQL schema, not mocked JDBC. */
@EnabledIfEnvironmentVariable(named = "CASMS_AREA_TEST_POSTGRES_URL", matches = ".+")
class ShipAreaUsagePostgresTest {
    private SingleConnectionDataSource source;
    private JdbcTemplate jdbc;
    private ShipAreaUsageController controller;
    private String schema;
    private final UUID ship = UUID.randomUUID();
    private final UUID model = UUID.randomUUID();
    private final UUID area = UUID.randomUUID();
    private final UUID cruise = UUID.randomUUID();
    private final UUID request = UUID.randomUUID();

    @BeforeEach
    void setup() {
        source = new SingleConnectionDataSource(System.getenv("CASMS_AREA_TEST_POSTGRES_URL"),
                System.getenv().getOrDefault("CASMS_AREA_TEST_POSTGRES_USERNAME", "casms"),
                System.getenv().getOrDefault("CASMS_AREA_TEST_POSTGRES_PASSWORD", "casms"), true);
        jdbc = new JdbcTemplate(source);
        schema = "area_usage_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET search_path TO " + schema);
        // Relevant production column names/types from V1__initial_schema.sql.
        jdbc.execute("CREATE TABLE \"ShipModel\" (ship_model_id uuid PRIMARY KEY, ship_id uuid, status varchar(20))");
        jdbc.execute("CREATE TABLE \"ShipModelObject\" (ship_model_object_id uuid PRIMARY KEY, ship_model_id uuid, area_usage varchar(24), object_type varchar(20), cabin_id uuid)");
        jdbc.execute("CREATE TABLE \"Cruise\" (cruise_id uuid PRIMARY KEY, ship_id uuid, status varchar(20))");
        jdbc.execute("CREATE TABLE \"Itinerary\" (cruise_id uuid, status varchar(24))");
        jdbc.execute("CREATE TABLE \"Booking\" (cruise_id uuid, booking_status varchar(20), hold_expires_at timestamptz)");
        jdbc.execute("CREATE TABLE \"StaffingRequest\" (request_id uuid PRIMARY KEY, cruise_id uuid, status varchar(32))");
        jdbc.execute("CREATE TABLE \"StaffingActiveArea\" (request_id uuid, area_id uuid, terminal_id uuid)");
        jdbc.execute("CREATE TABLE \"StaffingNeed\" (request_id uuid, area_id uuid)");
        jdbc.execute("CREATE TABLE audit_log (audit_id uuid, actor_user_id uuid, action varchar(100), entity_type varchar(100), entity_id uuid, result varchar(50), detail text, occurred_at timestamptz)");
        jdbc.update("INSERT INTO \"ShipModel\" VALUES (?,?,'READY')", model, ship);
        jdbc.update("INSERT INTO \"ShipModelObject\" VALUES (?,?,'OTHER','FACILITY',NULL)", area, model);
        jdbc.update("INSERT INTO \"Cruise\" VALUES (?,?,'DRAFT')", cruise, ship);
        jdbc.update("INSERT INTO \"StaffingRequest\" VALUES (?,?,'PENDING_SHIP_REVIEW')", request, cruise);
        var models = mock(ShipModelRepository.class);
        when(models.lockShip(ship)).thenReturn(Optional.of(new Ship()));
        var actor = mock(CasmsPrincipal.class);
        when(actor.hasAuthority("SHIP_MODEL_PUBLISH")).thenReturn(true);
        when(actor.getUserId()).thenReturn(UUID.randomUUID());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
        controller = new ShipAreaUsageController(jdbc, models);
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        if (jdbc != null && schema != null) jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        if (source != null) source.destroy();
    }

    private void classify() {
        controller.update(ship, area, new ShipAreaUsageController.UsageRequest(ShipAreaUsageController.Usage.SERVICE));
    }

    private void assertBlocked(String code) {
        assertEquals(code, assertThrows(BusinessException.class, this::classify).getCode());
        assertEquals("OTHER", jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\"", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class));
    }

    @Test
    void readyUnreferencedAreaClassifiesAndAuditsWithoutChangingModel() {
        classify();
        assertEquals("SERVICE", jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\"", String.class));
        assertEquals("READY", jdbc.queryForObject("SELECT status FROM \"ShipModel\"", String.class));
        assertEquals("SHIP_AREA_USAGE_UPDATED", jdbc.queryForObject("SELECT action FROM audit_log", String.class));
        classify(); // Same target is a no-op, not a second audit or lifecycle change.
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class));
    }

    @Test
    void activeAreaReferenceBlocksClassification() {
        jdbc.update("INSERT INTO \"StaffingActiveArea\" VALUES (?,?,NULL)", request, area);
        assertBlocked("AREA_HAS_ACTIVE_STAFFING_REFERENCES");
    }

    @Test
    void staffingNeedReferenceBlocksClassification() {
        jdbc.update("INSERT INTO \"StaffingNeed\" VALUES (?,?)", request, area);
        assertBlocked("AREA_HAS_ACTIVE_STAFFING_REFERENCES");
    }

    @Test
    void returnedStaffingReferenceDoesNotBlockClassification() {
        jdbc.update("INSERT INTO \"StaffingActiveArea\" VALUES (?,?,NULL)", request, area);
        jdbc.update("INSERT INTO \"StaffingNeed\" VALUES (?,?)", request, area);
        jdbc.update("UPDATE \"StaffingRequest\" SET status='RETURNED'");
        classify();
        assertEquals("SERVICE", jdbc.queryForObject("SELECT area_usage FROM \"ShipModelObject\"", String.class));
    }

    @Test
    void publishedCruiseStillBlocksClassification() {
        jdbc.update("UPDATE \"Cruise\" SET status='PUBLISHED'");
        assertBlocked("SHIP_HAS_ACTIVE_CRUISES");
    }

    @Test
    void confirmedBookingStillBlocksClassification() {
        jdbc.update("INSERT INTO \"Booking\" VALUES (?,'Confirmed',NULL)", cruise);
        assertBlocked("SHIP_HAS_ACTIVE_BOOKINGS");
    }

    @Test
    void openSaleItineraryStillBlocksClassification() {
        jdbc.update("INSERT INTO \"Itinerary\" VALUES (?,'OPEN_FOR_SALE')", cruise);
        assertBlocked("SHIP_HAS_ACTIVE_CRUISES");
    }
}
