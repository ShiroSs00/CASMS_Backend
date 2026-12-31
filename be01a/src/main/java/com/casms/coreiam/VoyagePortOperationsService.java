package com.casms.coreiam;

import com.casms.coreiam.TripOpsDtos.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.casms.coreiam.CatalogStore.*;
import static com.casms.coreiam.HumanRole.*;
import static org.springframework.http.HttpStatus.*;

/**
 * SC01-F Revision 2 — Staff Manager Operational Port Timeline, Narrow Timing Incidents,
 * Operational ETD/ETA Estimates, Append-Only Actual Stop Events & Corrections,
 * and Strict Fixed-Time Activity Impact Warnings.
 *
 * Non-negotiable invariants enforced server-side:
 * 1. APPROVED PLAN (cruise_port, cruise.departure_at/return_at, cruise_offering, offering_window) is IMMUTABLE.
 * 2. STRICT ACTIVITY INVARIANT: Never shift, shorten, cancel, recreate or reassign any onboard/onshore offering_window.
 * 3. Only actively assigned STAFF_MANAGER on an IN_PROGRESS voyage (sync not CLOSED) may mutate.
 * 4. All writes use optimistic revision + idempotency key + transactional advisory lock.
 */
@Service
class VoyagePortOperationsService {
    private static final Duration FUTURE_CLOCK_TOLERANCE = Duration.ofMinutes(5);

    private final CatalogStore store;
    private final BookingClock clock;
    private final OfflineSyncService offlineSync;

    VoyagePortOperationsService(CatalogStore store, BookingClock clock, OfflineSyncService offlineSync) {
        this.store = store;
        this.clock = clock;
        this.offlineSync = offlineSync;
    }

    // --- 1. Read 3-Layer Operational Timeline ---

    @Transactional(readOnly = true)
    OperationalTimelineResponse getOperationalTimeline(CorePrincipal actor, UUID cruiseId) {
        authorizeOperationalRead(actor, cruiseId);
        var cruise = store.one("SELECT id, code, title, status, ship_id, departure_at, return_at FROM casms_core.cruise WHERE id = ?", cruiseId);
        Instant now = clock.now();
        List<StopOperationalTimelineView> stops = buildOperationalStopViews(cruiseId, now);
        List<TimingIncidentView> incidents = listIncidentsInternal(cruiseId);
        List<ActivityImpactWarningView> warnings = listActivityImpactWarningsInternal(cruiseId);
        List<DownstreamConflictFlag> conflicts = evaluateDownstreamConflicts(
                cruiseId, uuid(cruise, "ship_id"), instant(cruise, "return_at"), stops);
        return new OperationalTimelineResponse(
                cruiseId, string(cruise, "code"), string(cruise, "title"), string(cruise, "status"),
                instant(cruise, "departure_at"), instant(cruise, "return_at"),
                stops, incidents, warnings, conflicts, now);
    }

    // --- 2. Narrow Timing Incidents (Assigned STAFF_MANAGER / OPS, IN_PROGRESS only) ---

