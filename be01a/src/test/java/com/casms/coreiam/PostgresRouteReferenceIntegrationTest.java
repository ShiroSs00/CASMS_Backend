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
 * ROUTE-DATA-03 PostgreSQL 17 Integration Test.
 * Verifies live lookup of OSM-VN-bbb05050d16ee708-WATERGRID-V2 (174 pairs, 104 estimates)
 * through MaritimeRoutePreviewService against real casms_core V52 tables:
 * happy new estimate, legacy+estimate preservation, snap-too-far, restricted, cross-cluster,
 * RBAC enforcement, and zero DB mutation invariant.
 */
@SpringBootTest
class PostgresRouteReferenceIntegrationTest {

    @Autowired JdbcTemplate jdbc;
    @Autowired MaritimeRoutePreviewService previewService;

    private UUID seedUser(String role) {
        UUID id = UUID.randomUUID();
        String username = "route-test-" + id.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO casms_core.app_user(id, username, role, status, password_hash)
                VALUES (?, ?, ?, 'ACTIVE', '$2a$10$7EqJtq98hPqEX7fNZaFWoOHi7q8x8G3H1b9rQ5M2mQ2b6sN8q0l2K')
                """, id, username, role);
        return id;
    }

    private UUID upsertPort(UUID actorId, String code, String name, double lat, double lon, boolean shoreAccess) {
        var existing = jdbc.queryForList("SELECT id FROM casms_core.port WHERE code = ?", code);
        if (!existing.isEmpty()) {
            return (UUID) existing.get(0).get("id");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO casms_core.port(id, code, name, country_code, created_by, point_kind, shore_access_confirmed, latitude, longitude, status)
                VALUES (?, ?, ?, 'VN', ?, 'PORT', ?, ?, ?, 'ACTIVE')
                """, id, code, name, actorId, shoreAccess, BigDecimal.valueOf(lat), BigDecimal.valueOf(lon));
        return id;
    }

    @Test
    void routeNetworkPreview_handlesAllReferenceOutcomesWithoutMutatingDb() {
        UUID opsId = seedUser("OPERATIONS_MANAGER");
        UUID cmId = seedUser("CRUISE_MANAGER");
        UUID smId = seedUser("SHIP_MANAGER");
        UUID paxId = seedUser("PASSENGER");

        CorePrincipal ops = new CorePrincipal(opsId, "ops@casms.local", HumanRole.OPERATIONS_MANAGER, 0L, null);
        CorePrincipal cm = new CorePrincipal(cmId, "cm@casms.local", HumanRole.CRUISE_MANAGER, 0L, null);
        CorePrincipal sm = new CorePrincipal(smId, "sm@casms.local", HumanRole.SHIP_MANAGER, 0L, null);
        CorePrincipal pax = new CorePrincipal(paxId, "pax@casms.local", HumanRole.PASSENGER, 0L, null);

        UUID pTc = upsertPort(opsId, "HL-TC", "Tuan Chau", 20.921, 106.989, true);
        UUID pQt = upsertPort(opsId, "HL-QT", "Ha Long Int", 20.951, 107.056, true);
        UUID pTt = upsertPort(opsId, "HL-TT", "Ti Top", 20.856, 107.087, true);
        UUID pSk = upsertPort(opsId, "QN-SK", "Sa Ky", 15.225, 108.927, true);
        UUID pBd = upsertPort(opsId, "QN-BD", "Ben Dinh Ly Son", 15.376, 109.091, true);
        UUID pVt = upsertPort(opsId, "NT-VT", "Nha Trang", 12.206, 109.214, true);
        UUID pMun = upsertPort(opsId, "NT-MUN", "Hon Mun", 12.171, 109.299, false);
        UUID pTs = upsertPort(opsId, "DN-TS", "Tien Sa", 16.115, 108.215, true);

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

        int legsBefore = jdbc.queryForObject("SELECT count(*) FROM casms_core.route_leg_version", Integer.class);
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

        // PG02: Existing legacy + new estimate (HL-TC -> HL-TT) -> legacy preserved separately!
        var rLeg = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pTt, null, onDate, "SHORTEST_DISTANCE", 15, 10));
        assertThat(rLeg.existingConfirmedRouteLegVersionId()).isEqualTo(legacyLegId);
        assertThat(rLeg.existingConfirmedDistanceNm()).isEqualByComparingTo("12.00");
        assertThat(rLeg.existingConfirmedSourceQuality()).isEqualTo("LEGACY_SCENARIO");
        assertThat(rLeg.estimateStatus()).isEqualTo("WATER_GEOMETRY_ESTIMATE");
        assertThat(rLeg.routeDistanceNm()).isEqualByComparingTo("7.542376");
        assertThat(rLeg.eligibleForAutoConfirmation()).isFalse();

        // PG03: Snap > 500m (QN-SK -> QN-BD) -> null distance, empty geometry
        var rSnap = previewService.previewRouteNetwork(cm, new RouteNetworkPreviewRequest(pSk, pBd, null, onDate, null, 0, 0));
        assertThat(rSnap.estimateStatus()).isEqualTo("ENDPOINT_SNAP_TOO_FAR");
        assertThat(rSnap.provenanceQuality()).isEqualTo("NO_ROUTE");
        assertThat(rSnap.routeDistanceNm()).isNull();
        assertThat(rSnap.geometry()).isEmpty();
        assertThat(rSnap.originSnapMeters()).isEqualByComparingTo("1114.10");

        // PG04: Restricted (NT-VT -> NT-MUN) -> RESTRICTED, null distance
        var rRest = previewService.previewRouteNetwork(sm, new RouteNetworkPreviewRequest(pVt, pMun, null, onDate, null, 0, 0));
        assertThat(rRest.provenanceQuality()).isEqualTo("RESTRICTED");
        assertThat(rRest.routeDistanceNm()).isNull();
        assertThat(rRest.geometry()).isEmpty();

        // PG05: Cross-cluster (HL-TC -> DN-TS) -> NO_ROUTE, null distance
        var rCross = previewService.previewRouteNetwork(ops, new RouteNetworkPreviewRequest(pTc, pTs, null, onDate, null, 0, 0));
        assertThat(rCross.estimateStatus()).isEqualTo("OUT_OF_REFERENCE_MATRIX");
        assertThat(rCross.provenanceQuality()).isEqualTo("NO_ROUTE");
        assertThat(rCross.routeDistanceNm()).isNull();

        // PG06: Legacy provenance audit reports catalog counts & classifies legacy leg
        var audit = previewService.auditLegacyRouteProvenance(ops);
        assertThat(audit.referenceCatalogVersion()).isEqualTo("OSM-VN-bbb05050d16ee708-WATERGRID-V2");
        assertThat(audit.referenceCatalogStatusCounts()).containsEntry("WATER_GEOMETRY_ESTIMATE", 104);
        assertThat(audit.countsBySourceQuality().getOrDefault("LEGACY_SCENARIO", 0)).isGreaterThanOrEqualTo(1);

        // PG07: RBAC — PASSENGER forbidden
        assertThatThrownBy(() -> previewService.previewRouteNetwork(pax, new RouteNetworkPreviewRequest(pTc, pQt, null, onDate, null, 0, 0)))
                .isInstanceOf(ResponseStatusException.class);

        // Zero DB mutation invariant
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.route_leg_version", Integer.class)).isEqualTo(legsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM casms_core.weather_reference", Integer.class)).isEqualTo(weatherRefsBefore);
    }
}
