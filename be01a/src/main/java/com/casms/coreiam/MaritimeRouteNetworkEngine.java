package com.casms.coreiam;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.sf.geographiclib.Geodesic;
import net.sf.geographiclib.GeodesicData;

/**
 * ROUTE-DATA-02: Pure deterministic maritime geodesic, directed network routing (Dijkstra),
 * geometry/snap quarantine, travel-time planning calculator, versioned cache, and idempotent
 * reference manifest importer.
 *
 * Non-negotiable invariants:
 * - Uses official GeographicLib WGS84 inverse geodesic (1 NM = 1852.0 m exact).
 * - Never substitutes straight-line Haversine * factor or |d(hub,A)-d(hub,B)| as maritime distance.
 * - Quarantines land-intersecting, excessive-snap, zero/negative, or coarse 2-vertex straight-line edges.
 * - Strictly separates ProvenanceQuality from CONFIRMED approval (eligibleForAutoConfirmation is ALWAYS false).
 * - Preserves full intermediate waypoints & concatenated polyline geometry without adding dwell at pass-through waypoints.
 * - Never fills 0 for missing speed or missing distance; rejects planningKnots > maxKnots.
 * - Not a certified navigation or ENC system; planning decision support only.
 */
final class MaritimeRouteNetworkEngine {
    static final double NAUTICAL_MILE_METERS = 1852.0;
    static final double DEFAULT_MAX_SNAP_METERS = 2000.0;

    enum ProvenanceQuality {
        VERIFIED_REFERENCE,
        VALIDATED_GEOMETRY,
        PROVIDER_ESTIMATE,
        NETWORK_ESTIMATE,
        STRAIGHT_LINE_REFERENCE,
        LEGACY_SCENARIO,
        NO_ROUTE,
        RESTRICTED
    }

    enum NodeKind {
        BERTH, PORT_APPROACH, ANCHORAGE, WAYPOINT
    }

    enum AccessStatus {
        CONFIRMED_PASSENGER, DEMO_CANDIDATE, NO_SHORE_ACCESS, RESTRICTED, UNVERIFIED
    }

    enum WeightPolicy {
        SHORTEST_DISTANCE, FASTEST_TIME
    }

    record LatLon(double lat, double lon) {
        LatLon {
            if (!Double.isFinite(lat) || !Double.isFinite(lon)
                    || lat < -90.0 || lat > 90.0
                    || lon < -180.0 || lon > 180.0
                    || (lat == 0.0 && lon == 0.0)) {
                throw new IllegalArgumentException("Invalid WGS84 coordinates: (" + lat + ", " + lon + ")");
            }
        }
    }

    record NetworkNode(
            String nodeId,
            UUID portId,
            String clusterCode,
            NodeKind nodeKind,
            LatLon coordinates,
            String sourceCode,
            String coordinatePrecision,
            AccessStatus accessStatus,
            String networkVersion
    ) {}

    record NetworkEdge(
            String edgeId,
            String fromNodeId,
            String toNodeId,
            String clusterCode,
            String networkVersion,
            List<LatLon> geometry,
            BigDecimal declaredDistanceNm,
            BigDecimal maxSpeedKnots,
            BigDecimal maxDraftMeters,
            BigDecimal maxBeamMeters,
            UUID shipScopeId,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String sourceCode,
            ProvenanceQuality provenanceQuality,
            double snapDistanceMeters,
            boolean crossesLand,
            boolean quarantined,
            String quarantineReason
    ) {}

    record EdgeValidationResult(
            boolean valid,
            boolean quarantined,
            BigDecimal computedGeodesicNm,
            BigDecimal straightLineLowerBoundNm,
            String reason
    ) {}

    record ShipConstraints(
            UUID shipId,
            UUID shipModelVersionId,
            BigDecimal maxSpeedKnots,
            BigDecimal planningSpeedKnots,
            BigDecimal draftMeters,
            BigDecimal beamMeters
    ) {}

