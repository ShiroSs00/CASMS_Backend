package com.casms.coreiam;

import com.casms.coreiam.MaritimeRouteNetworkEngine.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * ROUTE-DATA-02 Targeted Unit Regression Suite (fixed inputs, zero live network).
 * Covers: WGS84 1 NM = 1852 m, near endpoints, directed graph, via-waypoint routing,
 * disconnected graph, land intersection & snap quarantine, invalid coords, missing/impossible speed,
 * no same-port leg, date/ship scope, access restrictions, versioned cache invalidation,
 * legacy scenario provenance classification, and idempotent batch importer rollback.
 */
class MaritimeRouteNetworkEngineTest {

    private static final LocalDate D2027 = LocalDate.of(2027, 1, 15);
    private static final LatLon TC = new LatLon(20.921, 106.989);
    private static final LatLon WP = new LatLon(20.890, 107.040);
    private static final LatLon TT = new LatLon(20.856, 107.087);
    private static final LatLon MUN = new LatLon(12.171, 109.299);

    private static NetworkEdge edge(
            String id, String from, String to, String cluster, String netVer,
            List<LatLon> geom, BigDecimal maxSpeed, BigDecimal maxDraft, UUID shipScope,
            LocalDate effFrom, LocalDate effTo, ProvenanceQuality q, double snapM, boolean land) {
        return new NetworkEdge(id, from, to, cluster, netVer, geom, null, maxSpeed, maxDraft, null,
                shipScope, effFrom, effTo, "TEST_NET", q, snapM, land, false, null);
    }

