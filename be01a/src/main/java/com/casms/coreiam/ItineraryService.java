package com.casms.coreiam;

import com.casms.coreiam.ItineraryDtos.*;
import com.casms.coreiam.ItineraryFeasibilityEngine.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogInput.*;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.FleetAccess.*;
import static com.casms.coreiam.HumanRole.*;
import static com.casms.coreiam.ItineraryFeasibilityEngine.VN_ZONE;
import static org.springframework.http.HttpStatus.*;

@Service
class ItineraryService {
    private final CatalogStore store;
    private final FleetAccess fleet;
    private final ObjectMapper json;
    private final BookingClock clock;
    private final WeatherProviderAdapter weatherAdapter;

    ItineraryService(CatalogStore store, FleetAccess fleet, ObjectMapper json,
                     BookingClock clock, WeatherProviderAdapter weatherAdapter) {
        this.store = store;
        this.fleet = fleet;
        this.json = json;
        this.clock = clock;
        this.weatherAdapter = weatherAdapter;
    }

    // --- 1. Port Metadata (ITX-01) ---

    @Transactional(readOnly = true)
    PortDetail getPort(CorePrincipal actor, UUID portId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, SUPPLIER);
        return toPortDetail(store.one("SELECT * FROM casms_core.port WHERE id = ?", portId));
    }

    @Transactional
    PortDetail patchPort(CorePrincipal actor, UUID portId, PortPatch body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        var existing = store.one("SELECT * FROM casms_core.port WHERE id = ? FOR UPDATE", portId);
        // BE-22 A: Optimistic locking on port revision when provided
        if (body.revision() != null) {
            store.revision(existing, body.revision());
        }
        String name = body.name() != null ? text(body.name(), 200) : string(existing, "name");
        String pointKind = body.pointKind() != null ? body.pointKind().trim().toUpperCase() : string(existing, "point_kind");
        if (!List.of("PORT", "ANCHORAGE", "WAYPOINT").contains(pointKind)) throw error(BAD_REQUEST);
        boolean shoreAccess = body.shoreAccessConfirmed() != null
                ? body.shoreAccessConfirmed()
                : Boolean.TRUE.equals(existing.get("shore_access_confirmed"));
        if ("WAYPOINT".equals(pointKind) && shoreAccess) throw error(BAD_REQUEST);

        BigDecimal lat = body.latitude() != null ? body.latitude() : (BigDecimal) existing.get("latitude");
        BigDecimal lon = body.longitude() != null ? body.longitude() : (BigDecimal) existing.get("longitude");
        validateCoordinates(lat, lon);

        String status = body.status() != null ? body.status().trim().toUpperCase() : string(existing, "status");
        if (!List.of("ACTIVE", "RETIRED").contains(status)) throw error(BAD_REQUEST);
        // BE-22 A: Block retiring a port referenced by PENDING_APPROVAL/APPROVED/IN_PROGRESS cruises
        if ("RETIRED".equals(status) && !"RETIRED".equals(string(existing, "status"))) {
            Long activeRefs = store.jdbc.queryForObject("""
                    SELECT count(DISTINCT c.id)
                    FROM casms_core.cruise_port cp
                    JOIN casms_core.cruise c ON c.id = cp.cruise_id
                    WHERE cp.port_id = ? AND c.status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                    """, Long.class, portId);
            if (activeRefs != null && activeRefs > 0L) {
                throw error(CONFLICT);
            }
        }

        String sourceRef = body.sourceReference() != null ? optional(body.sourceReference(), 500) : string(existing, "source_reference");
        String confirmedByExt = body.confirmedByExternal() != null ? optional(body.confirmedByExternal(), 200) : string(existing, "confirmed_by_external");
        Instant confirmedAt = body.confirmedAt() != null ? body.confirmedAt() : instantOrNull(existing, "confirmed_at");

        store.jdbc.update("""
                UPDATE casms_core.port
                SET name = ?, point_kind = ?, shore_access_confirmed = ?, latitude = ?, longitude = ?,
                    status = ?, source_reference = ?, confirmed_by_external = ?, confirmed_at = ?, updated_by = ?
                WHERE id = ?
                """, name, pointKind, shoreAccess, lat, lon, status, sourceRef, confirmedByExt,
                confirmedAt == null ? null : Timestamp.from(confirmedAt), actor.id(), portId);
        return toPortDetail(store.one("SELECT * FROM casms_core.port WHERE id = ?", portId));
    }

    private void validateCoordinates(BigDecimal lat, BigDecimal lon) {
        if (lat == null && lon == null) return;
        if (lat == null || lon == null) throw error(BAD_REQUEST);
        if (lat.compareTo(BigDecimal.valueOf(-90)) < 0 || lat.compareTo(BigDecimal.valueOf(90)) > 0) throw error(BAD_REQUEST);
        if (lon.compareTo(BigDecimal.valueOf(-180)) < 0 || lon.compareTo(BigDecimal.valueOf(180)) > 0) throw error(BAD_REQUEST);
        if (lat.compareTo(BigDecimal.ZERO) == 0 && lon.compareTo(BigDecimal.ZERO) == 0) throw error(BAD_REQUEST);
    }

    // --- 2. Directional Versioned Route Legs (ITX-02) ---

    @Transactional(readOnly = true)
    List<RouteLegView> listRouteLegs(CorePrincipal actor, UUID originPortId, UUID destinationPortId,
                                     UUID shipId, UUID modelVersionId, LocalDate onDate, String status) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        StringBuilder sql = new StringBuilder("""
                SELECT r.*, op.code AS origin_code, dp.code AS dest_code
                FROM casms_core.route_leg_version r
                JOIN casms_core.port op ON op.id = r.origin_port_id
                JOIN casms_core.port dp ON dp.id = r.destination_port_id
                WHERE 1=1
                """);
        List<Object> args = new ArrayList<>();
        if (originPortId != null) { sql.append(" AND r.origin_port_id = ?"); args.add(originPortId); }
        if (destinationPortId != null) { sql.append(" AND r.destination_port_id = ?"); args.add(destinationPortId); }
        if (shipId != null) { sql.append(" AND (r.ship_id IS NULL OR r.ship_id = ?)"); args.add(shipId); }
        if (modelVersionId != null) { sql.append(" AND (r.ship_model_version_id IS NULL OR r.ship_model_version_id = ?)"); args.add(modelVersionId); }
        if (onDate != null) { sql.append(" AND ? BETWEEN r.effective_from AND r.effective_to"); args.add(Date.valueOf(onDate)); }
        if (status != null && !status.isBlank()) { sql.append(" AND r.status = ?"); args.add(status.trim().toUpperCase()); }
        sql.append(" ORDER BY op.code, dp.code, r.version DESC");
        return store.jdbc.queryForList(sql.toString(), args.toArray()).stream().map(this::toRouteLegView).toList();
    }

    @Transactional
    RouteLegView createRouteLeg(CorePrincipal actor, RouteLegCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        UUID originId = required(body.originPortId());
        UUID destId = required(body.destinationPortId());
        if (originId.equals(destId)) throw error(BAD_REQUEST);
        store.one("SELECT id FROM casms_core.port WHERE id = ?", originId);
        store.one("SELECT id FROM casms_core.port WHERE id = ?", destId);

        int travel = positive(body.confirmedTravelMinutes());
        if (travel > 525_600) throw error(BAD_REQUEST);
        int buffer = body.planningBufferMinutes() == null ? 0 : body.planningBufferMinutes();
        if (buffer < 0 || buffer > 100_000) throw error(BAD_REQUEST);
        String bufClass = body.bufferClassification() == null || body.bufferClassification().isBlank()
                ? "MANDATORY" : body.bufferClassification().trim().toUpperCase();
        if (!List.of("MANDATORY", "OPTIONAL").contains(bufClass)) throw error(BAD_REQUEST);
        int optReserve = body.optionalReserveMinutes() == null ? 0 : body.optionalReserveMinutes();
        if (optReserve < 0 || optReserve > 100_000) throw error(BAD_REQUEST);
        if (body.distanceNauticalMiles() != null) {
            BigDecimal dist = body.distanceNauticalMiles();
            if (dist.compareTo(BigDecimal.ZERO) <= 0
                    || dist.compareTo(new BigDecimal("999999.99")) > 0
                    || dist.stripTrailingZeros().scale() > 2) {
                throw error(BAD_REQUEST);
            }
        }
        LocalDate effFrom = required(body.effectiveFrom());
        LocalDate effTo = required(body.effectiveTo());
        if (effTo.isBefore(effFrom)) throw error(BAD_REQUEST);

        String status = body.status() == null || body.status().isBlank() ? "CONFIRMED" : body.status().trim().toUpperCase();
        if (!List.of("DRAFT", "CONFIRMED").contains(status)) throw error(BAD_REQUEST);
        String sourceRef = text(body.sourceReference(), 500);
        String confirmedByExt = text(body.confirmedByExternal(), 200);
        Instant confirmedAt = required(body.confirmedAt());

        // R1-05: Serialize concurrent route version allocation per directional scope to avoid version collisions
        String lockKey = "casms-route-leg-scope:" + originId + ":" + destId + ":"
                + (body.shipModelVersionId() == null ? "ANY" : body.shipModelVersionId()) + ":"
                + (body.shipId() == null ? "ANY" : body.shipId());
        store.jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class, lockKey);

        int nextVersion = store.jdbc.queryForObject("""
                SELECT coalesce(max(version), 0) + 1
                FROM casms_core.route_leg_version
                WHERE origin_port_id = ? AND destination_port_id = ?
                  AND ship_model_version_id IS NOT DISTINCT FROM ?
                  AND ship_id IS NOT DISTINCT FROM ?
                """, Integer.class, originId, destId, body.shipModelVersionId(), body.shipId());

        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.route_leg_version(
                    id, origin_port_id, destination_port_id, ship_model_version_id, ship_id,
                    version, confirmed_travel_minutes, planning_buffer_minutes, buffer_classification,
                    optional_reserve_minutes, distance_nautical_miles,
                    effective_from, effective_to, status, source_reference, confirmed_by_external,
                    confirmed_at, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, originId, destId, body.shipModelVersionId(), body.shipId(),
                nextVersion, travel, buffer, bufClass, optReserve, body.distanceNauticalMiles(),
                Date.valueOf(effFrom), Date.valueOf(effTo), status, sourceRef, confirmedByExt,
                Timestamp.from(confirmedAt), actor.id());
        return loadRouteLegView(id);
    }

    /**
     * SC01-F: Read-only pre-save & draft leg planning preview for CRUISE_MANAGER (and OPS read-only).
     * Works BEFORE a cruise ID exists (creation wizard) and reuses the single canonical
     * ItineraryFeasibilityEngine.evaluateLeg() calculator — zero duplicate math, zero temporary voyage.
     */
    @Transactional(readOnly = true)
    DraftLegsPreviewResponse previewDraftLegs(CorePrincipal actor, DraftLegsPreviewRequest body) {
        store.authorize(actor, CRUISE_MANAGER, OPERATIONS_MANAGER);
        required(body);
        UUID shipId = required(body.shipId());
        if (body.stops() == null || body.stops().size() < 2) {
            throw error(BAD_REQUEST);
        }
        if (body.cruiseId() != null) {
            var cruise = store.one("SELECT id, ship_id, created_by, status FROM casms_core.cruise WHERE id = ?", body.cruiseId());
            if (actor.role() == CRUISE_MANAGER) {
                boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM casms_core.cruise_manager
                            WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = 'CRUISE_MANAGER' AND active = true
                        )
                        """, Boolean.class, body.cruiseId(), actor.id()));
                if (!assigned && !actor.id().equals(uuid(cruise, "created_by"))) {
                    throw error(FORBIDDEN);
                }
            }
            if (!"DRAFT".equals(string(cruise, "status")) && !shipId.equals(uuid(cruise, "ship_id"))) {
                throw error(CONFLICT);
            }
        }
        var shipRow = store.one("""
                SELECT id, model_version_id, status, max_speed_knots, max_speed_source,
                       cruising_speed_knots, cruising_speed_source
                FROM casms_core.ship WHERE id = ?
                """, shipId);
        if ("DECOMMISSIONED".equals(string(shipRow, "status"))) {
            throw error(CONFLICT);
        }
        UUID modelVersionId = uuid(shipRow, "model_version_id");
        BigDecimal maxSpeed = (BigDecimal) shipRow.get("max_speed_knots");
        String maxSource = string(shipRow, "max_speed_source");
        BigDecimal cruisingSpeed = (BigDecimal) shipRow.get("cruising_speed_knots");
        String cruisingSource = string(shipRow, "cruising_speed_source");

        var sortedStops = new ArrayList<>(body.stops());
        sortedStops.sort(Comparator.comparingInt(DraftStopInput::seq));
        List<FeasibilityIssue> stopEligibilityIssues = new ArrayList<>();
        for (int idx = 0; idx < sortedStops.size(); idx++) {
            DraftStopInput s = sortedStops.get(idx);
            if (s.seq() != idx + 1 || s.portId() == null) {
                throw error(BAD_REQUEST);
            }
            if (idx < sortedStops.size() - 1 && s.departureAt() == null) {
                throw error(BAD_REQUEST);
            }
            if (s.arrivalAt() != null && s.departureAt() != null && s.departureAt().isBefore(s.arrivalAt())) {
                stopEligibilityIssues.add(new FeasibilityIssue(
                        "STOP_TIME_INVALID", IssueSeverity.BLOCKER, "SUBMIT",
                        "DRAFT_STOP", s.portId(), "departureAt",
                        s.departureAt(), s.arrivalAt(), "TIMESTAMP", null, List.of(s.portId()),
                        "Giờ rời cảng tại chặng dừng #" + s.seq() + " phải sau hoặc bằng giờ đến."
                ));
            }
            var portRow = store.one("SELECT id, status, point_kind FROM casms_core.port WHERE id = ?", s.portId());
            if (!"ACTIVE".equals(string(portRow, "status"))) {
                stopEligibilityIssues.add(new FeasibilityIssue(
                        "STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                        "DRAFT_STOP", s.portId(), "status",
                        string(portRow, "status"), "ACTIVE", "STATUS", null, List.of(s.portId()),
                        "Cảng tại điểm dừng #" + s.seq() + " không ở trạng thái ACTIVE."
                ));
            }
            if ("WAYPOINT".equals(string(portRow, "point_kind"))) {
                stopEligibilityIssues.add(new FeasibilityIssue(
                        "STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                        "DRAFT_STOP", s.portId(), "pointKind",
                        string(portRow, "point_kind"), "PORT|ANCHORAGE", "KIND", null, List.of(s.portId()),
                        "Điểm dừng #" + s.seq() + " là WAYPOINT, không phải cảng/điểm neo đậu hợp lệ."
                ));
            }
        }

        Map<String, UUID> explicitPin = new LinkedHashMap<>();
        if (body.legs() != null) {
            for (var pin : body.legs()) {
                if (pin.fromStopSeq() < 1 || pin.toStopSeq() != pin.fromStopSeq() + 1 || pin.toStopSeq() > sortedStops.size()) {
                    throw error(BAD_REQUEST);
                }
                if (pin.routeLegVersionId() != null) {
                    String key = pin.fromStopSeq() + "->" + pin.toStopSeq();
                    UUID prev = explicitPin.putIfAbsent(key, pin.routeLegVersionId());
                    if (prev != null) {
                        throw error(BAD_REQUEST);
                    }
                }
            }
        }

        List<MaterializedLegPreview> legPreviews = new ArrayList<>();
        List<FeasibilityIssue> allIssues = new ArrayList<>(stopEligibilityIssues);
        for (int i = 0; i < sortedStops.size() - 1; i++) {
            DraftStopInput from = sortedStops.get(i);
            DraftStopInput to = sortedStops.get(i + 1);
            UUID pinId = explicitPin.get(from.seq() + "->" + to.seq());
            LocalDate depDate = from.departureAt().atZone(VN_ZONE).toLocalDate();
            RouteSpec route = pinId != null
                    ? loadRouteSpecOrNull(pinId)
                    : findBestRoute(from.portId(), to.portId(), shipId, modelVersionId, depDate);
            // R1-03: Pass actual nullable to.arrivalAt() directly (zero +365d sentinel!)
            var ev = ItineraryFeasibilityEngine.evaluateLeg(
                    null, i + 1, from.portId(), to.portId(), from.portId(), to.portId(),
                    from.departureAt(), to.arrivalAt(), route, shipId, modelVersionId,
                    maxSpeed, maxSource, cruisingSpeed, cruisingSource, true);
            allIssues.addAll(ev.issues());
            legPreviews.add(new MaterializedLegPreview(
                    i + 1, from.seq(), to.seq(), from.portId(), to.portId(),
                    ev.routeLegVersionId(), ev.plannedDepartureAt(),
                    ev.plannedArrivalAt(),
                    ev.confirmedTravelMinutes(), ev.planningBufferMinutes(),
                    ev.mandatoryBufferMinutes(), ev.optionalReserveMinutes(),
                    ev.requiredSailingMinutes(), ev.minimumTravelMinutes(), ev.recommendedTravelMinutes(),
                    ev.planningEarliestArrivalAt(), ev.earliestArrivalAt(), ev.recommendedArrivalAt(),
                    ev.allocatedSailingMinutes(),
                    ev.slackMinutes(),
                    ev.confirmedDistanceNauticalMiles(), ev.vesselMaxSpeedKnots(),
                    ev.vesselCruisingSpeedKnots(), ev.cruisingSpeedSource(),
                    ev.requiredAverageSpeedKnots(), ev.status(), ev.issues()));
        }
        FeasibilityStatus overall = allIssues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED
                : (allIssues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN)
                        ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);
        return new DraftLegsPreviewResponse(
                body.cruiseId(), shipId, modelVersionId, maxSpeed, maxSource,
                cruisingSpeed, cruisingSource, overall, legPreviews, allIssues);
    }

    @Transactional
    RouteLegView retireRouteLeg(CorePrincipal actor, UUID routeLegId) {
        store.authorize(actor, OPERATIONS_MANAGER);
        var leg = store.one("SELECT id, status FROM casms_core.route_leg_version WHERE id = ? FOR UPDATE", routeLegId);
        if ("RETIRED".equals(string(leg, "status"))) {
            throw error(CONFLICT);
        }
        // BE-R3-13: Block retiring a route leg referenced by PENDING_APPROVAL cruises
        // (APPROVED/IN_PROGRESS cruises read from their frozen V43 approved itinerary snapshot).
        long inUse = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_leg cl
                JOIN casms_core.cruise c ON c.id = cl.cruise_id
                WHERE cl.route_leg_version_id = ?
                  AND c.status = 'PENDING_APPROVAL'
                """, Long.class, routeLegId);
        if (inUse > 0) {
            throw error(CONFLICT);
        }
        store.jdbc.update("UPDATE casms_core.route_leg_version SET status = 'RETIRED' WHERE id = ?", routeLegId);
        return loadRouteLegView(routeLegId);
    }

    // --- 3. Cruise Template Versions & Materialization Preview (ITX-03) ---

    @Transactional
    TemplateVersionView createTemplateVersion(CorePrincipal actor, UUID templateId, TemplateVersionCreate body) {
        store.authorize(actor, CRUISE_MANAGER);
        required(body);
        var tpl = store.one("SELECT id, status FROM casms_core.cruise_template WHERE id = ? FOR UPDATE", templateId);
        store.state(tpl, "ACTIVE");
        int days = positive(body.durationDays());
        int nights = body.durationNights() == null ? Math.max(0, days - 1) : body.durationNights();
        if (days > 30 || nights < 0 || nights > days) throw error(BAD_REQUEST);
        if (body.stops() == null || body.stops().size() < 2) throw error(BAD_REQUEST);

        var sortedStops = new ArrayList<>(body.stops());
        sortedStops.sort(Comparator.comparingInt(TemplateStopSpec::seq));
        int expectedSeq = 1;
        int prevDepOffset = -1;
        Map<Integer, UUID> portByStopSeq = new LinkedHashMap<>();
        for (TemplateStopSpec s : sortedStops) {
            if (s.seq() != expectedSeq++) throw error(BAD_REQUEST);
            if (s.arrivalOffsetMinutes() < 0 || s.departureOffsetMinutes() < s.arrivalOffsetMinutes()) throw error(BAD_REQUEST);
            if (prevDepOffset >= 0 && s.arrivalOffsetMinutes() <= prevDepOffset) throw error(BAD_REQUEST);
            var portRow = store.one("SELECT id, status, point_kind FROM casms_core.port WHERE id = ?", required(s.portId()));
            if (!"ACTIVE".equals(string(portRow, "status")) || "WAYPOINT".equals(string(portRow, "point_kind"))) {
                throw error(UNPROCESSABLE_ENTITY);
            }
            portByStopSeq.put(s.seq(), s.portId());
            prevDepOffset = s.departureOffsetMinutes();
        }

        // BE-PLAN-03: Validate legs[] (adjacent stops, CONFIRMED route leg matching port pair) & standardRegulationIds[] (ACTIVE)
        List<TemplateLegSpec> legs = body.legs() == null ? List.of() : body.legs();
        Set<String> seenLegPairs = new LinkedHashSet<>();
        for (TemplateLegSpec lg : legs) {
            if (lg == null || lg.toStopSeq() != lg.fromStopSeq() + 1) {
                throw error(BAD_REQUEST);
            }
            UUID fromPort = portByStopSeq.get(lg.fromStopSeq());
            UUID toPort = portByStopSeq.get(lg.toStopSeq());
            if (fromPort == null || toPort == null || !seenLegPairs.add(lg.fromStopSeq() + "->" + lg.toStopSeq())) {
                throw error(BAD_REQUEST);
            }
            if (lg.routeLegVersionId() != null) {
                var rlRows = store.jdbc.queryForList("""
                        SELECT origin_port_id, destination_port_id, status
                        FROM casms_core.route_leg_version WHERE id = ?
                        """, lg.routeLegVersionId());
                if (rlRows.isEmpty()) {
                    throw error(UNPROCESSABLE_ENTITY);
                }
                var rl = rlRows.getFirst();
                if (!"CONFIRMED".equals(string(rl, "status"))
                        || !fromPort.equals(uuid(rl, "origin_port_id"))
                        || !toPort.equals(uuid(rl, "destination_port_id"))) {
                    throw error(UNPROCESSABLE_ENTITY);
                }
            }
        }
        int nextVer = store.jdbc.queryForObject(
                "SELECT coalesce(max(version), 0) + 1 FROM casms_core.cruise_template_version WHERE template_id = ?",
                Integer.class, templateId);
        List<UUID> regIds = body.standardRegulationIds() == null ? List.of() : body.standardRegulationIds();
        for (UUID regId : regIds) {
            if (regId == null) {
                throw error(BAD_REQUEST);
            }
            var regRows = store.jdbc.queryForList(
                    "SELECT status FROM casms_core.regulation WHERE id = ?", regId);
            if (regRows.isEmpty() || !"ACTIVE".equals(string(regRows.getFirst(), "status"))) {
                throw error(UNPROCESSABLE_ENTITY);
            }
        }

        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_template_version(
                    id, template_id, version, duration_days, duration_nights,
                    stops_json, legs_json, standard_regulation_ids, status, source_reference, created_by)
                VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), CAST(? AS jsonb), 'ACTIVE', ?, ?)
                """, id, templateId, nextVer, days, nights,
                encode(sortedStops), encode(legs), encode(regIds),
                optional(body.sourceReference(), 500), actor.id());
        return loadTemplateVersion(id);
    }

    @Transactional(readOnly = true)
    CruiseDtos.Template getTemplate(CorePrincipal actor, UUID templateId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        var r = store.one("""
                SELECT id, code, name, duration_days, itinerary_snapshot::text AS itinerary_snapshot,
                       standard_regulation_ids::text AS standard_regulation_ids, status, revision
                FROM casms_core.cruise_template WHERE id = ?
                """, templateId);
        try {
            return new CruiseDtos.Template(uuid(r, "id"), string(r, "code"), string(r, "name"),
                    integer(r, "duration_days"), json.readTree(string(r, "itinerary_snapshot")),
                    decode(string(r, "standard_regulation_ids"), new TypeReference<List<UUID>>() {}),
                    string(r, "status"), count(r, "revision"));
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid template JSON", ex);
        }
    }

    @Transactional(readOnly = true)
    List<TemplateVersionView> listTemplateVersions(CorePrincipal actor, UUID templateId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        store.one("SELECT id FROM casms_core.cruise_template WHERE id = ?", templateId);
        return store.jdbc.queryForList("""
                SELECT id FROM casms_core.cruise_template_version
                WHERE template_id = ? ORDER BY version DESC
                """, templateId).stream().map(r -> loadTemplateVersion(uuid(r, "id"))).toList();
    }

    @Transactional(readOnly = true)
    TemplateVersionView getTemplateVersion(CorePrincipal actor, UUID templateId, UUID versionId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        store.one("SELECT id FROM casms_core.cruise_template_version WHERE id = ? AND template_id = ?", versionId, templateId);
        return loadTemplateVersion(versionId);
    }

    @Transactional(readOnly = true)
    List<ShoreTripConfirmationView> listShoreConfirmations(CorePrincipal actor, UUID cruiseId) {
        if (actor.role() == SUPPLIER) {
            UUID supId = store.own(actor);
            var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
            if (!supplierHasLegitimateCruiseContext(supId, cruiseId)) {
                throw error(FORBIDDEN);
            }
            String cStatus = string(cruise, "status");
            return store.jdbc.queryForList("""
                    SELECT * FROM casms_core.shore_trip_confirmation
                    WHERE cruise_id = ? AND supplier_id = ?
                    ORDER BY confirmed_starts_at ASC, id ASC
                    """, cruiseId, supId).stream()
                    .map(r -> toShoreConfirmation(r, actor, cStatus, true))
                    .toList();
        }
        authorizeCruiseRead(actor, cruiseId);
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        String cStatus = string(cruise, "status");
        boolean asmAssigned = actor.role() == ACTIVITY_SERVICE_MANAGER && isAssignedActiveAsm(cruiseId, actor.id());
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.shore_trip_confirmation
                WHERE cruise_id = ? ORDER BY confirmed_starts_at ASC, id ASC
                """, cruiseId).stream()
                .map(r -> toShoreConfirmation(r, actor, cStatus, asmAssigned))
                .toList();
    }

    private boolean isAssignedActiveAsm(UUID cruiseId, UUID userId) {
        return Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                    WHERE cruise_id = ? AND manager_user_id = ?
                      AND assignment_type = 'ACTIVITY_SERVICE_MANAGER' AND active = true)
                """, Boolean.class, cruiseId, userId));
    }

    private boolean supplierHasLegitimateCruiseContext(UUID supplierId, UUID cruiseId) {
        return Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.cruise_offering co WHERE co.cruise_id = ? AND co.supplier_id = ?
                ) OR EXISTS (
                    SELECT 1 FROM casms_core.shore_trip_confirmation stc WHERE stc.cruise_id = ? AND stc.supplier_id = ?
                ) OR EXISTS (
                    SELECT 1 FROM casms_core.cruise_team ct WHERE ct.cruise_id = ? AND ct.supplier_id = ?
                )
                """, Boolean.class, cruiseId, supplierId, cruiseId, supplierId, cruiseId, supplierId));
    }

    /**
     * SC-BE03: Closes SUPPLIER_CRUISE_DISCOVERY_CONTRACT_GAP.
     * Exposes ONLY cruises where the authenticated supplier has an existing verified supply context
     * (cruise_offering, shore_trip_confirmation, or cruise_team). Never exposes unrelated draft cruises,
     * internal cost/profit, other suppliers' commercial terms, or passenger PII.
     */
    @Transactional(readOnly = true)
    SupplierScopedCruiseDiscoveryPage listSupplierScopedCruises(
            CorePrincipal actor, String statusFilter, String q, int page, int size) {
        return listSupplierScopedCruises(actor, statusFilter, q, false, page, size);
    }

    @Transactional(readOnly = true)
    SupplierScopedCruiseDiscoveryPage listSupplierScopedCruises(
            CorePrincipal actor, String statusFilter, String q, boolean includePortMatchedDrafts, int page, int size) {
        UUID supId = store.own(actor);
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));

        StringBuilder where = new StringBuilder("""
                WHERE (
                    EXISTS (SELECT 1 FROM casms_core.cruise_offering co WHERE co.cruise_id = c.id AND co.supplier_id = ?)
                    OR EXISTS (SELECT 1 FROM casms_core.shore_trip_confirmation stc WHERE stc.cruise_id = c.id AND stc.supplier_id = ?)
                    OR EXISTS (SELECT 1 FROM casms_core.cruise_team ct WHERE ct.cruise_id = c.id AND ct.supplier_id = ?)
                """);
        List<Object> params = new ArrayList<>(List.of(supId, supId, supId));
        if (includePortMatchedDrafts) {
            // BE-R3-18 (S3-07): Opt-in discovery of DRAFT cruises calling at ports where this supplier has
            // an ACTIVE shore offering placement + ACTIVE contract so they can proactively confirm shore tours.
            where.append("""
                    OR (c.status = 'DRAFT' AND EXISTS (
                        SELECT 1
                        FROM casms_core.cruise_port cp
                        JOIN casms_core.destination d ON d.port_id = cp.port_id
                        JOIN casms_core.offering_placement op ON op.destination_id = d.id AND op.status = 'ACTIVE'
                        JOIN casms_core.offering o ON o.id = op.offering_id AND o.supplier_id = ? AND o.status = 'ACTIVE'
                        JOIN casms_core.supplier_contract sc ON sc.supplier_id = o.supplier_id AND sc.status = 'ACTIVE'
                        WHERE cp.cruise_id = c.id
                    ))
                    """);
            params.add(supId);
        }
        where.append(")");
        if (statusFilter != null && !statusFilter.isBlank()) {
            where.append(" AND c.status = ?");
            params.add(statusFilter.trim().toUpperCase(Locale.ROOT));
        }
        if (q != null && !q.isBlank()) {
            String escaped = q.trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
            where.append(" AND (lower(c.code) LIKE ? ESCAPE '\\' OR lower(c.title) LIKE ? ESCAPE '\\')");
            String like = "%" + escaped + "%";
            params.add(like);
            params.add(like);
        }

        long total = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise c " + where, Long.class, params.toArray());

        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add((long) safePage * safeSize);
        var cruises = store.jdbc.queryForList("""
                SELECT c.id, c.code, c.title, c.status, c.departure_at, c.return_at
                FROM casms_core.cruise c
                """ + where + " ORDER BY c.departure_at ASC, c.id ASC LIMIT ? OFFSET ?", pageParams.toArray());

        boolean supActive = countInt(
                "SELECT count(*) FROM casms_core.supplier WHERE id = ? AND status = 'ACTIVE'", supId) > 0;
        boolean hasShoreCap = countInt(
                "SELECT count(*) FROM casms_core.supplier_capability WHERE supplier_id = ? AND capability = 'SHORE_ACTIVITY'",
                supId) > 0;

        List<SupplierScopedCruiseDiscoveryItem> items = new ArrayList<>();
        for (var c : cruises) {
            UUID cid = uuid(c, "id");
            String cStatus = string(c, "status");
            var stops = store.jdbc.queryForList("""
                    SELECT cp.id AS cruise_port_id, cp.seq, cp.port_id, p.code AS port_code, p.name AS port_name,
                           cp.arrival_at, cp.earliest_disembark_at, cp.all_aboard_deadline_at,
                           cp.departure_at, cp.shore_access_applicable
                    FROM casms_core.cruise_port cp
                    JOIN casms_core.port p ON p.id = cp.port_id
                    WHERE cp.cruise_id = ?
                    ORDER BY cp.seq ASC
                    """, cid).stream().map(s -> new SupplierScopedStopView(
                    uuid(s, "cruise_port_id"), integer(s, "seq"), uuid(s, "port_id"),
                    string(s, "port_code"), string(s, "port_name"),
                    instant(s, "arrival_at"), instantOrNull(s, "earliest_disembark_at"),
                    instantOrNull(s, "all_aboard_deadline_at"), instant(s, "departure_at"),
                    Boolean.TRUE.equals(s.get("shore_access_applicable")))).toList();

            var stopPortIds = stops.stream().map(SupplierScopedStopView::portId).distinct().toList();
            List<SupplierScopedOfferingRef> ownOfferings = stopPortIds.isEmpty() ? List.of()
                    : store.jdbc.queryForList("""
                            SELECT DISTINCT o.id AS offering_id, o.code AS offering_code, o.name AS offering_name,
                                   op.id AS placement_id, op.destination_id, d.port_id,
                                   o.capacity, o.duration_minutes
                            FROM casms_core.offering o
                            JOIN casms_core.offering_placement op ON op.offering_id = o.id
                                AND op.destination_id IS NOT NULL AND op.status = 'ACTIVE'
                            JOIN casms_core.destination d ON d.id = op.destination_id
                            WHERE o.supplier_id = ? AND o.status = 'ACTIVE'
                              AND o.location_type = 'ONSHORE' AND o.kind = 'ACTIVITY'
                              AND d.port_id IN (SELECT cp.port_id FROM casms_core.cruise_port cp WHERE cp.cruise_id = ?)
                            ORDER BY o.code ASC
                            """, supId, cid).stream().map(o -> new SupplierScopedOfferingRef(
                            uuid(o, "offering_id"), string(o, "offering_code"), string(o, "offering_name"),
                            uuid(o, "placement_id"), uuid(o, "destination_id"), uuid(o, "port_id"),
                            intOrNull(o, "capacity"), intOrNull(o, "duration_minutes"))).toList();

            var confs = store.jdbc.queryForList("""
                    SELECT * FROM casms_core.shore_trip_confirmation
                    WHERE cruise_id = ? AND supplier_id = ?
                    ORDER BY confirmed_starts_at ASC, id ASC
                    """, cid, supId).stream()
                    .map(r -> toShoreConfirmation(r, actor, cStatus, true))
                    .toList();

            List<String> actions = new ArrayList<>();
            List<String> blockers = new ArrayList<>();
            if ("DRAFT".equals(cStatus)) {
                if (!supActive) {
                    blockers.add("SUPPLIER_NOT_ACTIVE");
                } else if (!hasShoreCap) {
                    blockers.add("SHORE_ACTIVITY_CAPABILITY_REQUIRED");
                } else if (ownOfferings.isEmpty()) {
                    blockers.add("NO_ELIGIBLE_SHORE_OFFERING");
                } else {
                    boolean hasEligibleStop = false;
                    boolean hasCoveringRate = false;
                    for (var stop : stops) {
                        if (!stop.shoreAccessApplicable()
                                || stop.earliestDisembarkAt() == null
                                || stop.allAboardDeadlineAt() == null
                                || !stop.allAboardDeadlineAt().isAfter(stop.earliestDisembarkAt())) {
                            continue;
                        }
                        var matchingOfferings = ownOfferings.stream()
                                .filter(o -> stop.portId().equals(o.portId())
                                        && (o.capacity() == null || o.capacity() > 0))
                                .toList();
                        if (matchingOfferings.isEmpty()) {
                            continue;
                        }
                        hasEligibleStop = true;
                        LocalDate startDate = stop.earliestDisembarkAt().atZone(VN_ZONE).toLocalDate();
                        LocalDate endDate = stop.allAboardDeadlineAt().minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                        for (var off : matchingOfferings) {
                            int cov = countInt("""
                                    SELECT count(*) FROM casms_core.contract_offering co
                                    JOIN casms_core.supplier_contract sc ON sc.id = co.contract_id
                                    WHERE co.offering_id = ? AND co.supplier_id = ?
                                      AND co.status = 'APPROVED' AND sc.status = 'ACTIVE'
                                      AND sc.valid_from <= ? AND sc.valid_to >= ?
                                      AND co.effective_from <= ? AND co.effective_to >= ?
                                      AND greatest(sc.valid_from, co.effective_from) <= least(sc.valid_to, co.effective_to)
                                    """, off.offeringId(), supId, Date.valueOf(endDate), Date.valueOf(startDate),
                                    Date.valueOf(endDate), Date.valueOf(startDate));
                            if (cov > 0) {
                                hasCoveringRate = true;
                                break;
                            }
                        }
                        if (hasCoveringRate) break;
                    }
                    if (!hasEligibleStop) {
                        blockers.add("NO_ELIGIBLE_SHORE_STOP");
                    } else if (!hasCoveringRate) {
                        blockers.add("NO_COVERING_APPROVED_RATE");
                    } else {
                        actions.add("CAN_CONFIRM");
                    }
                }
                var activeConfs = confs.stream().filter(x -> "CONFIRMED".equals(x.status())).toList();
                if (!activeConfs.isEmpty()) {
                    if (activeConfs.stream().anyMatch(ShoreTripConfirmationView::canRevoke)) {
                        actions.add("CAN_REVOKE");
                    } else {
                        blockers.add("REVOKE_BLOCKED_BY_OFFERING_WINDOW");
                    }
                }
            }
            items.add(new SupplierScopedCruiseDiscoveryItem(
                    cid, string(c, "code"), string(c, "title"), cStatus,
                    instant(c, "departure_at"), instant(c, "return_at"),
                    stops, ownOfferings, confs, List.copyOf(actions), List.copyOf(blockers)));
        }
        return new SupplierScopedCruiseDiscoveryPage(List.copyOf(items), total, safePage, safeSize);
    }

    private int countInt(String sql, Object... args) {
        Integer n = store.jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    /**
     * SC-BE03: Non-circular shore confirmation candidate discovery for OPS, CM, and assigned ASM.
     * Surfaces eligible shore offerings at a stop even BEFORE a shore_trip_confirmation exists,
     * explicitly flagging confirmationRequired=true when general availability does not cover the stop.
     */
    @Transactional(readOnly = true)
    List<ShoreConfirmationCandidateView> listShoreConfirmationCandidates(
            CorePrincipal actor, UUID cruiseId, UUID stopId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER);
        authorizeCruiseRead(actor, cruiseId);
        if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
            boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM casms_core.cruise_manager
                        WHERE cruise_id = ? AND manager_user_id = ?
                          AND assignment_type = 'ACTIVITY_SERVICE_MANAGER' AND active = true
                    )
                    """, Boolean.class, cruiseId, actor.id()));
            if (!assigned) throw error(FORBIDDEN);
        }
        var stop = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", stopId, cruiseId);
        UUID stopPortId = uuid(stop, "port_id");
        Instant earliestDisembark = instantOrNull(stop, "earliest_disembark_at");
        Instant allAboard = instantOrNull(stop, "all_aboard_deadline_at");

        var rows = store.jdbc.queryForList("""
                SELECT DISTINCT o.id AS offering_id, o.code AS offering_code, o.name AS offering_name,
                       o.supplier_id, s.name AS supplier_name,
                       op.id AS placement_id, op.destination_id, d.port_id,
                       o.capacity, o.duration_minutes,
                       st.availability_windows_json::text AS avail_text
                FROM casms_core.offering o
                JOIN casms_core.supplier s ON s.id = o.supplier_id AND s.status = 'ACTIVE'
                JOIN casms_core.supplier_capability sc ON sc.supplier_id = s.id AND sc.capability = 'SHORE_ACTIVITY'
                JOIN casms_core.offering_placement op ON op.offering_id = o.id
                    AND op.destination_id IS NOT NULL AND op.status = 'ACTIVE'
                JOIN casms_core.destination d ON d.id = op.destination_id AND d.port_id = ?
                LEFT JOIN casms_core.shore_offering_terms st ON st.offering_id = o.id
                WHERE o.status = 'ACTIVE' AND o.location_type = 'ONSHORE' AND o.kind = 'ACTIVITY'
                  AND EXISTS (
                      SELECT 1 FROM casms_core.contract_offering co
                      JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                      WHERE co.offering_id = o.id AND co.supplier_id = o.supplier_id
                        AND co.status = 'APPROVED' AND k.status = 'ACTIVE'
                  )
                ORDER BY o.code ASC, op.id ASC
                """, stopPortId);

        List<ShoreConfirmationCandidateView> out = new ArrayList<>();
        for (var r : rows) {
            UUID offId = uuid(r, "offering_id");
            List<TimeRange> generalAvail = r.get("avail_text") == null ? List.of()
                    : decode(string(r, "avail_text"), new TypeReference<List<TimeRange>>() {});
            boolean generalCoversStop = earliestDisembark != null && allAboard != null && generalAvail != null
                    && generalAvail.stream().anyMatch(w -> !w.end().isBefore(earliestDisembark) && !w.start().isAfter(allAboard));
            var confs = store.jdbc.queryForList("""
                    SELECT * FROM casms_core.shore_trip_confirmation
                    WHERE cruise_id = ? AND cruise_port_id = ? AND offering_id = ?
                    ORDER BY confirmed_starts_at ASC, id ASC
                    """, cruiseId, stopId, offId).stream().map(this::toShoreConfirmation).toList();
            out.add(new ShoreConfirmationCandidateView(
                    offId, string(r, "offering_code"), string(r, "offering_name"),
                    uuid(r, "supplier_id"), string(r, "supplier_name"),
                    uuid(r, "placement_id"), uuid(r, "destination_id"), uuid(r, "port_id"),
                    intOrNull(r, "capacity"), intOrNull(r, "duration_minutes"),
                    generalCoversStop, !generalCoversStop, confs));
        }
        return List.copyOf(out);
    }

    @Transactional
    ShoreTripConfirmationView createShoreConfirmation(CorePrincipal actor, UUID cruiseId, ShoreTripConfirmationCreate body) {
        required(body);
        // F05: Lock cruise FOR UPDATE to serialize against itinerary commit and approval
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (!"DRAFT".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        UUID stopId = required(body.cruisePortId());
        var stop = store.one("""
                SELECT id, port_id, arrival_at, earliest_disembark_at, all_aboard_deadline_at,
                       departure_at, shore_access_applicable
                FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?
                """, stopId, cruiseId);
        UUID stopPortId = uuid(stop, "port_id");
        if (!Boolean.TRUE.equals(stop.get("shore_access_applicable"))) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        Instant earliestDisembark = instantOrNull(stop, "earliest_disembark_at");
        Instant allAboard = instantOrNull(stop, "all_aboard_deadline_at");
        if (earliestDisembark == null || allAboard == null) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        UUID offeringId = required(body.offeringId());
        Instant startsAt = required(body.confirmedStartsAt());
        Instant endsAt = required(body.confirmedEndsAt());
        if (!endsAt.isAfter(startsAt)) throw error(BAD_REQUEST);
        if (startsAt.isBefore(earliestDisembark) || endsAt.isAfter(allAboard)) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        int cap = positive(body.confirmedCapacity());

        var off = store.one("""
                SELECT o.supplier_id, o.location_type, o.kind, o.status, o.capacity,
                       s.status AS supplier_status,
                       EXISTS (
                           SELECT 1 FROM casms_core.supplier_capability sc
                           WHERE sc.supplier_id = s.id AND sc.capability = 'SHORE_ACTIVITY'
                       ) AS has_shore_cap
                FROM casms_core.offering o
                JOIN casms_core.supplier s ON s.id = o.supplier_id
                WHERE o.id = ?
                """, offeringId);
        if (!"ONSHORE".equals(string(off, "location_type"))
                || !"ACTIVITY".equals(string(off, "kind"))
                || !"ACTIVE".equals(string(off, "status"))
                || !"ACTIVE".equals(string(off, "supplier_status"))
                || !Boolean.TRUE.equals(off.get("has_shore_cap"))) {
            throw error(CONFLICT);
        }
        Integer offCap = intOrNull(off, "capacity");
        if (offCap != null && cap > offCap) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        UUID supplierId = uuid(off, "supplier_id");
        if (supplierId == null) throw error(CONFLICT);

        // Verify offering has an ACTIVE placement whose destination belongs to the stop's port
        boolean portMatches = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.offering_placement op
                    JOIN casms_core.destination d ON d.id = op.destination_id
                    WHERE op.offering_id = ? AND op.status = 'ACTIVE' AND d.port_id = ?
                )
                """, Boolean.class, offeringId, stopPortId));
        if (!portMatches) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        // Verify at least one APPROVED rate on an ACTIVE contract covers the confirmed interval dates
        LocalDate winFrom = startsAt.atZone(VN_ZONE).toLocalDate();
        LocalDate winTo = endsAt.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        boolean hasCoveringRate = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.contract_offering co
                    JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                    WHERE co.offering_id = ? AND co.supplier_id = ?
                      AND co.status = 'APPROVED' AND k.status = 'ACTIVE'
                      AND k.valid_from <= ? AND k.valid_to >= ?
                      AND co.effective_from <= ? AND co.effective_to >= ?
                )
                """, Boolean.class, offeringId, supplierId,
                Date.valueOf(winFrom), Date.valueOf(winTo), Date.valueOf(winFrom), Date.valueOf(winTo)));
        if (!hasCoveringRate) {
            throw error(CONFLICT);
        }

        String sourceRef;
        if (actor.role() == SUPPLIER) {
            UUID own = store.lockOwn(actor);
            if (!own.equals(supplierId)) throw error(FORBIDDEN);
            sourceRef = optional(body.sourceReference(), 500);
        } else if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
            boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                        WHERE cruise_id = ? AND manager_user_id = ?
                          AND assignment_type = 'ACTIVITY_SERVICE_MANAGER' AND active = true)
                    """, Boolean.class, cruiseId, actor.id()));
            if (!assigned) throw error(FORBIDDEN);
            // F05: ASM confirming on supplier's behalf MUST provide source provenance evidence
            sourceRef = text(body.sourceReference(), 500);
        } else {
            throw error(FORBIDDEN);
        }

        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.shore_trip_confirmation(
                    id, cruise_id, cruise_port_id, offering_id, supplier_id,
                    confirmed_starts_at, confirmed_ends_at, confirmed_capacity,
                    status, source_reference, confirmed_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED', ?, ?)
                """, id, cruiseId, stopId, offeringId, supplierId,
                Timestamp.from(startsAt), Timestamp.from(endsAt), cap,
                sourceRef, actor.id());
        Long rev = store.jdbc.queryForObject("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
        if (rev != null) CruiseRevisionResponseAdvice.recordCommittedRevision(rev);
        return toShoreConfirmation(store.one("SELECT * FROM casms_core.shore_trip_confirmation WHERE id = ?", id),
                actor, "DRAFT", true);
    }

    @Transactional
    ShoreTripConfirmationView revokeShoreConfirmation(CorePrincipal actor, UUID cruiseId, UUID confirmationId) {
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (!"DRAFT".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        var conf = store.one("""
                SELECT * FROM casms_core.shore_trip_confirmation
                WHERE id = ? AND cruise_id = ?
                """, confirmationId, cruiseId);
        if (!"CONFIRMED".equals(string(conf, "status"))) {
            throw error(CONFLICT);
        }
        UUID supplierId = uuid(conf, "supplier_id");
        UUID offeringId = uuid(conf, "offering_id");
        UUID stopId = uuid(conf, "cruise_port_id");
        if (actor.role() == SUPPLIER) {
            UUID own = store.lockOwn(actor);
            if (!own.equals(supplierId)) throw error(FORBIDDEN);
        } else if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
            boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                        WHERE cruise_id = ? AND manager_user_id = ?
                          AND assignment_type = 'ACTIVITY_SERVICE_MANAGER' AND active = true)
                    """, Boolean.class, cruiseId, actor.id()));
            if (!assigned) throw error(FORBIDDEN);
        } else {
            throw error(FORBIDDEN);
        }

        store.changed(store.jdbc.update("""
                UPDATE casms_core.shore_trip_confirmation
                SET status = 'REVOKED'
                WHERE id = ? AND cruise_id = ? AND status = 'CONFIRMED'
                """, confirmationId, cruiseId));

        // Ensure revoking does not invalidate any persisted offering_window without alternative availability
        if (!isShoreConfirmationRevocable(cruiseId, confirmationId, stopId, offeringId)) {
            throw error(CONFLICT);
        }
        Long rev = store.jdbc.queryForObject("SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
        if (rev != null) CruiseRevisionResponseAdvice.recordCommittedRevision(rev);
        return toShoreConfirmation(store.one("SELECT * FROM casms_core.shore_trip_confirmation WHERE id = ?", confirmationId),
                actor, "DRAFT", true);
    }

    private record RevokeDecision(boolean canRevoke, String blocker) {}

    private RevokeDecision evaluateShoreConfirmationRevoke(
            CorePrincipal actor, UUID cruiseId, String cruiseStatus, UUID confirmationId,
            String confStatus, UUID stopId, UUID offeringId, UUID supplierId, boolean actorAuthorizedForCruise) {
        boolean rolePermitted = false;
        if (actor != null) {
            if (actor.role() == SUPPLIER) {
                rolePermitted = actorAuthorizedForCruise && supplierId != null && supplierId.equals(actor.supplierId());
            } else if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
                rolePermitted = actorAuthorizedForCruise;
            }
        }
        if (!rolePermitted) {
            return new RevokeDecision(false, "NOT_AUTHORIZED");
        }
        if (!"DRAFT".equals(cruiseStatus)) {
            return new RevokeDecision(false, "CRUISE_NOT_DRAFT");
        }
        if (!"CONFIRMED".equals(confStatus)) {
            return new RevokeDecision(false, "CONFIRMATION_NOT_CONFIRMED");
        }
        if (!isShoreConfirmationRevocable(cruiseId, confirmationId, stopId, offeringId)) {
            return new RevokeDecision(false, "REVOKE_BLOCKED_BY_OFFERING_WINDOW");
        }
        return new RevokeDecision(true, null);
    }

    private boolean isShoreConfirmationRevocable(UUID cruiseId, UUID confirmationId, UUID stopId, UUID offeringId) {
        var windows = store.jdbc.queryForList("""
                SELECT ow.id, ow.cruise_offering_id, ow.cruise_port_id, ow.starts_at, ow.ends_at, ow.capacity
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                WHERE ow.cruise_id = ? AND ow.cruise_port_id = ? AND co.offering_id = ?
                """, cruiseId, stopId, offeringId);
        for (var w : windows) {
            var issues = validateOfferingWindowRules(
                    cruiseId, uuid(w, "cruise_offering_id"), uuid(w, "cruise_port_id"),
                    instant(w, "starts_at"), instant(w, "ends_at"), integer(w, "capacity"),
                    uuid(w, "id"), confirmationId);
            if (issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)) {
                return false;
            }
        }
        return true;
    }

    private ShoreTripConfirmationView toShoreConfirmation(Map<String, Object> r) {
        return toShoreConfirmation(r, null, null, false);
    }

    private ShoreTripConfirmationView toShoreConfirmation(
            Map<String, Object> r, CorePrincipal actor, String cruiseStatus, boolean actorAuthorizedForCruise) {
        UUID id = uuid(r, "id");
        UUID cid = uuid(r, "cruise_id");
        UUID stopId = uuid(r, "cruise_port_id");
        UUID offId = uuid(r, "offering_id");
        UUID supId = uuid(r, "supplier_id");
        String st = string(r, "status");
        RevokeDecision dec = actor == null
                ? new RevokeDecision(false, null)
                : evaluateShoreConfirmationRevoke(actor, cid, cruiseStatus, id, st, stopId, offId, supId, actorAuthorizedForCruise);
        return new ShoreTripConfirmationView(
                id, cid, stopId, offId, supId,
                instant(r, "confirmed_starts_at"), instant(r, "confirmed_ends_at"),
                integer(r, "confirmed_capacity"), st,
                string(r, "source_reference"), uuid(r, "confirmed_by"), instant(r, "confirmed_at"),
                dec.canRevoke(), dec.blocker());
    }

    @Transactional(readOnly = true)
    ShoreTermsView getShoreTerms(CorePrincipal actor, UUID offeringId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, SUPPLIER);
        if (actor.role() == SUPPLIER) {
            UUID supId = store.own(actor);
            store.one("SELECT id FROM casms_core.offering WHERE id = ? AND supplier_id = ?", offeringId, supId);
        }
        return loadShoreTerms(offeringId);
    }

    @Transactional(readOnly = true)
    TemplateMaterializePreviewResponse materializeTemplatePreview(
            CorePrincipal actor, UUID templateId, TemplateMaterializePreviewRequest body) {
        store.authorize(actor, CRUISE_MANAGER, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER);
        required(body);
        UUID shipId = required(body.shipId());
        Instant departureAt = required(body.departureAt());
        var ship = fleet.ship(shipId);
        UUID modelVersionId = uuid(ship, "model_version_id");
        String scopeCountry = body.scopeCountry() == null ? "VN" : country(body.scopeCountry());
        TemplateVersionView tv = resolveTemplateVersion(templateId, body.templateVersionId());
        return computeMaterialization(tv, shipId, modelVersionId, departureAt, scopeCountry);
    }

    void materializeForNewCruise(UUID cruiseId, UUID templateId, UUID templateVersionId,
                                 UUID shipId, UUID modelVersionId, Instant departureAt, Instant returnAt,
                                 String scopeCountry, UUID actorId) {
        if (templateId == null || templateVersionId == null) {
            throw error(BAD_REQUEST);
        }
        TemplateVersionView tv = resolveTemplateVersion(templateId, templateVersionId);
        if (!"ACTIVE".equals(tv.status()) || tv.stops() == null || tv.stops().isEmpty()) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        store.jdbc.update("UPDATE casms_core.cruise SET template_version_id = ? WHERE id = ?", tv.id(), cruiseId);
        var preview = computeMaterialization(tv, shipId, modelVersionId, departureAt, scopeCountry);
        if (preview.stops() == null || preview.stops().isEmpty()) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        // R04: Structural blockers from computeMaterialization() abort cruise creation atomically
        // (RESOURCE_TIME_CONFLICT with another cruise is evaluated at submit/approval gate, not DRAFT creation)
        boolean hasStructuralBlocker = preview.issues().stream()
                .anyMatch(i -> i.severity() == IssueSeverity.BLOCKER && !"RESOURCE_TIME_CONFLICT".equals(i.code()));
        if (hasStructuralBlocker) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        // R04: returnAt consistency with materialized itinerary
        if (returnAt != null) {
            if (preview.computedReturnAt().isAfter(returnAt)) {
                throw error(UNPROCESSABLE_ENTITY);
            }
            if (tv.stops().size() >= 2 && !returnAt.equals(preview.computedReturnAt())) {
                throw error(UNPROCESSABLE_ENTITY);
            }
        }
        Map<Integer, UUID> stopIdBySeq = new LinkedHashMap<>();
        long totalPortFee = 0L;

        for (var sp : preview.stops()) {
            UUID stopId = UUID.randomUUID();
            var portRow = store.one("SELECT shore_access_confirmed FROM casms_core.port WHERE id = ?", sp.portId());
            boolean shoreAccess = Boolean.TRUE.equals(portRow.get("shore_access_confirmed"));
            Instant effDisembark = shoreAccess ? sp.earliestDisembarkAt() : null;
            Instant effAllAboard = shoreAccess ? sp.allAboardDeadlineAt() : null;
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_port(
                        id, cruise_id, seq, port_id, country_code, arrival_at, departure_at,
                        earliest_disembark_at, all_aboard_deadline_at, shore_access_applicable,
                        ship_port_fee_vnd)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, stopId, cruiseId, sp.seq(), sp.portId(), sp.countryCode(),
                    Timestamp.from(sp.plannedArrivalAt()), Timestamp.from(sp.plannedDepartureAt()),
                    effDisembark == null ? null : Timestamp.from(effDisembark),
                    effAllAboard == null ? null : Timestamp.from(effAllAboard),
                    shoreAccess, sp.shipPortFeeVnd());
            stopIdBySeq.put(sp.seq(), stopId);
            totalPortFee += sp.shipPortFeeVnd();
        }

        for (var lg : preview.legs()) {
            UUID fromStopId = stopIdBySeq.get(lg.fromStopSeq());
            UUID toStopId = stopIdBySeq.get(lg.toStopSeq());
            String prov = null;
            if (lg.routeLegVersionId() != null) {
                var r = store.one("SELECT source_reference, confirmed_by_external FROM casms_core.route_leg_version WHERE id = ?",
                        lg.routeLegVersionId());
                prov = string(r, "source_reference") + " [" + string(r, "confirmed_by_external") + "]";
            }
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_leg(
                        cruise_id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                        route_leg_version_id, confirmed_duration_minutes_snapshot, buffer_minutes_snapshot,
                        provenance_snapshot, planned_departure_at, planned_arrival_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, cruiseId, lg.seq(), fromStopId, toStopId, lg.fromPortId(), lg.toPortId(),
                    lg.routeLegVersionId(), lg.confirmedTravelMinutes(), lg.planningBufferMinutes(),
                    prov, Timestamp.from(lg.plannedDepartureAt()), Timestamp.from(lg.plannedArrivalAt()));
        }

        if (totalPortFee > 0) {
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_cost(cruise_id, cost_group, cost_type, description,
                        estimated_vnd, actual_vnd, derived_source, created_by)
                    VALUES (?, 'OPERATION', 'SHIP_PORT_FEE', 'Derived ship port-call fees', ?, NULL, 'PORTS', ?)
                    """, cruiseId, totalPortFee, actorId);
        }

        // BE-PLAN-03: Copy ACTIVE standard_regulation_ids attached to the template version into cruise_regulation
        if (tv.standardRegulationIds() != null && !tv.standardRegulationIds().isEmpty()) {
            for (UUID regId : tv.standardRegulationIds()) {
                if (regId == null) continue;
                store.jdbc.update("""
                        INSERT INTO casms_core.cruise_regulation(cruise_id, regulation_id, regulation_code,
                            regulation_version, scope_kind, title, body)
                        SELECT ?, r.id, r.code, r.version, r.scope_kind, r.title, r.body
                        FROM casms_core.regulation r
                        WHERE r.id = ? AND r.status = 'ACTIVE'
                        ON CONFLICT DO NOTHING
                        """, cruiseId, regId);
            }
        }
    }

    // --- 4. Itinerary Read, Insert-Stop Preview, Impact Preview & Atomic Commit (ITX-04 / ITX-07) ---

    @Transactional(readOnly = true)
    CruiseItineraryView getCruiseItinerary(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(cruise, "ship_id");
        UUID modelVersionId = uuid(cruise, "model_version_id");
        boolean useApprovedSnapshot = isApprovedSnapshotCruise(cruise);

        List<CruiseStopDetail> stops = loadCruiseStopDetails(cruiseId);
        List<CruiseLegView> legs = evaluatePersistedLegs(cruiseId, shipId, modelVersionId, useApprovedSnapshot);
        List<FeasibilityIssue> allIssues = evaluateCruiseItineraryGraph(cruise);

        FeasibilityStatus overall = allIssues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED
                : (allIssues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN)
                        ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);
        return new CruiseItineraryView(cruiseId, count(cruise, "revision"), overall, stops, legs, List.copyOf(allIssues));
    }

    @Transactional(readOnly = true)
    InsertStopPreviewResponse previewInsertStop(CorePrincipal actor, UUID cruiseId, InsertStopPreviewRequest body) {
        authorizeCruisePlanningOrOpsRead(actor, cruiseId);
        required(body);
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        long rev = count(cruise, "revision");
        if (body.revision() != null && body.revision() != rev) throw error(CONFLICT);

        UUID shipId = uuid(cruise, "ship_id");
        UUID modelVersionId = uuid(cruise, "model_version_id");
        Instant cruiseReturnAt = instant(cruise, "return_at");
        String scopeCountry = string(cruise, "scope_country");

        var stopA = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?",
                required(body.afterStopId()), cruiseId);
        var stopC = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?",
                required(body.beforeStopId()), cruiseId);
        // HITX-02: A and C MUST be strictly adjacent stops in the current itinerary!
        if (integer(stopC, "seq") != integer(stopA, "seq") + 1) {
            throw error(BAD_REQUEST);
        }
        var portB = store.one("SELECT * FROM casms_core.port WHERE id = ?", required(body.candidatePortId()));

        int requestedStay = positive(body.requestedStayMinutes());
        Instant depA = instant(stopA, "departure_at");
        Instant arrC = instant(stopC, "arrival_at");
        LocalDate depDateAB = depA.atZone(VN_ZONE).toLocalDate();

        var shipSpeedRow = store.one("""
                SELECT max_speed_knots, max_speed_source, cruising_speed_knots, cruising_speed_source
                FROM casms_core.ship WHERE id = ?
                """, shipId);
        BigDecimal shipMaxSpeed = (BigDecimal) shipSpeedRow.get("max_speed_knots");
        String shipMaxSource = string(shipSpeedRow, "max_speed_source");
        BigDecimal shipCruisingSpeed = (BigDecimal) shipSpeedRow.get("cruising_speed_knots");
        String shipCruisingSource = string(shipSpeedRow, "cruising_speed_source");

        RouteSpec routeAB = body.routeABId() != null
                ? loadRouteSpecOrNull(body.routeABId())
                : findBestRoute(uuid(stopA, "port_id"), uuid(portB, "id"), shipId, modelVersionId, depDateAB);
        // SC01-F-R1 (BE-F02): Compute B->C departure date from canonicalMinimumMinutes(routeAB, shipMaxSpeed, shipMaxSource)!
        int minAB = routeAB == null ? 0 : ItineraryFeasibilityEngine.canonicalMinimumMinutes(routeAB, shipMaxSpeed, shipMaxSource);
        LocalDate depDateBC = routeAB == null
                ? depDateAB
                : depA.plusSeconds(((long) minAB + requestedStay) * 60L)
                        .atZone(VN_ZONE).toLocalDate();
        RouteSpec routeBC = body.routeBCId() != null
                ? loadRouteSpecOrNull(body.routeBCId())
                : findBestRoute(uuid(portB, "id"), uuid(stopC, "port_id"), shipId, modelVersionId, depDateBC);

        List<TimeRange> otherCruises = store.jdbc.queryForList("""
                SELECT departure_at, return_at FROM casms_core.cruise
                WHERE ship_id = ? AND id <> ? AND status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                """, shipId, cruiseId).stream()
                .map(r -> new TimeRange(instant(r, "departure_at"), instant(r, "return_at")))
                .toList();

        // HITX-02 + SC01-F-R1: Evaluate downstream shift impacts (team contracts, offering rates, downstream legs)
        List<FeasibilityIssue> extraShiftImpacts = new ArrayList<>();
        if (routeAB != null && routeBC != null) {
            int minBC = ItineraryFeasibilityEngine.canonicalMinimumMinutes(routeBC, shipMaxSpeed, shipMaxSource);
            Instant earliestArrB = depA.plusSeconds((long) minAB * 60L);
            Instant latestDepB = arrC.minusSeconds((long) minBC * 60L);
            long maxStay = Duration.between(earliestArrB, latestDepB).toMinutes();
            long shiftMin = Math.max(0L, requestedStay - maxStay);
            if (shiftMin > 0) {
                // Re-validate downstream legs on their shifted local ICT departure date!
                int stopCSeq = integer(stopC, "seq");
                for (var dl : store.jdbc.queryForList("""
                        SELECT id, from_port_id, to_port_id, route_leg_version_id, planned_departure_at
                        FROM casms_core.cruise_leg
                        WHERE cruise_id = ? AND seq >= ?
                        ORDER BY seq
                        """, cruiseId, stopCSeq)) {
                    Instant shiftedLegDep = instant(dl, "planned_departure_at").plusSeconds(shiftMin * 60L);
                    LocalDate shiftedLegDate = shiftedLegDep.atZone(VN_ZONE).toLocalDate();
                    UUID dlRouteId = uuid(dl, "route_leg_version_id");
                    RouteSpec dsRoute = dlRouteId != null
                            ? loadRouteSpecOrNull(dlRouteId)
                            : findBestRoute(uuid(dl, "from_port_id"), uuid(dl, "to_port_id"), shipId, modelVersionId, shiftedLegDate);
                    if (dsRoute == null || !"CONFIRMED".equals(dsRoute.status())
                            || shiftedLegDate.isBefore(dsRoute.effectiveFrom()) || shiftedLegDate.isAfter(dsRoute.effectiveTo())) {
                        // Also check if another confirmed route exists for the shifted date when unpinned
                        RouteSpec fallback = dlRouteId == null ? null
                                : findBestRoute(uuid(dl, "from_port_id"), uuid(dl, "to_port_id"), shipId, modelVersionId, shiftedLegDate);
                        if (fallback == null) {
                            extraShiftImpacts.add(new FeasibilityIssue("ROUTE_EXPIRED_AFTER_SHIFT",
                                    IssueSeverity.BLOCKER, "SUBMIT", "CRUISE_LEG", uuid(dl, "id"), "plannedDepartureAt",
                                    shiftedLegDate.toString(), "CONFIRMED_ROUTE", "DATE", null, List.of(uuid(dl, "id")),
                                    "Dời lịch làm chặng phía sau rời cảng vào ngày " + shiftedLegDate + " không có tuyến CONFIRMED còn hiệu lực."));
                        }
                    }
                }
                Instant shiftedRet = cruiseReturnAt.plusSeconds(shiftMin * 60L);
                LocalDate shiftedRetDate = shiftedRet.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                for (var t : store.jdbc.queryForList("SELECT id, team_role, valid_to FROM casms_core.cruise_team WHERE cruise_id = ?", cruiseId)) {
                    LocalDate vt = ((Date) t.get("valid_to")).toLocalDate();
                    if (vt.isBefore(shiftedRetDate)) {
                        extraShiftImpacts.add(new FeasibilityIssue("TEAM_CONTRACT_EXPIRED_AFTER_SHIFT",
                                IssueSeverity.BLOCKER, "SUBMIT", "CRUISE_TEAM", uuid(t, "id"), "validTo",
                                vt.toString(), shiftedRetDate.toString(), "DATE", null, List.of(uuid(t, "id")),
                                "Dời lịch làm chuyến vượt quá ngày hết hạn hợp đồng đội " + string(t, "team_role") + "."));
                    }
                }
                for (var co : store.jdbc.queryForList("""
                        SELECT co.id, co.offering_name, co.coverage_mode,
                               r.effective_from, r.effective_to, k.valid_from, k.valid_to
                        FROM casms_core.cruise_offering co
                        JOIN casms_core.contract_offering r ON r.id = co.rate_id
                        JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                        WHERE co.cruise_id = ? AND co.source_kind = 'COMMERCIAL'
                        """, cruiseId)) {
                    UUID coId = uuid(co, "id");
                    String mode = string(co, "coverage_mode");
                    LocalDate rFrom = ((Date) co.get("effective_from")).toLocalDate();
                    LocalDate rTo = ((Date) co.get("effective_to")).toLocalDate();
                    LocalDate kFrom = ((Date) co.get("valid_from")).toLocalDate();
                    LocalDate kTo = ((Date) co.get("valid_to")).toLocalDate();
                    if (!"SCHEDULED_WINDOWS".equals(mode)) {
                        if (kTo.isBefore(shiftedRetDate)) {
                            extraShiftImpacts.add(new FeasibilityIssue("CONTRACT_EXPIRED_AFTER_SHIFT",
                                    IssueSeverity.BLOCKER, "SUBMIT", "CRUISE_OFFERING", coId, "validTo",
                                    kTo.toString(), shiftedRetDate.toString(), "DATE", null, List.of(coId),
                                    "Dời lịch làm dịch vụ " + string(co, "offering_name") + " vượt hạn hợp đồng."));
                        }
                        if (rTo.isBefore(shiftedRetDate)) {
                            extraShiftImpacts.add(new FeasibilityIssue("RATE_EXPIRED_AFTER_SHIFT",
                                    IssueSeverity.BLOCKER, "SUBMIT", "CRUISE_OFFERING", coId, "effectiveTo",
                                    rTo.toString(), shiftedRetDate.toString(), "DATE", null, List.of(coId),
                                    "Dời lịch làm dịch vụ " + string(co, "offering_name") + " vượt hạn biểu giá đã duyệt."));
                        }
                    } else {
                        for (var w : store.jdbc.queryForList(
                                "SELECT id, starts_at, ends_at FROM casms_core.offering_window WHERE cruise_offering_id = ?", coId)) {
                            LocalDate wf = instant(w, "starts_at").atZone(VN_ZONE).toLocalDate();
                            LocalDate wt = instant(w, "ends_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                            if (kFrom.isAfter(wf) || kTo.isBefore(wt)) {
                                extraShiftImpacts.add(new FeasibilityIssue("CONTRACT_DATE_OUT_OF_RANGE",
                                        IssueSeverity.BLOCKER, "SUBMIT", "OFFERING_WINDOW", uuid(w, "id"), "startsAt/endsAt",
                                        wf + ".." + wt, kFrom + ".." + kTo, "DATE", null, List.of(coId, uuid(w, "id")),
                                        "Khung cung ứng không nằm trong hiệu lực hợp đồng."));
                            }
                            if (rFrom.isAfter(wf) || rTo.isBefore(wt)) {
                                extraShiftImpacts.add(new FeasibilityIssue("RATE_DATE_OUT_OF_RANGE",
                                        IssueSeverity.BLOCKER, "SUBMIT", "OFFERING_WINDOW", uuid(w, "id"), "startsAt/endsAt",
                                        wf + ".." + wt, rFrom + ".." + rTo, "DATE", null, List.of(coId, uuid(w, "id")),
                                        "Khung cung ứng không nằm trong hiệu lực biểu giá."));
                            }
                        }
                    }
                }
            }
        }

        List<InsertStopOption> options = ItineraryFeasibilityEngine.evaluateInsertStop(
                uuid(stopA, "id"), uuid(stopA, "port_id"), depA,
                uuid(stopC, "id"), uuid(stopC, "port_id"), arrC,
                uuid(portB, "id"), string(portB, "point_kind"), string(portB, "status"),
                string(portB, "country_code"), scopeCountry, requestedStay,
                routeAB, routeBC, shipId, modelVersionId,
                shipMaxSpeed, shipMaxSource, shipCruisingSpeed, shipCruisingSource, true,
                cruiseReturnAt, otherCruises, extraShiftImpacts);

        return new InsertStopPreviewResponse(cruiseId, rev, uuid(stopA, "id"), uuid(stopC, "id"),
                uuid(portB, "id"), options);
    }

    @Transactional(readOnly = true)
    ItineraryPreviewResponse previewItineraryChange(CorePrincipal actor, UUID cruiseId, ItineraryMutationRequest body) {
        authorizeCruiseRead(actor, cruiseId);
        if (actor.role() != CRUISE_MANAGER && actor.role() != OPERATIONS_MANAGER && actor.role() != ACTIVITY_SERVICE_MANAGER) {
            throw error(FORBIDDEN);
        }
        required(body);
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        return evaluateItineraryCandidate(cruise, body);
    }

    @Transactional
    CruiseItineraryView commitItineraryChange(CorePrincipal actor, UUID cruiseId, ItineraryMutationRequest body) {
        authorizeCruisePlanningWrite(actor, cruiseId);
        required(body);
        var cruiseRow = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(cruiseRow, "ship_id");
        // BE-07: Unified lock ordering: ship schedule advisory lock -> cruise row lock
        store.jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", "casms-cruise-ship-schedule:" + shipId);
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (!"DRAFT".equals(string(cruise, "status"))) throw error(CONFLICT);
        long currentRev = count(cruise, "revision");
        if (body.revision() == null || body.revision() != currentRev) throw error(CONFLICT);
        // Mark transaction-local flag so child row triggers don't double-bump before the final cruise UPDATE (+1 exact)
        store.jdbc.queryForObject("SELECT set_config(?, '1', true)", String.class,
                "casms.rev_bumped_" + cruiseId.toString().replace("-", ""));

        var beforeSnapshot = loadCruiseStopDetails(cruiseId);
        var preview = evaluateItineraryCandidate(cruise, body);
        boolean hasStructuralBlocker = preview.issues().stream().anyMatch(i ->
                i.severity() == IssueSeverity.BLOCKER
                        && List.of("TOUR_RETURN_DEADLINE_EXCEEDED", "ORPHANED_OFFERING_WINDOW",
                                "STOP_NOT_ELIGIBLE", "PORT_SCOPE_MISMATCH", "LEG_TIME_INSUFFICIENT",
                                "SHORE_WINDOW_INVALID", "RESOURCE_TIME_CONFLICT",
                                "SALE_CLOSE_AFTER_DEPARTURE",
                                "SHIP_MAINTENANCE_CONFLICT", "LEG_MAX_SPEED_EXCEEDED",
                                "ROUTE_NOT_APPLICABLE", "TOUR_LOCATION_MISMATCH",
                                "ROUTE_DISTANCE_UNVERIFIED", "SHIP_MAX_SPEED_UNVERIFIED",
                                "TEAM_CONTRACT_EXPIRED", "TEAM_CONTRACT_EXPIRED_AFTER_SHIFT",
                                "CONTRACT_OUT_OF_RANGE", "RATE_OUT_OF_RANGE",
                                "CONTRACT_EXPIRED_AFTER_SHIFT", "RATE_EXPIRED_AFTER_SHIFT",
                                "CONTRACT_DATE_OUT_OF_RANGE", "RATE_DATE_OUT_OF_RANGE",
                                "ROUTE_EXPIRED_AFTER_SHIFT", "SHORE_TERMS_MISSING",
                                "SHORE_TERMS_EXPIRED", "PORT_INACTIVE").contains(i.code()));
        if (hasStructuralBlocker) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        Instant dep = body.newDepartureAt() != null ? body.newDepartureAt() : instant(cruise, "departure_at");
        Instant ret = body.newReturnAt() != null ? body.newReturnAt() : instant(cruise, "return_at");
        if (!ret.isAfter(dep)) throw error(BAD_REQUEST);

        // 1. Handle explicitly requested offering_window removals/remaps BEFORE deleting removed stops
        if (body.removeOfferingWindowIds() != null) {
            for (UUID winId : body.removeOfferingWindowIds()) {
                store.jdbc.update("DELETE FROM casms_core.offering_window WHERE id = ? AND cruise_id = ?", winId, cruiseId);
            }
        }

        // 2. Snapshot existing cruise_leg IDs by (from_stop_id, to_stop_id) so unchanged legs keep stable IDs (HITX-03!)
        Map<String, UUID> existingLegByPair = new LinkedHashMap<>();
        for (var exLeg : store.jdbc.queryForList(
                "SELECT id, from_stop_id, to_stop_id FROM casms_core.cruise_leg WHERE cruise_id = ?", cruiseId)) {
            existingLegByPair.put(uuid(exLeg, "from_stop_id") + "->" + uuid(exLeg, "to_stop_id"), uuid(exLeg, "id"));
        }
        store.jdbc.update("UPDATE casms_core.cruise_leg SET seq = seq + 10000 WHERE cruise_id = ?", cruiseId);

        // 3. Upsert stops preserving stable IDs!
        // First temporarily shift existing seqs to high positive space (+10000) so reordering never hits CHECK(seq>0) or UNIQUE(cruise_id, seq)
        store.jdbc.update("UPDATE casms_core.cruise_port SET seq = seq + 10000 WHERE cruise_id = ?", cruiseId);

        Set<UUID> keptStopIds = new LinkedHashSet<>();
        Map<Integer, UUID> stopIdBySeq = new LinkedHashMap<>();
        long totalPortFee = 0L;

        for (var sm : body.stops().stream().sorted(Comparator.comparingInt(ItineraryStopMutation::seq)).toList()) {
            var portRow = store.one("SELECT id, country_code, shore_access_confirmed FROM casms_core.port WHERE id = ?", required(sm.portId()));
            boolean shoreAccess = Boolean.TRUE.equals(portRow.get("shore_access_confirmed"));
            long fee = sm.shipPortFeeVnd() == null ? 0L : sm.shipPortFeeVnd();
            if (fee < 0) throw error(BAD_REQUEST);
            UUID stopId;
            Instant effDisembark = shoreAccess ? sm.earliestDisembarkAt() : null;
            Instant effAllAboard = shoreAccess ? sm.allAboardDeadlineAt() : null;
            if (sm.stopId() != null) {
                int updated = store.jdbc.update("""
                        UPDATE casms_core.cruise_port
                        SET seq = ?, port_id = ?, country_code = ?, arrival_at = ?, departure_at = ?,
                            earliest_disembark_at = ?, all_aboard_deadline_at = ?, shore_access_applicable = ?,
                            ship_port_fee_vnd = ?, timing_source_ref = ?
                        WHERE id = ? AND cruise_id = ?
                        """, sm.seq(), uuid(portRow, "id"), string(portRow, "country_code"),
                        Timestamp.from(sm.arrivalAt()), Timestamp.from(sm.departureAt()),
                        effDisembark == null ? null : Timestamp.from(effDisembark),
                        effAllAboard == null ? null : Timestamp.from(effAllAboard),
                        shoreAccess, fee, optional(sm.timingSourceRef(), 300), sm.stopId(), cruiseId);
                if (updated != 1) throw error(NOT_FOUND);
                stopId = sm.stopId();
            } else {
                stopId = UUID.randomUUID();
                store.jdbc.update("""
                        INSERT INTO casms_core.cruise_port(
                            id, cruise_id, seq, port_id, country_code, arrival_at, departure_at,
                            earliest_disembark_at, all_aboard_deadline_at, shore_access_applicable,
                            ship_port_fee_vnd, timing_source_ref)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, stopId, cruiseId, sm.seq(), uuid(portRow, "id"), string(portRow, "country_code"),
                        Timestamp.from(sm.arrivalAt()), Timestamp.from(sm.departureAt()),
                        effDisembark == null ? null : Timestamp.from(effDisembark),
                        effAllAboard == null ? null : Timestamp.from(effAllAboard),
                        shoreAccess, fee, optional(sm.timingSourceRef(), 300));
            }
            keptStopIds.add(stopId);
            stopIdBySeq.put(sm.seq(), stopId);
            totalPortFee += fee;
        }

        // Apply explicit window remaps if provided (DB trigger validates target stop port matches tour destination!)
        // BE-G4-06: Forbid remapping ONBOARD offering windows onto a port stop
        if (body.remapOfferingWindowToStopId() != null) {
            for (var entry : body.remapOfferingWindowToStopId().entrySet()) {
                if (!keptStopIds.contains(entry.getValue())) throw error(BAD_REQUEST);
                var winInfo = store.jdbc.queryForList("""
                        SELECT o.location_type
                        FROM casms_core.offering_window ow
                        JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                        JOIN casms_core.offering o ON o.id = co.offering_id
                        WHERE ow.id = ? AND ow.cruise_id = ?
                        """, entry.getKey(), cruiseId);
                if (!winInfo.isEmpty() && "ONBOARD".equals(string(winInfo.getFirst(), "location_type"))) {
                    throw error(BAD_REQUEST);
                }
                store.jdbc.update("UPDATE casms_core.offering_window SET cruise_port_id = ? WHERE id = ? AND cruise_id = ?",
                        entry.getValue(), entry.getKey(), cruiseId);
            }
        }

        // 4. Upsert evaluated cruise_leg rows preserving stable leg IDs for unchanged stop pairs (HITX-03!)
        Set<UUID> keptLegIds = new LinkedHashSet<>();
        for (var lg : preview.candidateLegs()) {
            UUID fromStopId = stopIdBySeq.get(lg.fromStopSeq());
            UUID toStopId = stopIdBySeq.get(lg.toStopSeq());
            String prov = null;
            String rStatus = null;
            LocalDate rEffFrom = null, rEffTo = null;
            UUID rShipId = null, rMvId = null;
            if (lg.routeLegVersionId() != null) {
                var r = store.one("SELECT * FROM casms_core.route_leg_version WHERE id = ?", lg.routeLegVersionId());
                prov = string(r, "source_reference") + " [" + string(r, "confirmed_by_external") + "]";
                rStatus = string(r, "status");
                rEffFrom = ((Date) r.get("effective_from")).toLocalDate();
                rEffTo = ((Date) r.get("effective_to")).toLocalDate();
                rShipId = uuid(r, "ship_id");
                rMvId = uuid(r, "ship_model_version_id");
            }
            UUID existingLegId = existingLegByPair.get(fromStopId + "->" + toStopId);
            if (existingLegId != null) {
                store.jdbc.update("""
                        UPDATE casms_core.cruise_leg
                        SET seq = ?, from_port_id = ?, to_port_id = ?, route_leg_version_id = ?,
                            confirmed_duration_minutes_snapshot = ?, buffer_minutes_snapshot = ?,
                            provenance_snapshot = ?, route_status_snapshot = ?,
                            route_effective_from_snapshot = ?, route_effective_to_snapshot = ?,
                            route_ship_id_snapshot = ?, route_model_version_id_snapshot = ?,
                            planned_departure_at = ?, planned_arrival_at = ?
                        WHERE id = ? AND cruise_id = ?
                        """, lg.seq(), lg.fromPortId(), lg.toPortId(), lg.routeLegVersionId(),
                        lg.confirmedTravelMinutes(), lg.planningBufferMinutes(), prov, rStatus,
                        rEffFrom == null ? null : Date.valueOf(rEffFrom),
                        rEffTo == null ? null : Date.valueOf(rEffTo),
                        rShipId, rMvId,
                        Timestamp.from(lg.plannedDepartureAt()), Timestamp.from(lg.plannedArrivalAt()),
                        existingLegId, cruiseId);
                keptLegIds.add(existingLegId);
            } else {
                UUID newLegId = UUID.randomUUID();
                store.jdbc.update("""
                        INSERT INTO casms_core.cruise_leg(
                            id, cruise_id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                            route_leg_version_id, confirmed_duration_minutes_snapshot, buffer_minutes_snapshot,
                            provenance_snapshot, route_status_snapshot, route_effective_from_snapshot,
                            route_effective_to_snapshot, route_ship_id_snapshot, route_model_version_id_snapshot,
                            planned_departure_at, planned_arrival_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, newLegId, cruiseId, lg.seq(), fromStopId, toStopId, lg.fromPortId(), lg.toPortId(),
                        lg.routeLegVersionId(), lg.confirmedTravelMinutes(), lg.planningBufferMinutes(), prov, rStatus,
                        rEffFrom == null ? null : Date.valueOf(rEffFrom),
                        rEffTo == null ? null : Date.valueOf(rEffTo),
                        rShipId, rMvId,
                        Timestamp.from(lg.plannedDepartureAt()), Timestamp.from(lg.plannedArrivalAt()));
                keptLegIds.add(newLegId);
            }
        }
        // Remove obsolete legs BEFORE deleting removed stops!
        for (UUID oldLegId : existingLegByPair.values()) {
            if (!keptLegIds.contains(oldLegId)) {
                store.jdbc.update("DELETE FROM casms_core.cruise_leg WHERE id = ? AND cruise_id = ?", oldLegId, cruiseId);
            }
        }
        // Delete removed stops (FK also guards against any remaining unmapped offering_window!)
        for (var oldStop : beforeSnapshot) {
            if (!keptStopIds.contains(oldStop.id())) {
                store.jdbc.update("DELETE FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", oldStop.id(), cruiseId);
            }
        }

        // 5. Sync derived SHIP_PORT_FEE cost line
        store.jdbc.update("DELETE FROM casms_core.cruise_cost WHERE cruise_id = ? AND derived_source = 'PORTS'", cruiseId);
        if (totalPortFee > 0) {
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_cost(cruise_id, cost_group, cost_type, description,
                        estimated_vnd, actual_vnd, derived_source, created_by)
                    VALUES (?, 'OPERATION', 'SHIP_PORT_FEE', 'Derived ship port-call fees', ?, NULL, 'PORTS', ?)
                    """, cruiseId, totalPortFee, actor.id());
        }

        // 5b. CLEAN05-05: Atomically recalculate billable_days & derived MANAGEMENT costs for cruise_team when dates change
        LocalDate depDateVn = dep.atZone(VN_ZONE).toLocalDate();
        LocalDate retDateVn = ret.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int newBillableDays = (int) Math.max(1L, java.time.temporal.ChronoUnit.DAYS.between(depDateVn, retDateVn) + 1);
        var existingTeams = store.jdbc.queryForList("""
                SELECT id, team_role, day_rate_vnd FROM casms_core.cruise_team
                WHERE cruise_id = ? AND frozen = false
                """, cruiseId);
        for (var tm : existingTeams) {
            long dayRate = ((Number) tm.get("day_rate_vnd")).longValue();
            long newTotal = Math.multiplyExact(dayRate, (long) newBillableDays);
            String roleName = string(tm, "team_role");
            store.jdbc.update("""
                    UPDATE casms_core.cruise_team
                    SET billable_days = ?, total_cost_vnd = ?
                    WHERE id = ?
                    """, newBillableDays, newTotal, uuid(tm, "id"));
            String derivedKey = "TEAM:" + roleName;
            String costType = "SHIP_CREW".equals(roleName) ? "SHIP_CREW_RENTAL" : "HOUSEKEEPING_RENTAL";
            store.jdbc.update("DELETE FROM casms_core.cruise_cost WHERE cruise_id = ? AND derived_source = ?", cruiseId, derivedKey);
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_cost(cruise_id, cost_group, cost_type, description,
                        estimated_vnd, actual_vnd, derived_source, created_by)
                    VALUES (?, 'MANAGEMENT', ?, ?, ?, NULL, ?, ?)
                    """, cruiseId, costType, "Derived " + roleName + " rental (" + newBillableDays + " days)",
                    newTotal, derivedKey, actor.id());
        }

        // 6. Update cruise schedule & bump aggregate revision atomically (row already locked FOR UPDATE & checked against currentRev)
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET departure_at = ?, return_at = ?, updated_by = ?, updated_at = now()
                WHERE id = ?
                """, Timestamp.from(dep), Timestamp.from(ret), actor.id(), cruiseId));
        long afterRev = store.jdbc.queryForObject(
                "SELECT revision FROM casms_core.cruise WHERE id = ?", Long.class, cruiseId);
        CruiseRevisionResponseAdvice.recordCommittedRevision(afterRev);

        // 7. Invalidate previous weather reviews & supersede old-revision weather alerts (ITX-09 + SC01-C)
        store.jdbc.update("""
                UPDATE casms_core.weather_review
                SET review_status = 'NEEDS_RE_REVIEW'
                WHERE cruise_id = ? AND review_status = 'REVIEWED'
                """, cruiseId);
        var oldAlerts = store.jdbc.queryForList("""
                SELECT id, alert_revision, review_priority, material_hash, affected_starts_at, affected_ends_at
                FROM casms_core.weather_alert
                WHERE cruise_id = ? AND cruise_schedule_revision < ?
                  AND alert_status IN ('OPEN', 'ACKNOWLEDGED', 'REVIEW_REQUIRED')
                """, cruiseId, afterRev);
        Instant supersededNow = clock.now();
        for (var oa : oldAlerts) {
            UUID aId = uuid(oa, "id");
            int nextAlertRev = integer(oa, "alert_revision") + 1;
            store.jdbc.update("""
                    UPDATE casms_core.weather_alert
                    SET alert_status = 'SUPERSEDED', superseded_at = ?, alert_revision = ?, updated_at = ?
                    WHERE id = ?
                    """, Timestamp.from(supersededNow), nextAlertRev, Timestamp.from(supersededNow), aId);
            store.jdbc.update("""
                    INSERT INTO casms_core.weather_alert_history(
                        alert_id, cruise_id, alert_revision, event_type, alert_status, review_priority,
                        material_hash, affected_starts_at, affected_ends_at, actor_id, note, recorded_at)
                    VALUES (?, ?, ?, 'SUPERSEDED', 'SUPERSEDED', ?, ?, ?, ?, ?, ?, ?)
                    """, aId, cruiseId, nextAlertRev, string(oa, "review_priority"),
                    string(oa, "material_hash"), oa.get("affected_starts_at"), oa.get("affected_ends_at"),
                    actor.id(), "Lịch trình chuyển sang revision " + afterRev + "; cảnh báo cũ được đánh dấu SUPERSEDED.",
                    Timestamp.from(supersededNow));
        }

        // 8. Record itinerary_change_audit
        var afterSnapshot = loadCruiseStopDetails(cruiseId);
        store.jdbc.update("""
                INSERT INTO casms_core.itinerary_change_audit(
                    cruise_id, actor_id, action_type, before_revision, after_revision,
                    before_snapshot, after_snapshot, reason)
                VALUES (?, ?, 'COMMIT_ITINERARY', ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?)
                """, cruiseId, actor.id(), currentRev, afterRev,
                encode(beforeSnapshot), encode(afterSnapshot), optional(body.reason(), 1000));

        return getCruiseItinerary(actor, cruiseId);
    }

    // --- 5. Shore Offering Terms & Tour Eligibility (ITX-05 / ITX-06) ---

    @Transactional
    ShoreTermsView upsertShoreTerms(CorePrincipal actor, UUID offeringId, ShoreTermsUpsert body) {
        UUID supplierId = store.lockOwn(actor);
        required(body);
        var off = store.row(CatalogStore.Table.OFFERING, offeringId, supplierId);
        if (!"ONSHORE".equals(string(off, "location_type"))) throw error(BAD_REQUEST);
        // BE-22: Reject shore terms mutation on RETIRED offering, inverted dates, or non-positive confirmedCapacity
        if ("RETIRED".equals(string(off, "status"))) throw error(CONFLICT);
        if (body.confirmedCapacity() != null && body.confirmedCapacity() <= 0) throw error(BAD_REQUEST);
        if (body.effectiveFrom() != null && body.effectiveTo() != null && body.effectiveFrom().isAfter(body.effectiveTo())) {
            throw error(BAD_REQUEST);
        }

        DurationBasis basis = required(body.durationBasis());
        int buf = body.tourBufferMinutes() == null ? 0 : body.tourBufferMinutes();
        if (buf < 0) throw error(BAD_REQUEST);
        if (basis == DurationBasis.TOTAL_INCLUSIVE) {
            if (body.totalDurationMinutes() == null || body.totalDurationMinutes() <= 0) throw error(BAD_REQUEST);
        } else {
            if (body.outboundTransferMinutes() == null || body.outboundTransferMinutes() < 0
                    || body.activityDurationMinutes() == null || body.activityDurationMinutes() <= 0
                    || body.returnTransferMinutes() == null || body.returnTransferMinutes() < 0) {
                throw error(BAD_REQUEST);
            }
        }
        List<TimeRange> avail = body.availabilityWindows() == null ? List.of() : body.availabilityWindows();
        for (TimeRange tr : avail) {
            if (tr.start() == null || tr.end() == null || !tr.end().isAfter(tr.start())) throw error(BAD_REQUEST);
        }

        store.jdbc.update("""
                INSERT INTO casms_core.shore_offering_terms(
                    offering_id, duration_basis, outbound_transfer_minutes, activity_duration_minutes,
                    return_transfer_minutes, tour_buffer_minutes, total_duration_minutes,
                    availability_windows_json, trip_specific_confirmed, confirmed_capacity, effective_from, effective_to,
                    source_reference, confirmed_by_external, confirmed_at, updated_by, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (offering_id) DO UPDATE SET
                    duration_basis = excluded.duration_basis,
                    outbound_transfer_minutes = excluded.outbound_transfer_minutes,
                    activity_duration_minutes = excluded.activity_duration_minutes,
                    return_transfer_minutes = excluded.return_transfer_minutes,
                    tour_buffer_minutes = excluded.tour_buffer_minutes,
                    total_duration_minutes = excluded.total_duration_minutes,
                    availability_windows_json = excluded.availability_windows_json,
                    trip_specific_confirmed = excluded.trip_specific_confirmed,
                    confirmed_capacity = excluded.confirmed_capacity,
                    effective_from = excluded.effective_from,
                    effective_to = excluded.effective_to,
                    source_reference = excluded.source_reference,
                    confirmed_by_external = excluded.confirmed_by_external,
                    confirmed_at = excluded.confirmed_at,
                    updated_by = excluded.updated_by,
                    updated_at = now()
                """, offeringId, basis.name(), body.outboundTransferMinutes(), body.activityDurationMinutes(),
                body.returnTransferMinutes(), buf, body.totalDurationMinutes(), encode(avail),
                Boolean.TRUE.equals(body.tripSpecificConfirmed()), body.confirmedCapacity(),
                body.effectiveFrom() == null ? null : Date.valueOf(body.effectiveFrom()),
                body.effectiveTo() == null ? null : Date.valueOf(body.effectiveTo()),
                optional(body.sourceReference(), 500), optional(body.confirmedByExternal(), 200),
                body.confirmedAt() == null ? null : Timestamp.from(body.confirmedAt()), actor.id());
        return loadShoreTerms(offeringId);
    }

    @Transactional(readOnly = true)
    EligibleActivitiesResponse eligibleActivitiesForStop(
            CorePrincipal actor, UUID cruiseId, UUID stopId, Instant proposedStartAt, Integer requestedHeadcount) {
        authorizeCruiseRead(actor, cruiseId);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ?", cruiseId);
        var stop = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", stopId, cruiseId);
        UUID stopPortId = uuid(stop, "port_id");

        var sw = ItineraryFeasibilityEngine.evaluateShoreWindow(
                stopId, instant(stop, "arrival_at"),
                instantOrNull(stop, "earliest_disembark_at"),
                instantOrNull(stop, "all_aboard_deadline_at"),
                instant(stop, "departure_at"),
                Boolean.TRUE.equals(stop.get("shore_access_applicable")));

        // R01 (CF-09): Query ACTIVE ONSHORE ACTIVITY offerings without whole-voyage date filtering!
        // Supply-interval contract/rate coverage is evaluated per-stop / per-supply-interval below.
        var rows = store.jdbc.queryForList("""
                SELECT o.id AS offering_id, o.code AS offering_code, o.name AS offering_name,
                       o.supplier_id, o.capacity AS offering_capacity,
                       op.id AS placement_id, op.destination_id, d.port_id AS dest_port_id,
                       st.id AS shore_terms_id,
                       st.duration_basis, st.outbound_transfer_minutes, st.activity_duration_minutes,
                       st.return_transfer_minutes, st.tour_buffer_minutes, st.total_duration_minutes,
                       st.availability_windows_json::text AS availability_windows_json,
                       coalesce(st.trip_specific_confirmed, false) AS trip_specific_confirmed,
                       st.confirmed_capacity, st.effective_from AS terms_from, st.effective_to AS terms_to
                FROM casms_core.offering o
                JOIN casms_core.supplier s ON s.id = o.supplier_id AND s.status = 'ACTIVE'
                JOIN casms_core.supplier_capability sc ON sc.supplier_id = s.id AND sc.capability = 'SHORE_ACTIVITY'
                JOIN casms_core.offering_placement op ON op.offering_id = o.id AND op.destination_id IS NOT NULL AND op.status = 'ACTIVE'
                JOIN casms_core.destination d ON d.id = op.destination_id
                LEFT JOIN casms_core.shore_offering_terms st ON st.offering_id = o.id
                WHERE o.status = 'ACTIVE' AND o.location_type = 'ONSHORE' AND o.kind = 'ACTIVITY'
                  AND EXISTS (
                      SELECT 1 FROM casms_core.contract_offering co
                      JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                      WHERE co.offering_id = o.id AND co.supplier_id = o.supplier_id
                        AND co.status = 'APPROVED' AND k.status = 'ACTIVE'
                  )
                ORDER BY o.code, op.id
                """);

        List<EligibleActivityItem> items = new ArrayList<>();
        for (var r : rows) {
            UUID offId = uuid(r, "offering_id");
            UUID placementId = uuid(r, "placement_id");
            UUID destPortId = uuid(r, "dest_port_id");
            boolean hasTerms = r.get("shore_terms_id") != null;
            DurationBasis basis = r.get("duration_basis") == null
                    ? DurationBasis.COMPONENT_BASED
                    : DurationBasis.valueOf(string(r, "duration_basis"));
            List<TimeRange> generalAvail = r.get("availability_windows_json") == null
                    ? List.of()
                    : decode(string(r, "availability_windows_json"), new TypeReference<List<TimeRange>>() {});
            Integer generalCap = r.get("confirmed_capacity") != null
                    ? ((Number) r.get("confirmed_capacity")).intValue()
                    : (r.get("offering_capacity") == null ? null : ((Number) r.get("offering_capacity")).intValue());

            // F03 + F04: Unified availability = general availability windows UNION exact CONFIRMED shore_trip_confirmation rows
            // NEVER use legacy master shore_offering_terms.trip_specific_confirmed boolean as a global bypass!
            var tripConfRows = store.jdbc.queryForList("""
                    SELECT confirmed_starts_at, confirmed_ends_at, confirmed_capacity
                    FROM casms_core.shore_trip_confirmation
                    WHERE cruise_id = ? AND cruise_port_id = ? AND offering_id = ? AND status = 'CONFIRMED'
                    ORDER BY confirmed_starts_at ASC
                    """, cruiseId, stopId, offId);
            List<TimeRange> avail = new ArrayList<>();
            boolean generalCapOk = requestedHeadcount == null || generalCap == null || generalCap >= requestedHeadcount;
            if (generalAvail != null && generalCapOk) {
                avail.addAll(generalAvail);
            }
            Integer bestTripCap = null;
            for (var tc : tripConfRows) {
                int tcCap = integer(tc, "confirmed_capacity");
                if (bestTripCap == null || tcCap > bestTripCap) bestTripCap = tcCap;
                if (requestedHeadcount == null || tcCap >= requestedHeadcount) {
                    avail.add(new TimeRange(instant(tc, "confirmed_starts_at"), instant(tc, "confirmed_ends_at")));
                }
            }
            Integer cap = generalCap != null ? generalCap : bestTripCap;
            if (bestTripCap != null && (generalAvail == null || generalAvail.isEmpty())) {
                cap = bestTripCap;
            }
            LocalDate termsFrom = r.get("terms_from") == null ? null : ((Date) r.get("terms_from")).toLocalDate();
            LocalDate termsTo = r.get("terms_to") == null ? null : ((Date) r.get("terms_to")).toLocalDate();

            TourTermsSpec spec = new TourTermsSpec(
                    offId, destPortId, basis,
                    intOrNull(r, "outbound_transfer_minutes"),
                    intOrNull(r, "activity_duration_minutes"),
                    intOrNull(r, "return_transfer_minutes"),
                    r.get("tour_buffer_minutes") == null ? 0 : ((Number) r.get("tour_buffer_minutes")).intValue(),
                    intOrNull(r, "total_duration_minutes"),
                    cap, avail, false);

            var baseRes = ItineraryFeasibilityEngine.evaluateTourEligibility(
                    stopPortId, sw, spec, proposedStartAt, requestedHeadcount);
            List<FeasibilityIssue> issues = new ArrayList<>(baseRes.issues());
            if (!hasTerms) {
                issues.add(new FeasibilityIssue("SHORE_TERMS_MISSING", IssueSeverity.BLOCKER, "SUBMIT",
                        "OFFERING", offId, "shoreTerms", null, "REQUIRED", "RECORD", null,
                        List.of(offId), "Thiếu cấu hình shore_offering_terms bắt buộc cho hoạt động trên bờ."));
            }

            // Load all APPROVED rates + ACTIVE contracts for this offering
            var rates = store.jdbc.queryForList("""
                    SELECT co.id AS rate_id, co.effective_from, co.effective_to,
                           k.valid_from, k.valid_to
                    FROM casms_core.contract_offering co
                    JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                    WHERE co.offering_id = ? AND co.supplier_id = ?
                      AND co.status = 'APPROVED' AND k.status = 'ACTIVE'
                    ORDER BY co.effective_from ASC, co.id ASC
                    """, offId, uuid(r, "supplier_id"));

            UUID matchedRateId = null;
            Instant feasibleStart = null;
            Instant feasibleEnd = null;
            Instant bestEarliest = baseRes.earliestStartAt();
            Instant bestLatest = baseRes.latestStartAt();
            Long bestSlack = baseRes.slackMinutes();

            Integer reqMin = baseRes.requiredTourMinutes();
            boolean baseBlocked = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER);

            if (!baseBlocked && reqMin != null && reqMin > 0 && sw.earliestDisembarkAt() != null && sw.allAboardDeadlineAt() != null) {
                if (proposedStartAt != null) {
                    Instant proposedEnd = proposedStartAt.plusSeconds(reqMin * 60L);
                    LocalDate winFrom = proposedStartAt.atZone(VN_ZONE).toLocalDate();
                    LocalDate winTo = proposedEnd.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                    if ((termsFrom != null && termsFrom.isAfter(winFrom)) || (termsTo != null && termsTo.isBefore(winTo))) {
                        issues.add(new FeasibilityIssue("SHORE_TERMS_EXPIRED", IssueSeverity.BLOCKER, "SUBMIT",
                                "OFFERING", offId, "effectiveFrom/effectiveTo", winFrom + ".." + winTo,
                                termsFrom + ".." + termsTo, "DATE", null, List.of(offId),
                                "Điều khoản tour trên bờ không còn hiệu lực vào ngày dự kiến."));
                    }
                    for (var rt : rates) {
                        LocalDate rf = ((Date) rt.get("effective_from")).toLocalDate();
                        LocalDate rtTo = ((Date) rt.get("effective_to")).toLocalDate();
                        LocalDate kf = ((Date) rt.get("valid_from")).toLocalDate();
                        LocalDate kt = ((Date) rt.get("valid_to")).toLocalDate();
                        if (!kf.isAfter(winFrom) && !kt.isBefore(winTo) && !rf.isAfter(winFrom) && !rtTo.isBefore(winTo)) {
                            matchedRateId = uuid(rt, "rate_id");
                            feasibleStart = proposedStartAt;
                            feasibleEnd = proposedEnd;
                            break;
                        }
                    }
                    if (matchedRateId == null) {
                        issues.add(new FeasibilityIssue("RATE_DATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                                "OFFERING", offId, "proposedStartAt", winFrom + ".." + winTo,
                                "APPROVED_RATE_AND_CONTRACT", "DATE", null, List.of(offId),
                                "Không có hợp đồng/biểu giá đã duyệt nào bao phủ trọn khung giờ cung ứng tour."));
                    }
                } else {
                    // Find a single continuous interval in: shoreWindow ∩ singleSupplierAvail ∩ contract ∩ rate ∩ shoreTerms
                    Instant termsStartInst = termsFrom == null ? Instant.MIN : termsFrom.atStartOfDay(VN_ZONE).toInstant();
                    Instant termsEndInst = termsTo == null ? Instant.MAX : termsTo.plusDays(1).atStartOfDay(VN_ZONE).toInstant();
                    for (var rt : rates) {
                        LocalDate rf = ((Date) rt.get("effective_from")).toLocalDate();
                        LocalDate rtTo = ((Date) rt.get("effective_to")).toLocalDate();
                        LocalDate kf = ((Date) rt.get("valid_from")).toLocalDate();
                        LocalDate kt = ((Date) rt.get("valid_to")).toLocalDate();
                        Instant covStart = maxInstant(
                                sw.earliestDisembarkAt(),
                                maxInstant(termsStartInst, maxInstant(kf.atStartOfDay(VN_ZONE).toInstant(), rf.atStartOfDay(VN_ZONE).toInstant())));
                        Instant covEnd = minInstant(
                                sw.allAboardDeadlineAt(),
                                minInstant(termsEndInst, minInstant(kt.plusDays(1).atStartOfDay(VN_ZONE).toInstant(), rtTo.plusDays(1).atStartOfDay(VN_ZONE).toInstant())));
                        if (!covEnd.isAfter(covStart)) continue;
                        for (TimeRange supWin : avail) {
                            Instant intStart = maxInstant(covStart, supWin.start());
                            Instant intEnd = minInstant(covEnd, supWin.end());
                            long mins = Duration.between(intStart, intEnd).toMinutes();
                            if (mins >= reqMin) {
                                matchedRateId = uuid(rt, "rate_id");
                                feasibleStart = intStart;
                                feasibleEnd = intEnd;
                                bestEarliest = intStart;
                                bestLatest = intEnd.minusSeconds(reqMin * 60L);
                                bestSlack = mins - reqMin;
                                break;
                            }
                        }
                        if (matchedRateId != null) break;
                    }
                    if (matchedRateId == null && !avail.isEmpty()) {
                        issues.add(new FeasibilityIssue("RATE_DATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                                "OFFERING", offId, "shoreWindow", sw.earliestDisembarkAt() + ".." + sw.allAboardDeadlineAt(),
                                "CONTINUOUS_COVERED_INTERVAL_" + reqMin + "M", "MINUTE", null, List.of(offId),
                                "Không có khoảng liên tục nào đủ " + reqMin + " phút nằm trong giao của khung bờ, lịch NCC, hợp đồng, biểu giá và shore terms."));
                    }
                }
            }

            FeasibilityStatus finalStatus = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                    ? FeasibilityStatus.BLOCKED
                    : (issues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN) || matchedRateId == null
                            ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);

            items.add(new EligibleActivityItem(
                    offId, string(r, "offering_code"), string(r, "offering_name"),
                    uuid(r, "supplier_id"), placementId, uuid(r, "destination_id"), destPortId,
                    matchedRateId, finalStatus, reqMin, bestEarliest, bestLatest,
                    feasibleStart, feasibleEnd, bestSlack, cap, List.copyOf(issues)));
        }

        return new EligibleActivitiesResponse(
                cruiseId, stopId, stopPortId, sw.portStayMinutes(), sw.shoreAvailableMinutes(),
                sw.earliestDisembarkAt(), sw.allAboardDeadlineAt(), List.copyOf(items));
    }

    private static Instant maxInstant(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
    private static Instant minInstant(Instant a, Instant b) { return a.isBefore(b) ? a : b; }

    @Transactional(readOnly = true)
    OfferingWindowPreviewResponse previewOfferingWindow(
            CorePrincipal actor, UUID cruiseId, OfferingWindowPreviewRequest body) {
        authorizeCruiseRead(actor, cruiseId);
        required(body);
        List<FeasibilityIssue> issues = validateOfferingWindowRules(
                cruiseId, required(body.cruiseOfferingId()), body.cruisePortId(),
                required(body.startsAt()), required(body.endsAt()), positive(body.capacity()),
                body.excludeWindowId());
        FeasibilityStatus status = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED : FeasibilityStatus.FEASIBLE;
        return new OfferingWindowPreviewResponse(cruiseId, body.cruiseOfferingId(), status, List.copyOf(issues));
    }

    /** Shared canonical validation used by previewOfferingWindow(), addOfferingWindow(), updateOfferingWindow() and readiness. */
    List<FeasibilityIssue> validateOfferingWindowRules(
            UUID cruiseId, UUID cruiseOfferingId, UUID cruisePortId,
            Instant startsAt, Instant endsAt, int capacity) {
        return validateOfferingWindowRules(cruiseId, cruiseOfferingId, cruisePortId, startsAt, endsAt, capacity, null);
    }

    List<FeasibilityIssue> validateOfferingWindowRules(
            UUID cruiseId, UUID cruiseOfferingId, UUID cruisePortId,
            Instant startsAt, Instant endsAt, int capacity, UUID excludeWindowId) {
        return validateOfferingWindowRules(cruiseId, cruiseOfferingId, cruisePortId,
                startsAt, endsAt, capacity, excludeWindowId, null);
    }

    List<FeasibilityIssue> validateOfferingWindowRules(
            UUID cruiseId, UUID cruiseOfferingId, UUID cruisePortId,
            Instant startsAt, Instant endsAt, int capacity, UUID excludeWindowId, UUID excludeConfirmationId) {
        List<FeasibilityIssue> issues = new ArrayList<>();
        var cruise = store.one("SELECT departure_at, return_at, ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");
        if (!endsAt.isAfter(startsAt) || startsAt.isBefore(dep) || endsAt.isAfter(ret)) {
            issues.add(new FeasibilityIssue("LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                    "OFFERING_WINDOW", cruiseOfferingId, "startsAt/endsAt",
                    startsAt + ".." + endsAt, dep + ".." + ret, "TIMESTAMP", null,
                    List.of(cruiseOfferingId), "Khung hoạt động phải nằm trong thời gian chuyến đi."));
            return issues;
        }

        var co = store.one("""
                SELECT co.id, co.offering_id, co.placement_id, co.offering_capacity_limit,
                       co.source_kind, co.contract_id, co.rate_id, co.coverage_mode,
                       o.location_type, op.ship_area_id, op.destination_id,
                       op.availability_mode, op.availability_timezone,
                       op.availability_windows_json::text AS availability_windows_text
                FROM casms_core.cruise_offering co
                JOIN casms_core.offering o ON o.id = co.offering_id
                LEFT JOIN casms_core.offering_placement op ON op.id = co.placement_id
                WHERE co.id = ? AND co.cruise_id = ?
                """, cruiseOfferingId, cruiseId);

        // P03-01 (CF-09): For COMMERCIAL offerings, contract & rate must cover supply window dates in Asia/Ho_Chi_Minh
        if ("COMMERCIAL".equals(string(co, "source_kind")) && co.get("rate_id") != null && co.get("contract_id") != null) {
            var rateRow = store.one("""
                    SELECT r.effective_from, r.effective_to, r.status AS rate_status,
                           k.valid_from, k.valid_to, k.status AS contract_status
                    FROM casms_core.contract_offering r
                    JOIN casms_core.supplier_contract k ON k.id = r.contract_id
                    WHERE r.id = ? AND k.id = ?
                    """, uuid(co, "rate_id"), uuid(co, "contract_id"));
            LocalDate winFrom = startsAt.atZone(VN_ZONE).toLocalDate();
            LocalDate winTo = endsAt.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
            LocalDate rFrom = ((Date) rateRow.get("effective_from")).toLocalDate();
            LocalDate rTo = ((Date) rateRow.get("effective_to")).toLocalDate();
            LocalDate kFrom = ((Date) rateRow.get("valid_from")).toLocalDate();
            LocalDate kTo = ((Date) rateRow.get("valid_to")).toLocalDate();
            if (kFrom.isAfter(winFrom) || kTo.isBefore(winTo)) {
                issues.add(new FeasibilityIssue("CONTRACT_DATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                        "OFFERING_WINDOW", cruiseOfferingId, "startsAt/endsAt",
                        winFrom + ".." + winTo, kFrom + ".." + kTo, "DATE", null,
                        List.of(cruiseOfferingId), "Hợp đồng nhà cung cấp không bao phủ ngày cung ứng của khung hoạt động."));
            }
            if (rFrom.isAfter(winFrom) || rTo.isBefore(winTo)) {
                issues.add(new FeasibilityIssue("RATE_DATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                        "OFFERING_WINDOW", cruiseOfferingId, "startsAt/endsAt",
                        winFrom + ".." + winTo, rFrom + ".." + rTo, "DATE", null,
                        List.of(cruiseOfferingId), "Biểu giá dịch vụ không bao phủ ngày cung ứng của khung hoạt động."));
            }
        }

        Integer offCap = intOrNull(co, "offering_capacity_limit");
        if (offCap != null && capacity > offCap) {
            issues.add(new FeasibilityIssue("CAPACITY_EXCEEDED", IssueSeverity.BLOCKER, "SUBMIT",
                    "OFFERING_WINDOW", cruiseOfferingId, "capacity", capacity, offCap, "PASSENGER",
                    (long) offCap - capacity, List.of(cruiseOfferingId),
                    "Sức chứa khung giờ vượt sức chứa tối đa của dịch vụ."));
        }

        String locType = string(co, "location_type");
        if ("ONSHORE".equals(locType)) {
            if (cruisePortId == null) {
                issues.add(new FeasibilityIssue("TOUR_LOCATION_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                        "OFFERING_WINDOW", cruiseOfferingId, "cruisePortId", null, "REQUIRED_STOP_ID", "UUID", null,
                        List.of(cruiseOfferingId), "Hoạt động trên bờ bắt buộc gắn đúng điểm dừng (cruisePortId)."));
                return issues;
            }
            var stop = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", cruisePortId, cruiseId);
            UUID stopPortId = uuid(stop, "port_id");
            var sw = ItineraryFeasibilityEngine.evaluateShoreWindow(
                    cruisePortId, instant(stop, "arrival_at"),
                    instantOrNull(stop, "earliest_disembark_at"),
                    instantOrNull(stop, "all_aboard_deadline_at"),
                    instant(stop, "departure_at"),
                    Boolean.TRUE.equals(stop.get("shore_access_applicable")));
            if (!sw.shoreAccessApplicable()) {
                issues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", cruisePortId, "shoreAccessApplicable", false, true, "BOOLEAN", null,
                        List.of(cruisePortId), "Điểm dừng không cho phép khách xuống bờ."));
            }
            // R05: If placement_id is explicitly selected on cruise_offering, strictly use that placement (NO silent fallback!)
            UUID destPortId = null;
            if (co.get("placement_id") != null) {
                if (co.get("destination_id") != null) {
                    var pRows = store.jdbc.queryForList(
                            "SELECT port_id FROM casms_core.destination WHERE id = ?", uuid(co, "destination_id"));
                    if (!pRows.isEmpty()) destPortId = uuid(pRows.get(0), "port_id");
                }
            } else {
                var destRows = store.jdbc.queryForList("""
                        SELECT d.port_id FROM casms_core.offering_placement op
                        JOIN casms_core.destination d ON d.id = op.destination_id
                        WHERE op.offering_id = ? AND op.destination_id IS NOT NULL LIMIT 1
                        """, uuid(co, "offering_id"));
                destPortId = destRows.isEmpty() ? null : uuid(destRows.get(0), "port_id");
            }
            if (destPortId == null || !destPortId.equals(stopPortId)) {
                issues.add(new FeasibilityIssue("TOUR_LOCATION_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                        "OFFERING_WINDOW", cruiseOfferingId, "destinationPortId", destPortId, stopPortId, "UUID", null,
                        List.of(cruisePortId), "Địa điểm tour không thuộc cảng của điểm dừng đã chọn."));
            }
            // R05: Missing mandatory shore time boundaries MUST NOT bypass validation!
            if (sw.earliestDisembarkAt() == null || sw.allAboardDeadlineAt() == null) {
                issues.add(new FeasibilityIssue("SHORE_WINDOW_INCOMPLETE", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", cruisePortId, "earliestDisembarkAt/allAboardDeadlineAt",
                        null, "REQUIRED", "TIMESTAMP", null, List.of(cruisePortId),
                        "Điểm dừng thiếu mốc giờ xuống bờ hoặc giờ quay lại tàu bắt buộc."));
            } else {
                if (startsAt.isBefore(sw.earliestDisembarkAt())) {
                    issues.add(new FeasibilityIssue("TOUR_RETURN_DEADLINE_EXCEEDED", IssueSeverity.BLOCKER, "SUBMIT",
                            "OFFERING_WINDOW", cruiseOfferingId, "startsAt", startsAt.toString(),
                            sw.earliestDisembarkAt().toString(), "TIMESTAMP", null,
                            List.of(cruisePortId), "Giờ bắt đầu tour sớm hơn mốc khách được xuống bờ."));
                }
                if (endsAt.isAfter(sw.allAboardDeadlineAt())) {
                    issues.add(new FeasibilityIssue("TOUR_RETURN_DEADLINE_EXCEEDED", IssueSeverity.BLOCKER, "SUBMIT",
                            "OFFERING_WINDOW", cruiseOfferingId, "endsAt", endsAt.toString(),
                            sw.allAboardDeadlineAt().toString(), "TIMESTAMP", null,
                            List.of(cruisePortId), "Giờ kết thúc tour vượt quá hạn quay lại tàu (all-aboard)."));
                }
            }
            // P03-04 + R05: ONSHORE offerings require valid shore_offering_terms & full interval duration
            var termRows = store.jdbc.queryForList("""
                    SELECT *, availability_windows_json::text AS avail_text
                    FROM casms_core.shore_offering_terms WHERE offering_id = ?
                    """, uuid(co, "offering_id"));
            if (termRows.isEmpty()) {
                issues.add(new FeasibilityIssue("SHORE_TERMS_MISSING", IssueSeverity.BLOCKER, "SUBMIT",
                        "OFFERING_WINDOW", cruiseOfferingId, "shoreTerms", null, "REQUIRED", "RECORD", null,
                        List.of(cruiseOfferingId), "Hoạt động trên bờ bắt buộc có cấu hình shore_offering_terms hợp lệ."));
            } else {
                var tr = termRows.get(0);
                // R05: Check shore_offering_terms effective_from / effective_to
                LocalDate winFrom = startsAt.atZone(VN_ZONE).toLocalDate();
                LocalDate winTo = endsAt.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                LocalDate tFrom = tr.get("effective_from") == null ? null : ((Date) tr.get("effective_from")).toLocalDate();
                LocalDate tTo = tr.get("effective_to") == null ? null : ((Date) tr.get("effective_to")).toLocalDate();
                if ((tFrom != null && tFrom.isAfter(winFrom)) || (tTo != null && tTo.isBefore(winTo))) {
                    issues.add(new FeasibilityIssue("SHORE_TERMS_EXPIRED", IssueSeverity.BLOCKER, "SUBMIT",
                            "OFFERING_WINDOW", cruiseOfferingId, "startsAt/endsAt",
                            winFrom + ".." + winTo, tFrom + ".." + tTo, "DATE", null,
                            List.of(cruiseOfferingId), "Điều khoản dịch vụ trên bờ (shore_offering_terms) hết hiệu lực vào ngày tổ chức."));
                }
                List<TimeRange> generalAvail = decode(string(tr, "avail_text"), new TypeReference<List<TimeRange>>() {});
                Integer termsCap = intOrNull(tr, "confirmed_capacity");
                boolean generalCovers = generalAvail != null
                        && (termsCap == null || capacity <= termsCap)
                        && generalAvail.stream().anyMatch(w -> !startsAt.isBefore(w.start()) && !endsAt.isAfter(w.end()));

                // F03 + F04: Remove global master trip_specific_confirmed boolean bypass!
                // Require EITHER general availability covering [startsAt, endsAt] & capacity
                // OR an exact CONFIRMED shore_trip_confirmation row for (cruise, stop, offering, interval, capacity).
                var tripConfRows = store.jdbc.queryForList("""
                        SELECT confirmed_starts_at, confirmed_ends_at, confirmed_capacity
                        FROM casms_core.shore_trip_confirmation
                        WHERE cruise_id = ? AND cruise_port_id = ? AND offering_id = ?
                          AND status = 'CONFIRMED'
                          AND (CAST(? AS uuid) IS NULL OR id <> CAST(? AS uuid))
                        ORDER BY confirmed_starts_at ASC
                        """, cruiseId, cruisePortId, uuid(co, "offering_id"),
                        excludeConfirmationId, excludeConfirmationId);
                boolean hasTripConfirmation = tripConfRows.stream().anyMatch(tc ->
                        !startsAt.isBefore(instant(tc, "confirmed_starts_at"))
                                && !endsAt.isAfter(instant(tc, "confirmed_ends_at"))
                                && integer(tc, "confirmed_capacity") >= capacity);

                List<TimeRange> effectiveAvail = new ArrayList<>();
                if (generalAvail != null && (termsCap == null || capacity <= termsCap)) {
                    effectiveAvail.addAll(generalAvail);
                }
                Integer effectiveCap = termsCap;
                for (var tc : tripConfRows) {
                    int tcCap = integer(tc, "confirmed_capacity");
                    if (tcCap >= capacity) {
                        effectiveAvail.add(new TimeRange(instant(tc, "confirmed_starts_at"), instant(tc, "confirmed_ends_at")));
                        if (effectiveCap == null || tcCap > effectiveCap) effectiveCap = tcCap;
                    }
                }
                if (!generalCovers && !hasTripConfirmation) {
                    issues.add(new FeasibilityIssue("SUPPLIER_AVAILABILITY_UNCONFIRMED", IssueSeverity.BLOCKER, "SUBMIT",
                            "OFFERING_WINDOW", cruiseOfferingId, "availabilityWindows", 0, "GENERAL_AVAILABILITY_OR_TRIP_CONFIRMATION", "WINDOW", null,
                            List.of(cruiseOfferingId), "Nhà cung cấp chưa có khung giờ khả dụng hoặc xác nhận theo chuyến (shore_trip_confirmation) bao phủ khung giờ và sức chứa này."));
                }
                DurationBasis basis = DurationBasis.valueOf(string(tr, "duration_basis"));
                int buf = integer(tr, "tour_buffer_minutes");
                Integer reqDur = basis == DurationBasis.TOTAL_INCLUSIVE
                        ? intOrNull(tr, "total_duration_minutes")
                        : (intOrNull(tr, "outbound_transfer_minutes") != null
                                && intOrNull(tr, "activity_duration_minutes") != null
                                && intOrNull(tr, "return_transfer_minutes") != null
                                ? intOrNull(tr, "outbound_transfer_minutes") + intOrNull(tr, "activity_duration_minutes")
                                        + intOrNull(tr, "return_transfer_minutes") + buf
                                : null);
                long windowMinutes = Duration.between(startsAt, endsAt).toMinutes();
                if (reqDur != null && windowMinutes < reqDur) {
                    issues.add(new FeasibilityIssue("TOUR_DURATION_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                            "OFFERING_WINDOW", cruiseOfferingId, "startsAt/endsAt",
                            windowMinutes, reqDur, "MINUTE", windowMinutes - reqDur,
                            List.of(cruiseOfferingId), "Thời lượng khung giờ (" + windowMinutes + "p) nhỏ hơn thời lượng tour yêu cầu (" + reqDur + "p)."));
                }
                if (sw.earliestDisembarkAt() != null && sw.allAboardDeadlineAt() != null) {
                    TourTermsSpec spec = new TourTermsSpec(
                            uuid(co, "offering_id"), destPortId, basis,
                            intOrNull(tr, "outbound_transfer_minutes"),
                            intOrNull(tr, "activity_duration_minutes"),
                            intOrNull(tr, "return_transfer_minutes"),
                            buf, intOrNull(tr, "total_duration_minutes"),
                            effectiveCap, effectiveAvail, false);
                    var eval = ItineraryFeasibilityEngine.evaluateTourEligibility(stopPortId, sw, spec, startsAt, capacity);
                    issues.addAll(eval.issues());
                }
            }
        } else if ("ONBOARD".equals(locType) && co.get("ship_area_id") != null) {
            // SC-BE02: Validate actual window interval against structured onboard placement availability
            String availModeRaw = string(co, "availability_mode");
            if (availModeRaw != null && !availModeRaw.isBlank()) {
                var availMode = FleetDtos.AvailabilityMode.valueOf(availModeRaw);
                var availWin = PlacementAvailabilityValidator.parseStoredWindows(string(co, "availability_windows_text"));
                var availIssue = PlacementAvailabilityValidator.validateWindowAgainstAvailability(
                        cruiseOfferingId, availMode, string(co, "availability_timezone"), availWin, startsAt, endsAt);
                if (availIssue != null) {
                    issues.add(availIssue);
                }
            }
            UUID areaId = uuid(co, "ship_area_id");
            var area = store.one("SELECT exclusive_occupancy, operating_capacity, status FROM casms_core.ship_area WHERE id = ?", areaId);
            if (!"ACTIVE".equals(string(area, "status"))) {
                issues.add(new FeasibilityIssue("AREA_NOT_ACTIVE", IssueSeverity.BLOCKER, "SUBMIT",
                        "SHIP_AREA", areaId, "status", string(area, "status"), "ACTIVE", "STATUS", null,
                        List.of(areaId), "Khu vực trên tàu hiện không ở trạng thái ACTIVE."));
            }
            // P03-04: Check AREA-level maintenance block overlapping [startsAt, endsAt)
            var areaMaint = store.jdbc.queryForList("""
                    SELECT id FROM casms_core.fleet_maintenance_block
                    WHERE ship_area_id = ? AND scope_type = 'AREA' AND status = 'SCHEDULED'
                      AND starts_at < ? AND ends_at > ?
                    """, areaId, Timestamp.from(endsAt), Timestamp.from(startsAt));
            if (!areaMaint.isEmpty()) {
                issues.add(new FeasibilityIssue("AREA_MAINTENANCE_CONFLICT", IssueSeverity.BLOCKER, "SUBMIT",
                        "SHIP_AREA", areaId, "startsAt/endsAt",
                        startsAt + ".." + endsAt, "NO_MAINTENANCE_OVERLAP", "TIMESTAMP", null,
                        areaMaint.stream().map(r -> uuid(r, "id")).toList(),
                        "Khu vực trên tàu có lịch bảo trì trùng khung giờ hoạt động."));
            }
            boolean exclusive = Boolean.TRUE.equals(area.get("exclusive_occupancy"));
            Integer areaCap = intOrNull(area, "operating_capacity");
            List<Map<String, Object>> overlapping = excludeWindowId == null
                    ? store.jdbc.queryForList("""
                            SELECT ow.id, ow.starts_at, ow.ends_at, ow.capacity
                            FROM casms_core.offering_window ow
                            JOIN casms_core.cruise_offering co2 ON co2.id = ow.cruise_offering_id
                            JOIN casms_core.offering_placement op2 ON op2.id = co2.placement_id
                            WHERE ow.cruise_id = ? AND op2.ship_area_id = ?
                              AND ow.starts_at < ? AND ow.ends_at > ?
                            """, cruiseId, areaId, Timestamp.from(endsAt), Timestamp.from(startsAt))
                    : store.jdbc.queryForList("""
                            SELECT ow.id, ow.starts_at, ow.ends_at, ow.capacity
                            FROM casms_core.offering_window ow
                            JOIN casms_core.cruise_offering co2 ON co2.id = ow.cruise_offering_id
                            JOIN casms_core.offering_placement op2 ON op2.id = co2.placement_id
                            WHERE ow.cruise_id = ? AND op2.ship_area_id = ? AND ow.id <> ?
                              AND ow.starts_at < ? AND ow.ends_at > ?
                            """, cruiseId, areaId, excludeWindowId, Timestamp.from(endsAt), Timestamp.from(startsAt));
            if (exclusive && !overlapping.isEmpty()) {
                issues.add(new FeasibilityIssue("RESOURCE_TIME_CONFLICT", IssueSeverity.BLOCKER, "SUBMIT",
                        "SHIP_AREA", areaId, "startsAt/endsAt",
                        startsAt + ".." + endsAt, "NO_EXCLUSIVE_OVERLAP", "TIMESTAMP", null,
                        overlapping.stream().map(r -> uuid(r, "id")).toList(),
                        "Khu vực độc quyền trên tàu đã có hoạt động khác trong khung giờ trùng lặp."));
            } else if (!exclusive && areaCap != null) {
                // P03-04: Exact sweep-line peak concurrent capacity on [startsAt, endsAt) (not naive sum!)
                int peakCap = computePeakConcurrentCapacity(startsAt, endsAt, capacity, overlapping);
                if (peakCap > areaCap) {
                    issues.add(new FeasibilityIssue("CAPACITY_EXCEEDED", IssueSeverity.BLOCKER, "SUBMIT",
                            "SHIP_AREA", areaId, "capacity", peakCap, areaCap, "PASSENGER",
                            (long) areaCap - peakCap,
                            overlapping.stream().map(r -> uuid(r, "id")).toList(),
                            "Tổng sức chứa đồng thời đỉnh điểm vượt giới hạn khu vực chia sẻ trên tàu."));
                }
            }
        }
        return issues;
    }

    private static int computePeakConcurrentCapacity(Instant candStart, Instant candEnd, int candCap,
                                                     List<Map<String, Object>> overlapping) {
        record Event(Instant time, int delta) {}
        List<Event> events = new ArrayList<>();
        events.add(new Event(candStart, candCap));
        events.add(new Event(candEnd, -candCap));
        for (var r : overlapping) {
            Instant s = instant(r, "starts_at");
            Instant e = instant(r, "ends_at");
            int c = integer(r, "capacity");
            Instant cs = s.isBefore(candStart) ? candStart : s;
            Instant ce = e.isAfter(candEnd) ? candEnd : e;
            if (ce.isAfter(cs)) {
                events.add(new Event(cs, c));
                events.add(new Event(ce, -c));
            }
        }
        // Sort by time ASC; for equal timestamps process END (-delta) BEFORE START (+delta) for half-open [start, end)
        events.sort((a, b) -> {
            int cmp = a.time().compareTo(b.time());
            return cmp != 0 ? cmp : Integer.compare(a.delta(), b.delta());
        });
        int current = 0;
        int peak = 0;
        for (var ev : events) {
            current += ev.delta();
            if (current > peak) peak = current;
        }
        return peak;
    }

    // --- 6. Weather Reference & Human Review (ITX-09) ---

    @Transactional(readOnly = true)
    List<WeatherReferenceView> listWeatherReferences(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return store.jdbc.queryForList("""
                SELECT id, cruise_id, cruise_port_id, cruise_leg_id, provider_source, location_label,
                       latitude, longitude, forecast_valid_at, forecast_issued_at, fetched_at,
                       values_json::text AS values_json, units_json::text AS units_json,
                       availability_status, source_warning
                FROM casms_core.weather_reference
                WHERE cruise_id = ?
                ORDER BY fetched_at DESC
                """, cruiseId).stream().map(this::toWeatherRefView).toList();
    }

    @Transactional
    List<WeatherReferenceView> refreshWeatherReferences(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER);
        authorizeCruiseRead(actor, cruiseId);
        Instant now = clock.now();
        var cruise = store.one("SELECT status, revision FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (List.of("COMPLETED", "CANCELLED").contains(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        long scheduleRev = count(cruise, "revision");
        var stops = store.jdbc.queryForList("""
                SELECT cp.id AS stop_id, cp.arrival_at, p.code, p.name, p.latitude, p.longitude
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq
                """, cruiseId);
        List<WeatherReferenceView> created = new ArrayList<>();
        for (var s : stops) {
            BigDecimal lat = (BigDecimal) s.get("latitude");
            BigDecimal lon = (BigDecimal) s.get("longitude");
            Instant validAt = instant(s, "arrival_at");
            var res = weatherAdapter.fetchForecast(lat, lon, validAt, now);
            String covState = res.coverageState();
            Map<String, Object> refValues = new LinkedHashMap<>(res.values());
            refValues.put("coverageState", covState);
            refValues.put("sampledHours", 1);
            refValues.put("fullHours", res.hasFullScreeningCoverage() ? 1 : 0);
            refValues.put("partialHours", "PARTIAL".equals(covState) ? 1 : 0);
            if (!res.missingScreeningFields().isEmpty()) {
                refValues.put("missingScreeningFields", res.missingScreeningFields());
            }
            String covNote = switch (covState) {
                case "FULL" -> "PORT_ONLY: phủ đủ 1/1 mốc giờ tại thời điểm đến (đủ Marine & Forecast).";
                case "PARTIAL" -> "PORT_ONLY_PARTIAL: dữ liệu một phần tại thời điểm đến — thiếu: "
                        + String.join(", ", res.missingScreeningFields()) + ".";
                case "OUTSIDE_HORIZON" -> "Ngoài chân trời dự báo 7 ngày tại khu vực cảng.";
                case "STALE" -> "Dữ liệu dự báo thời tiết đã cũ tại khu vực cảng.";
                default -> "Chưa có dữ liệu dự báo thời tiết khả dụng tại khu vực cảng.";
            };
            UUID id = UUID.randomUUID();
            store.jdbc.update("""
                    INSERT INTO casms_core.weather_reference(
                        id, cruise_id, cruise_port_id, provider_source, location_label,
                        latitude, longitude, forecast_valid_at, forecast_issued_at, fetched_at,
                        values_json, units_json, availability_status, source_warning, created_by,
                        source_origin, source_classification, coverage_scope, cruise_schedule_revision,
                        coverage_note)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, ?,
                        'MANUAL_USER', 'MODEL_FORECAST', 'PORT_ONLY', ?, ?)
                    """, id, cruiseId, uuid(s, "stop_id"), res.providerSource(),
                    string(s, "code") + " - " + string(s, "name"),
                    lat, lon, Timestamp.from(res.forecastValidAt()),
                    res.forecastIssuedAt() == null ? null : Timestamp.from(res.forecastIssuedAt()),
                    Timestamp.from(res.fetchedAt()), encode(refValues), encode(res.units()),
                    res.availabilityStatus(), res.sourceWarning(), actor.id(), scheduleRev, covNote);
            created.add(toWeatherRefView(store.one("""
                    SELECT id, cruise_id, cruise_port_id, cruise_leg_id, provider_source, location_label,
                           latitude, longitude, forecast_valid_at, forecast_issued_at, fetched_at,
                           values_json::text AS values_json, units_json::text AS units_json,
                           availability_status, source_warning
                    FROM casms_core.weather_reference WHERE id = ?
                    """, id)));
        }
        return created;
    }

    @Transactional(readOnly = true)
    List<WeatherReviewView> listWeatherReviews(CorePrincipal actor, UUID cruiseId) {
        authorizeCruiseRead(actor, cruiseId);
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.weather_review
                WHERE cruise_id = ?
                ORDER BY reviewed_at DESC
                """, cruiseId).stream().map(this::toWeatherReviewView).toList();
    }

    @Transactional
    WeatherReviewView createWeatherReview(CorePrincipal actor, UUID cruiseId, WeatherReviewCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        authorizeCruiseRead(actor, cruiseId);
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (List.of("COMPLETED", "CANCELLED").contains(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        required(body);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.weather_review(
                    id, cruise_id, cruise_port_id, cruise_leg_id, offering_window_id, weather_reference_id,
                    observed_impact, review_status, decision, reason, actor_id, actor_role, reviewed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'REVIEWED', ?, ?, ?, ?, ?)
                """, id, cruiseId, body.cruisePortId(), body.cruiseLegId(), body.offeringWindowId(),
                body.weatherReferenceId(), text(body.observedImpact(), 1000),
                text(body.decision(), 120), text(body.reason(), 1000),
                actor.id(), actor.role().name(), Timestamp.from(clock.now()));
        return toWeatherReviewView(store.one("SELECT * FROM casms_core.weather_review WHERE id = ?", id));
    }

    // --- 7. Standard Inspection Checklist Templates (ITX-10 / F07) ---

    @Transactional(readOnly = true)
    List<ChecklistTemplateView> listChecklistTemplates(CorePrincipal actor) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER);
        return store.jdbc.queryForList("SELECT * FROM casms_core.inspection_checklist_template ORDER BY code, version DESC")
                .stream().map(this::toChecklistTemplateView).toList();
    }

    @Transactional
    ChecklistTemplateView createChecklistTemplate(CorePrincipal actor, ChecklistTemplateCreate body) {
        store.authorize(actor, OPERATIONS_MANAGER);
        required(body);
        String tplCode = code(body.code());
        String t3Policy = body.t3Policy() == null || body.t3Policy().isBlank() ? "HOURS_72" : body.t3Policy().trim().toUpperCase();
        if (!List.of("CALENDAR_DAYS_3_VN", "HOURS_72").contains(t3Policy)) throw error(BAD_REQUEST);
        if (body.items() == null || body.items().isEmpty()) throw error(BAD_REQUEST);

        int nextVer = store.jdbc.queryForObject(
                "SELECT coalesce(max(version), 0) + 1 FROM casms_core.inspection_checklist_template WHERE code = ?",
                Integer.class, tplCode);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.inspection_checklist_template(
                    id, code, version, name, t3_policy, t3_policy_confirmed, status, source_reference, created_by)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?)
                """, id, tplCode, nextVer, text(body.name(), 200), t3Policy,
                Boolean.TRUE.equals(body.t3PolicyConfirmed()), optional(body.sourceReference(), 500), actor.id());

        int seq = 1;
        for (var item : body.items()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.inspection_checklist_template_item(template_id, item_code, label, mandatory, seq)
                    VALUES (?, ?, ?, ?, ?)
                    """, id, code(item.itemCode()), text(item.label(), 200),
                    item.mandatory() == null || item.mandatory(), item.seq() == null ? seq++ : positive(item.seq()));
        }
        return toChecklistTemplateView(store.one("SELECT * FROM casms_core.inspection_checklist_template WHERE id = ?", id));
    }

    // --- Shared Package-Private Helpers ---

    boolean isApprovedSnapshotCruise(Map<String, Object> cruise) {
        String st = string(cruise, "status");
        return List.of("APPROVED", "IN_PROGRESS", "COMPLETED").contains(st)
                || ("CANCELLED".equals(st) && cruise.get("approved_at") != null);
    }

    /** HITX-06 + SC01-A + SC01-F-R1: Freeze route applicability, buffer classification/reserve, distance, verified max speed & sourced cruising speed onto approved cruise snapshots. */
    void snapshotApprovedItinerary(UUID cruiseId) {
        store.jdbc.update("""
                UPDATE casms_core.cruise_leg cl
                SET route_status_snapshot = r.status,
                    route_effective_from_snapshot = r.effective_from,
                    route_effective_to_snapshot = r.effective_to,
                    route_ship_id_snapshot = r.ship_id,
                    route_model_version_id_snapshot = r.ship_model_version_id,
                    confirmed_duration_minutes_snapshot = coalesce(cl.confirmed_duration_minutes_snapshot, r.confirmed_travel_minutes),
                    buffer_minutes_snapshot = coalesce(cl.buffer_minutes_snapshot, r.planning_buffer_minutes),
                    buffer_classification_snapshot = coalesce(cl.buffer_classification_snapshot, r.buffer_classification),
                    optional_reserve_minutes_snapshot = coalesce(cl.optional_reserve_minutes_snapshot, r.optional_reserve_minutes),
                    provenance_snapshot = coalesce(cl.provenance_snapshot, r.source_reference || ' [' || r.confirmed_by_external || ']'),
                    distance_nautical_miles_snapshot = coalesce(cl.distance_nautical_miles_snapshot, r.distance_nautical_miles),
                    ship_max_speed_knots_snapshot = coalesce(cl.ship_max_speed_knots_snapshot, s.max_speed_knots),
                    ship_max_speed_source_snapshot = coalesce(cl.ship_max_speed_source_snapshot, s.max_speed_source),
                    ship_cruising_speed_knots_snapshot = coalesce(
                        cl.ship_cruising_speed_knots_snapshot,
                        CASE WHEN s.cruising_speed_knots IS NOT NULL AND nullif(btrim(s.cruising_speed_source), '') IS NOT NULL
                             THEN s.cruising_speed_knots ELSE NULL END),
                    ship_cruising_speed_source_snapshot = coalesce(
                        cl.ship_cruising_speed_source_snapshot,
                        CASE WHEN s.cruising_speed_knots IS NOT NULL AND nullif(btrim(s.cruising_speed_source), '') IS NOT NULL
                             THEN s.cruising_speed_source ELSE NULL END)
                FROM casms_core.route_leg_version r, casms_core.cruise c
                JOIN casms_core.ship s ON s.id = c.ship_id
                WHERE cl.cruise_id = ? AND c.id = cl.cruise_id AND cl.route_leg_version_id = r.id
                """, cruiseId);
        store.jdbc.update("""
                UPDATE casms_core.cruise_offering co
                SET shore_terms_snapshot = to_jsonb(st)
                FROM casms_core.shore_offering_terms st
                WHERE co.cruise_id = ? AND st.offering_id = co.offering_id
                """, cruiseId);
    }

    /** HITX-01: Complete itinerary graph validation (order, boundary, exact adjacency, times, routes). */
    List<FeasibilityIssue> evaluateCruiseItineraryGraph(Map<String, Object> cruise) {
        UUID cruiseId = uuid(cruise, "id");
        UUID shipId = uuid(cruise, "ship_id");
        UUID modelVersionId = uuid(cruise, "model_version_id");
        String scopeCountry = string(cruise, "scope_country");
        Instant dep = instant(cruise, "departure_at");
        Instant ret = instant(cruise, "return_at");
        boolean approvedSnap = isApprovedSnapshotCruise(cruise);

        List<StopNode> stops = store.jdbc.queryForList("""
                SELECT cp.id, cp.seq, cp.port_id, p.code AS port_code, cp.country_code,
                       p.status AS port_status, p.point_kind, cp.arrival_at, cp.departure_at
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq
                """, cruiseId).stream().map(r -> new StopNode(
                uuid(r, "id"), integer(r, "seq"), uuid(r, "port_id"), string(r, "port_code"),
                string(r, "country_code"), string(r, "port_status"), string(r, "point_kind"),
                instant(r, "arrival_at"), instant(r, "departure_at"))).toList();

        List<LegEvaluation> legs = evaluatePersistedLegs(cruiseId, shipId, modelVersionId, approvedSnap).stream()
                .map(lv -> new LegEvaluation(
                        lv.id(), lv.seq(), lv.fromStopId(), lv.toStopId(), lv.fromPortId(), lv.toPortId(),
                        lv.routeLegVersionId(), lv.plannedDepartureAt(), lv.plannedArrivalAt(),
                        lv.confirmedDurationMinutesSnapshot(), lv.bufferMinutesSnapshot(),
                        lv.mandatoryBufferMinutes(), lv.optionalReserveMinutes(),
                        lv.requiredSailingMinutes(), lv.minimumTravelMinutes(), lv.recommendedTravelMinutes(),
                        lv.planningEarliestArrivalAt(), lv.earliestArrivalAt(), lv.recommendedArrivalAt(),
                        lv.allocatedSailingMinutes(), lv.slackMinutes(),
                        lv.confirmedDistanceNauticalMiles(), lv.vesselMaxSpeedKnots(),
                        lv.vesselCruisingSpeedKnots(), lv.cruisingSpeedSource(), lv.requiredAverageSpeedKnots(),
                        lv.status(), lv.issues())).toList();

        return ItineraryFeasibilityEngine.evaluateItineraryGraph(cruiseId, stops, legs, scopeCountry, dep, ret);
    }

    /** HITX-03: Canonical delegation target for legacy PUT /api/cruises/{id}/ports. */
    List<CruiseDtos.CruisePortView> commitPortsCanonical(
            CorePrincipal actor, UUID cruiseId, List<CruiseDtos.CruisePortInput> ports) {
        if (ports == null || ports.isEmpty()) throw error(BAD_REQUEST);
        var cruise = store.one("SELECT revision FROM casms_core.cruise WHERE id = ?", cruiseId);
        long rev = count(cruise, "revision");
        Map<Integer, UUID> existingBySeq = new LinkedHashMap<>();
        for (var ex : store.jdbc.queryForList("SELECT id, seq FROM casms_core.cruise_port WHERE cruise_id = ?", cruiseId)) {
            existingBySeq.put(integer(ex, "seq"), uuid(ex, "id"));
        }
        var sorted = new ArrayList<>(ports);
        sorted.sort((a, b) -> Integer.compare(required(a.seq()), required(b.seq())));
        List<ItineraryStopMutation> mutations = new ArrayList<>();
        for (var p : sorted) {
            long fee = p.shipPortFeeVnd() == null ? -1L : p.shipPortFeeVnd();
            if (fee < 0) throw error(BAD_REQUEST);
            mutations.add(new ItineraryStopMutation(
                    existingBySeq.get(required(p.seq())), required(p.seq()), required(p.portId()),
                    required(p.arrivalAt()), null, null, required(p.departureAt()), fee, null));
        }
        commitItineraryChange(actor, cruiseId, new ItineraryMutationRequest(
                rev, null, null, mutations, List.of(), Map.of(), List.of(), "Legacy PUT /ports canonical commit"));
        return loadCruiseStopDetails(cruiseId).stream().map(s -> new CruiseDtos.CruisePortView(
                s.id(), s.seq(), s.portId(), s.portCode(), s.countryCode(),
                s.arrivalAt(), s.departureAt(), s.shipPortFeeVnd())).toList();
    }

    List<CruiseLegView> evaluatePersistedLegs(UUID cruiseId, UUID shipId, UUID modelVersionId, boolean approvedSnapshotMode) {
        var shipRow = store.one("SELECT max_speed_knots, max_speed_source, cruising_speed_knots, cruising_speed_source FROM casms_core.ship WHERE id = ?", shipId);
        BigDecimal liveMaxSpeed = (BigDecimal) shipRow.get("max_speed_knots");
        String liveMaxSource = string(shipRow, "max_speed_source");
        BigDecimal liveCruisingSpeed = (BigDecimal) shipRow.get("cruising_speed_knots");
        String liveCruisingSource = string(shipRow, "cruising_speed_source");
        var rows = store.jdbc.queryForList("""
                SELECT cl.*, fp.code AS from_code, tp.code AS to_code
                FROM casms_core.cruise_leg cl
                JOIN casms_core.port fp ON fp.id = cl.from_port_id
                JOIN casms_core.port tp ON tp.id = cl.to_port_id
                WHERE cl.cruise_id = ?
                ORDER BY cl.seq
                """, cruiseId);
        List<CruiseLegView> out = new ArrayList<>();
        for (var r : rows) {
            UUID legId = uuid(r, "id");
            UUID routeId = uuid(r, "route_leg_version_id");
            Instant pDep = instant(r, "planned_departure_at");
            Instant pArr = instant(r, "planned_arrival_at");
            RouteSpec spec = null;
            BigDecimal evalMaxSpeed = liveMaxSpeed;
            String evalMaxSource = liveMaxSource;
            BigDecimal evalCruisingSpeed = liveCruisingSpeed;
            String evalCruisingSource = liveCruisingSource;
            if (routeId != null) {
                Integer snapDur = intOrNull(r, "confirmed_duration_minutes_snapshot");
                Integer snapBuf = intOrNull(r, "buffer_minutes_snapshot");
                String snapStatus = string(r, "route_status_snapshot");
                LocalDate snapFrom = r.get("route_effective_from_snapshot") == null ? null
                        : ((Date) r.get("route_effective_from_snapshot")).toLocalDate();
                LocalDate snapTo = r.get("route_effective_to_snapshot") == null ? null
                        : ((Date) r.get("route_effective_to_snapshot")).toLocalDate();
                if (approvedSnapshotMode && snapDur != null && snapBuf != null
                        && snapStatus != null && snapFrom != null && snapTo != null) {
                    // HITX-06 + SC01-A + SC01-F-R1: Approved cruise reads strictly from its frozen snapshot!
                    // For legacy pre-V43 approved rows missing buffer_classification_snapshot, recover ONLY
                    // from the immutable route_leg_version if endpoints match; never read live ship speeds!
                    String snapBufClass = string(r, "buffer_classification_snapshot");
                    Integer snapOptRes = intOrNull(r, "optional_reserve_minutes_snapshot");
                    if (snapBufClass == null) {
                        RouteSpec immutableRef = loadRouteSpecOrNull(routeId);
                        if (immutableRef != null
                                && immutableRef.originPortId().equals(uuid(r, "from_port_id"))
                                && immutableRef.destinationPortId().equals(uuid(r, "to_port_id"))) {
                            snapBufClass = immutableRef.bufferClassification();
                            snapOptRes = immutableRef.optionalReserveMinutes();
                        } else {
                            snapBufClass = "MANDATORY";
                            snapOptRes = 0;
                        }
                    }
                    spec = new RouteSpec(routeId, uuid(r, "from_port_id"), uuid(r, "to_port_id"),
                            uuid(r, "route_model_version_id_snapshot"), uuid(r, "route_ship_id_snapshot"),
                            1, snapDur, snapBuf, snapFrom, snapTo, snapStatus,
                            string(r, "provenance_snapshot"), "SNAPSHOT",
                            (BigDecimal) r.get("distance_nautical_miles_snapshot"),
                            snapBufClass, snapOptRes == null ? 0 : snapOptRes);
                    evalMaxSpeed = (BigDecimal) r.get("ship_max_speed_knots_snapshot");
                    evalMaxSource = string(r, "ship_max_speed_source_snapshot");
                    evalCruisingSpeed = (BigDecimal) r.get("ship_cruising_speed_knots_snapshot");
                    evalCruisingSource = string(r, "ship_cruising_speed_source_snapshot");
                } else {
                    spec = loadRouteSpecOrNull(routeId);
                }
            }
            LegEvaluation ev = ItineraryFeasibilityEngine.evaluateLeg(
                    legId, integer(r, "seq"), uuid(r, "from_stop_id"), uuid(r, "to_stop_id"),
                    uuid(r, "from_port_id"), uuid(r, "to_port_id"), pDep, pArr, spec, shipId, modelVersionId,
                    evalMaxSpeed, evalMaxSource,
                    approvedSnapshotMode ? evalCruisingSpeed : liveCruisingSpeed,
                    approvedSnapshotMode ? evalCruisingSource : liveCruisingSource,
                    !approvedSnapshotMode);
            out.add(new CruiseLegView(
                    legId, ev.seq(), ev.fromStopId(), ev.toStopId(),
                    ev.fromPortId(), string(r, "from_code"), ev.toPortId(), string(r, "to_code"),
                    ev.routeLegVersionId(), ev.confirmedTravelMinutes(), ev.planningBufferMinutes(),
                    ev.mandatoryBufferMinutes(), ev.optionalReserveMinutes(),
                    ev.requiredSailingMinutes(), ev.minimumTravelMinutes(), ev.recommendedTravelMinutes(),
                    ev.plannedDepartureAt(), ev.plannedArrivalAt(),
                    ev.planningEarliestArrivalAt(), ev.earliestArrivalAt(), ev.recommendedArrivalAt(),
                    ev.allocatedSailingMinutes(), ev.slackMinutes(),
                    ev.confirmedDistanceNauticalMiles(), ev.vesselMaxSpeedKnots(),
                    ev.vesselCruisingSpeedKnots(), ev.cruisingSpeedSource(), ev.requiredAverageSpeedKnots(),
                    string(r, "provenance_snapshot"), ev.status(), ev.issues()));
        }
        return out;
    }

    // BE-PLAN-06: Re-evaluate existing cruise legs against a candidate replacement ship's max/cruising speed & applicability
    List<FeasibilityIssue> evaluateExistingLegsForShip(UUID cruiseId, UUID candidateShipId, UUID candidateModelVersionId) {
        var shipRow = store.one("""
                SELECT cruising_speed_knots, cruising_speed_source, max_speed_knots, max_speed_source
                FROM casms_core.ship WHERE id = ?
                """, candidateShipId);
        BigDecimal maxSpeed = (BigDecimal) shipRow.get("max_speed_knots");
        String maxSource = string(shipRow, "max_speed_source");
        BigDecimal cruisingSpeed = (BigDecimal) shipRow.get("cruising_speed_knots");
        String cruisingSource = string(shipRow, "cruising_speed_source");
        List<FeasibilityIssue> out = new ArrayList<>();
        for (var r : store.jdbc.queryForList("""
                SELECT id, seq, from_stop_id, to_stop_id, from_port_id, to_port_id,
                       route_leg_version_id, planned_departure_at, planned_arrival_at
                FROM casms_core.cruise_leg
                WHERE cruise_id = ? ORDER BY seq
                """, cruiseId)) {
            UUID routeId = uuid(r, "route_leg_version_id");
            RouteSpec spec = routeId != null ? loadRouteSpecOrNull(routeId) : null;
            var ev = ItineraryFeasibilityEngine.evaluateLeg(
                    uuid(r, "id"), integer(r, "seq"), uuid(r, "from_stop_id"), uuid(r, "to_stop_id"),
                    uuid(r, "from_port_id"), uuid(r, "to_port_id"),
                    instant(r, "planned_departure_at"), instant(r, "planned_arrival_at"),
                    spec, candidateShipId, candidateModelVersionId,
                    maxSpeed, maxSource, cruisingSpeed, cruisingSource, true);
            out.addAll(ev.issues());
        }
        return out;
    }

    private ItineraryPreviewResponse evaluateItineraryCandidate(Map<String, Object> cruise, ItineraryMutationRequest body) {
        UUID cruiseId = uuid(cruise, "id");
        UUID shipId = uuid(cruise, "ship_id");
        UUID modelVersionId = uuid(cruise, "model_version_id");
        String scopeCountry = string(cruise, "scope_country");
        long currentRev = count(cruise, "revision");
        Instant dep = body.newDepartureAt() != null ? body.newDepartureAt() : instant(cruise, "departure_at");
        Instant ret = body.newReturnAt() != null ? body.newReturnAt() : instant(cruise, "return_at");

        if (body.stops() == null || body.stops().isEmpty()) throw error(BAD_REQUEST);
        var existingStops = loadCruiseStopDetails(cruiseId);
        long beforeFee = existingStops.stream().mapToLong(CruiseStopDetail::shipPortFeeVnd).sum();

        List<CruiseStopDetail> candidateStops = new ArrayList<>();
        List<MaterializedLegPreview> candidateLegs = new ArrayList<>();
        List<AffectedEntitySummary> affected = new ArrayList<>();
        List<FeasibilityIssue> issues = new ArrayList<>();

        // P03-05: Check overlapping SHIP maintenance block on candidate [dep, ret)
        var shipMaint = store.jdbc.queryForList("""
                SELECT id FROM casms_core.fleet_maintenance_block
                WHERE ship_id = ? AND scope_type = 'SHIP' AND status = 'SCHEDULED'
                  AND starts_at < ? AND ends_at > ?
                """, shipId, Timestamp.from(ret), Timestamp.from(dep));
        if (!shipMaint.isEmpty()) {
            issues.add(new FeasibilityIssue("SHIP_MAINTENANCE_CONFLICT", IssueSeverity.BLOCKER, "SUBMIT",
                    "SHIP", shipId, "departureAt/returnAt", dep + ".." + ret, "NO_MAINTENANCE_OVERLAP",
                    "TIMESTAMP", null, shipMaint.stream().map(r -> uuid(r, "id")).toList(),
                    "Tàu có lịch bảo trì trùng với khung thời gian dự kiến của chuyến đi."));
        }

        // BE-PLAN-02: Check overlapping committed cruises on the same ship (RESOURCE_TIME_CONFLICT)
        var overlappingCruises = store.jdbc.queryForList("""
                SELECT id FROM casms_core.cruise
                WHERE ship_id = ? AND id <> ?
                  AND status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
                  AND departure_at < ? AND return_at > ?
                """, shipId, cruiseId, Timestamp.from(ret), Timestamp.from(dep));
        if (!overlappingCruises.isEmpty()) {
            issues.add(new FeasibilityIssue("RESOURCE_TIME_CONFLICT", IssueSeverity.BLOCKER, "COMMIT",
                    "SHIP", shipId, "departureAt/returnAt", dep + ".." + ret, "NO_CRUISE_OVERLAP",
                    "TIMESTAMP", null, overlappingCruises.stream().map(r -> uuid(r, "id")).toList(),
                    "Tàu đã có chuyến khác trùng lịch trong khung thời gian dự kiến."));
        }

        Map<UUID, CruiseStopDetail> candidateById = new LinkedHashMap<>();
        var sorted = new ArrayList<>(body.stops());
        sorted.sort(Comparator.comparingInt(ItineraryStopMutation::seq));
        int expectedSeq = 1;
        Instant prevDep = null;
        long afterFee = 0L;

        for (var sm : sorted) {
            if (sm.seq() != expectedSeq++) throw error(BAD_REQUEST);
            var p = store.one("SELECT * FROM casms_core.port WHERE id = ?", required(sm.portId()));
            Instant arr = required(sm.arrivalAt());
            Instant pDep = required(sm.departureAt());
            if (arr.isBefore(dep) || pDep.isAfter(ret) || pDep.isBefore(arr) || (prevDep != null && arr.isBefore(prevDep))) {
                issues.add(new FeasibilityIssue("LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_PORT", sm.stopId(), "arrivalAt/departureAt",
                        arr + ".." + pDep, dep + ".." + ret, "TIMESTAMP", null, List.of(),
                        "Mốc thời gian điểm dừng không hợp lệ hoặc nằm ngoài khung chuyến."));
            }
            if (!"ACTIVE".equals(string(p, "status")) || "WAYPOINT".equals(string(p, "point_kind"))) {
                issues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                        "PORT", sm.portId(), "pointKind/status", string(p, "point_kind"), "ACTIVE_PORT", "STATUS", null,
                        List.of(sm.portId()), "Điểm dừng không hợp lệ để ghé cảng."));
            }
            if (!scopeCountry.equals(string(p, "country_code"))) {
                issues.add(new FeasibilityIssue("PORT_SCOPE_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                        "PORT", sm.portId(), "countryCode", string(p, "country_code"), scopeCountry, "COUNTRY", null,
                        List.of(sm.portId()), "Cảng ngoài phạm vi nội địa " + scopeCountry + "."));
            }
            boolean shoreAccess = Boolean.TRUE.equals(p.get("shore_access_confirmed"));
            var sw = ItineraryFeasibilityEngine.evaluateShoreWindow(
                    sm.stopId(), arr, sm.earliestDisembarkAt(), sm.allAboardDeadlineAt(), pDep, shoreAccess);
            sw.issues().stream().filter(i -> i.severity() == IssueSeverity.BLOCKER).forEach(issues::add);

            long fee = sm.shipPortFeeVnd() == null ? 0L : sm.shipPortFeeVnd();
            afterFee += fee;
            var csd = new CruiseStopDetail(sm.stopId(), sm.seq(), sm.portId(), string(p, "code"),
                    string(p, "country_code"), arr, sm.earliestDisembarkAt(), sm.allAboardDeadlineAt(), pDep,
                    shoreAccess, sw.portStayMinutes(), sw.shoreAvailableMinutes(), fee);
            candidateStops.add(csd);
            if (sm.stopId() != null) candidateById.put(sm.stopId(), csd);
            prevDep = pDep;
        }

        // Evaluate candidate legs
        Map<String, UUID> explicitLegRoute = new LinkedHashMap<>();
        if (body.legs() != null) {
            for (var lg : body.legs()) {
                if (lg.routeLegVersionId() != null) {
                    explicitLegRoute.put(lg.fromStopSeq() + "->" + lg.toStopSeq(), lg.routeLegVersionId());
                }
            }
        }
        var candShipRow = store.one("SELECT max_speed_knots, max_speed_source, cruising_speed_knots, cruising_speed_source FROM casms_core.ship WHERE id = ?", shipId);
        BigDecimal candMaxSpeed = (BigDecimal) candShipRow.get("max_speed_knots");
        String candMaxSource = string(candShipRow, "max_speed_source");
        BigDecimal candCruisingSpeed = (BigDecimal) candShipRow.get("cruising_speed_knots");
        String candCruisingSource = string(candShipRow, "cruising_speed_source");
        for (int i = 0; i < candidateStops.size() - 1; i++) {
            var from = candidateStops.get(i);
            var to = candidateStops.get(i + 1);
            UUID explicitRouteId = explicitLegRoute.get(from.seq() + "->" + to.seq());
            LocalDate depDate = from.departureAt().atZone(VN_ZONE).toLocalDate();
            RouteSpec route = explicitRouteId != null
                    ? loadRouteSpecOrNull(explicitRouteId)
                    : findBestRoute(from.portId(), to.portId(), shipId, modelVersionId, depDate);
            var ev = ItineraryFeasibilityEngine.evaluateLeg(
                    null, i + 1, from.id() != null ? from.id() : from.portId(),
                    to.id() != null ? to.id() : to.portId(), from.portId(), to.portId(),
                    from.departureAt(), to.arrivalAt(), route, shipId, modelVersionId,
                    candMaxSpeed, candMaxSource, candCruisingSpeed, candCruisingSource, true);
            issues.addAll(ev.issues());
            candidateLegs.add(new MaterializedLegPreview(
                    i + 1, from.seq(), to.seq(), from.portId(), to.portId(), ev.routeLegVersionId(),
                    ev.plannedDepartureAt(), ev.plannedArrivalAt(), ev.confirmedTravelMinutes(),
                    ev.planningBufferMinutes(), ev.mandatoryBufferMinutes(), ev.optionalReserveMinutes(),
                    ev.requiredSailingMinutes(), ev.minimumTravelMinutes(), ev.recommendedTravelMinutes(),
                    ev.planningEarliestArrivalAt(), ev.earliestArrivalAt(), ev.recommendedArrivalAt(),
                    ev.allocatedSailingMinutes(), ev.slackMinutes(),
                    ev.confirmedDistanceNauticalMiles(), ev.vesselMaxSpeedKnots(),
                    ev.vesselCruisingSpeedKnots(), ev.cruisingSpeedSource(), ev.requiredAverageSpeedKnots(),
                    ev.status(), ev.issues()));
        }

        // Impact analysis on existing offering_windows linked to stops (KEEP / REMAP / REMOVE)!
        Set<UUID> removeWinIds = body.removeOfferingWindowIds() == null ? Set.of() : Set.copyOf(body.removeOfferingWindowIds());
        Map<UUID, UUID> remapWin = body.remapOfferingWindowToStopId() == null ? Map.of() : body.remapOfferingWindowToStopId();
        // BE-G4-06: Also account for onboard offering_windows in removeOfferingWindowIds / remapOfferingWindowToStopId
        if (!removeWinIds.isEmpty() || !remapWin.isEmpty()) {
            var onboardWindows = store.jdbc.queryForList("""
                    SELECT ow.id, co.offering_name, o.location_type
                    FROM casms_core.offering_window ow
                    JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                    JOIN casms_core.offering o ON o.id = co.offering_id
                    WHERE ow.cruise_id = ? AND ow.cruise_port_id IS NULL
                    """, cruiseId);
            for (var ow : onboardWindows) {
                UUID winId = uuid(ow, "id");
                if (removeWinIds.contains(winId)) {
                    affected.add(new AffectedEntitySummary("OFFERING_WINDOW", winId, "REMOVED_BY_REQUEST", string(ow, "offering_name")));
                } else if (remapWin.containsKey(winId) && "ONBOARD".equals(string(ow, "location_type"))) {
                    issues.add(new FeasibilityIssue("TOUR_LOCATION_MISMATCH", IssueSeverity.BLOCKER, "COMMIT",
                            "OFFERING_WINDOW", winId, "cruisePortId", remapWin.get(winId), "NULL_FOR_ONBOARD", "UUID", null,
                            List.of(winId), "Không thể gán khung dịch vụ trên tàu vào điểm dừng cảng."));
                }
            }
        }
        var windows = store.jdbc.queryForList("""
                SELECT ow.id, ow.cruise_offering_id, ow.cruise_port_id, ow.starts_at, ow.ends_at,
                       co.offering_id, co.offering_name, co.placement_id,
                       d.port_id AS placement_port_id
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                LEFT JOIN casms_core.offering_placement op ON op.id = co.placement_id
                LEFT JOIN casms_core.destination d ON d.id = op.destination_id
                WHERE ow.cruise_id = ? AND ow.cruise_port_id IS NOT NULL
                """, cruiseId);
        for (var w : windows) {
            UUID winId = uuid(w, "id");
            if (removeWinIds.contains(winId)) {
                affected.add(new AffectedEntitySummary("OFFERING_WINDOW", winId, "REMOVED_BY_REQUEST", string(w, "offering_name")));
                continue;
            }
            UUID targetStopId = remapWin.getOrDefault(winId, uuid(w, "cruise_port_id"));
            CruiseStopDetail targetStop = candidateById.get(targetStopId);
            if (targetStop == null) {
                affected.add(new AffectedEntitySummary("OFFERING_WINDOW", winId, "ORPHANED",
                        "Điểm dừng đã bị xóa nhưng tour " + string(w, "offering_name") + " chưa được gán lại sang điểm dừng khác hoặc gỡ bỏ."));
                issues.add(new FeasibilityIssue("ORPHANED_OFFERING_WINDOW", IssueSeverity.BLOCKER, "COMMIT",
                        "OFFERING_WINDOW", winId, "cruisePortId", targetStopId, "EXISTING_STOP", "UUID", null,
                        List.of(winId), "Phải gán lại sang điểm dừng khác hoặc gỡ hoạt động liên kết trước khi xóa điểm dừng."));
                continue;
            }
            // FE-F02: Verify target stop shore access & port location match (especially on REMAP!)
            if (!targetStop.shoreAccessApplicable()) {
                affected.add(new AffectedEntitySummary("OFFERING_WINDOW", winId, "STOP_NOT_ELIGIBLE", string(w, "offering_name")));
                issues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "COMMIT",
                        "OFFERING_WINDOW", winId, "cruisePortId", targetStopId, "SHORE_ACCESS_STOP", "UUID", null,
                        List.of(winId, targetStopId), "Điểm dừng đích không hỗ trợ khách xuống bờ cho tour."));
            }
            UUID destPortId = uuid(w, "placement_port_id");
            if (destPortId == null && w.get("placement_id") == null) {
                var fallback = store.jdbc.queryForList("""
                        SELECT d2.port_id FROM casms_core.offering_placement op2
                        JOIN casms_core.destination d2 ON d2.id = op2.destination_id
                        WHERE op2.offering_id = ? AND op2.destination_id IS NOT NULL LIMIT 1
                        """, uuid(w, "offering_id"));
                if (!fallback.isEmpty()) destPortId = uuid(fallback.get(0), "port_id");
            }
            if (destPortId != null && !destPortId.equals(targetStop.portId())) {
                affected.add(new AffectedEntitySummary("OFFERING_WINDOW", winId, "LOCATION_MISMATCH",
                        "Tour " + string(w, "offering_name") + " không thuộc cảng của điểm dừng đích."));
                issues.add(new FeasibilityIssue("TOUR_LOCATION_MISMATCH", IssueSeverity.BLOCKER, "COMMIT",
                        "OFFERING_WINDOW", winId, "cruisePortId", targetStop.portId(), destPortId, "UUID", null,
                        List.of(winId, targetStopId), "Không thể gán lại tour sang điểm dừng thuộc cảng khác."));
            }
            Instant wStart = instant(w, "starts_at");
            Instant wEnd = instant(w, "ends_at");
            Instant winMin = targetStop.earliestDisembarkAt() != null ? targetStop.earliestDisembarkAt() : targetStop.arrivalAt();
            Instant winMax = targetStop.allAboardDeadlineAt() != null ? targetStop.allAboardDeadlineAt() : targetStop.departureAt();
            if (wStart.isBefore(winMin) || wEnd.isAfter(winMax)) {
                long delta = wStart.isBefore(winMin)
                        ? Duration.between(winMin, wStart).toMinutes()
                        : Duration.between(wEnd, winMax).toMinutes();
                affected.add(new AffectedEntitySummary("OFFERING_WINDOW", winId, "CONFLICT",
                        "Tour " + string(w, "offering_name") + " vượt khung thời gian mới tại điểm dừng."));
                issues.add(new FeasibilityIssue("TOUR_RETURN_DEADLINE_EXCEEDED", IssueSeverity.BLOCKER, "COMMIT",
                        "OFFERING_WINDOW", winId, "startsAt/endsAt",
                        wStart + ".." + wEnd, winMin + ".." + winMax, "MINUTE", delta,
                        List.of(winId, targetStopId),
                        "Lịch trình mới làm tour " + string(w, "offering_name") + " xung đột khung xuống bờ/quay lại tàu."));
            }
        }

        // HITX-07: Complete Impact Preview — billable days, rental team cost & validity, commercial rates,
        // saleCloseAt boundary, onboard offering windows, and weather review invalidation!
        Instant origDep = instant(cruise, "departure_at");
        Instant origRet = instant(cruise, "return_at");
        Instant saleClose = instant(cruise, "sale_close_at");
        LocalDate origDepDate = origDep.atZone(VN_ZONE).toLocalDate();
        LocalDate origRetDate = origRet.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        LocalDate newDepDate = dep.atZone(VN_ZONE).toLocalDate();
        LocalDate newRetDate = ret.minusNanos(1000).atZone(VN_ZONE).toLocalDate();
        int beforeDays = (int) Math.max(1L, java.time.temporal.ChronoUnit.DAYS.between(origDepDate, origRetDate) + 1);
        int afterDays = (int) Math.max(1L, java.time.temporal.ChronoUnit.DAYS.between(newDepDate, newRetDate) + 1);
        long teamCostDelta = 0L;

        if (saleClose.isAfter(dep)) {
            affected.add(new AffectedEntitySummary("CRUISE", cruiseId, "CONFLICT", "Thời điểm đóng bán nằm sau giờ khởi hành mới."));
            issues.add(new FeasibilityIssue("SALE_CLOSE_AFTER_DEPARTURE", IssueSeverity.BLOCKER, "SUBMIT",
                    "CRUISE", cruiseId, "saleCloseAt", saleClose.toString(), dep.toString(), "TIMESTAMP", null,
                    List.of(cruiseId), "Hạn đóng bán phải trước hoặc bằng giờ khởi hành mới."));
        }
        for (var tm : store.jdbc.queryForList("SELECT id, team_role, day_rate_vnd, valid_from, valid_to FROM casms_core.cruise_team WHERE cruise_id = ?", cruiseId)) {
            long rate = ((Number) tm.get("day_rate_vnd")).longValue();
            teamCostDelta += rate * (afterDays - beforeDays);
            LocalDate vf = ((Date) tm.get("valid_from")).toLocalDate();
            LocalDate vt = ((Date) tm.get("valid_to")).toLocalDate();
            if (vf.isAfter(newDepDate) || vt.isBefore(newRetDate)) {
                affected.add(new AffectedEntitySummary("CRUISE_TEAM", uuid(tm, "id"), "CONTRACT_OUT_OF_RANGE", string(tm, "team_role")));
                issues.add(new FeasibilityIssue("TEAM_CONTRACT_EXPIRED", IssueSeverity.BLOCKER, "SUBMIT",
                        "CRUISE_TEAM", uuid(tm, "id"), "validFrom/validTo",
                        vf + ".." + vt, newDepDate + ".." + newRetDate, "DATE", null, List.of(uuid(tm, "id")),
                        "Hợp đồng đội " + string(tm, "team_role") + " không bao phủ ngày lịch trình mới."));
            }
        }
        // R02 (CF-09): Validate commercial offerings according to coverage_mode (FULL_VOYAGE vs SCHEDULED_WINDOWS)
        for (var co : store.jdbc.queryForList("""
                SELECT co.id, co.offering_name, co.coverage_mode,
                       r.effective_from, r.effective_to, k.valid_from, k.valid_to
                FROM casms_core.cruise_offering co
                JOIN casms_core.contract_offering r ON r.id = co.rate_id
                JOIN casms_core.supplier_contract k ON k.id = co.contract_id
                WHERE co.cruise_id = ? AND co.source_kind = 'COMMERCIAL'
                """, cruiseId)) {
            UUID coId = uuid(co, "id");
            String mode = string(co, "coverage_mode");
            LocalDate rf = ((Date) co.get("effective_from")).toLocalDate();
            LocalDate rt = ((Date) co.get("effective_to")).toLocalDate();
            LocalDate kf = ((Date) co.get("valid_from")).toLocalDate();
            LocalDate kt = ((Date) co.get("valid_to")).toLocalDate();
            if (!"SCHEDULED_WINDOWS".equals(mode)) {
                if (kf.isAfter(newDepDate) || kt.isBefore(newRetDate)) {
                    affected.add(new AffectedEntitySummary("CRUISE_OFFERING", coId, "CONTRACT_OUT_OF_RANGE", string(co, "offering_name")));
                    issues.add(new FeasibilityIssue("CONTRACT_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                            "CRUISE_OFFERING", coId, "validFrom/validTo",
                            kf + ".." + kt, newDepDate + ".." + newRetDate, "DATE", null, List.of(coId),
                            "Hợp đồng dịch vụ " + string(co, "offering_name") + " không có hiệu lực cho toàn chuyến mới."));
                }
                if (rf.isAfter(newDepDate) || rt.isBefore(newRetDate)) {
                    affected.add(new AffectedEntitySummary("CRUISE_OFFERING", coId, "RATE_OUT_OF_RANGE", string(co, "offering_name")));
                    issues.add(new FeasibilityIssue("RATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                            "CRUISE_OFFERING", coId, "effectiveFrom/effectiveTo",
                            rf + ".." + rt, newDepDate + ".." + newRetDate, "DATE", null, List.of(coId),
                            "Biểu giá dịch vụ " + string(co, "offering_name") + " không có hiệu lực cho ngày mới."));
                }
            } else {
                // SCHEDULED_WINDOWS: check each remaining offering_window against contract & rate (do NOT fail on voyage returnAt change!)
                for (var ow : store.jdbc.queryForList(
                        "SELECT id, starts_at, ends_at FROM casms_core.offering_window WHERE cruise_offering_id = ?", coId)) {
                    UUID owId = uuid(ow, "id");
                    if (removeWinIds.contains(owId)) continue;
                    LocalDate wf = instant(ow, "starts_at").atZone(VN_ZONE).toLocalDate();
                    LocalDate wt = instant(ow, "ends_at").minusNanos(1000).atZone(VN_ZONE).toLocalDate();
                    if (kf.isAfter(wf) || kt.isBefore(wt)) {
                        affected.add(new AffectedEntitySummary("OFFERING_WINDOW", owId, "CONTRACT_OUT_OF_RANGE", string(co, "offering_name")));
                        issues.add(new FeasibilityIssue("CONTRACT_DATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                                "OFFERING_WINDOW", owId, "startsAt/endsAt",
                                wf + ".." + wt, kf + ".." + kt, "DATE", null, List.of(coId, owId),
                                "Hợp đồng dịch vụ " + string(co, "offering_name") + " không bao phủ khung cung ứng."));
                    }
                    if (rf.isAfter(wf) || rt.isBefore(wt)) {
                        affected.add(new AffectedEntitySummary("OFFERING_WINDOW", owId, "RATE_OUT_OF_RANGE", string(co, "offering_name")));
                        issues.add(new FeasibilityIssue("RATE_DATE_OUT_OF_RANGE", IssueSeverity.BLOCKER, "SUBMIT",
                                "OFFERING_WINDOW", owId, "startsAt/endsAt",
                                wf + ".." + wt, rf + ".." + rt, "DATE", null, List.of(coId, owId),
                                "Biểu giá dịch vụ " + string(co, "offering_name") + " không bao phủ khung cung ứng."));
                    }
                }
            }
        }
        // Also check ONBOARD offering windows against [dep, ret]
        for (var obw : store.jdbc.queryForList("""
                SELECT ow.id, ow.starts_at, ow.ends_at, co.offering_name
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                WHERE ow.cruise_id = ? AND ow.cruise_port_id IS NULL
                """, cruiseId)) {
            Instant ws = instant(obw, "starts_at");
            Instant we = instant(obw, "ends_at");
            if (ws.isBefore(dep) || we.isAfter(ret)) {
                affected.add(new AffectedEntitySummary("OFFERING_WINDOW", uuid(obw, "id"), "CONFLICT", string(obw, "offering_name")));
                issues.add(new FeasibilityIssue("LEG_TIME_INSUFFICIENT", IssueSeverity.BLOCKER, "COMMIT",
                        "OFFERING_WINDOW", uuid(obw, "id"), "startsAt/endsAt",
                        ws + ".." + we, dep + ".." + ret, "TIMESTAMP", null, List.of(uuid(obw, "id")),
                        "Hoạt động trên tàu " + string(obw, "offering_name") + " nằm ngoài khung giờ chuyến mới."));
            }
        }
        int weatherToInvalidate = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.weather_review WHERE cruise_id = ? AND review_status = 'REVIEWED'",
                Integer.class, cruiseId);

        String fingerprint = sha256(cruiseId + ":" + currentRev + ":" + dep + ":" + ret
                + ":" + encode(candidateStops) + ":" + encode(candidateLegs)
                + ":" + encode(removeWinIds) + ":" + encode(remapWin));
        FeasibilityStatus overall = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED
                : (issues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN)
                        ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);

        return new ItineraryPreviewResponse(
                cruiseId, currentRev, fingerprint, overall, beforeFee, afterFee,
                beforeDays, afterDays, teamCostDelta, weatherToInvalidate,
                List.copyOf(candidateStops), List.copyOf(candidateLegs),
                List.copyOf(affected), List.copyOf(issues));
    }

    RouteSpec findBestRoute(UUID originPortId, UUID destinationPortId, UUID shipId, UUID modelVersionId, LocalDate onDate) {
        var rows = store.jdbc.queryForList("""
                SELECT *,
                  CASE
                    WHEN ship_id IS NOT NULL AND ship_model_version_id IS NOT NULL THEN 0
                    WHEN ship_id IS NOT NULL THEN 1
                    WHEN ship_model_version_id IS NOT NULL THEN 2
                    ELSE 3
                  END AS scope_priority
                FROM casms_core.route_leg_version
                WHERE origin_port_id = ? AND destination_port_id = ? AND status = 'CONFIRMED'
                  AND ? BETWEEN effective_from AND effective_to
                  AND (ship_id IS NULL OR ship_id = ?)
                  AND (ship_model_version_id IS NULL OR ship_model_version_id = ?)
                ORDER BY scope_priority ASC, version DESC, id ASC
                LIMIT 2
                """, originPortId, destinationPortId, Date.valueOf(onDate), shipId, modelVersionId);
        if (rows.isEmpty()) return null;
        if (rows.size() > 1) {
            int p0 = ((Number) rows.get(0).get("scope_priority")).intValue();
            int p1 = ((Number) rows.get(1).get("scope_priority")).intValue();
            int v0 = ((Number) rows.get(0).get("version")).intValue();
            int v1 = ((Number) rows.get(1).get("version")).intValue();
            if (p0 == p1 && v0 == v1) {
                // Fail-closed on ambiguous equal-priority, equal-version route tie (require explicit pin)
                return null;
            }
        }
        return toRouteSpec(rows.get(0));
    }

    RouteSpec loadRouteSpecOrNull(UUID routeLegVersionId) {
        var rows = store.jdbc.queryForList("SELECT * FROM casms_core.route_leg_version WHERE id = ?", routeLegVersionId);
        return rows.isEmpty() ? null : toRouteSpec(rows.get(0));
    }

    private TemplateMaterializePreviewResponse computeMaterialization(
            TemplateVersionView tv, UUID shipId, UUID modelVersionId, Instant departureAt, String scopeCountry) {
        List<MaterializedStopPreview> stopPreviews = new ArrayList<>();
        List<MaterializedLegPreview> legPreviews = new ArrayList<>();
        List<FeasibilityIssue> issues = new ArrayList<>();
        Instant maxRet = departureAt;

        for (TemplateStopSpec s : tv.stops()) {
            var p = store.one("SELECT * FROM casms_core.port WHERE id = ?", s.portId());
            String pCountry = string(p, "country_code");
            Instant arr = departureAt.plusSeconds(s.arrivalOffsetMinutes() * 60L);
            Instant dep = departureAt.plusSeconds(s.departureOffsetMinutes() * 60L);
            if (dep.isAfter(maxRet)) maxRet = dep;

            Instant disembark = s.disembarkPrepMinutes() == null ? null : arr.plusSeconds(s.disembarkPrepMinutes() * 60L);
            Instant allAboard = s.allAboardBufferMinutes() == null ? null : dep.minusSeconds(s.allAboardBufferMinutes() * 60L);
            boolean shoreAccess = Boolean.TRUE.equals(p.get("shore_access_confirmed"));
            var sw = ItineraryFeasibilityEngine.evaluateShoreWindow(s.portId(), arr, disembark, allAboard, dep, shoreAccess);
            if (!scopeCountry.equals(pCountry)) {
                issues.add(new FeasibilityIssue("PORT_SCOPE_MISMATCH", IssueSeverity.BLOCKER, "SUBMIT",
                        "PORT", s.portId(), "countryCode", pCountry, scopeCountry, "COUNTRY", null,
                        List.of(s.portId()), "Cảng ngoài phạm vi nội địa " + scopeCountry + "."));
            }
            if (!"ACTIVE".equals(string(p, "status"))) {
                issues.add(new FeasibilityIssue("STOP_NOT_ELIGIBLE", IssueSeverity.BLOCKER, "SUBMIT",
                        "PORT", s.portId(), "status", string(p, "status"), "ACTIVE", "STATUS", null,
                        List.of(s.portId()), "Cảng đã ngừng sử dụng."));
            }
            long fee = s.shipPortFeeVnd() == null ? 0L : s.shipPortFeeVnd();
            stopPreviews.add(new MaterializedStopPreview(s.seq(), s.portId(), string(p, "code"), pCountry,
                    arr, disembark, allAboard, dep, sw.portStayMinutes(), sw.shoreAvailableMinutes(), fee));
        }

        Map<String, UUID> explicitRouteByPair = new LinkedHashMap<>();
        for (TemplateLegSpec lg : tv.legs()) {
            if (lg.routeLegVersionId() != null) {
                explicitRouteByPair.put(lg.fromStopSeq() + "->" + lg.toStopSeq(), lg.routeLegVersionId());
            }
        }
        var shipSpeedRow = store.one("SELECT max_speed_knots, max_speed_source, cruising_speed_knots, cruising_speed_source FROM casms_core.ship WHERE id = ?", shipId);
        BigDecimal shipMaxSpeed = (BigDecimal) shipSpeedRow.get("max_speed_knots");
        String shipMaxSource = string(shipSpeedRow, "max_speed_source");
        BigDecimal shipCruisingSpeed = (BigDecimal) shipSpeedRow.get("cruising_speed_knots");
        String shipCruisingSource = string(shipSpeedRow, "cruising_speed_source");
        for (int i = 0; i < stopPreviews.size() - 1; i++) {
            var from = stopPreviews.get(i);
            var to = stopPreviews.get(i + 1);
            UUID explicitRouteId = explicitRouteByPair.get(from.seq() + "->" + to.seq());
            LocalDate depDate = from.plannedDepartureAt().atZone(VN_ZONE).toLocalDate();
            RouteSpec route = explicitRouteId != null
                    ? loadRouteSpecOrNull(explicitRouteId)
                    : findBestRoute(from.portId(), to.portId(), shipId, modelVersionId, depDate);
            var ev = ItineraryFeasibilityEngine.evaluateLeg(
                    null, i + 1, from.portId(), to.portId(), from.portId(), to.portId(),
                    from.plannedDepartureAt(), to.plannedArrivalAt(), route, shipId, modelVersionId,
                    shipMaxSpeed, shipMaxSource, shipCruisingSpeed, shipCruisingSource, true);
            issues.addAll(ev.issues());
            legPreviews.add(new MaterializedLegPreview(
                    i + 1, from.seq(), to.seq(), from.portId(), to.portId(),
                    ev.routeLegVersionId(), ev.plannedDepartureAt(), ev.plannedArrivalAt(),
                    ev.confirmedTravelMinutes(), ev.planningBufferMinutes(),
                    ev.mandatoryBufferMinutes(), ev.optionalReserveMinutes(),
                    ev.requiredSailingMinutes(), ev.minimumTravelMinutes(), ev.recommendedTravelMinutes(),
                    ev.planningEarliestArrivalAt(), ev.earliestArrivalAt(), ev.recommendedArrivalAt(),
                    ev.allocatedSailingMinutes(), ev.slackMinutes(),
                    ev.confirmedDistanceNauticalMiles(), ev.vesselMaxSpeedKnots(),
                    ev.vesselCruisingSpeedKnots(), ev.cruisingSpeedSource(), ev.requiredAverageSpeedKnots(),
                    ev.status(), ev.issues()));
        }

        boolean overlaps = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.cruise
                    WHERE ship_id = ? AND status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
                      AND departure_at < ? AND return_at > ?
                )
                """, Boolean.class, shipId, Timestamp.from(maxRet), Timestamp.from(departureAt)));
        if (overlaps) {
            issues.add(new FeasibilityIssue("RESOURCE_TIME_CONFLICT", IssueSeverity.BLOCKER, "SUBMIT",
                    "SHIP", shipId, "departureAt", departureAt.toString(), "NO_OVERLAP", "TIMESTAMP", null,
                    List.of(shipId), "Lịch tàu trùng với chuyến đã cam kết khác."));
        }
        var shipMaint = store.jdbc.queryForList("""
                SELECT id FROM casms_core.fleet_maintenance_block
                WHERE ship_id = ? AND scope_type = 'SHIP' AND status = 'SCHEDULED'
                  AND starts_at < ? AND ends_at > ?
                """, shipId, Timestamp.from(maxRet), Timestamp.from(departureAt));
        if (!shipMaint.isEmpty()) {
            issues.add(new FeasibilityIssue("SHIP_MAINTENANCE_CONFLICT", IssueSeverity.BLOCKER, "SUBMIT",
                    "SHIP", shipId, "departureAt", departureAt + ".." + maxRet, "NO_MAINTENANCE_OVERLAP", "TIMESTAMP", null,
                    shipMaint.stream().map(r -> uuid(r, "id")).toList(), "Tàu đang có lịch bảo trì trùng khung thời gian."));
        }

        FeasibilityStatus overall = issues.stream().anyMatch(i -> i.severity() == IssueSeverity.BLOCKER)
                ? FeasibilityStatus.BLOCKED
                : (issues.stream().anyMatch(i -> i.severity() == IssueSeverity.UNKNOWN)
                        ? FeasibilityStatus.UNKNOWN : FeasibilityStatus.FEASIBLE);
        return new TemplateMaterializePreviewResponse(
                tv.templateId(), tv.id(), shipId, departureAt, maxRet,
                tv.durationDays(), tv.durationNights(), overall,
                List.copyOf(stopPreviews), List.copyOf(legPreviews), List.copyOf(issues));
    }

    private void authorizeCruiseRead(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        var c = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(c, "ship_id"));
        } else if (actor.role() == CRUISE_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            boolean assigned = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                        WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = ? AND active = true)
                    """, Boolean.class, cruiseId, actor.id(), actor.role().name()));
            if (!assigned) throw error(FORBIDDEN);
        }
    }

    private void authorizeCruisePlanningOrOpsRead(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, CRUISE_MANAGER, OPERATIONS_MANAGER);
        if (actor.role() == CRUISE_MANAGER) {
            authorizeCruisePlanningWrite(actor, cruiseId);
        }
    }

    private void authorizeCruisePlanningWrite(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, CRUISE_MANAGER);
        boolean owner = Boolean.TRUE.equals(store.jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM casms_core.cruise_manager
                    WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = 'CRUISE_MANAGER' AND active = true)
                """, Boolean.class, cruiseId, actor.id()));
        if (!owner) throw error(FORBIDDEN);
    }

    private TemplateVersionView resolveTemplateVersion(UUID templateId, UUID templateVersionId) {
        TemplateVersionView tv = findTemplateVersionOrNull(templateId, templateVersionId);
        if (tv == null) throw error(NOT_FOUND);
        return tv;
    }

    private TemplateVersionView findTemplateVersionOrNull(UUID templateId, UUID templateVersionId) {
        if (templateId == null) return null;
        var tpl = store.one("SELECT status FROM casms_core.cruise_template WHERE id = ?", templateId);
        if (!"ACTIVE".equals(string(tpl, "status"))) throw error(CONFLICT);
        if (templateVersionId != null) {
            TemplateVersionView tv = loadTemplateVersion(templateVersionId);
            // R04: Explicit templateVersionId MUST belong to templateId and be ACTIVE!
            if (!templateId.equals(tv.templateId())) throw error(UNPROCESSABLE_ENTITY);
            if (!"ACTIVE".equals(tv.status())) throw error(CONFLICT);
            return tv;
        }
        var rows = store.jdbc.queryForList("""
                SELECT id FROM casms_core.cruise_template_version
                WHERE template_id = ? AND status = 'ACTIVE'
                ORDER BY version DESC LIMIT 1
                """, templateId);
        return rows.isEmpty() ? null : loadTemplateVersion(uuid(rows.get(0), "id"));
    }

    private TemplateVersionView loadTemplateVersion(UUID id) {
        var r = store.one("""
                SELECT id, template_id, version, duration_days, duration_nights,
                       stops_json::text AS stops_json, legs_json::text AS legs_json,
                       standard_regulation_ids::text AS standard_regulation_ids,
                       status, source_reference, created_at
                FROM casms_core.cruise_template_version WHERE id = ?
                """, id);
        return new TemplateVersionView(
                uuid(r, "id"), uuid(r, "template_id"), integer(r, "version"),
                integer(r, "duration_days"), integer(r, "duration_nights"),
                decode(string(r, "stops_json"), new TypeReference<List<TemplateStopSpec>>() {}),
                decode(string(r, "legs_json"), new TypeReference<List<TemplateLegSpec>>() {}),
                decode(string(r, "standard_regulation_ids"), new TypeReference<List<UUID>>() {}),
                string(r, "status"), string(r, "source_reference"), instant(r, "created_at"));
    }

    private List<CruiseStopDetail> loadCruiseStopDetails(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT cp.*, p.code AS port_code
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq
                """, cruiseId).stream().map(r -> {
            Instant arr = instant(r, "arrival_at");
            Instant dep = instant(r, "departure_at");
            boolean sa = Boolean.TRUE.equals(r.get("shore_access_applicable"));
            Instant dis = sa ? instantOrNull(r, "earliest_disembark_at") : null;
            Instant aa = sa ? instantOrNull(r, "all_aboard_deadline_at") : null;
            var sw = ItineraryFeasibilityEngine.evaluateShoreWindow(uuid(r, "id"), arr, dis, aa, dep, sa);
            return new CruiseStopDetail(
                    uuid(r, "id"), integer(r, "seq"), uuid(r, "port_id"), string(r, "port_code"),
                    string(r, "country_code"), arr, dis, aa, dep, sa,
                    sw.portStayMinutes(), sw.shoreAvailableMinutes(),
                    ((Number) r.get("ship_port_fee_vnd")).longValue());
        }).toList();
    }

    private ShoreTermsView loadShoreTerms(UUID offeringId) {
        var r = store.one("""
                SELECT *, availability_windows_json::text AS avail_text
                FROM casms_core.shore_offering_terms WHERE offering_id = ?
                """, offeringId);
        return new ShoreTermsView(
                uuid(r, "id"), uuid(r, "offering_id"),
                DurationBasis.valueOf(string(r, "duration_basis")),
                intOrNull(r, "outbound_transfer_minutes"),
                intOrNull(r, "activity_duration_minutes"),
                intOrNull(r, "return_transfer_minutes"),
                integer(r, "tour_buffer_minutes"),
                intOrNull(r, "total_duration_minutes"),
                decode(string(r, "avail_text"), new TypeReference<List<TimeRange>>() {}),
                Boolean.TRUE.equals(r.get("trip_specific_confirmed")),
                intOrNull(r, "confirmed_capacity"),
                r.get("effective_from") == null ? null : ((Date) r.get("effective_from")).toLocalDate(),
                r.get("effective_to") == null ? null : ((Date) r.get("effective_to")).toLocalDate(),
                string(r, "source_reference"), string(r, "confirmed_by_external"), instantOrNull(r, "confirmed_at"));
    }

    private RouteLegView loadRouteLegView(UUID id) {
        return toRouteLegView(store.one("""
                SELECT r.*, op.code AS origin_code, dp.code AS dest_code
                FROM casms_core.route_leg_version r
                JOIN casms_core.port op ON op.id = r.origin_port_id
                JOIN casms_core.port dp ON dp.id = r.destination_port_id
                WHERE r.id = ?
                """, id));
    }

    private RouteLegView toRouteLegView(Map<String, Object> r) {
        int travel = integer(r, "confirmed_travel_minutes");
        int buf = integer(r, "planning_buffer_minutes");
        String bufClass = string(r, "buffer_classification");
        if (bufClass == null || bufClass.isBlank()) bufClass = "MANDATORY";
        int optRes = r.get("optional_reserve_minutes") == null ? 0 : integer(r, "optional_reserve_minutes");
        int mandBuf = "OPTIONAL".equalsIgnoreCase(bufClass) ? 0 : buf;
        return new RouteLegView(
                uuid(r, "id"), uuid(r, "origin_port_id"), string(r, "origin_code"),
                uuid(r, "destination_port_id"), string(r, "dest_code"),
                uuid(r, "ship_model_version_id"), uuid(r, "ship_id"),
                integer(r, "version"), travel, buf, bufClass, optRes, travel + mandBuf,
                (BigDecimal) r.get("distance_nautical_miles"),
                ((Date) r.get("effective_from")).toLocalDate(),
                ((Date) r.get("effective_to")).toLocalDate(),
                string(r, "status"), string(r, "source_reference"),
                string(r, "confirmed_by_external"), instant(r, "confirmed_at"), count(r, "revision"));
    }

    private RouteSpec toRouteSpec(Map<String, Object> r) {
        String bufClass = string(r, "buffer_classification");
        if (bufClass == null || bufClass.isBlank()) bufClass = "MANDATORY";
        int optRes = r.get("optional_reserve_minutes") == null ? 0 : integer(r, "optional_reserve_minutes");
        return new RouteSpec(
                uuid(r, "id"), uuid(r, "origin_port_id"), uuid(r, "destination_port_id"),
                uuid(r, "ship_model_version_id"), uuid(r, "ship_id"),
                integer(r, "version"), integer(r, "confirmed_travel_minutes"),
                integer(r, "planning_buffer_minutes"),
                ((Date) r.get("effective_from")).toLocalDate(),
                ((Date) r.get("effective_to")).toLocalDate(),
                string(r, "status"), string(r, "source_reference"), string(r, "confirmed_by_external"),
                (BigDecimal) r.get("distance_nautical_miles"), bufClass, optRes);
    }

    private PortDetail toPortDetail(Map<String, Object> r) {
        return new PortDetail(
                uuid(r, "id"), string(r, "code"), string(r, "name"), string(r, "country_code"),
                string(r, "point_kind"), Boolean.TRUE.equals(r.get("shore_access_confirmed")),
                (BigDecimal) r.get("latitude"), (BigDecimal) r.get("longitude"),
                string(r, "status"), string(r, "source_reference"),
                string(r, "confirmed_by_external"), instantOrNull(r, "confirmed_at"), count(r, "revision"));
    }

    private WeatherReferenceView toWeatherRefView(Map<String, Object> r) {
        return new WeatherReferenceView(
                uuid(r, "id"), uuid(r, "cruise_id"), uuid(r, "cruise_port_id"), uuid(r, "cruise_leg_id"),
                string(r, "provider_source"), string(r, "location_label"),
                (BigDecimal) r.get("latitude"), (BigDecimal) r.get("longitude"),
                instant(r, "forecast_valid_at"), instantOrNull(r, "forecast_issued_at"),
                instant(r, "fetched_at"),
                decode(string(r, "values_json"), new TypeReference<Map<String, Object>>() {}),
                decode(string(r, "units_json"), new TypeReference<Map<String, String>>() {}),
                string(r, "availability_status"), string(r, "source_warning"));
    }

    private WeatherReviewView toWeatherReviewView(Map<String, Object> r) {
        return new WeatherReviewView(
                uuid(r, "id"), uuid(r, "cruise_id"), uuid(r, "cruise_port_id"), uuid(r, "cruise_leg_id"),
                uuid(r, "offering_window_id"), uuid(r, "weather_reference_id"),
                string(r, "observed_impact"), string(r, "review_status"),
                string(r, "decision"), string(r, "reason"),
                uuid(r, "actor_id"), string(r, "actor_role"), instant(r, "reviewed_at"));
    }

    private ChecklistTemplateView toChecklistTemplateView(Map<String, Object> r) {
        UUID id = uuid(r, "id");
        List<ChecklistTemplateItemInput> items = store.jdbc.queryForList("""
                SELECT item_code, label, mandatory, seq
                FROM casms_core.inspection_checklist_template_item
                WHERE template_id = ? ORDER BY seq
                """, id).stream().map(i -> new ChecklistTemplateItemInput(
                string(i, "item_code"), string(i, "label"),
                Boolean.TRUE.equals(i.get("mandatory")), integer(i, "seq"))).toList();
        return new ChecklistTemplateView(
                id, string(r, "code"), integer(r, "version"), string(r, "name"),
                string(r, "t3_policy"), Boolean.TRUE.equals(r.get("t3_policy_confirmed")),
                string(r, "status"), string(r, "source_reference"), items);
    }

    private Integer intOrNull(Map<String, Object> r, String col) {
        Object v = r.get(col);
        return v == null ? null : ((Number) v).intValue();
    }

    private Instant instantOrNull(Map<String, Object> r, String col) {
        Object v = r.get(col);
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception e) { throw error(BAD_REQUEST); }
    }

    private <T> T decode(String raw, TypeReference<T> type) {
        try { return json.readValue(raw, type); }
        catch (Exception e) { throw error(INTERNAL_SERVER_ERROR); }
    }

    private String sha256(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw error(INTERNAL_SERVER_ERROR);
        }
    }
}