    @Transactional
    TimingIncidentView createTimingIncident(CorePrincipal actor, UUID cruiseId, TimingIncidentCreateRequest body) {
        requireOperationalWrite(actor, cruiseId);
        if (body == null || body.category() == null || body.category().isBlank()) {
            throw error(BAD_REQUEST);
        }
        String category = body.category().trim().toUpperCase();
        if (!List.of("WEATHER", "TECHNICAL_DELAY", "PORT_RESTRICTION", "OPERATIONAL", "OTHER").contains(category)) {
            throw error(BAD_REQUEST);
        }
        boolean delayKnown = Boolean.TRUE.equals(body.delayKnown());
        Integer delayMin = body.reportedDelayMinutes();
        if (delayKnown && (delayMin == null || delayMin < 0)) {
            throw error(BAD_REQUEST);
        }
        if (!delayKnown && delayMin != null) {
            throw error(BAD_REQUEST);
        }
        if (body.cruisePortId() != null) {
            store.one("SELECT id FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", body.cruisePortId(), cruiseId);
        }
        if (body.cruiseLegId() != null) {
            store.one("SELECT id FROM casms_core.cruise_leg WHERE id = ? AND cruise_id = ?", body.cruiseLegId(), cruiseId);
        }
        if (body.clientRequestId() != null) {
            acquireAdvisoryLock("timing-incident:" + body.clientRequestId());
            var existing = store.jdbc.queryForList(
                    "SELECT * FROM casms_core.voyage_timing_incident WHERE client_request_id = ?", body.clientRequestId());
            if (!existing.isEmpty()) {
                var row = existing.getFirst();
                if (!cruiseId.equals(uuid(row, "cruise_id"))) throw error(FORBIDDEN);
                // BE-22 C: Verify payload parity on idempotent retry (reject mismatched reuse with 409)
                boolean samePayload = Objects.equals(body.cruisePortId(), uuid(row, "cruise_port_id"))
                        && Objects.equals(body.cruiseLegId(), uuid(row, "cruise_leg_id"))
                        && category.equals(string(row, "category"))
                        && delayKnown == Boolean.TRUE.equals(row.get("delay_known"))
                        && Objects.equals(delayMin, row.get("reported_delay_minutes") == null ? null : ((Number) row.get("reported_delay_minutes")).intValue())
                        && Objects.equals(optional(body.publicSafeSummary(), 500), string(row, "public_safe_summary"))
                        && Objects.equals(optional(body.internalNote(), 1000), string(row, "internal_note"));
                if (!samePayload) throw error(CONFLICT);
                return toIncidentView(row);
            }
        }
        Instant now = clock.now();
        Instant occurredAt = body.occurredAt() == null ? now : body.occurredAt();
        if (occurredAt.isAfter(now.plus(FUTURE_CLOCK_TOLERANCE))) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.voyage_timing_incident(
                    id, cruise_id, cruise_port_id, cruise_leg_id, category, status,
                    delay_known, reported_delay_minutes, public_safe_summary, internal_note,
                    occurred_at, reported_at, reported_by, client_request_id, revision, updated_at)
                VALUES (?, ?, ?, ?, ?, 'OPEN', ?, ?, ?, ?, ?, ?, ?, ?, 1, ?)
                """, id, cruiseId, body.cruisePortId(), body.cruiseLegId(), category,
                delayKnown, delayMin, optional(body.publicSafeSummary(), 500), optional(body.internalNote(), 1000),
                Timestamp.from(occurredAt), Timestamp.from(now), actor.id(), body.clientRequestId(), Timestamp.from(now));
        return toIncidentView(store.one("SELECT * FROM casms_core.voyage_timing_incident WHERE id = ?", id));
    }

    @Transactional
    TimingIncidentView updateTimingIncident(CorePrincipal actor, UUID cruiseId, UUID incidentId, TimingIncidentPatchRequest body) {
        requireOperationalWrite(actor, cruiseId);
        if (body == null || body.revision() == null) {
            throw error(BAD_REQUEST);
        }
        var row = store.one("SELECT * FROM casms_core.voyage_timing_incident WHERE id = ? AND cruise_id = ? FOR UPDATE",
                incidentId, cruiseId);
        if (integer(row, "revision") != body.revision()) {
            throw error(CONFLICT);
        }
        String nextStatus = body.status() == null || body.status().isBlank()
                ? string(row, "status") : body.status().trim().toUpperCase();
        if (!List.of("OPEN", "MONITORING", "RESOLVED").contains(nextStatus)) {
            throw error(BAD_REQUEST);
        }
        boolean nextDelayKnown = body.delayKnown() != null ? body.delayKnown() : Boolean.TRUE.equals(row.get("delay_known"));
        Integer nextDelayMin = body.delayKnown() != null && !body.delayKnown()
                ? null
                : (body.reportedDelayMinutes() != null ? body.reportedDelayMinutes() : intOrNull(row, "reported_delay_minutes"));
        if (nextDelayKnown && (nextDelayMin == null || nextDelayMin < 0)) {
            throw error(BAD_REQUEST);
        }
        String nextPublic = body.publicSafeSummary() != null ? optional(body.publicSafeSummary(), 500) : string(row, "public_safe_summary");
        String nextInternal = body.internalNote() != null ? optional(body.internalNote(), 1000) : string(row, "internal_note");
        Instant now = clock.now();
        boolean resolving = "RESOLVED".equals(nextStatus) && !"RESOLVED".equals(string(row, "status"));
        Object resolvedAt = resolving ? Timestamp.from(now) : row.get("resolved_at");
        Object resolvedBy = resolving ? actor.id() : row.get("resolved_by");
        int updated = store.jdbc.update("""
                UPDATE casms_core.voyage_timing_incident
                SET status = ?, delay_known = ?, reported_delay_minutes = ?,
                    public_safe_summary = ?, internal_note = ?,
                    resolved_at = ?, resolved_by = ?,
                    revision = revision + 1, updated_at = ?
                WHERE id = ? AND revision = ?
                """, nextStatus, nextDelayKnown, nextDelayMin, nextPublic, nextInternal,
                resolvedAt, resolvedBy, Timestamp.from(now), incidentId, body.revision());
        if (updated == 0) throw error(CONFLICT);
        return toIncidentView(store.one("SELECT * FROM casms_core.voyage_timing_incident WHERE id = ?", incidentId));
    }

    // --- 3. Operational ETD/ETA Preview & Confirmed Commit (Never auto-shifts downstream or mutates activities!) ---

    @Transactional(readOnly = true)
    OperationalEstimatePreviewResponse previewOperationalEstimate(
            CorePrincipal actor, UUID cruiseId, OperationalEstimatePreviewRequest body) {
        authorizeOperationalWritePreview(actor, cruiseId);
        return computeEstimateProjection(cruiseId, body.targetStopId(), body.incidentId(),
                body.estimatedArrivalAt(), body.estimatedDepartureAt(),
                body.delayDeltaMinutes(), body.baseRevision(), body.publicSafeReason(), body.internalNote());
    }

    @Transactional
    OperationalTimelineResponse commitOperationalEstimate(
            CorePrincipal actor, UUID cruiseId, OperationalEstimateCommitRequest body) {
        requireOperationalWrite(actor, cruiseId);
        if (body == null || body.targetStopId() == null) {
            throw error(BAD_REQUEST);
        }
        if (body.clientRequestId() != null) {
            acquireAdvisoryLock("op-est:" + body.clientRequestId());
            var existing = store.jdbc.queryForList("""
                    SELECT cruise_id, cruise_port_id, applied_delta_minutes, estimated_arrival_at,
                           estimated_departure_at, public_safe_reason
                    FROM casms_core.operational_stop_estimate
                    WHERE client_request_id = ?
                    ORDER BY recorded_at ASC
                    """, body.clientRequestId());
            if (!existing.isEmpty()) {
                var first = existing.getFirst();
                if (!cruiseId.equals(uuid(first, "cruise_id"))) throw error(FORBIDDEN);
                // BE-22 C: Verify target stop & core estimate inputs match on idempotent retry
                boolean matchTarget = existing.stream().anyMatch(r -> body.targetStopId().equals(uuid(r, "cruise_port_id")));
                var targetRow = existing.stream().filter(r -> body.targetStopId().equals(uuid(r, "cruise_port_id"))).findFirst().orElse(first);
                boolean sameDelta = body.delayDeltaMinutes() == null
                        || Objects.equals(body.delayDeltaMinutes(), targetRow.get("applied_delta_minutes") == null ? null : ((Number) targetRow.get("applied_delta_minutes")).intValue());
                boolean sameArr = body.estimatedArrivalAt() == null || body.estimatedArrivalAt().equals(instant(targetRow, "estimated_arrival_at"));
                boolean sameDep = body.estimatedDepartureAt() == null || body.estimatedDepartureAt().equals(instant(targetRow, "estimated_departure_at"));
                if (!matchTarget || !sameDelta || !sameArr || !sameDep) throw error(CONFLICT);
                return getOperationalTimeline(actor, cruiseId);
            }
        }

        OperationalEstimatePreviewResponse preview = computeEstimateProjection(
                cruiseId, body.targetStopId(), body.incidentId(),
                body.estimatedArrivalAt(), body.estimatedDepartureAt(),
                body.delayDeltaMinutes(), body.baseRevision(), body.publicSafeReason(), body.internalNote());
        if (!preview.feasible()) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        // Only persist stops explicitly confirmed by staff (default: targetStopId only — never silently shift downstream!)
        Set<UUID> confirmedIds = new LinkedHashSet<>();
        confirmedIds.add(body.targetStopId());
        if (body.confirmStopIds() != null) {
            confirmedIds.addAll(body.confirmStopIds());
        }

        Instant now = clock.now();
        boolean isDelta = body.delayDeltaMinutes() != null;
        for (StopOperationalTimelineView proj : preview.projectedStops()) {
            if (!confirmedIds.contains(proj.stopId())) continue;
            // Lock & verify optimistic baseRevision on target stop when using delta
            var curRows = store.jdbc.queryForList("""
                    SELECT id, estimate_revision FROM casms_core.operational_stop_estimate
                    WHERE cruise_port_id = ? AND is_current = true FOR UPDATE
                    """, proj.stopId());
            int currentRev = curRows.isEmpty() ? 0 : integer(curRows.getFirst(), "estimate_revision");
            if (proj.stopId().equals(body.targetStopId()) && body.baseRevision() != null && body.baseRevision() != currentRev) {
                throw error(CONFLICT);
            }
            if (!curRows.isEmpty()) {
                store.jdbc.update(
                        "UPDATE casms_core.operational_stop_estimate SET is_current = false WHERE id = ?",
                        uuid(curRows.getFirst(), "id"));
            }
            String srcKind = proj.stopId().equals(body.targetStopId())
                    ? (isDelta ? "STAFF_REPORTED_DELTA" : "STAFF_REPORTED_ABSOLUTE")
                    : "DOWNSTREAM_PROJECTION";
            store.jdbc.update("""
                    INSERT INTO casms_core.operational_stop_estimate(
                        id, cruise_id, cruise_port_id, incident_id, estimate_revision, is_current,
                        estimated_arrival_at, estimated_departure_at, source_kind, applied_delta_minutes,
                        base_revision, public_safe_reason, internal_note, client_request_id, recorded_by, recorded_at)
                    VALUES (?, ?, ?, ?, ?, true, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), cruiseId, proj.stopId(), body.incidentId(), currentRev + 1,
                    proj.effectiveArrivalAt() == null ? null : Timestamp.from(proj.effectiveArrivalAt()),
                    proj.effectiveDepartureAt() == null ? null : Timestamp.from(proj.effectiveDepartureAt()),
                    srcKind, isDelta ? body.delayDeltaMinutes() : null, body.baseRevision(),
                    optional(body.publicSafeReason(), 500), optional(body.internalNote(), 1000),
                    body.clientRequestId(), actor.id(), Timestamp.from(now));
        }

        // Recompute & deduplicate fixed-time activity impact warnings (NEVER mutates offering_window!)
        reconcileActivityImpactWarnings(cruiseId, now);
        return getOperationalTimeline(actor, cruiseId);
    }

    // --- 4. Hardened Append-Only Actual Stop Events & Corrections (SC01-F) ---

    @Transactional
    ActualStopEventView recordActualStopEvent(CorePrincipal actor, UUID cruiseId, UUID stopId, ActualStopEventInput body) {
        requireOperationalWrite(actor, cruiseId);
        if (body == null || body.eventType() == null || body.eventType().isBlank()) {
            throw error(BAD_REQUEST);
        }
        String eventType = body.eventType().trim().toUpperCase();
        if (!List.of("ACTUAL_ARRIVAL", "ACTUAL_DISEMBARK", "ACTUAL_RETURN_TO_SHIP", "ACTUAL_DEPARTURE").contains(eventType)) {
            throw error(BAD_REQUEST);
        }
        var stop = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", stopId, cruiseId);
        Instant now = clock.now();
        Instant actualAt = body.actualAt() == null ? now : body.actualAt();
        if (actualAt.isAfter(now.plus(FUTURE_CLOCK_TOLERANCE))) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        if (body.clientEventId() != null) {
            acquireAdvisoryLock("actual-stop:" + body.clientEventId());
            var dup = store.jdbc.queryForList(
                    "SELECT * FROM casms_core.actual_stop_event WHERE client_event_id = ?", body.clientEventId());
            if (!dup.isEmpty()) {
                var row = dup.getFirst();
                if (!cruiseId.equals(uuid(row, "cruise_id")) || !stopId.equals(uuid(row, "cruise_port_id"))) {
                    throw error(FORBIDDEN);
                }
                if (!eventType.equals(string(row, "event_type"))
                        || !actualAt.equals(instant(row, "actual_at"))
                        || !Objects.equals(body.supersedesEventId(), uuid(row, "supersedes_event_id"))
                        || !Objects.equals(optional(body.operationalNote(), 1000), string(row, "operational_note"))
                        || !Objects.equals(optional(body.correctionReason(), 500), string(row, "correction_reason"))) {
                    throw error(CONFLICT);
                }
                return toActualStopEventView(row);
            }
        }

        // Check existing canonical event of same type at this stop (duplicate vs explicit correction)
        var existingCanon = store.jdbc.queryForList("""
                SELECT * FROM casms_core.actual_stop_event
                WHERE cruise_port_id = ? AND event_type = ? AND is_canonical = true
                FOR UPDATE
                """, stopId, eventType);

        int nextVersion = 1;
        UUID supersedesId = body.supersedesEventId();
        String correctionReason = optional(body.correctionReason(), 500);
        if (!existingCanon.isEmpty()) {
            var prev = existingCanon.getFirst();
            UUID prevId = uuid(prev, "id");
            if (supersedesId == null || !supersedesId.equals(prevId) || correctionReason == null) {
                throw error(CONFLICT); // Duplicate without explicit correction reference + reason!
            }
            nextVersion = integer(prev, "event_version") + 1;
            store.jdbc.update("UPDATE casms_core.actual_stop_event SET is_canonical = false WHERE id = ?", prevId);
        } else if (supersedesId != null) {
            throw error(CONFLICT);
        }

        // BE-22 D + UI-V1 BE-03 + R01: Enforce stop-type sequence & chronological ordering across stops & within stop:
        // - Departure port (seq == 1): ACTUAL_DEPARTURE does NOT require ACTUAL_ARRIVAL.
        // - Intermediate port (1 < seq < maxSeq): ACTUAL_ARRIVAL required before DISEMBARK/RETURN/DEPARTURE;
        //   if no passengers disembark (effDis == null), ARRIVAL -> DEPARTURE is valid;
        //   if ACTUAL_DISEMBARK was recorded, ACTUAL_RETURN_TO_SHIP is required before normal ACTUAL_DEPARTURE.
        // - Final port (seq == maxSeq && maxSeq > 1): ACTUAL_DEPARTURE is not allowed (voyage ends on arrival);
        //   ACTUAL_ARRIVAL required before DISEMBARK/RETURN.
        // - Historical corrections (supersedesId != null) preserve append-only auditability on legacy records.
        // - Chronological invariant: prevStop.ACTUAL_DEPARTURE <= ACTUAL_ARRIVAL <= ACTUAL_DISEMBARK < ACTUAL_RETURN_TO_SHIP <= ACTUAL_DEPARTURE <= nextStop.ACTUAL_ARRIVAL
        int stopSeq = integer(stop, "seq");
        Integer maxSeqVal = store.jdbc.queryForObject(
                "SELECT MAX(seq) FROM casms_core.cruise_port WHERE cruise_id = ?", Integer.class, cruiseId);
        int maxSeq = maxSeqVal == null ? stopSeq : maxSeqVal;
        var arrRow = "ACTUAL_ARRIVAL".equals(eventType) ? null : findCanonicalActual(stopId, "ACTUAL_ARRIVAL");
        var disRow = "ACTUAL_DISEMBARK".equals(eventType) ? null : findCanonicalActual(stopId, "ACTUAL_DISEMBARK");
        var retRow = "ACTUAL_RETURN_TO_SHIP".equals(eventType) ? null : findCanonicalActual(stopId, "ACTUAL_RETURN_TO_SHIP");
        var depRow = "ACTUAL_DEPARTURE".equals(eventType) ? null : findCanonicalActual(stopId, "ACTUAL_DEPARTURE");
        Instant effArr = "ACTUAL_ARRIVAL".equals(eventType) ? actualAt : (arrRow == null ? null : instant(arrRow, "actual_at"));
        Instant effDis = "ACTUAL_DISEMBARK".equals(eventType) ? actualAt : (disRow == null ? null : instant(disRow, "actual_at"));
        Instant effRet = "ACTUAL_RETURN_TO_SHIP".equals(eventType) ? actualAt : (retRow == null ? null : instant(retRow, "actual_at"));
        Instant effDep = "ACTUAL_DEPARTURE".equals(eventType) ? actualAt : (depRow == null ? null : instant(depRow, "actual_at"));

        if ("ACTUAL_DEPARTURE".equals(eventType) && maxSeq > 1 && stopSeq == maxSeq) {
            throw error(UNPROCESSABLE_ENTITY, "FINAL_PORT_DEPARTURE_NOT_ALLOWED", "eventType",
                    "Cannot record ACTUAL_DEPARTURE at the final port of a voyage.");
        }
        if (stopSeq > 1 && supersedesId == null && ("ACTUAL_DISEMBARK".equals(eventType)
                || "ACTUAL_RETURN_TO_SHIP".equals(eventType)
                || "ACTUAL_DEPARTURE".equals(eventType)) && effArr == null) {
            throw error(UNPROCESSABLE_ENTITY, "ACTUAL_ARRIVAL_REQUIRED", "eventType",
                    "ACTUAL_ARRIVAL must be recorded at this port before " + eventType + ".");
        }
        if ("ACTUAL_RETURN_TO_SHIP".equals(eventType) && supersedesId == null && effDis == null) {
            throw error(UNPROCESSABLE_ENTITY, "ACTUAL_DISEMBARK_REQUIRED", "eventType",
                    "ACTUAL_DISEMBARK must be recorded before ACTUAL_RETURN_TO_SHIP.");
        }
        if ("ACTUAL_DEPARTURE".equals(eventType) && supersedesId == null && effDis != null && effRet == null) {
            throw error(UNPROCESSABLE_ENTITY, "ACTUAL_RETURN_TO_SHIP_REQUIRED", "eventType",
                    "ACTUAL_RETURN_TO_SHIP must be recorded after ACTUAL_DISEMBARK before ACTUAL_DEPARTURE.");
        }

        if (effArr != null && effDis != null && effDis.isBefore(effArr)) throw error(UNPROCESSABLE_ENTITY);
        if (effDis != null && effRet != null && !effRet.isAfter(effDis)) throw error(UNPROCESSABLE_ENTITY);
        if (effRet != null && effDep != null && effDep.isBefore(effRet)) throw error(UNPROCESSABLE_ENTITY);
        if (effArr != null && effDep != null && effDep.isBefore(effArr)) throw error(UNPROCESSABLE_ENTITY);
        if (effArr != null && effRet != null && effRet.isBefore(effArr)) throw error(UNPROCESSABLE_ENTITY);
        if (effDis != null && effDep != null && effDep.isBefore(effDis)) throw error(UNPROCESSABLE_ENTITY);

        if ("ACTUAL_ARRIVAL".equals(eventType) && stopSeq > 1) {
            var prevStop = store.jdbc.queryForList(
                    "SELECT id FROM casms_core.cruise_port WHERE cruise_id = ? AND seq = ?", cruiseId, stopSeq - 1);
            if (!prevStop.isEmpty()) {
                UUID prevStopId = uuid(prevStop.getFirst(), "id");
                var prevDep = findCanonicalActual(prevStopId, "ACTUAL_DEPARTURE");
                if (prevDep != null && actualAt.isBefore(instant(prevDep, "actual_at"))) {
                    throw error(UNPROCESSABLE_ENTITY);
                }
                var prevArr = findCanonicalActual(prevStopId, "ACTUAL_ARRIVAL");
                if (prevArr != null && actualAt.isBefore(instant(prevArr, "actual_at"))) {
                    throw error(UNPROCESSABLE_ENTITY);
                }
            }
        }
        if ("ACTUAL_DEPARTURE".equals(eventType)) {
            var nextStop = store.jdbc.queryForList(
                    "SELECT id FROM casms_core.cruise_port WHERE cruise_id = ? AND seq = ?", cruiseId, stopSeq + 1);
            if (!nextStop.isEmpty()) {
                var nextArr = findCanonicalActual(uuid(nextStop.getFirst(), "id"), "ACTUAL_ARRIVAL");
                if (nextArr != null && actualAt.isAfter(instant(nextArr, "actual_at"))) {
                    throw error(UNPROCESSABLE_ENTITY);
                }
            }
        }

        // Flag physical max-speed discrepancy without suppressing factual history!
        boolean exceedsMaxSpeed = false;
        String discrepancyNote = null;
        if ("ACTUAL_ARRIVAL".equals(eventType) && stopSeq > 1) {
            var incomingLeg = store.jdbc.queryForList("""
                    SELECT cl.from_stop_id, cl.distance_nautical_miles_snapshot, cl.ship_max_speed_knots_snapshot,
                           r.distance_nautical_miles, s.max_speed_knots
                    FROM casms_core.cruise_leg cl
                    JOIN casms_core.cruise c ON c.id = cl.cruise_id
                    JOIN casms_core.ship s ON s.id = c.ship_id
                    LEFT JOIN casms_core.route_leg_version r ON r.id = cl.route_leg_version_id
                    WHERE cl.cruise_id = ? AND cl.to_stop_id = ?
                    """, cruiseId, stopId);
            if (!incomingLeg.isEmpty()) {
                var lg = incomingLeg.getFirst();
                var prevDep = findCanonicalActual(uuid(lg, "from_stop_id"), "ACTUAL_DEPARTURE");
                BigDecimal dist = (BigDecimal) (lg.get("distance_nautical_miles_snapshot") != null
                        ? lg.get("distance_nautical_miles_snapshot") : lg.get("distance_nautical_miles"));
                BigDecimal vmax = (BigDecimal) (lg.get("ship_max_speed_knots_snapshot") != null
                        ? lg.get("ship_max_speed_knots_snapshot") : lg.get("max_speed_knots"));
                if (prevDep != null && dist != null && vmax != null
                        && dist.compareTo(BigDecimal.ZERO) > 0 && vmax.compareTo(BigDecimal.ZERO) > 0) {
                    long sec = Duration.between(instant(prevDep, "actual_at"), actualAt).toSeconds();
                    BigDecimal dTimes3600 = dist.multiply(BigDecimal.valueOf(3600L));
                    BigDecimal vmaxSec = vmax.multiply(BigDecimal.valueOf(Math.max(0L, sec)));
                    if (sec <= 0 || dTimes3600.compareTo(vmaxSec) > 0) {
                        exceedsMaxSpeed = true;
                        discrepancyNote = "Sự kiện thực tế ghi nhận thời gian chặng ngắn hơn giới hạn tốc độ tối đa (" + vmax + " kn); đã đánh dấu để bộ phận điều hành kiểm chứng, không chặn lưu lịch sử thực tế.";
                    }
                }
            }
        }

        boolean deviates = ("ACTUAL_ARRIVAL".equals(eventType) && actualAt.isAfter(instant(stop, "arrival_at")))
                || ("ACTUAL_DEPARTURE".equals(eventType) && actualAt.isAfter(instant(stop, "departure_at")));
        String note = optional(body.operationalNote(), 1000);

        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.actual_stop_event(
                    id, cruise_id, cruise_port_id, event_type, actual_at, deviates_from_plan,
                    operational_note, recorded_by, recorded_at,
                    client_event_id, supersedes_event_id, correction_reason,
                    event_version, is_canonical, exceeds_max_speed_flag, discrepancy_note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true, ?, ?)
                """, id, cruiseId, stopId, eventType, Timestamp.from(actualAt), deviates,
                note, actor.id(), Timestamp.from(now),
                body.clientEventId(), supersedesId, correctionReason,
                nextVersion, exceedsMaxSpeed, discrepancyNote);

        // Recompute & deduplicate fixed-time activity impact warnings (NEVER mutates offering_window!)
        reconcileActivityImpactWarnings(cruiseId, now);
        return toActualStopEventView(store.one("SELECT * FROM casms_core.actual_stop_event WHERE id = ?", id));
    }

    // --- Internal Projection & Strict Activity-Impact Engine ---

    private OperationalEstimatePreviewResponse computeEstimateProjection(
            UUID cruiseId, UUID targetStopId, UUID incidentId,
            Instant explicitArr, Instant explicitDep,
            Integer delayDeltaMinutes, Integer baseRevision,
            String publicSafeReason, String internalNote) {
        if (targetStopId == null) throw error(BAD_REQUEST);
        boolean hasAbsolute = explicitArr != null || explicitDep != null;
        boolean hasDelta = delayDeltaMinutes != null;
        if (hasAbsolute == hasDelta) {
            // Must provide EITHER absolute revised timestamp OR additive delta (never both, never neither!)
            throw error(BAD_REQUEST);
        }
        if (hasDelta && baseRevision == null) {
            throw error(BAD_REQUEST);
        }
        if (incidentId != null) {
            store.one("SELECT id FROM casms_core.voyage_timing_incident WHERE id = ? AND cruise_id = ?", incidentId, cruiseId);
        }

        var cruise = store.one("SELECT id, ship_id, departure_at, return_at FROM casms_core.cruise WHERE id = ?", cruiseId);
        UUID shipId = uuid(cruise, "ship_id");
        var shipRow = store.one("SELECT max_speed_knots, max_speed_source, cruising_speed_knots FROM casms_core.ship WHERE id = ?", shipId);
        BigDecimal vmax = (BigDecimal) shipRow.get("max_speed_knots");
        BigDecimal vref = (BigDecimal) shipRow.get("cruising_speed_knots");

        Instant now = clock.now();
        List<StopOperationalTimelineView> currentStops = buildOperationalStopViews(cruiseId, now);
        int targetIdx = -1;
        for (int i = 0; i < currentStops.size(); i++) {
            if (currentStops.get(i).stopId().equals(targetStopId)) {
                targetIdx = i;
                break;
            }
        }
        if (targetIdx < 0) throw error(NOT_FOUND);

        StopOperationalTimelineView target = currentStops.get(targetIdx);
        int currentRev = target.currentEstimate() == null ? 0 : target.currentEstimate().estimateRevision();
        if (baseRevision != null && baseRevision != currentRev) {
            throw error(CONFLICT);
        }

        Instant newArr;
        Instant newDep;
        if (hasAbsolute) {
            newArr = explicitArr != null ? explicitArr : target.effectiveArrivalAt();
            newDep = explicitDep != null ? explicitDep : target.effectiveDepartureAt();
        } else {
            // Additive delta applied to current effective timestamp (never double-counted on retry due to baseRevision + clientRequestId!)
            Duration d = Duration.ofMinutes(delayDeltaMinutes);
            newArr = target.actual().actualArrivalAt() != null
                    ? target.actual().actualArrivalAt()
                    : target.effectiveArrivalAt().plus(d);
            newDep = target.actual().actualDepartureAt() != null
                    ? target.actual().actualDepartureAt()
                    : target.effectiveDepartureAt().plus(d);
        }

        List<DownstreamConflictFlag> conflicts = new ArrayList<>();
        boolean feasible = true;
        if (newDep.isBefore(newArr)) {
            feasible = false;
            conflicts.add(new DownstreamConflictFlag("INVALID_STOP_CHRONOLOGY", "BLOCKER", targetStopId,
                    "Giờ rời cảng dự kiến không được sớm hơn giờ đến cảng."));
        }

        // Validate incoming leg max-speed constraint for future projected arrival (never force impossible speeding!)
        if (targetIdx > 0 && target.actual().actualArrivalAt() == null) {
            StopOperationalTimelineView prev = currentStops.get(targetIdx - 1);
            Instant prevEffectiveDep = prev.effectiveDepartureAt();
            var legRows = store.jdbc.queryForList("""
                    SELECT cl.distance_nautical_miles_snapshot, r.distance_nautical_miles,
                           r.planning_buffer_minutes, r.buffer_classification
                    FROM casms_core.cruise_leg cl
                    LEFT JOIN casms_core.route_leg_version r ON r.id = cl.route_leg_version_id
                    WHERE cl.cruise_id = ? AND cl.from_stop_id = ? AND cl.to_stop_id = ?
                    """, cruiseId, prev.stopId(), target.stopId());
            if (!legRows.isEmpty() && vmax != null && vmax.compareTo(BigDecimal.ZERO) > 0) {
                var lg = legRows.getFirst();
                BigDecimal dist = (BigDecimal) (lg.get("distance_nautical_miles_snapshot") != null
                        ? lg.get("distance_nautical_miles_snapshot") : lg.get("distance_nautical_miles"));
                if (dist != null && dist.compareTo(BigDecimal.ZERO) > 0) {
                    long sec = Duration.between(prevEffectiveDep, newArr).toSeconds();
                    BigDecimal dTimes3600 = dist.multiply(BigDecimal.valueOf(3600L));
                    BigDecimal vmaxSec = vmax.multiply(BigDecimal.valueOf(Math.max(0L, sec)));
                    if (sec <= 0 || dTimes3600.compareTo(vmaxSec) > 0) {
                        feasible = false;
                        conflicts.add(new DownstreamConflictFlag("LEG_MAX_SPEED_EXCEEDED", "BLOCKER", targetStopId,
                                "Giờ đến dự kiến yêu cầu tốc độ vượt tốc độ tối đa đã xác minh (" + vmax + " kn)."));
                    }
                }
            }
        }

        // Build projected stop list (downstream projection from effective departure + non-overlapping sailing/reserve)
        List<StopOperationalTimelineView> projected = new ArrayList<>();
        for (int i = 0; i < currentStops.size(); i++) {
            StopOperationalTimelineView s = currentStops.get(i);
            if (i < targetIdx) {
                projected.add(s);
            } else if (i == targetIdx) {
                int delayMin = (int) Duration.between(s.plannedArrivalAt(), newArr).toMinutes();
                projected.add(new StopOperationalTimelineView(
                        s.stopId(), s.seq(), s.portId(), s.portCode(), s.portName(),
                        s.plannedArrivalAt(), s.plannedDepartureAt(), s.earliestDisembarkAt(), s.allAboardDeadlineAt(),
                        s.currentEstimate(), s.actual(), newArr, newDep,
                        delayMin > 0 ? "DELAYED_ESTIMATE" : "ON_SCHEDULE", delayMin));
            } else {
                // Downstream projection uses previous stop's effective departure + leg reference duration (no double count)
                StopOperationalTimelineView prevProj = projected.get(i - 1);
                Instant projArr = s.effectiveArrivalAt();
                Instant projDep = s.effectiveDepartureAt();
                if (s.actual().actualArrivalAt() == null) {
                    long plannedLegMin = Duration.between(currentStops.get(i - 1).plannedDepartureAt(), s.plannedArrivalAt()).toMinutes();
                    long legMin = computeLegProjectionMinutes(cruiseId, prevProj.stopId(), s.stopId(), vref, vmax, plannedLegMin);
                    Instant candidateArr = prevProj.effectiveDepartureAt().plusSeconds(legMin * 60L);
                    if (candidateArr.isAfter(projArr)) {
                        long shiftMin = Duration.between(projArr, candidateArr).toMinutes();
                        projArr = candidateArr;
                        projDep = projDep.plusSeconds(shiftMin * 60L);
                    }
                }
                int delayMin = (int) Duration.between(s.plannedArrivalAt(), projArr).toMinutes();
                projected.add(new StopOperationalTimelineView(
                        s.stopId(), s.seq(), s.portId(), s.portCode(), s.portName(),
                        s.plannedArrivalAt(), s.plannedDepartureAt(), s.earliestDisembarkAt(), s.allAboardDeadlineAt(),
                        s.currentEstimate(), s.actual(), projArr, projDep,
                        delayMin > 0 ? "DELAYED_ESTIMATE" : "ON_SCHEDULE", delayMin));
            }
        }

        conflicts.addAll(evaluateDownstreamConflicts(cruiseId, shipId, instant(cruise, "return_at"), projected));
        List<ActivityImpactWarningView> projectedImpacts = computeActivityImpacts(cruiseId, projected, now);

        return new OperationalEstimatePreviewResponse(
                cruiseId, targetStopId, feasible, projected, projectedImpacts, conflicts,
                "Bản xem trước chỉ đọc: Kế hoạch đã duyệt và khung giờ mọi hoạt động giữ nguyên 100%, chỉ cập nhật các cảng được nhân sự xác nhận.");
    }

    private long computeLegProjectionMinutes(UUID cruiseId, UUID fromStopId, UUID toStopId,
                                             BigDecimal vref, BigDecimal vmax, long fallbackMinutes) {
        var rows = store.jdbc.queryForList("""
                SELECT cl.distance_nautical_miles_snapshot, r.distance_nautical_miles,
                       r.confirmed_travel_minutes, r.planning_buffer_minutes,
                       r.buffer_classification, r.optional_reserve_minutes
                FROM casms_core.cruise_leg cl
                LEFT JOIN casms_core.route_leg_version r ON r.id = cl.route_leg_version_id
                WHERE cl.cruise_id = ? AND cl.from_stop_id = ? AND cl.to_stop_id = ?
                """, cruiseId, fromStopId, toStopId);
        if (rows.isEmpty()) return Math.max(1L, fallbackMinutes);
        var r = rows.getFirst();
        BigDecimal dist = (BigDecimal) (r.get("distance_nautical_miles_snapshot") != null
                ? r.get("distance_nautical_miles_snapshot") : r.get("distance_nautical_miles"));
        int buf = r.get("planning_buffer_minutes") == null ? 0 : integer(r, "planning_buffer_minutes");
        String bufClass = string(r, "buffer_classification");
        int optRes = r.get("optional_reserve_minutes") == null ? 0 : integer(r, "optional_reserve_minutes");
        int mandBuf = "OPTIONAL".equalsIgnoreCase(bufClass) ? 0 : buf;
        int effOpt = ("OPTIONAL".equalsIgnoreCase(bufClass) ? buf : 0) + optRes;
        if (dist != null && dist.compareTo(BigDecimal.ZERO) > 0 && vref != null && vref.compareTo(BigDecimal.ZERO) > 0) {
            long normalMin = dist.multiply(BigDecimal.valueOf(60L))
                    .divide(vref, 0, java.math.RoundingMode.CEILING).longValueExact();
            return normalMin + mandBuf + effOpt;
        }
        return Math.max(1L, fallbackMinutes);
    }

    private void reconcileActivityImpactWarnings(UUID cruiseId, Instant now) {
        List<StopOperationalTimelineView> stops = buildOperationalStopViews(cruiseId, now);
        List<ActivityImpactWarningView> computed = computeActivityImpacts(cruiseId, stops, now);

        Set<String> activeKeys = new LinkedHashSet<>();
        for (ActivityImpactWarningView w : computed) {
            String key = w.offeringWindowId() + "|" + w.conflictCode();
            activeKeys.add(key);
            String hash = sha256Hex(w.offeringWindowId() + "|" + w.conflictCode() + "|"
                    + w.effectiveStopArrivalAt() + "|" + w.effectiveStopDepartureAt() + "|"
                    + w.fixedActivityStartsAt() + "|" + w.fixedActivityEndsAt());
            var existing = store.jdbc.queryForList("""
                    SELECT id, material_hash FROM casms_core.operational_activity_impact_warning
                    WHERE offering_window_id = ? AND conflict_code = ? AND status = 'ACTIVE'
                    """, w.offeringWindowId(), w.conflictCode());
            if (existing.isEmpty()) {
                store.jdbc.update("""
                        INSERT INTO casms_core.operational_activity_impact_warning(
                            id, cruise_id, cruise_port_id, offering_window_id, cruise_offering_id,
                            conflict_code, severity, material_hash, status,
                            effective_stop_arrival_at, effective_stop_departure_at,
                            fixed_activity_starts_at, fixed_activity_ends_at, summary, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?, ?, ?)
                        """, UUID.randomUUID(), cruiseId, w.cruisePortId(), w.offeringWindowId(), w.cruiseOfferingId(),
                        w.conflictCode(), w.severity(), hash,
                        w.effectiveStopArrivalAt() == null ? null : Timestamp.from(w.effectiveStopArrivalAt()),
                        w.effectiveStopDepartureAt() == null ? null : Timestamp.from(w.effectiveStopDepartureAt()),
                        Timestamp.from(w.fixedActivityStartsAt()), Timestamp.from(w.fixedActivityEndsAt()),
                        w.summary(), Timestamp.from(now), Timestamp.from(now));
            } else if (!hash.equals(string(existing.getFirst(), "material_hash"))) {
                store.jdbc.update("""
                        UPDATE casms_core.operational_activity_impact_warning
                        SET material_hash = ?, effective_stop_arrival_at = ?, effective_stop_departure_at = ?,
                            summary = ?, updated_at = ?
                        WHERE id = ?
                        """, hash,
                        w.effectiveStopArrivalAt() == null ? null : Timestamp.from(w.effectiveStopArrivalAt()),
                        w.effectiveStopDepartureAt() == null ? null : Timestamp.from(w.effectiveStopDepartureAt()),
                        w.summary(), Timestamp.from(now), uuid(existing.getFirst(), "id"));
            }
        }

        // Clear any previously ACTIVE warnings that are no longer impacted (zero activity mutation!)
        var currentActive = store.jdbc.queryForList("""
                SELECT id, offering_window_id, conflict_code
                FROM casms_core.operational_activity_impact_warning
                WHERE cruise_id = ? AND status = 'ACTIVE'
                """, cruiseId);
        for (var row : currentActive) {
            String key = uuid(row, "offering_window_id") + "|" + string(row, "conflict_code");
            if (!activeKeys.contains(key)) {
                store.jdbc.update("""
                        UPDATE casms_core.operational_activity_impact_warning
                        SET status = 'CLEARED', cleared_at = ?, updated_at = ?
                        WHERE id = ?
                        """, Timestamp.from(now), Timestamp.from(now), uuid(row, "id"));
            }
        }
    }

    private List<ActivityImpactWarningView> computeActivityImpacts(
            UUID cruiseId, List<StopOperationalTimelineView> stops, Instant now) {
        Map<UUID, StopOperationalTimelineView> byStopId = new LinkedHashMap<>();
        for (var s : stops) byStopId.put(s.stopId(), s);

        var windows = store.jdbc.queryForList("""
                SELECT ow.id AS window_id, ow.cruise_offering_id, ow.cruise_port_id,
                       ow.starts_at, ow.ends_at, co.offering_name, o.location_type
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE ow.cruise_id = ? AND ow.cruise_port_id IS NOT NULL
                ORDER BY ow.starts_at ASC
                """, cruiseId);

        List<ActivityImpactWarningView> out = new ArrayList<>();
        for (var w : windows) {
            UUID stopId = uuid(w, "cruise_port_id");
            StopOperationalTimelineView s = byStopId.get(stopId);
            if (s == null) continue;
            Instant actStart = instant(w, "starts_at");
            Instant actEnd = instant(w, "ends_at");
            Instant effArr = s.effectiveArrivalAt();
            Instant effDep = s.effectiveDepartureAt();
            if (effArr != null && effArr.isAfter(actStart)) {
                long lateMin = Duration.between(actStart, effArr).toMinutes();
                out.add(new ActivityImpactWarningView(
                        null, cruiseId, stopId, uuid(w, "window_id"), uuid(w, "cruise_offering_id"),
                        string(w, "offering_name"), string(w, "location_type"),
                        "ACTIVITY_START_BEFORE_EFFECTIVE_ARRIVAL", "HIGH", "ACTIVE",
                        effArr, effDep, actStart, actEnd,
                        "Tàu đến cảng " + s.portCode() + " muộn " + lateMin + " phút so với giờ bắt đầu cố định của hoạt động \""
                                + string(w, "offering_name") + "\". Khung giờ hoạt động giữ nguyên; cần ASM/Staff Manager phối hợp xử lý.",
                        now));
            }
            if (effDep != null && effDep.isBefore(actEnd)) {
                long shortMin = Duration.between(effDep, actEnd).toMinutes();
                out.add(new ActivityImpactWarningView(
                        null, cruiseId, stopId, uuid(w, "window_id"), uuid(w, "cruise_offering_id"),
                        string(w, "offering_name"), string(w, "location_type"),
                        "ACTIVITY_END_AFTER_EFFECTIVE_DEPARTURE", "HIGH", "ACTIVE",
                        effArr, effDep, actStart, actEnd,
                        "Tàu rời cảng " + s.portCode() + " sớm hơn " + shortMin + " phút so với giờ kết thúc cố định của hoạt động \""
                                + string(w, "offering_name") + "\". Khung giờ hoạt động giữ nguyên.",
                        now));
            }
        }
        return out;
    }

    private List<DownstreamConflictFlag> evaluateDownstreamConflicts(
            UUID cruiseId, UUID shipId, Instant approvedReturnAt, List<StopOperationalTimelineView> stops) {
        List<DownstreamConflictFlag> flags = new ArrayList<>();
        if (stops.isEmpty()) return flags;
        StopOperationalTimelineView last = stops.getLast();
        Instant effectiveReturn = last.effectiveDepartureAt() != null ? last.effectiveDepartureAt() : last.effectiveArrivalAt();
        if (effectiveReturn != null && approvedReturnAt != null && effectiveReturn.isAfter(approvedReturnAt)) {
            long overMin = Duration.between(approvedReturnAt, effectiveReturn).toMinutes();
            flags.add(new DownstreamConflictFlag("RETURN_BOUNDARY_EXCEEDED", "HIGH", cruiseId,
                    "Dự kiến kết thúc chuyến vượt mốc kết thúc đã duyệt " + overMin + " phút — cần chuyển bộ phận điều hành xem xét."));
            var nextCruises = store.jdbc.queryForList("""
                    SELECT id, code, departure_at FROM casms_core.cruise
                    WHERE ship_id = ? AND id <> ? AND status IN ('APPROVED', 'IN_PROGRESS')
                      AND departure_at < ? AND return_at > ?
                    """, shipId, cruiseId, Timestamp.from(effectiveReturn), Timestamp.from(approvedReturnAt));
            for (var nc : nextCruises) {
                flags.add(new DownstreamConflictFlag("NEXT_VOYAGE_TURNAROUND_CONFLICT", "HIGH", uuid(nc, "id"),
                        "Nguy cơ trùng khung khởi hành chuyến kế tiếp " + string(nc, "code") + " — cần bộ phận điều hành điều phối."));
            }
        }
        return flags;
    }

    private List<StopOperationalTimelineView> buildOperationalStopViews(UUID cruiseId, Instant now) {
        var stops = store.jdbc.queryForList("""
                SELECT cp.id, cp.seq, cp.port_id, p.code AS port_code, p.name AS port_name,
                       cp.arrival_at, cp.departure_at, cp.earliest_disembark_at, cp.all_aboard_deadline_at
                FROM casms_core.cruise_port cp
                JOIN casms_core.port p ON p.id = cp.port_id
                WHERE cp.cruise_id = ?
                ORDER BY cp.seq ASC
                """, cruiseId);

        Map<UUID, Map<String, Object>> estByStop = new LinkedHashMap<>();
        for (var e : store.jdbc.queryForList("""
                SELECT * FROM casms_core.operational_stop_estimate
                WHERE cruise_id = ? AND is_current = true
                """, cruiseId)) {
            estByStop.put(uuid(e, "cruise_port_id"), e);
        }

        Map<UUID, Map<String, Map<String, Object>>> actualByStop = new LinkedHashMap<>();
        for (var a : store.jdbc.queryForList("""
                SELECT * FROM casms_core.actual_stop_event
                WHERE cruise_id = ? AND is_canonical = true
                ORDER BY actual_at ASC
                """, cruiseId)) {
            actualByStop.computeIfAbsent(uuid(a, "cruise_port_id"), k -> new LinkedHashMap<>())
                    .put(string(a, "event_type"), a);
        }

        List<StopOperationalTimelineView> out = new ArrayList<>();
        for (var s : stops) {
            UUID stopId = uuid(s, "id");
            Instant plannedArr = instant(s, "arrival_at");
            Instant plannedDep = instant(s, "departure_at");
            var estRow = estByStop.get(stopId);
            var actMap = actualByStop.getOrDefault(stopId, Map.of());
            var actArrRow = actMap.get("ACTUAL_ARRIVAL");
            var actDepRow = actMap.get("ACTUAL_DEPARTURE");
            var actDisRow = actMap.get("ACTUAL_DISEMBARK");
            var actRetRow = actMap.get("ACTUAL_RETURN_TO_SHIP");

            Instant estArr = estRow == null ? null : instantOrNull(estRow, "estimated_arrival_at");
            Instant estDep = estRow == null ? null : instantOrNull(estRow, "estimated_departure_at");
            Instant actArr = actArrRow == null ? null : instant(actArrRow, "actual_at");
            Instant actDep = actDepRow == null ? null : instant(actDepRow, "actual_at");

            boolean overdue = estRow != null
                    && ((actArr == null && estArr != null && now.isAfter(estArr.plus(Duration.ofMinutes(15))))
                        || (actDep == null && estDep != null && now.isAfter(estDep.plus(Duration.ofMinutes(15)))));

            StopEstimateLayer estLayer = estRow == null ? null : new StopEstimateLayer(
                    uuid(estRow, "id"), integer(estRow, "estimate_revision"), estArr, estDep,
                    string(estRow, "source_kind"), intOrNull(estRow, "applied_delta_minutes"),
                    intOrNull(estRow, "base_revision"), uuid(estRow, "incident_id"),
                    string(estRow, "public_safe_reason"), string(estRow, "internal_note"),
                    uuid(estRow, "recorded_by"), instant(estRow, "recorded_at"), overdue);

            StopActualLayer actLayer = new StopActualLayer(
                    actArrRow == null ? null : uuid(actArrRow, "id"), actArr,
                    actArrRow == null ? null : integer(actArrRow, "event_version"),
                    actArrRow != null && Boolean.TRUE.equals(actArrRow.get("deviates_from_plan")),
                    actArrRow != null && Boolean.TRUE.equals(actArrRow.get("exceeds_max_speed_flag")),
                    actArrRow == null ? null : string(actArrRow, "discrepancy_note"),
                    actDepRow == null ? null : uuid(actDepRow, "id"), actDep,
                    actDepRow == null ? null : integer(actDepRow, "event_version"),
                    actDepRow != null && Boolean.TRUE.equals(actDepRow.get("deviates_from_plan")),
                    actDisRow == null ? null : instant(actDisRow, "actual_at"),
                    actRetRow == null ? null : instant(actRetRow, "actual_at"));

            Instant effArr = actArr != null ? actArr : (estArr != null ? estArr : plannedArr);
            Instant effDep = actDep != null ? actDep : (estDep != null ? estDep : plannedDep);
            int delayMin = (int) Duration.between(plannedArr, effArr).toMinutes();
            String timingStatus;
            if (actArr != null || actDep != null) {
                timingStatus = delayMin > 0 ? "ACTUAL_DELAYED" : "ACTUAL_RECORDED";
            } else if (estRow != null && delayMin > 0) {
                timingStatus = "DELAYED_ESTIMATE";
            } else {
                timingStatus = "ON_SCHEDULE";
            }

            out.add(new StopOperationalTimelineView(
                    stopId, integer(s, "seq"), uuid(s, "port_id"), string(s, "port_code"), string(s, "port_name"),
                    plannedArr, plannedDep, instantOrNull(s, "earliest_disembark_at"), instantOrNull(s, "all_aboard_deadline_at"),
                    estLayer, actLayer, effArr, effDep, timingStatus, delayMin));
        }
        return out;
    }

    private List<TimingIncidentView> listIncidentsInternal(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT * FROM casms_core.voyage_timing_incident
                WHERE cruise_id = ? ORDER BY reported_at DESC
                """, cruiseId).stream().map(this::toIncidentView).toList();
    }

    private List<ActivityImpactWarningView> listActivityImpactWarningsInternal(UUID cruiseId) {
        return store.jdbc.queryForList("""
                SELECT w.*, co.offering_name, o.location_type
                FROM casms_core.operational_activity_impact_warning w
                JOIN casms_core.cruise_offering co ON co.id = w.cruise_offering_id
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE w.cruise_id = ?
                ORDER BY w.status ASC, w.updated_at DESC
                """, cruiseId).stream().map(r -> new ActivityImpactWarningView(
                uuid(r, "id"), uuid(r, "cruise_id"), uuid(r, "cruise_port_id"),
                uuid(r, "offering_window_id"), uuid(r, "cruise_offering_id"),
                string(r, "offering_name"), string(r, "location_type"),
                string(r, "conflict_code"), string(r, "severity"), string(r, "status"),
                instantOrNull(r, "effective_stop_arrival_at"), instantOrNull(r, "effective_stop_departure_at"),
                instant(r, "fixed_activity_starts_at"), instant(r, "fixed_activity_ends_at"),
                string(r, "summary"), instant(r, "updated_at"))).toList();
    }

    private Map<String, Object> findCanonicalActual(UUID stopId, String eventType) {
        var rows = store.jdbc.queryForList("""
                SELECT * FROM casms_core.actual_stop_event
                WHERE cruise_port_id = ? AND event_type = ? AND is_canonical = true
                """, stopId, eventType);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void authorizeOperationalRead(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER, CRUISE_MANAGER);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == CRUISE_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }
    }

    private void authorizeOperationalWritePreview(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, STAFF_MANAGER);
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ?", cruiseId);
        requireAssignedRole(actor.id(), cruiseId, "STAFF_MANAGER");
        if (!"IN_PROGRESS".equals(string(cruise, "status")) || offlineSync.isCruiseSyncClosed(cruiseId)) {
            throw error(CONFLICT);
        }
    }

    private void requireOperationalWrite(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, STAFF_MANAGER);
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        requireAssignedRole(actor.id(), cruiseId, "STAFF_MANAGER");
        if (!"IN_PROGRESS".equals(string(cruise, "status")) || offlineSync.isCruiseSyncClosed(cruiseId)) {
            throw error(CONFLICT);
        }
    }

    private void requireAssignedRole(UUID userId, UUID cruiseId, String assignmentType) {
        Boolean assigned = store.jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM casms_core.cruise_manager
                    WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = ? AND active = true
                )
                """, Boolean.class, cruiseId, userId, assignmentType);
        if (!Boolean.TRUE.equals(assigned)) {
            throw error(FORBIDDEN);
        }
    }

    private void acquireAdvisoryLock(String key) {
        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                Object.class, key);
    }

    private TimingIncidentView toIncidentView(Map<String, Object> r) {
        return new TimingIncidentView(
                uuid(r, "id"), uuid(r, "cruise_id"), uuid(r, "cruise_port_id"), uuid(r, "cruise_leg_id"),
                string(r, "category"), string(r, "status"),
                Boolean.TRUE.equals(r.get("delay_known")), intOrNull(r, "reported_delay_minutes"),
                string(r, "public_safe_summary"), string(r, "internal_note"),
                instant(r, "occurred_at"), instant(r, "reported_at"), instantOrNull(r, "resolved_at"),
                uuid(r, "reported_by"), uuid(r, "resolved_by"),
                integer(r, "revision"), instant(r, "updated_at"));
    }

    ActualStopEventView toActualStopEventView(Map<String, Object> r) {
        return new ActualStopEventView(
                uuid(r, "id"), uuid(r, "cruise_id"), uuid(r, "cruise_port_id"), string(r, "event_type"),
                instant(r, "actual_at"), Boolean.TRUE.equals(r.get("deviates_from_plan")),
                string(r, "operational_note"), uuid(r, "recorded_by"), instant(r, "recorded_at"),
                uuid(r, "client_event_id"), uuid(r, "supersedes_event_id"), string(r, "correction_reason"),
                r.get("event_version") == null ? 1 : integer(r, "event_version"),
                r.get("is_canonical") == null || Boolean.TRUE.equals(r.get("is_canonical")),
                Boolean.TRUE.equals(r.get("exceeds_max_speed_flag")),
                string(r, "discrepancy_note"));
    }

    private static UUID uuid(Map<String, Object> r, String col) {
        Object v = r.get(col);
        if (v == null) return null;
        return v instanceof UUID u ? u : UUID.fromString(v.toString());
    }

    private static String string(Map<String, Object> r, String col) {
        Object v = r.get(col);
        return v == null ? null : v.toString();
    }

    private static int integer(Map<String, Object> r, String col) {
        Object v = r.get(col);
        return v == null ? 0 : ((Number) v).intValue();
    }

    private static Instant instant(Map<String, Object> r, String col) {
        Object v = r.get(col);
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof Timestamp t) return t.toInstant();
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        return Instant.parse(v.toString());
    }

    private static String optional(String raw, int maxLen) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > maxLen) throw error(BAD_REQUEST);
        return trimmed;
    }

    private static Instant instantOrNull(Map<String, Object> r, String col) {
        return r.get(col) == null ? null : instant(r, col);
    }

    private static Integer intOrNull(Map<String, Object> r, String col) {
        Object v = r.get(col);
        return v == null ? null : ((Number) v).intValue();
    }

    private static String sha256Hex(String input) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
