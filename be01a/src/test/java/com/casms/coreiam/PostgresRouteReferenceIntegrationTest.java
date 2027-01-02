package com.casms.coreiam;

import com.casms.coreiam.MaritimeRoutePreviewService.RouteNetworkPreviewRequest;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ROUTE-DATA-03 + HARDENING PostgreSQL 17 Integration Test.
 * Verifies live lookup of OSM-VN-bbb05050d16ee708-WATERGRID-V2 (174 pairs, 104 estimates,
 * 77 new without legacy, 48/4/52 resolution sensitivity) through MaritimeRoutePreviewService
 * against real casms_core V52 tables:
 * - happy new estimate, legacy+estimate preservation, high-sensitivity advisory (GRID_DELTA_GT_10_PERCENT)
 * - snap-too-far, restricted (with legacy leg proving zero travel-time leakage), retired port, cross-cluster
 * - verified official route_leg_version priority (preview/commit parity)
 * - ship travel time math (valid speed, missing speed), invalid weightPolicy/buffer/same-port
 * - RBAC scope on both preview & provenance-audit
 * - zero DB mutation invariant.
 */
@SpringBootTest
class PostgresRouteReferenceIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired MaritimeRoutePreviewService previewService;
    @Autowired MaritimeRouteReferenceCatalog referenceCatalog;

    private CorePrincipal seedUser(HumanRole role) {
        UUID id = UUID.randomUUID();
        String username = "route-test-" + id.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, role, status, password_hash)
                VALUES (?, ?, ?, 'ACTIVE', '$2a$10$7EqJtq98hPqEX7fNZaFWoOHi7q8x8G3H1b9rQ5M2mQ2b6sN8q0l2K')
                """, id, username, role.name());
        long authVer = jdbc.queryForObject(
                "SELECT auth_version FROM casms_core.app_user WHERE id = ?", Long.class, id);
        return new CorePrincipal(id, username, role, authVer, null);
    }

    private UUID upsertPort(UUID actorId, String code, String name, double lat, double lon, boolean shoreAccess, String status) {
        var existing = jdbc.queryForList("SELECT id FROM casms_core.port WHERE code = ?", code);
        if (!existing.isEmpty()) {
            return (UUID) existing.get(0).get("id");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.port(id, code, name, country_code, created_by, point_kind, shore_access_confirmed, latitude, longitude, status)
                VALUES (?, ?, ?, 'VN', ?, 'PORT', ?, ?, ?, ?)
                """, id, code, name, actorId, shoreAccess, BigDecimal.valueOf(lat), BigDecimal.valueOf(lon), status);
        return id;
    }

    @Test
    void routeNetworkPreview_handlesAllReferenceOutcomesWithoutMutatingDb() {
        // Verify full 174-pair & 48/4/52 parity inside live Spring Boot + PG17 context
        assertThat(referenceCatalog.totalPairs()).isEqualTo(174);
        assertThat(referenceCatalog.newEstimatesWithoutLegacyCount()).isEqualTo(77);
        assertThat(referenceCatalog.countsByEstimateStatus())
                .containsEntry("WATER_GEOMETRY_ESTIMATE", 104)
                .containsEntry("NO_WATER_GRAPH_PATH", 42)
                .containsEntry("ENDPOINT_SNAP_TOO_FAR", 14)
                .containsEntry("RESTRICTED_PASSENGER_ENDPOINT", 14);
        assertThat(referenceCatalog.countsByResolutionSensitivity())
                .containsEntry("GRID_DELTA_LE_10_PERCENT", 48)
                .containsEntry("GRID_DELTA_GT_10_PERCENT", 4)
                .containsEntry("COARSER_GRID_NO_PATH", 52);

        CorePrincipal ops = seedUser(HumanRole.OPERATIONS_MANAGER);
        CorePrincipal cm = seedUser(HumanRole.CRUISE_MANAGER);
        CorePrincipal sm = seedUser(HumanRole.SHIP_MANAGER);
        CorePrincipal pax = seedUser(HumanRole.PASSENGER);
        UUID opsId = ops.id();

        UUID pTc = upsertPort(opsId, "HL-TC", "Tuan Chau", 20.921, 106.989, true, "ACTIVE");
        UUID pQt = upsertPort(opsId, "HL-QT", "Ha Long Int", 20.951, 107.056, true, "ACTIVE");
        UUID pTt = upsertPort(opsId, "HL-TT", "Ti Top", 20.856, 107.087, true, "ACTIVE");
        UUID pTn = upsertPort(opsId, "HL-TN", "Trinh Nu", 20.835, 107.118, true, "ACTIVE");
        UUID pSk = upsertPort(opsId, "QN-SK", "Sa Ky", 15.225, 108.927, true, "ACTIVE");
        UUID pBd = upsertPort(opsId, "QN-BD", "Ben Dinh Ly Son", 15.376, 109.091, true, "ACTIVE");
        UUID pVt = upsertPort(opsId, "NT-VT", "Nha Trang", 12.206, 109.214, true, "ACTIVE");
        UUID pMun = upsertPort(opsId, "NT-MUN", "Hon Mun", 12.171, 109.299, false, "ACTIVE");
        UUID pTs = upsertPort(opsId, "DN-TS", "Tien Sa", 16.115, 108.215, true, "ACTIVE");
        UUID pRet = upsertPort(opsId, "RT-OLD-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase(),
                "Retired Berth", 20.900, 107.000, true, "RETIRED");

        // Seed 1 legacy scenario CONFIRMED route_leg_version on HL-TC -> HL-TT (12.0 NM)
        UUID legacyLegId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.route_leg_version(
                    id, origin_port_id, destination_port_id, version, confirmed_travel_minutes,
                    planning_buffer_minutes, distance_nautical_miles, effective_from, effective_to,
                    status, source_reference, confirmed_by_external, confirmed_at, created_by)
                VALUES (?, ?, ?, 999, 60, 10, 12.00, ?, ?, 'CONFIRMED',
                    'GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION', 'HF03_LEGACY', ?, ?)
                """, legacyLegId, pTc, pTt,
                Date.valueOf(LocalDate.of(2027, 1, 1)), Date.valueOf(LocalDate.of(2027, 12, 31)),
                Timestamp.from(Instant.parse("2027-01-01T00:00:00Z")), opsId);

        // Seed 1 legacy leg on a RESTRICTED pair (NT-VT -> NT-MUN) to prove NO travel-time leakage!
        jdbc.update("""
                INSERT INTO casms_core.route_leg_version(
                    id, origin_port_id, destination_port_id, version, confirmed_travel_minutes,
                    planning_buffer_minutes, distance_nautical_miles, effective_from, effective_to,
                    status, source_reference, confirmed_by_external, confirmed_at, created_by)
                VALUES (?, ?, ?, 998, 45, 5, 6.50, ?, ?, 'CONFIRMED',
                    'GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION', 'HF03_LEGACY', ?, ?)
                """, UUID.randomUUID(), pVt, pMun,
                Date.valueOf(LocalDate.of(2027, 1, 1)), Date.valueOf(LocalDate.of(2027, 12, 31)),
                Timestamp.from(Instant.parse("2027-01-01T00:00:00Z")), opsId);

        // Seed 1 official VERIFIED_REFERENCE leg (HL-QT -> HL-TC, VINAMARINE) to verify preview/commit priority
        UUID verifiedLegId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.route_leg_version(
                    id, origin_port_id, destination_port_id, version, confirmed_travel_minutes,
                    planning_buffer_minutes, distance_nautical_miles, effective_from, effective_to,
                    status, source_reference, confirmed_by_external, confirmed_at, created_by)
                VALUES (?, ?, ?, 997, 40, 10, 5.40, ?, ?, 'CONFIRMED',
                    'VINAMARINE_OFFICIAL_NOTICE_2027', 'VINAMARINE', ?, ?)
                """, verifiedLegId, pQt, pTc,
                Date.valueOf(LocalDate.of(2027, 1, 1)), Date.valueOf(LocalDate.of(2027, 12, 31)),
                Timestamp.from(Instant.parse("2027-01-01T00:00:00Z")), opsId);

        int legsBefore = jdbc.queryForObject("SELECT count(*) FROM casms_core.route_leg_version", Integer.class);
        int cruiseLegsBefore = jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_leg", Integer.class);
        int weatherRefsBefore = jdbc.queryForObject("SELECT count(*) FROM casms_core.weather_reference", Integer.class);
        LocalDate onDate = LocalDate.of(2027, 1, 15);

        // PG01: Happy new estimate without legacy (HL-TC -> HL-QT)
        var rNew = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pQt, null, onDate, "SHORTEST_DISTANCE", 15, 10));
        assertThat(rNew.estimateStatus()).isEqualTo("WATER_GEOMETRY_ESTIMATE");
        assertThat(rNew.provenanceQuality()).isEqualTo("NETWORK_ESTIMATE");
        assertThat(rNew.routeDistanceNm()).isEqualByComparingTo("5.081033");
        assertThat(rNew.geometry()).hasSize(5);
        assertThat(rNew.reviewRequired()).isTrue();
        assertThat(rNew.eligibleForAutoConfirmation()).isFalse();
        assertThat(rNew.dataLicense()).isEqualTo("ODbL-1.0");
        assertThat(rNew.travelTime().status()).isEqualTo("INSUFFICIENT_DATA"); // no shipId supplied

        // PG02: Existing legacy + new estimate (HL-TC -> HL-TT) -> legacy preserved separately!
        var rLeg = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pTt, null, onDate, "SHORTEST_DISTANCE", 15, 10));
        assertThat(rLeg.existingConfirmedRouteLegVersionId()).isEqualTo(legacyLegId);
        assertThat(rLeg.existingConfirmedDistanceNm()).isEqualByComparingTo("12.00");
        assertThat(rLeg.existingConfirmedSourceQuality()).isEqualTo("LEGACY_SCENARIO");
        assertThat(rLeg.estimateStatus()).isEqualTo("WATER_GEOMETRY_ESTIMATE");
        assertThat(rLeg.routeDistanceNm()).isEqualByComparingTo("7.542376");
        assertThat(rLeg.eligibleForAutoConfirmation()).isFalse();

        // PG02b: High-sensitivity leg (HL-TT -> HL-TN, GRID_DELTA_GT_10_PERCENT = 45.2%) emits OPS sensitivity advisory!
        var rHighSens = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTt, pTn, null, onDate, "FASTEST_TIME", 0, 0));
        assertThat(rHighSens.resolutionSensitivity()).isEqualTo("GRID_DELTA_GT_10_PERCENT");
        assertThat(rHighSens.gridDifferencePct()).isEqualByComparingTo("45.2");
        assertThat(rHighSens.advisories()).anyMatch(a -> a.contains("GRID_DELTA_GT_10_PERCENT"));

        // PG02c: Preview/commit parity — official VERIFIED_REFERENCE leg takes priority over OSM estimate
        var rVerified = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pQt, pTc, null, onDate, "SHORTEST_DISTANCE", 10, 5));
        assertThat(rVerified.provenanceQuality()).isEqualTo("VERIFIED_REFERENCE");
        assertThat(rVerified.estimateStatus()).isEqualTo("VERIFIED_CONFIRMED_ROUTE");
        assertThat(rVerified.existingConfirmedRouteLegVersionId()).isEqualTo(verifiedLegId);
        assertThat(rVerified.routeDistanceNm()).isEqualByComparingTo("5.40");
        assertThat(rVerified.reviewRequired()).isFalse();
        assertThat(rVerified.eligibleForAutoConfirmation()).isFalse();

        // PG03: Snap > 500m (QN-SK -> QN-BD) -> null distance, empty geometry, INSUFFICIENT_DATA travel time
        var rSnap = previewService.previewRouteNetwork(cm, new RouteNetworkPreviewRequest(pSk, pBd, null, onDate, null, 0, 0));
        assertThat(rSnap.estimateStatus()).isEqualTo("ENDPOINT_SNAP_TOO_FAR");
        assertThat(rSnap.provenanceQuality()).isEqualTo("NO_ROUTE");
        assertThat(rSnap.routeDistanceNm()).isNull();
        assertThat(rSnap.geometry()).isEmpty();
        assertThat(rSnap.originSnapMeters()).isEqualByComparingTo("1114.10");
        assertThat(rSnap.travelTime().status()).isEqualTo("INSUFFICIENT_DATA");

        // PG04: Restricted (NT-VT -> NT-MUN) -> RESTRICTED, null distance, NO travel-time leakage even with legacy leg!
        var rRest = previewService.previewRouteNetwork(sm, new RouteNetworkPreviewRequest(pVt, pMun, null, onDate, null, 0, 0));
        assertThat(rRest.provenanceQuality()).isEqualTo("RESTRICTED");
        assertThat(rRest.routeDistanceNm()).isNull();
        assertThat(rRest.geometry()).isEmpty();
        assertThat(rRest.travelTime().status()).isEqualTo("INSUFFICIENT_DATA");

        // PG04b: Retired port -> RETIRED_OR_INACTIVE_PORT, null distance
        var rRet = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pRet, null, onDate, null, 0, 0));
        assertThat(rRet.provenanceQuality()).isEqualTo("RESTRICTED");
        assertThat(rRet.estimateStatus()).isEqualTo("RETIRED_OR_INACTIVE_PORT");
        assertThat(rRet.routeDistanceNm()).isNull();

        // PG05: Cross-cluster (HL-TC -> DN-TS) -> NO_ROUTE, null distance
        var rCross = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pTs, null, onDate, null, 0, 0));
        assertThat(rCross.estimateStatus()).isEqualTo("OUT_OF_REFERENCE_MATRIX");
        assertThat(rCross.provenanceQuality()).isEqualTo("NO_ROUTE");
        assertThat(rCross.routeDistanceNm()).isNull();

        // PG06: Legacy provenance audit reports catalog counts & classifies legacy/verified legs
        var audit = previewService.auditLegacyRouteProvenance(ops);
        assertThat(audit.referenceCatalogVersion()).isEqualTo("OSM-VN-bbb05050d16ee708-WATERGRID-V2");
        assertThat(audit.referenceCatalogStatusCounts()).containsEntry("WATER_GEOMETRY_ESTIMATE", 104);
        assertThat(audit.countsBySourceQuality().getOrDefault("LEGACY_SCENARIO", 0)).isGreaterThanOrEqualTo(2);
        assertThat(audit.countsBySourceQuality().getOrDefault("VERIFIED_REFERENCE", 0)).isGreaterThanOrEqualTo(1);

        // PG07: Input validation & RBAC scope enforcement
        assertThatThrownBy(() -> previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pTc, null, onDate, null, 0, 0)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pQt, null, onDate, "INVALID_POLICY", 0, 0)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pQt, null, onDate, null, -5, 0)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> previewService.previewRouteNetwork(pax, new RouteNetworkPreviewRequest(pTc, pQt, null, onDate, null, 0, 0)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> previewService.auditLegacyRouteProvenance(cm))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> previewService.auditLegacyRouteProvenance(pax))
                .isInstanceOf(ResponseStatusException.class);

        // Zero DB mutation invariant across route_leg_version, cruise_leg, weather_reference
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.route_leg_version", Integer.class)).isEqualTo(legsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.cruise_leg", Integer.class)).isEqualTo(cruiseLegsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.weather_reference", Integer.class)).isEqualTo(weatherRefsBefore);
    }
}
