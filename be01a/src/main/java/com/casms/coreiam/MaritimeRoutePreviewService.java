package com.casms.coreiam;

import com.casms.coreiam.MaritimeRouteNetworkEngine.*;
import com.casms.coreiam.MaritimeRouteReferenceCatalog.ReferenceCandidate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

/**
 * ROUTE-DATA-02 + ROUTE-DATA-03 Read-Only Maritime Route Preview & Legacy Provenance Audit Service.
 *
 * Non-negotiable invariants:
 * - Strictly read-only: NEVER mutates port, route_leg_version, cruise_leg, approved snapshots, or weather_reference.
 * - Maps ports dynamically via real casms_core.port IDs -> codes (never hardcodes machine-specific UUIDs).
 * - Enforces evidence priority: verified/approved actual > reviewed source > unverified water-grid estimate > no route.
 * - Never classifies legacy GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION as VERIFIED; preserves legacy untouched.
 * - Never auto-confirms route estimates (eligibleForAutoConfirmation is ALWAYS false; reviewRequired is ALWAYS true for estimates).
 * - Preserves ODbL 1.0 attribution for OSM-derived reference geometry.
 */
@Service
class MaritimeRoutePreviewService {
    record RouteNetworkPreviewRequest(
            UUID originPortId,
            UUID destinationPortId,
            UUID shipId,
            LocalDate effectiveDate,
            String weightPolicy,
            Integer mandatoryBufferMinutes,
            Integer optionalReserveMinutes
    ) {}

    record RouteNetworkPreviewResponse(
            UUID originPortId,
            String originPortCode,
            UUID destinationPortId,
            String destinationPortCode,
            UUID shipId,
            LocalDate effectiveDate,
            String provenanceQuality,
            String estimateStatus,
            String networkVersion,
            String routeCandidateId,
            boolean reviewRequired,
            boolean eligibleForAutoConfirmation,
            BigDecimal straightLineLowerBoundNm,
            BigDecimal routeDistanceNm,
            BigDecimal originSnapMeters,
            BigDecimal destinationSnapMeters,
            String resolutionSensitivity,
            BigDecimal gridDifferencePct,
            String dataLicense,
            String dataAttribution,
            UUID existingConfirmedRouteLegVersionId,
            BigDecimal existingConfirmedDistanceNm,
            String existingConfirmedSourceReference,
            String existingConfirmedSourceQuality,
            TravelTimeBreakdown travelTime,
            List<String> intermediateWaypointIds,
            List<LatLon> geometry,
            String reason,
            List<String> advisories
    ) {}

    record LegacyRouteProvenanceItem(
            UUID routeLegVersionId,
            String originCode,
            String destinationCode,
            int version,
            String approvalStatus,
            String sourceQuality,
            BigDecimal distanceNauticalMiles,
            int confirmedTravelMinutes,
            String sourceReference
    ) {}

    record LegacyRouteProvenanceAuditResponse(
            int totalRouteLegVersions,
            String referenceCatalogVersion,
            Map<String, Integer> referenceCatalogStatusCounts,
            Map<String, Integer> countsBySourceQuality,
            List<LegacyRouteProvenanceItem> items
    ) {}

    private final CatalogStore store;
    private final BookingClock clock;
    private final MaritimeRouteReferenceCatalog referenceCatalog;

    MaritimeRoutePreviewService(
            CatalogStore store,
            BookingClock clock,
            MaritimeRouteReferenceCatalog referenceCatalog) {
        this.store = store;
        this.clock = clock;
        this.referenceCatalog = referenceCatalog;
    }