    @Test
    void wgs84Geodesic_exactNauticalMileConversion_nearEndpoints_andInvalidCoords() {
        // Exact 1 NM = 1852.0 m
        assertThat(MaritimeRouteNetworkEngine.metersToNauticalMiles(1852.0, 3))
                .isEqualByComparingTo("1.000");
        // Identical endpoints -> 0.0 m
        assertThat(MaritimeRouteNetworkEngine.inverseGeodesicMeters(TC, TC)).isZero();
        // Near endpoints (~111m for 0.001 deg lat)
        double nearM = MaritimeRouteNetworkEngine.inverseGeodesicMeters(TC, new LatLon(20.922, 106.989));
        assertThat(nearM).isBetween(105.0, 115.0);
        // Polyline >= straight-line lower bound
        BigDecimal straight = MaritimeRouteNetworkEngine.straightLineLowerBoundNm(TC, TT);
        BigDecimal poly = MaritimeRouteNetworkEngine.polylineDistanceNm(List.of(TC, WP, TT));
        assertThat(poly).isGreaterThanOrEqualTo(straight);

        // Invalid coordinates rejected fail-closed
        assertThatThrownBy(() -> new LatLon(0.0, 0.0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LatLon(91.0, 107.0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LatLon(20.0, 181.0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LatLon(Double.NaN, 107.0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void directedGraph_viaWaypoint_noSamePort_disconnected_andOneWay() {
        var eng = new MaritimeRouteNetworkEngine();
        eng.registerNode(new NetworkNode("HL-TC", UUID.randomUUID(), "NORTH", NodeKind.BERTH, TC, "TEST", "10m", AccessStatus.DEMO_CANDIDATE, "v1"));
        eng.registerNode(new NetworkNode("WP-1", null, "NORTH", NodeKind.WAYPOINT, WP, "TEST", "10m", AccessStatus.DEMO_CANDIDATE, "v1"));
        eng.registerNode(new NetworkNode("HL-TT", UUID.randomUUID(), "NORTH", NodeKind.ANCHORAGE, TT, "TEST", "10m", AccessStatus.DEMO_CANDIDATE, "v1"));
        eng.registerNode(new NetworkNode("HL-ISOLATED", UUID.randomUUID(), "NORTH", NodeKind.ANCHORAGE, new LatLon(20.790, 107.120), "TEST", "10m", AccessStatus.DEMO_CANDIDATE, "v1"));

        // One-way A -> WP -> B (3-vertex curved edges so VALIDATED_GEOMETRY passes!)
        assertThat(eng.registerEdge(edge("e1", "HL-TC", "WP-1", "NORTH", "v1",
                List.of(TC, new LatLon(20.905, 107.015), WP), new BigDecimal("10.0"), new BigDecimal("4.0"), null,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), ProvenanceQuality.VALIDATED_GEOMETRY, 50.0, false)).valid()).isTrue();
        assertThat(eng.registerEdge(edge("e2", "WP-1", "HL-TT", "NORTH", "v1",
                List.of(WP, new LatLon(20.872, 107.064), TT), null, new BigDecimal("4.0"), null,
                LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), ProvenanceQuality.NETWORK_ESTIMATE, 80.0, false)).valid()).isTrue();

        var ship = new ShipConstraints(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("14.0"), new BigDecimal("12.0"), new BigDecimal("3.2"), new BigDecimal("12.0"));

        // Same-port leg rejected
        var same = eng.computeRoute("HL-TC", "HL-TC", ship, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 15, 10);
        assertThat(same.provenanceQuality()).isEqualTo(ProvenanceQuality.NO_ROUTE);
        assertThat(same.reason()).isEqualTo("SAME_PORT_LEG_FORBIDDEN");

        // Forward A -> WP -> B succeeds, preserves intermediate waypoint, worst quality = NETWORK_ESTIMATE, never auto-confirmed
        var fwd = eng.computeRoute("HL-TC", "HL-TT", ship, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 15, 10);
        assertThat(fwd.provenanceQuality()).isEqualTo(ProvenanceQuality.NETWORK_ESTIMATE);
        assertThat(fwd.eligibleForAutoConfirmation()).isFalse();
        assertThat(fwd.intermediateWaypointIds()).containsExactly("WP-1");
        assertThat(fwd.edgeIds()).containsExactly("e1", "e2");
        assertThat(fwd.fullGeometry()).hasSize(5); // 3 + 3 - 1 shared join vertex
        assertThat(fwd.travelTime().status()).isEqualTo("COMPUTED");
        assertThat(fwd.travelTime().planningMinimumMinutes()).isEqualTo(
                Math.max(fwd.travelTime().nominalTravelMinutes(), fwd.travelTime().physicalMinimumMinutes()) + 15);
        assertThat(fwd.travelTime().recommendedMinutes()).isEqualTo(fwd.travelTime().planningMinimumMinutes() + 10);

        // Reverse B -> A has no edge (directed!) -> NO_ROUTE
        var rev = eng.computeRoute("HL-TT", "HL-TC", ship, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 15, 10);
        assertThat(rev.provenanceQuality()).isEqualTo(ProvenanceQuality.NO_ROUTE);

        // Disconnected node -> NO_ROUTE
        var disc = eng.computeRoute("HL-TC", "HL-ISOLATED", ship, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 15, 10);
        assertThat(disc.provenanceQuality()).isEqualTo(ProvenanceQuality.NO_ROUTE);

        // Cache hit on identical key; cache miss when coordinateRevision or networkVersion changes
        var hit = eng.computeRoute("HL-TC", "HL-TT", ship, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 15, 10);
        assertThat(hit.cacheHit()).isTrue();
        var missCoord = eng.computeRoute("HL-TC", "HL-TT", ship, WeightPolicy.SHORTEST_DISTANCE, "v1", "r2", D2027, 15, 10);
        assertThat(missCoord.cacheHit()).isFalse();
    }

    @Test
    void quarantineGuards_landIntersection_excessiveSnap_coarse2Vertex_andScopeChecks() {
        var eng = new MaritimeRouteNetworkEngine(1000.0);
        eng.registerNode(new NetworkNode("A", UUID.randomUUID(), "NORTH", NodeKind.BERTH, TC, "TEST", "10m", AccessStatus.DEMO_CANDIDATE, "v1"));
        eng.registerNode(new NetworkNode("B", UUID.randomUUID(), "NORTH", NodeKind.ANCHORAGE, TT, "TEST", "10m", AccessStatus.DEMO_CANDIDATE, "v1"));
        eng.registerNode(new NetworkNode("R", UUID.randomUUID(), "NORTH", NodeKind.ANCHORAGE, MUN, "TEST", "10m", AccessStatus.RESTRICTED, "v1"));

        // Land intersection -> quarantined
        assertThat(eng.registerEdge(edge("land", "A", "B", "NORTH", "v1", List.of(TC, WP, TT),
                null, null, null, null, null, ProvenanceQuality.NETWORK_ESTIMATE, 50.0, true)).quarantined()).isTrue();
        // Excessive snap (> 1000m) -> quarantined
        assertThat(eng.registerEdge(edge("snap", "A", "B", "NORTH", "v1", List.of(TC, WP, TT),
                null, null, null, null, null, ProvenanceQuality.NETWORK_ESTIMATE, 2500.0, false)).quarantined()).isTrue();
        // Coarse 2-vertex straight line claiming VALIDATED_GEOMETRY -> quarantined
        assertThat(eng.registerEdge(edge("coarse", "A", "B", "NORTH", "v1", List.of(TC, TT),
                null, null, null, null, null, ProvenanceQuality.VALIDATED_GEOMETRY, 50.0, false)).quarantined()).isTrue();

        // Register valid edge with draft <= 3.5m & valid only in 2027-01
        assertThat(eng.registerEdge(edge("ok", "A", "B", "NORTH", "v1", List.of(TC, WP, TT),
                null, new BigDecimal("3.5"), null, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 31),
                ProvenanceQuality.NETWORK_ESTIMATE, 50.0, false)).valid()).isTrue();

        // Deep-draft ship (4.5m > 3.5m) -> NO_ROUTE
        var deepShip = new ShipConstraints(UUID.randomUUID(), null, new BigDecimal("14.0"), new BigDecimal("12.0"), new BigDecimal("4.5"), null);
        assertThat(eng.computeRoute("A", "B", deepShip, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 0, 0).provenanceQuality())
                .isEqualTo(ProvenanceQuality.NO_ROUTE);
        // Out-of-date -> NO_ROUTE
        var okShip = new ShipConstraints(UUID.randomUUID(), null, new BigDecimal("14.0"), new BigDecimal("12.0"), new BigDecimal("3.0"), null);
        assertThat(eng.computeRoute("A", "B", okShip, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", LocalDate.of(2027, 2, 15), 0, 0).provenanceQuality())
                .isEqualTo(ProvenanceQuality.NO_ROUTE);
        // Restricted endpoint -> RESTRICTED
        assertThat(eng.computeRoute("A", "R", okShip, WeightPolicy.SHORTEST_DISTANCE, "v1", "r1", D2027, 0, 0).provenanceQuality())
                .isEqualTo(ProvenanceQuality.RESTRICTED);
    }

    @Test
    void travelTime_missingSpeed_impossibleSpeed_legacyClassification_andIdempotentImporterRollback() {
        var missingSpeed = MaritimeRouteNetworkEngine.computeTravelTime(List.of(), new BigDecimal("10.0"), null, 15, 10);
        assertThat(missingSpeed.status()).isEqualTo("INSUFFICIENT_DATA");
        assertThat(missingSpeed.planningMinimumMinutes()).isNull();

        var impossibleSpeed = MaritimeRouteNetworkEngine.computeTravelTime(
                List.of(), new BigDecimal("10.0"),
                new ShipConstraints(null, null, new BigDecimal("10.0"), new BigDecimal("14.0"), null, null), 15, 10);
        assertThat(impossibleSpeed.status()).isEqualTo("IMPOSSIBLE_SPEED");

        assertThat(MaritimeRouteNetworkEngine.classifyLegacySourceReference("GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION"))
                .isEqualTo(ProvenanceQuality.LEGACY_SCENARIO);

        // Idempotent importer: duplicate skip + atomic rollback on hash conflict
        var importer = new IdempotentEdgeImporter();
        NetworkEdge eOk = edge("k1", "A", "B", "NORTH", "v1", List.of(TC, WP, TT),
                null, null, null, null, null, ProvenanceQuality.NETWORK_ESTIMATE, 50.0, false);
        NetworkEdge eLand = edge("k2", "A", "B", "NORTH", "v1", List.of(TC, WP, TT),
                null, null, null, null, null, ProvenanceQuality.NETWORK_ESTIMATE, 50.0, true);
        String h1 = MaritimeRouteNetworkEngine.sha256Hex("k1:v1");

        var r1 = importer.importBatch("b1", List.of(
                new ImportBatchItem("k1", h1, eOk),
                new ImportBatchItem("k1", h1, eOk),
                new ImportBatchItem("k2", MaritimeRouteNetworkEngine.sha256Hex("k2:v1"), eLand)), 1000.0, true);
        assertThat(r1.committed()).isTrue();
        assertThat(r1.importedCount()).isEqualTo(1);
        assertThat(r1.duplicateSkippedCount()).isEqualTo(1);
        assertThat(r1.quarantinedCount()).isEqualTo(1);
        assertThat(importer.committedCount()).isEqualTo(1);

        // Conflicting payload hash for k1 + new k3 -> atomic rollback leaves committedCount == 1!
        var rConflict = importer.importBatch("b2", List.of(
                new ImportBatchItem("k3", MaritimeRouteNetworkEngine.sha256Hex("k3:v1"), eOk),
                new ImportBatchItem("k1", MaritimeRouteNetworkEngine.sha256Hex("k1:CONFLICT"), eOk)), 1000.0, true);
        assertThat(rConflict.committed()).isFalse();
        assertThat(rConflict.rejectedConflictCount()).isEqualTo(1);
        assertThat(importer.committedCount()).isEqualTo(1);
    }
}