    record TravelTimeBreakdown(
            String status, // COMPUTED, INSUFFICIENT_DATA, IMPOSSIBLE_SPEED
            Integer physicalMinimumMinutes,
            Integer nominalTravelMinutes,
            Integer mandatoryBufferMinutes,
            Integer planningMinimumMinutes,
            Integer optionalReserveMinutes,
            Integer recommendedMinutes,
            String reason
    ) {}

    record RouteComputationResult(
            String originNodeId,
            String destinationNodeId,
            String clusterCode,
            String networkVersion,
            WeightPolicy policy,
            ProvenanceQuality provenanceQuality,
            boolean eligibleForAutoConfirmation,
            boolean cacheHit,
            BigDecimal totalDistanceNm,
            BigDecimal straightLineLowerBoundNm,
            List<String> edgeIds,
            List<String> intermediateWaypointIds,
            List<LatLon> fullGeometry,
            TravelTimeBreakdown travelTime,
            String reason,
            List<String> advisories
    ) {}

    record CacheKey(
            String originNodeId,
            String destinationNodeId,
            UUID shipId,
            UUID shipModelVersionId,
            WeightPolicy policy,
            String networkVersion,
            String coordinateRevision,
            LocalDate effectiveDate
    ) {}

    // --- WGS84 Inverse Geodesic (GeographicLib Charles Karney) ---

    static double inverseGeodesicMeters(LatLon a, LatLon b) {
        Objects.requireNonNull(a, "origin coordinates required");
        Objects.requireNonNull(b, "destination coordinates required");
        if (a.lat() == b.lat() && a.lon() == b.lon()) {
            return 0.0;
        }
        GeodesicData g = Geodesic.WGS84.Inverse(a.lat(), a.lon(), b.lat(), b.lon());
        return Double.isFinite(g.s12) && g.s12 >= 0.0 ? g.s12 : 0.0;
    }

    static double polylineDistanceMeters(List<LatLon> polyline) {
        if (polyline == null || polyline.size() < 2) {
            return 0.0;
        }
        double total = 0.0;
        for (int i = 1; i < polyline.size(); i++) {
            total += inverseGeodesicMeters(polyline.get(i - 1), polyline.get(i));
        }
        return total;
    }

    static BigDecimal metersToNauticalMiles(double meters, int scale) {
        if (!Double.isFinite(meters) || meters < 0.0) {
            throw new IllegalArgumentException("Distance meters must be finite and non-negative");
        }
        return BigDecimal.valueOf(meters / NAUTICAL_MILE_METERS).setScale(scale, RoundingMode.HALF_UP);
    }

    static BigDecimal straightLineLowerBoundNm(LatLon a, LatLon b) {
        return metersToNauticalMiles(inverseGeodesicMeters(a, b), 3);
    }

    static BigDecimal polylineDistanceNm(List<LatLon> polyline) {
        return metersToNauticalMiles(polylineDistanceMeters(polyline), 3);
    }

    // --- Edge Geometry & Quarantine Validation ---

