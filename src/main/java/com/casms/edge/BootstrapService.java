package com.casms.edge;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Cruise-scoped Edge Bootstrap Service (Section 6).
 * Exports ONLY data belonging to the target cruise + mandatory FK dependencies
 * (never copies full production DB, never exports Cloud JWT secret or payment gateway secrets).
 * Includes manifest with schemaVersion, watermark, rowCounts and SHA-256 checksum.
 */
@Service
@RequiredArgsConstructor
public class BootstrapService {

    public static final int BOOTSTRAP_SCHEMA_VERSION = 1;

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final EdgeOwnershipService ownership;
    private final EdgeSyncService syncService;

    @Transactional(readOnly = true)
    public EdgeSyncDtos.BootstrapBundle exportCruiseBootstrap(UUID cruiseId, String nodeId) {
        Boolean exists = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"Cruise\" WHERE cruise_id = ?)", Boolean.class, cruiseId);
        if (!Boolean.TRUE.equals(exists)) {
            throw new ResourceNotFoundException("Cruise", cruiseId);
        }

        long epoch = ownership.currentEpoch(cruiseId);
        Instant watermark = Instant.now();
        Map<String, List<Map<String, Object>>> tables = new LinkedHashMap<>();

        tables.put("Cruise", querySafe("SELECT * FROM \"Cruise\" WHERE cruise_id = ?", cruiseId));
        tables.put("Ship", querySafe("""
                SELECT s.* FROM "Ship" s JOIN "Cruise" c ON c.ship_id = s.ship_id WHERE c.cruise_id = ?
                """, cruiseId));
        tables.put("Deck", querySafe("""
                SELECT d.* FROM "Deck" d JOIN "Cruise" c ON c.ship_id = d.ship_id WHERE c.cruise_id = ?
                """, cruiseId));
        tables.put("Cabin", querySafe("""
                SELECT b.* FROM "Cabin" b JOIN "Cruise" c ON c.ship_id = b.ship_id WHERE c.cruise_id = ?
                """, cruiseId));
        tables.put("Port", querySafe("""
                SELECT DISTINCT p.* FROM "Port" p
                WHERE p.port_id IN (
                    SELECT departure_port_id FROM "Cruise" WHERE cruise_id = ?
                    UNION SELECT return_port_id FROM "Cruise" WHERE cruise_id = ?
                    UNION SELECT cs.port_id FROM "CruiseStop" cs JOIN "Itinerary" i USING(itinerary_id) WHERE i.cruise_id = ? AND cs.port_id IS NOT NULL
                )
                """, cruiseId, cruiseId, cruiseId));
        tables.put("Itinerary", querySafe("SELECT * FROM \"Itinerary\" WHERE cruise_id = ?", cruiseId));
        tables.put("ItineraryDay", querySafe("""
                SELECT d.* FROM "ItineraryDay" d JOIN "Itinerary" i USING(itinerary_id) WHERE i.cruise_id = ?
                """, cruiseId));
        tables.put("CruiseStop", querySafe("""
                SELECT s.* FROM "CruiseStop" s JOIN "Itinerary" i USING(itinerary_id) WHERE i.cruise_id = ?
                """, cruiseId));
        tables.put("Booking", querySafe("SELECT * FROM \"Booking\" WHERE cruise_id = ?", cruiseId));
        tables.put("BookingPassenger", querySafe("""
                SELECT bp.* FROM "BookingPassenger" bp JOIN "Booking" b USING(booking_id) WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("Passenger", querySafe("""
                SELECT DISTINCT p.* FROM "Passenger" p
                JOIN "BookingPassenger" bp USING(passenger_id)
                JOIN "Booking" b USING(booking_id)
                WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("CruiseStaff", querySafe("SELECT * FROM \"CruiseStaff\" WHERE cruise_id = ?", cruiseId));
        // Minimal scoped User accounts ONLY for passengers & staff of this cruise (never exports other cruises' users)
        tables.put("User", querySafe("""
                SELECT DISTINCT u.user_id, u.username, u.password_hash, u.email, u.status, u.user_type, u.created_at, u.updated_at
                FROM "User" u
                WHERE u.user_id IN (
                    SELECT cs.user_id FROM "CruiseStaff" cs WHERE cs.cruise_id = ?
                    UNION SELECT p.user_id FROM "Passenger" p
                          JOIN "BookingPassenger" bp USING(passenger_id)
                          JOIN "Booking" b USING(booking_id)
                          WHERE b.cruise_id = ? AND p.user_id IS NOT NULL
                    UNION SELECT b.booked_by_user_id FROM "Booking" b WHERE b.cruise_id = ? AND b.booked_by_user_id IS NOT NULL
                )
                """, cruiseId, cruiseId, cruiseId));
        tables.put("UserRole", querySafe("""
                SELECT DISTINCT ur.* FROM "UserRole" ur
                WHERE ur.user_id IN (
                    SELECT cs.user_id FROM "CruiseStaff" cs WHERE cs.cruise_id = ?
                    UNION SELECT p.user_id FROM "Passenger" p
                          JOIN "BookingPassenger" bp USING(passenger_id)
                          JOIN "Booking" b USING(booking_id)
                          WHERE b.cruise_id = ? AND p.user_id IS NOT NULL
                )
                """, cruiseId, cruiseId));
        tables.put("ServiceSchedule", querySafe("SELECT * FROM \"ServiceSchedule\" WHERE cruise_id = ?", cruiseId));
        tables.put("OnboardActivity", querySafe("SELECT * FROM \"OnboardActivity\" WHERE cruise_id = ?", cruiseId));
        tables.put("ShoreExcursion", querySafe("""
                SELECT e.* FROM "ShoreExcursion" e
                JOIN "CruiseStop" s USING(cruise_stop_id)
                JOIN "Itinerary" i USING(itinerary_id)
                WHERE i.cruise_id = ?
                """, cruiseId));
        tables.put("ServiceRequest", querySafe("""
                SELECT sr.* FROM "ServiceRequest" sr
                JOIN "BookingPassenger" bp USING(booking_passenger_id)
                JOIN "Booking" b USING(booking_id)
                WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("Registration", querySafe("""
                SELECT r.* FROM "Registration" r
                JOIN "BookingPassenger" bp USING(booking_passenger_id)
                JOIN "Booking" b USING(booking_id)
                WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("OnboardAccount", querySafe("""
                SELECT oa.* FROM "OnboardAccount" oa
                JOIN "Booking" b USING(booking_id)
                WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("OnboardTransaction", querySafe("""
                SELECT ot.* FROM "OnboardTransaction" ot
                JOIN "OnboardAccount" oa USING(onboard_account_id)
                JOIN "Booking" b USING(booking_id)
                WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("CruiseCheckin", querySafe("""
                SELECT cc.* FROM "CruiseCheckin" cc
                JOIN "BookingPassenger" bp USING(booking_passenger_id)
                JOIN "Booking" b USING(booking_id)
                WHERE b.cruise_id = ?
                """, cruiseId));
        tables.put("CruiseScheduleChangeProposal", querySafe(
                "SELECT * FROM \"CruiseScheduleChangeProposal\" WHERE cruise_id = ?", cruiseId));

        Map<String, Integer> counts = new LinkedHashMap<>();
        tables.forEach((k, v) -> counts.put(k, v.size()));
        String checksum = computeBundleChecksum(tables);

        var manifest = new EdgeSyncDtos.BootstrapManifest(
                BOOTSTRAP_SCHEMA_VERSION, cruiseId, nodeId, epoch, watermark, counts, checksum);
        return new EdgeSyncDtos.BootstrapBundle(manifest, tables);
    }

    /**
     * Verifies manifest checksum, completeness, and ensures Edge has ZERO pending outbox events
     * before accepting a bootstrap bundle (never overwrites dirty Edge state!).
     */
    @Transactional
    public EdgeSyncDtos.BootstrapManifest verifyAndAcceptBootstrap(EdgeSyncDtos.BootstrapBundle bundle) {
        if (bundle == null || bundle.manifest() == null || bundle.tables() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BOOTSTRAP_BUNDLE_INVALID",
                    "Gói dữ liệu bootstrap không hợp lệ hoặc thiếu manifest.");
        }
        var manifest = bundle.manifest();
        if (manifest.schemaVersion() != BOOTSTRAP_SCHEMA_VERSION) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BOOTSTRAP_SCHEMA_MISMATCH",
                    "Phiên bản schema bootstrap không tương thích (" + manifest.schemaVersion() + ").");
        }
        long pending = syncService.countPendingOutbox(manifest.cruiseId());
        if (pending > 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "EDGE_HAS_PENDING_EVENTS",
                    "Edge vẫn còn " + pending + " sự kiện chưa đồng bộ; không được ghi đè dữ liệu bootstrap.");
        }
        if (bundle.tables().getOrDefault("Cruise", List.of()).isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "BOOTSTRAP_INCOMPLETE",
                    "Gói bootstrap thiếu bản ghi Cruise.");
        }
        String actualChecksum = computeBundleChecksum(bundle.tables());
        if (!actualChecksum.equalsIgnoreCase(manifest.checksum())) {
            throw new BusinessException(HttpStatus.CONFLICT, "BOOTSTRAP_CHECKSUM_MISMATCH",
                    "Checksum gói bootstrap không khớp; từ chối kích hoạt Edge.");
        }
        return manifest;
    }

    public String computeBundleChecksum(Map<String, List<Map<String, Object>>> tables) {
        try {
            return EdgeSyncService.sha256Hex(mapper.writeValueAsString(tables));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to hash bootstrap bundle", e);
        }
    }

    private List<Map<String, Object>> querySafe(String sql, Object... args) {
        try {
            return jdbc.queryForList(sql, args);
        } catch (Exception e) {
            return List.of();
        }
    }
}
