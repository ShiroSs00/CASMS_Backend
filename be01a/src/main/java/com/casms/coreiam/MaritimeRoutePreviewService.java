package com.casms.coreiam;

import com.casms.coreiam.MaritimeRouteNetworkEngine.*;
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
 * ROUTE-DATA-02 Read-Only Maritime Route Preview & Legacy Provenance Audit Service.
 *
 * Non-negotiable invariants:
 * - Strictly read-only: NEVER mutates port, route_leg_version, cruise_leg, approved snapshots, or weather_reference.
 * - Never resurrects retired /api/route-legs/estimate endpoint.
 * - Never auto-confirms route estimates (eligibleForAutoConfirmation is ALWAYS false).
 * - Preserves Weather PORT_ONLY separation (staging/preview nodes never trigger weather scheduler).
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
            boolean eligibleForAutoConfirmation,
            BigDecimal straightLineLowerBoundNm,
            BigDecimal routeDistanceNm,
            UUID existingConfirmedRouteLegVersionId,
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
            Map<String, Integer> countsBySourceQuality,
            List<LegacyRouteProvenanceItem> items
    ) {}

    private final CatalogStore store;
    private final BookingClock clock;

    MaritimeRoutePreviewService(CatalogStore store, BookingClock clock) {
        this.store = store;
        this.clock = clock;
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
        var origin = store.one("SELECT id, code, name, status, point_kind, shore_access_confirmed, latitude, longitude FROM casms_core.port WHERE id = ?", originId);
        var dest = store.one("SELECT id, code, name, status, point_kind, shore_access_confirmed, latitude, longitude FROM casms_core.port WHERE id = ?", destId);

        LocalDate onDate = body.effectiveDate() != null ? body.effectiveDate() : clock.now().atZone(ItineraryFeasibilityEngine.VN_ZONE).toLocalDate();
        int mandBuf = body.mandatoryBufferMinutes() == null ? 0 : body.mandatoryBufferMinutes();
        int optRes = body.optionalReserveMinutes() == null ? 0 : body.optionalReserveMinutes();
        if (mandBuf < 0 || optRes < 0) {
            throw error(BAD_REQUEST, "INVALID_BUFFER", "mandatoryBufferMinutes", "Buffer values must be non-negative.");
        }

        ShipConstraints shipConstraints = null;
        if (body.shipId() != null) {
            var ship = store.one("SELECT id, model_version_id, max_speed_knots, cruising_speed_knots FROM casms_core.ship WHERE id = ?", body.shipId());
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
            LatLon oPt = new LatLon(oLat.doubleValue(), oLon.doubleValue());
            LatLon dPt = new LatLon(dLat.doubleValue(), dLon.doubleValue());
            lowerBoundNm = MaritimeRouteNetworkEngine.straightLineLowerBoundNm(oPt, dPt);
            advisories.add("Khoảng cách thẳng WGS84 (GeographicLib): " + lowerBoundNm
                    + " NM — chỉ là cận dưới vật lý tham chiếu, KHÔNG phải tuyến đường hàng hải.");
        } else {
            advisories.add("Thiếu tọa độ WGS84 cho điểm đi hoặc điểm đến.");
        }

        // Inspect existing authoritative route_leg_version without mutating anything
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
        String existingRef = null;
        String existingQuality = null;
        BigDecimal existingDist = null;
        if (!existingRows.isEmpty()) {
            var r = existingRows.get(0);
            existingId = uuid(r, "id");
            existingRef = string(r, "source_reference");
            existingQuality = MaritimeRouteNetworkEngine.classifyLegacySourceReference(existingRef).name();
            existingDist = (BigDecimal) r.get("distance_nautical_miles");
        }

        boolean restricted = !Boolean.TRUE.equals(origin.get("shore_access_confirmed"))
                || !Boolean.TRUE.equals(dest.get("shore_access_confirmed"));
        String provenanceQuality = restricted
                ? ProvenanceQuality.RESTRICTED.name()
                : (existingQuality != null ? existingQuality : ProvenanceQuality.NO_ROUTE.name());
        TravelTimeBreakdown tt = MaritimeRouteNetworkEngine.computeTravelTime(
                List.of(), existingDist, shipConstraints, mandBuf, optRes);

        advisories.add("Bản xem trước chỉ đọc (read-only); không tự phê duyệt route_leg_version và không thay đổi dữ liệu chuyến/thời tiết.");
        if ("LEGACY_SCENARIO".equals(existingQuality)) {
            advisories.add("Chặng CONFIRMED hiện có sử dụng nguồn giả lập lịch sử (LEGACY_SCENARIO); cần phiên bản thay thế có bằng chứng tuyến biển cho các chuyến tương lai.");
        }

        return new RouteNetworkPreviewResponse(
                originId, string(origin, "code"),
                destId, string(dest, "code"),
                body.shipId(), onDate,
                provenanceQuality, false,
                lowerBoundNm, existingDist,
                existingId, existingRef, existingQuality,
                tt, List.of(), List.of(),
                restricted ? "ENDPOINT_NO_SHORE_ACCESS" : (existingId != null ? "EXISTING_ROUTE_INSPECTED" : "NO_VALIDATED_COASTAL_GEOMETRY"),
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
        return new LegacyRouteProvenanceAuditResponse(items.size(), Map.copyOf(counts), List.copyOf(items));
    }
}