    static EdgeValidationResult validateEdge(NetworkEdge edge, double maxAllowedSnapMeters) {
        if (edge == null) {
            return new EdgeValidationResult(false, true, null, null, "NULL_EDGE");
        }
        if (edge.fromNodeId() == null || edge.toNodeId() == null || edge.fromNodeId().equals(edge.toNodeId())) {
            return new EdgeValidationResult(false, true, null, null, "SAME_PORT_OR_MISSING_ENDPOINTS");
        }
        if (edge.quarantined()) {
            return new EdgeValidationResult(false, true, null, null,
                    edge.quarantineReason() == null ? "PRE_QUARANTINED" : edge.quarantineReason());
        }
        if (edge.crossesLand()) {
            return new EdgeValidationResult(false, true, null, null, "LAND_INTERSECTION");
        }
        if (edge.snapDistanceMeters() > maxAllowedSnapMeters) {
            return new EdgeValidationResult(false, true, null, null,
                    "EXCESSIVE_SNAP_DISTANCE_" + Math.round(edge.snapDistanceMeters()) + "M");
        }
        if (edge.geometry() == null || edge.geometry().size() < 2) {
            return new EdgeValidationResult(false, true, null, null, "MISSING_GEOMETRY");
        }
        double geomMeters = polylineDistanceMeters(edge.geometry());
        if (geomMeters <= 0.0) {
            return new EdgeValidationResult(false, true, BigDecimal.ZERO, BigDecimal.ZERO, "ZERO_OR_NEGATIVE_DISTANCE");
        }
        BigDecimal geomNm = metersToNauticalMiles(geomMeters, 3);
        BigDecimal lowerNm = straightLineLowerBoundNm(
                edge.geometry().get(0), edge.geometry().get(edge.geometry().size() - 1));
        if (geomNm.compareTo(lowerNm.multiply(new BigDecimal("0.99"))) < 0) {
            return new EdgeValidationResult(false, true, geomNm, lowerNm, "GEOMETRY_SHORTER_THAN_GEODESIC_LOWER_BOUND");
        }
        if (edge.provenanceQuality() == ProvenanceQuality.VALIDATED_GEOMETRY && edge.geometry().size() == 2) {
            return new EdgeValidationResult(false, true, geomNm, lowerNm, "COARSE_2_VERTEX_STRAIGHT_LINE_NOT_VALIDATED");
        }
        if (edge.declaredDistanceNm() != null && edge.declaredDistanceNm().compareTo(BigDecimal.ZERO) <= 0) {
            return new EdgeValidationResult(false, true, geomNm, lowerNm, "NON_POSITIVE_DECLARED_DISTANCE");
        }
        return new EdgeValidationResult(true, false, geomNm, lowerNm, "OK");
    }

    // --- Travel Time Calculation (Strict ItineraryFeasibilityEngine Contract) ---