    @Transactional(readOnly = true)
    RouteNetworkPreviewResponse previewRouteNetwork(CorePrincipal actor, RouteNetworkPreviewRequest body) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER);
        required(body);
        UUID originId = required(body.originPortId());
        UUID destId = required(body.destinationPortId());
        if (originId.equals(destId)) {
            throw error(BAD_REQUEST, "SAME_PORT_LEG_FORBIDDEN", "destinationPortId",
                    "Origin and destination port must be distinct.");
        }
        var origin = store.one(
                "SELECT id, code, name, status, point_kind, shore_access_confirmed, latitude, longitude FROM casms_core.port WHERE id = ?",
                originId);
        var dest = store.one(
                "SELECT id, code, name, status, point_kind, shore_access_confirmed, latitude, longitude FROM casms_core.port WHERE id = ?",
                destId);

        String originCode = string(origin, "code");
        String destCode = string(dest, "code");
        LocalDate onDate = body.effectiveDate() != null
                ? body.effectiveDate()
                : clock.now().atZone(ItineraryFeasibilityEngine.VN_ZONE).toLocalDate();
        int mandBuf = body.mandatoryBufferMinutes() == null ? 0 : body.mandatoryBufferMinutes();
        int optRes = body.optionalReserveMinutes() == null ? 0 : body.optionalReserveMinutes();
        if (mandBuf < 0 || optRes < 0) {
            throw error(BAD_REQUEST, "INVALID_BUFFER", "mandatoryBufferMinutes", "Buffer values must be non-negative.");
        }
        if (body.weightPolicy() != null && !body.weightPolicy().isBlank()) {
            try {
                WeightPolicy.valueOf(body.weightPolicy().trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                throw error(BAD_REQUEST, "INVALID_WEIGHT_POLICY", "weightPolicy",
                        "Unsupported weightPolicy; allowed: SHORTEST_DISTANCE, FASTEST_TIME.");
            }
        }

        ShipConstraints shipConstraints = null;
        if (body.shipId() != null) {
            var ship = store.one(
                    "SELECT id, model_version_id, max_speed_knots, cruising_speed_knots FROM casms_core.ship WHERE id = ?",
                    body.shipId());
            shipConstraints = new ShipConstraints(
                    uuid(ship, "id"),
                    uuid(ship, "model_version_id"),
                    (BigDecimal) ship.get("max_speed_knots"),
                    (BigDecimal) ship.get("cruising_speed_knots"),
                    null, null);
        }

        BigDecimal oLat = (BigDecimal) origin.get("latitude");
        BigDecimal oLon = (BigDecimal) origin.get("longitude");
        BigDecimal dLat = (BigDecimal) dest.get("latitude");
        BigDecimal dLon = (BigDecimal) dest.get("longitude");
        BigDecimal lowerBoundNm = null;
        List<String> advisories = new ArrayList<>();
        if (oLat != null && oLon != null && dLat != null && dLon != null) {
            lowerBoundNm = MaritimeRouteNetworkEngine.straightLineLowerBoundNm(
                    new LatLon(oLat.doubleValue(), oLon.doubleValue()),
                    new LatLon(dLat.doubleValue(), dLon.doubleValue()));
            advisories.add("Khoảng cách thẳng WGS84 (GeographicLib): " + lowerBoundNm
                    + " NM — chỉ là cận dưới vật lý tham chiếu, KHÔNG phải tuyến đường hàng hải.");
        } else {
            advisories.add("Thiếu tọa độ WGS84 cho điểm đi hoặc điểm đến.");
        }

        // 1. Inspect existing authoritative route_leg_version without mutating anything
        var existingRows = store.jdbc.queryForList("""
                SELECT id, distance_nautical_miles, confirmed_travel_minutes, planning_buffer_minutes,
                       source_reference, status
                FROM casms_core.route_leg_version
                WHERE origin_port_id = ? AND destination_port_id = ?
                  AND status = 'CONFIRMED'
                  AND ? BETWEEN effective_from AND effective_to
                  AND (ship_id IS NULL OR ship_id = ?)
                ORDER BY (ship_id IS NOT NULL) DESC, version DESC
                LIMIT 1
                """, originId, destId, java.sql.Date.valueOf(onDate), body.shipId());

        UUID existingId = null;
        BigDecimal existingDist = null;
        String existingRef = null;
        String existingQuality = null;
        if (!existingRows.isEmpty()) {
            var r = existingRows.get(0);
            existingId = uuid(r, "id");
            existingDist = (BigDecimal) r.get("distance_nautical_miles");
            existingRef = string(r, "source_reference");
            existingQuality = MaritimeRouteNetworkEngine.classifyLegacySourceReference(existingRef).name();
        }

        // 2. Lookup canonical OSM-VN-bbb05050d16ee708-WATERGRID-V2 reference candidate by real port codes
        boolean portInactive = !"ACTIVE".equals(string(origin, "status")) || !"ACTIVE".equals(string(dest, "status"));
        boolean portRestricted = !Boolean.TRUE.equals(origin.get("shore_access_confirmed"))
                || !Boolean.TRUE.equals(dest.get("shore_access_confirmed"));
        ReferenceCandidate ref = referenceCatalog.findByPortCodes(originCode, destCode).orElse(null);

        String provenanceQuality;
        String estimateStatus;
        String networkVersion = referenceCatalog.activeVersion();
        String candidateId = ref == null ? null : ref.routeCandidateId();
        BigDecimal routeDistanceNm = null;
        BigDecimal originSnapM = ref == null ? null : ref.originSnapMeters();
        BigDecimal destSnapM = ref == null ? null : ref.destinationSnapMeters();
        String resSensitivity = ref == null ? null : ref.resolutionSensitivity();
        BigDecimal gridDiffPct = ref == null ? null : ref.gridDifferencePct();
        List<LatLon> geometry = List.of();
        boolean reviewRequired = true;
        String reason;

        // Evidence priority: verified/approved actual > reviewed source > unverified water-grid estimate > restricted/no_route
        boolean hasVerifiedActual = "VERIFIED_REFERENCE".equals(existingQuality) || "VALIDATED_GEOMETRY".equals(existingQuality);
        boolean hasReviewedEstimate = "PROVIDER_ESTIMATE".equals(existingQuality);

        if (portInactive) {
            provenanceQuality = ProvenanceQuality.RESTRICTED.name();
            estimateStatus = "RETIRED_OR_INACTIVE_PORT";
            reason = "Ít nhất một điểm dừng không ở trạng thái ACTIVE (không kích hoạt chặng RETIRED).";
        } else if (portRestricted || (ref != null && "RESTRICTED_PASSENGER_ENDPOINT".equals(ref.estimateStatus()))) {
            provenanceQuality = ProvenanceQuality.RESTRICTED.name();
            estimateStatus = "RESTRICTED_PASSENGER_ENDPOINT";
            reason = ref != null && ref.reason() != null
                    ? ref.reason()
                    : "Điểm dừng không có xác nhận shore_access_confirmed cho hành khách.";
        } else if (hasVerifiedActual) {
            provenanceQuality = existingQuality;
            estimateStatus = "VERIFIED_CONFIRMED_ROUTE";
            routeDistanceNm = existingDist;
            reviewRequired = false;
            reason = "Sử dụng route_leg_version đã xác nhận với nguồn bằng chứng chính thức.";
        } else if (hasReviewedEstimate) {
            provenanceQuality = existingQuality;
            estimateStatus = "REVIEWED_PROVIDER_ROUTE";
            routeDistanceNm = existingDist;
            reason = "Sử dụng route_leg_version đã rà soát nguồn provider.";
        } else if (ref != null && "WATER_GEOMETRY_ESTIMATE".equals(ref.estimateStatus())) {
            provenanceQuality = ProvenanceQuality.NETWORK_ESTIMATE.name();
            estimateStatus = ref.estimateStatus();
            routeDistanceNm = ref.estimatedWaterPathNm();
            geometry = ref.geometry();
            reason = ref.reason();
            if ("COARSER_GRID_NO_PATH".equals(resSensitivity) || "GRID_DELTA_GT_10_PERCENT".equals(resSensitivity)) {
                advisories.add("Cảnh báo độ nhạy lưới (" + resSensitivity
                        + "): cần OPS ưu tiên đối chiếu nguồn hàng hải chính thức trước khi lập route_leg_version.");
            }
        } else if (ref != null) {
            provenanceQuality = ProvenanceQuality.NO_ROUTE.name();
            estimateStatus = ref.estimateStatus();
            reason = ref.reason();
        } else if ("LEGACY_SCENARIO".equals(existingQuality)) {
            provenanceQuality = ProvenanceQuality.LEGACY_SCENARIO.name();
            estimateStatus = "LEGACY_SCENARIO_ONLY";
            reason = "Chỉ có khoảng cách kịch bản lịch sử (LEGACY_SCENARIO), chưa có tuyến ước tính ngoài cụm/trong ma trận 174.";
        } else {
            provenanceQuality = ProvenanceQuality.NO_ROUTE.name();
            estimateStatus = "OUT_OF_REFERENCE_MATRIX";
            reason = "Cặp điểm dừng không thuộc 174 cặp nội cụm hợp lệ trong ma trận tham chiếu (không tự nối chéo cụm).";
        }

        // Compute travel time strictly from usable non-null distance (NEVER leak legacy distance into RESTRICTED/NO_ROUTE)
        BigDecimal distForTime = routeDistanceNm != null
                ? routeDistanceNm
                : ("LEGACY_SCENARIO_ONLY".equals(estimateStatus) ? existingDist : null);
        TravelTimeBreakdown tt = MaritimeRouteNetworkEngine.computeTravelTime(
                List.of(), distForTime, shipConstraints, mandBuf, optRes);

        advisories.add("Bản xem trước chỉ đọc (read-only); không phải hải đồ, không xác nhận an toàn hàng hải, không tự phê duyệt route_leg_version.");
        if ("LEGACY_SCENARIO".equals(existingQuality)) {
            advisories.add("Chặng CONFIRMED hiện có dùng nguồn giả lập lịch sử (" + existingDist
                    + " NM, LEGACY_SCENARIO); được bảo toàn nguyên bản và tách riêng với ước tính tham chiếu.");
        }

        return new RouteNetworkPreviewResponse(
                originId, originCode,
                destId, destCode,
                body.shipId(), onDate,
                provenanceQuality,
                estimateStatus,
                networkVersion,
                candidateId,
                reviewRequired,
                false,
                lowerBoundNm,
                routeDistanceNm,
                originSnapM,
                destSnapM,
                resSensitivity,
                gridDiffPct,
                MaritimeRouteReferenceCatalog.LICENSE,
                MaritimeRouteReferenceCatalog.ATTRIBUTION,
                existingId,
                existingDist,
                existingRef,
                existingQuality,
                tt,
                List.of(),
                geometry,
                reason,
                List.copyOf(advisories));
    }

    @Transactional(readOnly = true)
    LegacyRouteProvenanceAuditResponse auditLegacyRouteProvenance(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER);
        var rows = store.jdbc.queryForList("""
                SELECT r.id, op.code AS origin_code, dp.code AS dest_code, r.version, r.status,
                       r.distance_nautical_miles, r.confirmed_travel_minutes, r.source_reference
                FROM casms_core.route_leg_version r
                JOIN casms_core.port op ON op.id = r.origin_port_id
                JOIN casms_core.port dp ON dp.id = r.destination_port_id
                ORDER BY op.code, dp.code, r.version DESC
                """);
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<LegacyRouteProvenanceItem> items = new ArrayList<>();
        for (var r : rows) {
            String ref = string(r, "source_reference");
            String quality = MaritimeRouteNetworkEngine.classifyLegacySourceReference(ref).name();
            counts.merge(quality, 1, Integer::sum);
            items.add(new LegacyRouteProvenanceItem(
                    uuid(r, "id"), string(r, "origin_code"), string(r, "dest_code"),
                    integer(r, "version"), string(r, "status"), quality,
                    (BigDecimal) r.get("distance_nautical_miles"),
                    integer(r, "confirmed_travel_minutes"), ref));
        }
        return new LegacyRouteProvenanceAuditResponse(
                items.size(),
                referenceCatalog.activeVersion(),
                referenceCatalog.countsByEstimateStatus(),
                Map.copyOf(counts),
                List.copyOf(items));
    }
}