    static TravelTimeBreakdown computeTravelTime(
            List<NetworkEdge> pathEdges,
            BigDecimal totalDistanceNm,
            ShipConstraints ship,
            int mandatoryBufferMinutes,
            int optionalReserveMinutes) {
        if (mandatoryBufferMinutes < 0 || optionalReserveMinutes < 0) {
            return new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null,
                    "Buffer hoặc dự phòng âm không hợp lệ.");
        }
        if (totalDistanceNm == null || totalDistanceNm.compareTo(BigDecimal.ZERO) <= 0) {
            return new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null,
                    "Thiếu khoảng cách tuyến hàng hải hợp lệ.");
        }
        if (ship == null || ship.maxSpeedKnots() == null || ship.maxSpeedKnots().compareTo(BigDecimal.ZERO) <= 0) {
            return new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null,
                    "Thiếu vận tốc tối đa (max_speed_knots) của tàu.");
        }
        BigDecimal maxKnots = ship.maxSpeedKnots();
        BigDecimal planKnots = ship.planningSpeedKnots() != null ? ship.planningSpeedKnots() : maxKnots;
        if (planKnots.compareTo(BigDecimal.ZERO) <= 0) {
            return new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null,
                    "Vận tốc hành trình danh định không hợp lệ.");
        }
        if (planKnots.compareTo(maxKnots) > 0) {
            return new TravelTimeBreakdown("IMPOSSIBLE_SPEED", null, null, null, null, null, null,
                    "Vận tốc lập kế hoạch (" + planKnots + " kn) vượt quá vận tốc tối đa (" + maxKnots + " kn).");
        }

        double physicalMinsExact = 0.0;
        double nominalMinsExact = 0.0;
        if (pathEdges != null && !pathEdges.isEmpty()) {
            for (NetworkEdge e : pathEdges) {
                BigDecimal edgeNm = polylineDistanceNm(e.geometry());
                BigDecimal effMax = (e.maxSpeedKnots() != null && e.maxSpeedKnots().compareTo(BigDecimal.ZERO) > 0)
                        ? maxKnots.min(e.maxSpeedKnots()) : maxKnots;
                BigDecimal effPlan = (e.maxSpeedKnots() != null && e.maxSpeedKnots().compareTo(BigDecimal.ZERO) > 0)
                        ? planKnots.min(e.maxSpeedKnots()) : planKnots;
                physicalMinsExact += (60.0 * edgeNm.doubleValue()) / effMax.doubleValue();
                nominalMinsExact += (60.0 * edgeNm.doubleValue()) / effPlan.doubleValue();
            }
        } else {
            physicalMinsExact = (60.0 * totalDistanceNm.doubleValue()) / maxKnots.doubleValue();
            nominalMinsExact = (60.0 * totalDistanceNm.doubleValue()) / planKnots.doubleValue();
        }
        int physicalMin = (int) Math.ceil(physicalMinsExact - 1e-9);
        int nominalMin = (int) Math.ceil(nominalMinsExact - 1e-9);
        int planningMin = Math.max(nominalMin, physicalMin) + mandatoryBufferMinutes;
        int recommendedMin = planningMin + optionalReserveMinutes;
        return new TravelTimeBreakdown("COMPUTED", physicalMin, nominalMin, mandatoryBufferMinutes,
                planningMin, optionalReserveMinutes, recommendedMin, null);
    }

    // --- Directed Dijkstra Router + Versioned Cache ---

    private final Map<String, NetworkNode> nodes = new ConcurrentHashMap<>();
    private final Map<String, List<NetworkEdge>> adjacency = new ConcurrentHashMap<>();
    private final Map<CacheKey, RouteComputationResult> cache = new ConcurrentHashMap<>();
    private final double maxAllowedSnapMeters;

    MaritimeRouteNetworkEngine() {
        this(DEFAULT_MAX_SNAP_METERS);
    }

    MaritimeRouteNetworkEngine(double maxAllowedSnapMeters) {
        this.maxAllowedSnapMeters = maxAllowedSnapMeters;
    }

    void registerNode(NetworkNode node) {
        Objects.requireNonNull(node, "node required");
        nodes.put(node.nodeId(), node);
    }

    EdgeValidationResult registerEdge(NetworkEdge edge) {
        EdgeValidationResult val = validateEdge(edge, maxAllowedSnapMeters);
        if (val.valid()) {
            adjacency.computeIfAbsent(edge.fromNodeId(), k -> Collections.synchronizedList(new ArrayList<>())).add(edge);
        }
        return val;
    }

    void clearCache() {
        cache.clear();
    }

    int cacheSize() {
        return cache.size();
    }

    RouteComputationResult computeRoute(
            String originNodeId,
            String destinationNodeId,
            ShipConstraints ship,
            WeightPolicy policy,
            String networkVersion,
            String coordinateRevision,
            LocalDate effectiveDate,
            int mandatoryBufferMinutes,
            int optionalReserveMinutes) {
        if (originNodeId == null || destinationNodeId == null || originNodeId.equals(destinationNodeId)) {
            return new RouteComputationResult(originNodeId, destinationNodeId, null, networkVersion, policy,
                    ProvenanceQuality.NO_ROUTE, false, false, null, null,
                    List.of(), List.of(), List.of(),
                    new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null, "Không cho phép chặng cùng cảng."),
                    "SAME_PORT_LEG_FORBIDDEN", List.of("Điểm đi và điểm đến không được trùng nhau."));
        }
        NetworkNode origin = nodes.get(originNodeId);
        NetworkNode dest = nodes.get(destinationNodeId);
        if (origin == null || dest == null) {
            return new RouteComputationResult(originNodeId, destinationNodeId, null, networkVersion, policy,
                    ProvenanceQuality.NO_ROUTE, false, false, null, null,
                    List.of(), List.of(), List.of(),
                    new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null, "Thiếu node tọa độ trong mạng tuyến."),
                    "ENDPOINT_NOT_FOUND", List.of("Điểm đi hoặc điểm đến chưa có trong mạng tuyến."));
        }

        BigDecimal lowerBoundNm = straightLineLowerBoundNm(origin.coordinates(), dest.coordinates());
        if (origin.accessStatus() == AccessStatus.RESTRICTED || dest.accessStatus() == AccessStatus.RESTRICTED) {
            return new RouteComputationResult(originNodeId, destinationNodeId, origin.clusterCode(), networkVersion, policy,
                    ProvenanceQuality.RESTRICTED, false, false, null, lowerBoundNm,
                    List.of(), List.of(), List.of(),
                    new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null, "Điểm dừng bị hạn chế tiếp cận hành khách."),
                    "ENDPOINT_ACCESS_RESTRICTED", List.of("Ít nhất một điểm có trạng thái RESTRICTED."));
        }
        if (!Objects.equals(origin.clusterCode(), dest.clusterCode())) {
            return new RouteComputationResult(originNodeId, destinationNodeId, origin.clusterCode(), networkVersion, policy,
                    ProvenanceQuality.NO_ROUTE, false, false, null, lowerBoundNm,
                    List.of(), List.of(), List.of(),
                    new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null, "Không tự nối chặng xuyên cụm chưa được phê duyệt."),
                    "CROSS_CLUSTER_NOT_AUTHORIZED",
                    List.of("Cụm điểm đi (" + origin.clusterCode() + ") khác cụm điểm đến (" + dest.clusterCode() + ")."));
        }

        CacheKey key = new CacheKey(
                originNodeId, destinationNodeId,
                ship == null ? null : ship.shipId(),
                ship == null ? null : ship.shipModelVersionId(),
                policy, networkVersion, coordinateRevision, effectiveDate);
        RouteComputationResult cached = cache.get(key);
        if (cached != null) {
            return new RouteComputationResult(
                    cached.originNodeId(), cached.destinationNodeId(), cached.clusterCode(), cached.networkVersion(),
                    cached.policy(), cached.provenanceQuality(), false, true,
                    cached.totalDistanceNm(), cached.straightLineLowerBoundNm(),
                    cached.edgeIds(), cached.intermediateWaypointIds(), cached.fullGeometry(),
                    cached.travelTime(), cached.reason(), cached.advisories());
        }

        // Dijkstra shortest path over directed, non-negative eligible edges
        record State(String nodeId, double cost) {}
        Map<String, Double> dist = new HashMap<>();
        Map<String, NetworkEdge> prevEdge = new HashMap<>();
        PriorityQueue<State> pq = new PriorityQueue<>(Comparator.comparingDouble(State::cost));
        dist.put(originNodeId, 0.0);
        pq.add(new State(originNodeId, 0.0));

        while (!pq.isEmpty()) {
            State cur = pq.poll();
            if (cur.cost() > dist.getOrDefault(cur.nodeId(), Double.POSITIVE_INFINITY)) continue;
            if (cur.nodeId().equals(destinationNodeId)) break;

            List<NetworkEdge> outEdges = adjacency.getOrDefault(cur.nodeId(), List.of());
            for (NetworkEdge e : outEdges) {
                if (!isEdgeEligible(e, origin.clusterCode(), networkVersion, effectiveDate, ship)) continue;
                double w = edgeWeight(e, policy, ship);
                if (!Double.isFinite(w) || w < 0.0) continue;
                double cand = cur.cost() + w;
                if (cand < dist.getOrDefault(e.toNodeId(), Double.POSITIVE_INFINITY)) {
                    dist.put(e.toNodeId(), cand);
                    prevEdge.put(e.toNodeId(), e);
                    pq.add(new State(e.toNodeId(), cand));
                }
            }
        }

        if (!prevEdge.containsKey(destinationNodeId)) {
            RouteComputationResult noRoute = new RouteComputationResult(
                    originNodeId, destinationNodeId, origin.clusterCode(), networkVersion, policy,
                    ProvenanceQuality.NO_ROUTE, false, false, null, lowerBoundNm,
                    List.of(), List.of(), List.of(),
                    new TravelTimeBreakdown("INSUFFICIENT_DATA", null, null, null, null, null, null,
                            "Không tìm thấy tuyến biển hợp lệ trong mạng lưới hiện tại."),
                    "NO_ELIGIBLE_MARITIME_PATH",
                    List.of("Khoảng cách thẳng WGS84 tham chiếu: " + lowerBoundNm + " NM (KHÔNG phải tuyến hàng hải)."));
            cache.put(key, noRoute);
            return noRoute;
        }

        List<NetworkEdge> path = new ArrayList<>();
        String cur = destinationNodeId;
        while (!cur.equals(originNodeId)) {
            NetworkEdge e = prevEdge.get(cur);
            path.add(e);
            cur = e.fromNodeId();
        }
        Collections.reverse(path);

        List<String> edgeIds = new ArrayList<>();
        List<String> intermediateWaypoints = new ArrayList<>();
        List<LatLon> fullGeometry = new ArrayList<>();
        ProvenanceQuality worstQuality = ProvenanceQuality.VERIFIED_REFERENCE;
        List<ProvenanceQuality> qualityOrder = List.of(
                ProvenanceQuality.VERIFIED_REFERENCE,
                ProvenanceQuality.VALIDATED_GEOMETRY,
                ProvenanceQuality.PROVIDER_ESTIMATE,
                ProvenanceQuality.NETWORK_ESTIMATE,
                ProvenanceQuality.STRAIGHT_LINE_REFERENCE,
                ProvenanceQuality.LEGACY_SCENARIO);

        for (int i = 0; i < path.size(); i++) {
            NetworkEdge e = path.get(i);
            edgeIds.add(e.edgeId());
            if (i > 0) {
                intermediateWaypoints.add(e.fromNodeId());
            }
            for (int j = 0; j < e.geometry().size(); j++) {
                if (i > 0 && j == 0) continue; // avoid duplicate join vertex
                fullGeometry.add(e.geometry().get(j));
            }
            if (qualityOrder.indexOf(e.provenanceQuality()) > qualityOrder.indexOf(worstQuality)) {
                worstQuality = e.provenanceQuality();
            }
        }

        BigDecimal totalNm = polylineDistanceNm(fullGeometry);
        TravelTimeBreakdown tt = computeTravelTime(path, totalNm, ship, mandatoryBufferMinutes, optionalReserveMinutes);
        List<String> advisories = new ArrayList<>();
        advisories.add("Chỉ phục vụ lập kế hoạch (planning estimate); KHÔNG phải hướng dẫn điều tàu hay ENC chứng nhận.");
        if (!intermediateWaypoints.isEmpty()) {
            advisories.add("Tuyến đi qua " + intermediateWaypoints.size()
                    + " điểm trung gian (không tự cộng thời gian lưu cảng tại waypoint trung gian).");
        }

        RouteComputationResult result = new RouteComputationResult(
                originNodeId, destinationNodeId, origin.clusterCode(), networkVersion, policy,
                worstQuality, false, false, totalNm, lowerBoundNm,
                List.copyOf(edgeIds), List.copyOf(intermediateWaypoints), List.copyOf(fullGeometry),
                tt, "ROUTE_COMPUTED", List.copyOf(advisories));
        cache.put(key, result);
        return result;
    }

    private static boolean isEdgeEligible(
            NetworkEdge e, String clusterCode, String networkVersion, LocalDate effectiveDate, ShipConstraints ship) {
        if (e.quarantined() || e.crossesLand()) return false;
        if (!Objects.equals(e.clusterCode(), clusterCode)) return false;
        if (networkVersion != null && !networkVersion.equals(e.networkVersion())) return false;
        if (effectiveDate != null) {
            if (e.effectiveFrom() != null && effectiveDate.isBefore(e.effectiveFrom())) return false;
            if (e.effectiveTo() != null && effectiveDate.isAfter(e.effectiveTo())) return false;
        }
        if (ship != null) {
            if (e.shipScopeId() != null && !e.shipScopeId().equals(ship.shipId())) return false;
            if (e.maxDraftMeters() != null && ship.draftMeters() != null
                    && ship.draftMeters().compareTo(e.maxDraftMeters()) > 0) return false;
            if (e.maxBeamMeters() != null && ship.beamMeters() != null
                    && ship.beamMeters().compareTo(e.maxBeamMeters()) > 0) return false;
        }
        return true;
    }

    private static double edgeWeight(NetworkEdge e, WeightPolicy policy, ShipConstraints ship) {
        double nm = polylineDistanceNm(e.geometry()).doubleValue();
        if (policy == WeightPolicy.FASTEST_TIME) {
            BigDecimal vesselKnots = (ship != null && ship.planningSpeedKnots() != null)
                    ? ship.planningSpeedKnots()
                    : (ship != null && ship.maxSpeedKnots() != null ? ship.maxSpeedKnots() : BigDecimal.TEN);
            BigDecimal effKnots = (e.maxSpeedKnots() != null && e.maxSpeedKnots().compareTo(BigDecimal.ZERO) > 0)
                    ? vesselKnots.min(e.maxSpeedKnots()) : vesselKnots;
            return (60.0 * nm) / effKnots.doubleValue();
        }
        return nm;
    }

    /**
     * Classifies legacy route_leg_version sourceReference into ProvenanceQuality without mutating DB rows.
     */
    static ProvenanceQuality classifyLegacySourceReference(String sourceReference) {
        if (sourceReference == null || sourceReference.isBlank()) {
            return ProvenanceQuality.NO_ROUTE;
        }
        String u = sourceReference.toUpperCase();
        if (u.contains("GEODESIC_X1_6_PLUS_1_NM") || u.contains("SCENARIO_NOT_NAVIGATION") || u.contains("DEMO")) {
            return ProvenanceQuality.LEGACY_SCENARIO;
        }
        if (u.contains("EUROSTAT") || u.contains("SEAROUTE") || u.contains("MARNET")) {
            return ProvenanceQuality.NETWORK_ESTIMATE;
        }
        if (u.contains("SEAROUTES_API") || u.contains("PROVIDER")) {
            return ProvenanceQuality.PROVIDER_ESTIMATE;
        }
        if (u.contains("PUB151") || u.contains("VINAMARINE") || u.contains("2119/QĐ-UBND") || u.contains("OFFICIAL")) {
            return ProvenanceQuality.VERIFIED_REFERENCE;
        }
        return ProvenanceQuality.STRAIGHT_LINE_REFERENCE;
    }

    // --- Idempotent Reference Manifest & Batch Importer with Rollback Accounting ---

    record ImportBatchItem(String itemKey, String payloadHash, NetworkEdge edge) {}

    record ImportBatchReport(
            String batchId,
            boolean committed,
            int importedCount,
            int duplicateSkippedCount,
            int quarantinedCount,
            int rejectedConflictCount,
            List<String> errors
    ) {}

    static final class IdempotentEdgeImporter {
        private final Map<String, String> committedHashes = new LinkedHashMap<>();
        private final Map<String, NetworkEdge> committedEdges = new LinkedHashMap<>();

        ImportBatchReport importBatch(String batchId, List<ImportBatchItem> items, double maxSnapMeters, boolean atomicRollbackOnConflict) {
            Map<String, String> stagedHashes = new LinkedHashMap<>();
            Map<String, NetworkEdge> stagedEdges = new LinkedHashMap<>();
            int imported = 0;
            int dupes = 0;
            int quarantined = 0;
            int conflicts = 0;
            List<String> errors = new ArrayList<>();

            for (ImportBatchItem item : items) {
                String existingHash = committedHashes.containsKey(item.itemKey())
                        ? committedHashes.get(item.itemKey())
                        : stagedHashes.get(item.itemKey());
                if (existingHash != null) {
                    if (existingHash.equals(item.payloadHash())) {
                        dupes++;
                        continue;
                    }
                    conflicts++;
                    errors.add("CONFLICT key=" + item.itemKey() + " existingHash=" + existingHash + " newHash=" + item.payloadHash());
                    if (atomicRollbackOnConflict) {
                        return new ImportBatchReport(batchId, false, 0, dupes, quarantined, conflicts, List.copyOf(errors));
                    }
                    continue;
                }
                EdgeValidationResult val = validateEdge(item.edge(), maxSnapMeters);
                if (!val.valid()) {
                    quarantined++;
                    errors.add("QUARANTINED key=" + item.itemKey() + " reason=" + val.reason());
                    continue;
                }
                stagedHashes.put(item.itemKey(), item.payloadHash());
                stagedEdges.put(item.itemKey(), item.edge());
                imported++;
            }

            committedHashes.putAll(stagedHashes);
            committedEdges.putAll(stagedEdges);
            return new ImportBatchReport(batchId, true, imported, dupes, quarantined, conflicts, List.copyOf(errors));
        }

        int committedCount() {
            return committedEdges.size();
        }
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
