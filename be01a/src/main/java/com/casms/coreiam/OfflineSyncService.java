package com.casms.coreiam;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static com.casms.coreiam.OfflineSyncDtos.*;
import static com.casms.coreiam.TripOpsDtos.*;
import static org.springframework.http.HttpStatus.*;

@Service
class OfflineSyncService {
    private static final int MAX_OFFLINE_BATCH = 200;
    private static final int MAX_ITEM_QUANTITY = 100;

    private final CatalogStore store;
    private final FleetAccess fleet;
    private final BookingClock clock;
    private final ObjectMapper json;
    private final String hmacSecret;
    private final int maxCaptureDays;
    private final int uploadGraceDays;

    OfflineSyncService(
            CatalogStore store,
            FleetAccess fleet,
            BookingClock clock,
            ObjectMapper json,
            @Value("${coreiam.token-secret:dev-secret-change-me}") String hmacSecret,
            @Value("${coreiam.offline.max-capture-days:30}") int maxCaptureDays,
            @Value("${coreiam.offline.upload-grace-days:7}") int uploadGraceDays) {
        this.store = store;
        this.fleet = fleet;
        this.clock = clock;
        this.json = json;
        this.hmacSecret = hmacSecret;
        this.maxCaptureDays = Math.max(1, maxCaptureDays);
        this.uploadGraceDays = Math.max(1, uploadGraceDays);
    }

    // =========================================================================
    // CLEAN-07A: Operational Snapshot & Extended Offline Session Lifecycle
    // =========================================================================

    @Transactional
    OfflineSessionView createOfflineSession(CorePrincipal actor, String deviceToken, OfflineSessionRequest req) {
        if (req == null || req.cruiseId() == null) throw error(BAD_REQUEST);
        UUID cruiseId = req.cruiseId();
        var cruise = store.one("""
                SELECT id, code, ship_id, status, departure_at, return_at, actual_departure_at, actual_return_at
                FROM casms_core.cruise WHERE id = ? FOR UPDATE
                """, cruiseId);
        String cruiseStatus = string(cruise, "status");
        if (!List.of("APPROVED", "IN_PROGRESS").contains(cruiseStatus)) {
            throw error(CONFLICT);
        }
        UUID shipId = uuid(cruise, "ship_id");

        String actorType;
        UUID actorUserId = null;
        UUID deviceId = null;
        UUID posPlacementId = null;
        UUID shipAreaId = null;

        if (deviceToken != null && !deviceToken.isBlank()) {
            var dev = authenticateDevice(deviceToken);
            if (!dev.shipId().equals(shipId)) throw error(FORBIDDEN);
            var pl = store.jdbc.queryForList("""
                    SELECT id, ship_area_id FROM casms_core.pos_placement
                    WHERE device_id = ? AND ship_id = ? AND released_at IS NULL
                    ORDER BY placed_at DESC LIMIT 1
                    """, dev.deviceId(), shipId);
            if (pl.isEmpty()) throw error(CONFLICT);
            actorType = "DEVICE";
            deviceId = dev.deviceId();
            posPlacementId = uuid(pl.getFirst(), "id");
            shipAreaId = uuid(pl.getFirst(), "ship_area_id");
        } else if (actor != null) {
            store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
            if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
                requireAssignedRole(actor.id(), cruiseId, actor.role().name());
            }
            actorType = "HUMAN";
            actorUserId = actor.id();
        } else {
            throw error(UNAUTHORIZED);
        }

        Instant now = clock.now();
        Instant depAt = instant(cruise, "departure_at");
        Instant retAt = instant(cruise, "return_at");
        int maxHours = maxCaptureDays * 24;
        Instant captureValidFrom = depAt != null && depAt.isBefore(now) ? depAt : now;
        Instant captureValidUntil;
        if (req.ttlHours() != null) {
            if (req.ttlHours() < 1 || req.ttlHours() > maxHours) throw error(BAD_REQUEST);
            captureValidUntil = now.plus(Duration.ofHours(req.ttlHours()));
        } else {
            Instant voyageEndBuffer = retAt != null ? retAt.plus(Duration.ofHours(6)) : now.plus(Duration.ofHours(24));
            Instant minValid = now.plus(Duration.ofHours(24));
            Instant maxValid = now.plus(Duration.ofHours(maxHours));
            captureValidUntil = voyageEndBuffer.isAfter(minValid) ? voyageEndBuffer : minValid;
            if (captureValidUntil.isAfter(maxValid)) captureValidUntil = maxValid;
        }
        Instant uploadValidUntil = captureValidUntil.plus(Duration.ofDays(uploadGraceDays));

        long nextVer = computeNextSnapshotVersion(cruiseId, actorType, deviceId, actorUserId);
        OperationalSnapshotPayload payload = buildSnapshotPayload(
                cruiseId, string(cruise, "code"), shipId, actorType, deviceId, actorUserId,
                posPlacementId, shipAreaId, depAt, retAt);
        String payloadJson = toJson(payload);
        String payloadChecksum = sha256Hex(payloadJson);
        UUID snapshotId = UUID.randomUUID();
        String sig = signSnapshot(snapshotId, cruiseId, actorType, deviceId, actorUserId, nextVer, payloadChecksum, captureValidUntil);

        store.jdbc.update("""
                INSERT INTO casms_core.offline_operational_snapshot(
                    id, cruise_id, ship_id, actor_type, device_id, actor_user_id, pos_placement_id,
                    snapshot_version, payload_json, payload_checksum, server_signature,
                    capture_valid_from, capture_valid_until, issued_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)
                """, snapshotId, cruiseId, shipId, actorType, deviceId, actorUserId, posPlacementId,
                nextVer, payloadJson, payloadChecksum, sig,
                Timestamp.from(captureValidFrom), Timestamp.from(captureValidUntil), Timestamp.from(now));

        String plain = "OFF-" + randomOpaqueToken();
        UUID sessionId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offline_session(
                    id, actor_type, actor_user_id, device_id, cruise_id, session_token_hash,
                    snapshot_id, snapshot_version, status, issued_at, expires_at,
                    capture_valid_from, capture_valid_until, upload_valid_until)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?)
                """, sessionId, actorType, actorUserId, deviceId, cruiseId, sha256Hex(plain),
                snapshotId, nextVer, Timestamp.from(now), Timestamp.from(uploadValidUntil),
                Timestamp.from(captureValidFrom), Timestamp.from(captureValidUntil), Timestamp.from(uploadValidUntil));

        ensureSyncStateAndSource(cruiseId, actorType, deviceId, actorUserId, sessionId, snapshotId, now);

        return new OfflineSessionView(sessionId, actorType, cruiseId, plain, nextVer,
                uploadValidUntil, "ACTIVE", snapshotId, captureValidFrom, captureValidUntil, uploadValidUntil);
    }

    @Transactional(readOnly = true)
    OperationalSnapshotView getOperationalSnapshot(CorePrincipal actor, String deviceToken, String sessionToken) {
        if (sessionToken == null || sessionToken.isBlank()) throw error(BAD_REQUEST);
        var session = authenticateSession(actor, deviceToken, sessionToken, false);
        UUID snapshotId = uuid(session, "snapshot_id");
        if (snapshotId == null) throw error(NOT_FOUND);
        var snap = store.one("SELECT * FROM casms_core.offline_operational_snapshot WHERE id = ?", snapshotId);
        String payloadJson = string(snap, "payload_json");
        String storedChecksum = string(snap, "payload_checksum");
        String storedSig = string(snap, "server_signature");
        String expectedSig = signSnapshot(
                snapshotId, uuid(snap, "cruise_id"), string(snap, "actor_type"),
                uuid(snap, "device_id"), uuid(snap, "actor_user_id"),
                ((Number) snap.get("snapshot_version")).longValue(), storedChecksum,
                instant(snap, "capture_valid_until"));
        if (!expectedSig.equals(storedSig)) {
            throw error(CONFLICT); // Tampered snapshot signature!
        }
        return new OperationalSnapshotView(
                snapshotId, ((Number) snap.get("snapshot_version")).longValue(),
                uuid(session, "id"), uuid(snap, "cruise_id"), uuid(snap, "ship_id"),
                string(snap, "actor_type"), uuid(snap, "device_id"), uuid(snap, "actor_user_id"),
                uuid(snap, "pos_placement_id"), instant(snap, "issued_at"),
                instant(snap, "capture_valid_from"), instant(snap, "capture_valid_until"),
                instant(session, "upload_valid_until"), storedChecksum, storedSig, payloadJson);
    }

    // =========================================================================
    // CLEAN-07A & 07B: Post-Voyage Batch Synchronization & Unified Idempotency
    // =========================================================================

    @Transactional
    OfflineSyncBatchResponse syncOfflineBatch(CorePrincipal actor, String deviceToken, OfflineSyncBatchRequest req) {
        if (req == null || req.sessionToken() == null || req.sessionToken().isBlank() || req.events() == null) {
            throw error(BAD_REQUEST);
        }
        if (req.events().size() > MAX_OFFLINE_BATCH) {
            throw error(BAD_REQUEST);
        }
        var session = authenticateSession(actor, deviceToken, req.sessionToken(), true);
        UUID sessionId = uuid(session, "id");
        UUID cruiseId = uuid(session, "cruise_id");
        UUID snapshotId = uuid(session, "snapshot_id");
        String actorType = string(session, "actor_type");
        UUID deviceId = uuid(session, "device_id");
        UUID actorUserId = uuid(session, "actor_user_id");
        Instant now = clock.now();

        Instant captureFrom = instant(session, "capture_valid_from");
        Instant captureUntil = instant(session, "capture_valid_until");
        Instant uploadUntil = instant(session, "upload_valid_until");
        if (captureFrom == null) captureFrom = instant(session, "issued_at");
        if (captureUntil == null) captureUntil = instant(session, "expires_at");
        if (uploadUntil == null) uploadUntil = instant(session, "expires_at");
        boolean outsideGrace = !now.isBefore(uploadUntil);

        // Lock cruise row to serialize against closeCruiseSync & finance settlement finalization!
        var cruise = store.one("""
                SELECT id, ship_id, status, departure_at, return_at, actual_departure_at, actual_return_at
                FROM casms_core.cruise WHERE id = ? FOR UPDATE
                """, cruiseId);
        UUID shipId = uuid(cruise, "ship_id");
        String cruiseStatus = string(cruise, "status");
        Instant actDep = instant(cruise, "actual_departure_at");
        Instant actRet = instant(cruise, "actual_return_at");

        // Block uploads if voyage data synchronization is already CLOSED
        var syncStates = store.jdbc.queryForList(
                "SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE", cruiseId);
        if (!syncStates.isEmpty() && "CLOSED".equals(string(syncStates.getFirst(), "sync_status"))) {
            throw error(CONFLICT);
        }

        HumanRole humanRole = actor != null ? actor.role() : null;
        int accepted = 0, duplicate = 0, rejected = 0, needsReview = 0;
        List<OfflineEventResult> results = new ArrayList<>();

        for (OfflineEventEnvelope ev : req.events()) {
            if (ev == null || ev.clientEventId() == null || ev.eventType() == null || ev.occurredAt() == null) {
                rejected++;
                results.add(new OfflineEventResult(
                        ev == null ? null : ev.clientEventId(), "REJECTED", null,
                        "Missing required envelope fields", null, "INVALID_ENVELOPE"));
                continue;
            }
            String evType = ev.eventType().trim().toUpperCase();
            if (!List.of("SERVICE_USAGE", "ACTIVITY_ATTENDANCE", "CHECK_IN").contains(evType)) {
                rejected++;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                        "Unsupported event type", null, "UNSUPPORTED_EVENT_TYPE"));
                continue;
            }

            // Serialize concurrent retries of the same clientEventId
            store.jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtextextended('casms-offline-ev:' || ?, 0))",
                    Object.class, ev.clientEventId().toString());

            String fp = computeCanonicalFingerprint(cruiseId, actorType, deviceId, actorUserId, snapshotId, evType, ev);
            String normPayloadJson = buildSanitizedPayloadJson(evType, ev);

            // 1. Check existing inbox record (idempotency + cross-source / cross-voyage isolation!)
            var existingInbox = store.jdbc.queryForList("""
                    SELECT id, cruise_id, actor_type, device_id, actor_user_id,
                           payload_fingerprint, status, reason_code, domain_entity_id
                    FROM casms_core.offline_event_inbox WHERE client_event_id = ?
                    """, ev.clientEventId());
            if (!existingInbox.isEmpty()) {
                var ex = existingInbox.getFirst();
                boolean sameSource = cruiseId.equals(uuid(ex, "cruise_id"))
                        && (uuid(ex, "device_id") == null && uuid(ex, "actor_user_id") == null
                        || Objects.equals(deviceId, uuid(ex, "device_id")) && Objects.equals(actorUserId, uuid(ex, "actor_user_id")));
                if (!sameSource) {
                    rejected++;
                    results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                            "Event ID belongs to another source or voyage", null, "CROSS_SOURCE_REPLAY_REJECTED"));
                    continue;
                }
                if (fp.equals(string(ex, "payload_fingerprint"))) {
                    duplicate++;
                    String origStatus = string(ex, "status");
                    UUID domId = uuid(ex, "domain_entity_id");
                    results.add(new OfflineEventResult(ev.clientEventId(), "DUPLICATE", domId,
                            "Duplicate offline event", origStatus, string(ex, "reason_code")));
                } else {
                    rejected++;
                    results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                            "Conflict: same clientEventId with altered payload", null, "IDEMPOTENCY_PAYLOAD_CONFLICT"));
                }
                continue;
            }

            // 2. Check online-to-offline replay in canonical tables!
            if ("SERVICE_USAGE".equals(evType)) {
                var existingUsage = store.jdbc.queryForList(
                        "SELECT id, cruise_id, device_id FROM casms_core.service_usage_event WHERE client_event_id = ?",
                        ev.clientEventId());
                if (!existingUsage.isEmpty()) {
                    var u = existingUsage.getFirst();
                    if (!cruiseId.equals(uuid(u, "cruise_id")) || !Objects.equals(deviceId, uuid(u, "device_id"))) {
                        rejected++;
                        results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                                "Event ID belongs to another source or voyage", null, "CROSS_SOURCE_REPLAY_REJECTED"));
                    } else {
                        duplicate++;
                        results.add(new OfflineEventResult(ev.clientEventId(), "DUPLICATE", uuid(u, "id"),
                                "Already recorded online", "ACCEPTED", "ONLINE_REPLAY_DUPLICATE"));
                    }
                    continue;
                }
            } else if ("ACTIVITY_ATTENDANCE".equals(evType)) {
                var existingAtt = store.jdbc.queryForList(
                        "SELECT id, cruise_id, actor_user_id FROM casms_core.activity_attendance WHERE client_event_id = ?",
                        ev.clientEventId());
                if (!existingAtt.isEmpty()) {
                    var a = existingAtt.getFirst();
                    if (!cruiseId.equals(uuid(a, "cruise_id")) || !Objects.equals(actorUserId, uuid(a, "actor_user_id"))) {
                        rejected++;
                        results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                                "Event ID belongs to another source or voyage", null, "CROSS_SOURCE_REPLAY_REJECTED"));
                    } else {
                        duplicate++;
                        results.add(new OfflineEventResult(ev.clientEventId(), "DUPLICATE", uuid(a, "id"),
                                "Already recorded online", "ACCEPTED", "ONLINE_REPLAY_DUPLICATE"));
                    }
                    continue;
                }
            }

            // 3. Action-specific authorization (C07-F09)
            if (!isAuthorizedForEventType(actorType, humanRole, evType)) {
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "REJECTED", "UNAUTHORIZED_EVENT_TYPE",
                        "Actor is not authorized to record " + evType, null, normPayloadJson, null);
                rejected++;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                        "Actor not authorized for event type", null, "UNAUTHORIZED_EVENT_TYPE"));
                continue;
            }

            // 4. Grace-period & occurrence-time window validation (C07-F02 & C07-F03)
            if (outsideGrace) {
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "NEEDS_REVIEW", "UPLOAD_OUTSIDE_GRACE_PERIOD",
                        "Uploaded after post-voyage grace period", null, normPayloadJson, "PENDING");
                needsReview++;
                results.add(new OfflineEventResult(ev.clientEventId(), "NEEDS_REVIEW", null,
                        "Uploaded after grace period; queued for review", null, "UPLOAD_OUTSIDE_GRACE_PERIOD"));
                continue;
            }
            Instant effectiveStart = (actDep != null && actDep.isBefore(captureFrom)) ? actDep : captureFrom;
            if (ev.occurredAt().isBefore(effectiveStart) || ev.occurredAt().isAfter(captureUntil)
                    || (actRet != null && ev.occurredAt().isAfter(actRet))) {
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "NEEDS_REVIEW", "OCCURRENCE_OUTSIDE_VOYAGE_WINDOW",
                        "Event occurrence timestamp is outside valid voyage capture window", null, normPayloadJson, "PENDING");
                needsReview++;
                results.add(new OfflineEventResult(ev.clientEventId(), "NEEDS_REVIEW", null,
                        "Occurrence time outside voyage window; queued for review", null, "OCCURRENCE_OUTSIDE_VOYAGE_WINDOW"));
                continue;
            }

            // 5. Execute inside per-event PostgreSQL SAVEPOINT (C07-F08)
            store.jdbc.execute("SAVEPOINT casms_offline_ev");
            try {
                UUID createdId = executeCanonicalOfflineEvent(
                        cruiseId, shipId, cruiseStatus, snapshotId, deviceId, actorUserId, evType, ev, now);
                store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "ACCEPTED", "SYNCED_OK",
                        "Synced successfully", createdId, normPayloadJson, null);
                accepted++;
                results.add(new OfflineEventResult(ev.clientEventId(), "ACCEPTED", createdId,
                        "Synced successfully", "ACCEPTED", "SYNCED_OK"));
            } catch (OfflineReviewException revEx) {
                store.jdbc.execute("ROLLBACK TO SAVEPOINT casms_offline_ev");
                store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "NEEDS_REVIEW", revEx.reasonCode,
                        revEx.getMessage(), null, normPayloadJson, "PENDING");
                needsReview++;
                results.add(new OfflineEventResult(ev.clientEventId(), "NEEDS_REVIEW", null,
                        revEx.getMessage(), "NEEDS_REVIEW", revEx.reasonCode));
            } catch (Exception ex) {
                store.jdbc.execute("ROLLBACK TO SAVEPOINT casms_offline_ev");
                store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                String reasonCode = classifySanitizedReason(ex);
                String safeMsg = sanitizeErrorMessage(reasonCode);
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "REJECTED", reasonCode,
                        safeMsg, null, normPayloadJson, null);
                rejected++;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                        safeMsg, "REJECTED", reasonCode));
            }
        }

        store.jdbc.update("UPDATE casms_core.offline_session SET last_sync_at = ? WHERE id = ?", Timestamp.from(now), sessionId);
        markSourceUploadingIfExpected(cruiseId, actorType, deviceId, actorUserId, now);
        recomputeSyncState(cruiseId, cruiseStatus, now);

        return new OfflineSyncBatchResponse(sessionId, req.events().size(), accepted, duplicate, rejected, needsReview, results);
    }

    // =========================================================================
    // CLEAN-07B: Source Manifest Reconciliation, Diagnostics, Reviews & Closure
    // =========================================================================

    @Transactional
    SourceCompletionView acknowledgeSourceCompletion(CorePrincipal actor, String deviceToken, SourceCompletionRequest req) {
        if (req == null || req.sessionToken() == null || req.sessionToken().isBlank()
                || req.declaredEventCount() == null || req.declaredEventCount() < 0
                || req.declaredEventIds() == null) {
            throw error(BAD_REQUEST);
        }
        if (req.declaredEventCount() != req.declaredEventIds().size()) {
            throw error(BAD_REQUEST);
        }
        var session = authenticateSession(actor, deviceToken, req.sessionToken(), true);
        UUID cruiseId = uuid(session, "cruise_id");
        String actorType = string(session, "actor_type");
        UUID deviceId = uuid(session, "device_id");
        UUID actorUserId = uuid(session, "actor_user_id");
        Instant now = clock.now();

        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        String cruiseStatus = string(cruise, "status");
        if (!"COMPLETED".equals(cruiseStatus)) {
            throw error(CONFLICT); // Final source completion acknowledgment requires completed voyage
        }

        // Verify EVERY declared event ID exists in server inbox/canonical store for this cruise & source!
        List<UUID> sortedIds = req.declaredEventIds().stream().distinct().sorted().toList();
        if (sortedIds.size() != req.declaredEventCount()) {
            throw error(BAD_REQUEST); // Duplicate IDs inside manifest
        }
        int reconciledCount = 0;
        for (UUID evId : sortedIds) {
            long found = store.jdbc.queryForObject("""
                    SELECT count(*) FROM casms_core.offline_event_inbox
                    WHERE client_event_id = ? AND cruise_id = ?
                      AND ((device_id IS NOT NULL AND device_id = CAST(? AS uuid))
                        OR (actor_user_id IS NOT NULL AND actor_user_id = CAST(? AS uuid)))
                    """, Long.class, evId, cruiseId, deviceId, actorUserId);
            if (found == 0) {
                throw new ResponseStatusException(CONFLICT, "MANIFEST_MISSING_EVENTS:" + evId);
            }
            reconciledCount++;
        }

        String manifestJson = toJson(sortedIds);
        String manifestChecksum = sha256Hex(cruiseId + "|" + actorType + "|" + deviceId + "|" + actorUserId + "|" + manifestJson);

        var srcRows = findSyncSource(cruiseId, actorType, deviceId, actorUserId);
        if (srcRows.isEmpty()) throw error(NOT_FOUND);
        var src = srcRows.getFirst();
        UUID sourceId = uuid(src, "id");

        // Idempotent on duplicate identical manifest acknowledgment; conflict on changed manifest!
        if ("RECONCILED".equals(string(src, "source_status"))) {
            if (!manifestChecksum.equals(string(src, "manifest_checksum"))) {
                throw error(CONFLICT);
            }
            String syncStatus = currentSyncStatus(cruiseId);
            return new SourceCompletionView(sourceId, cruiseId, actorType, deviceId, actorUserId,
                    "RECONCILED", req.declaredEventCount(), reconciledCount, manifestChecksum,
                    instant(src, "acknowledged_at"), syncStatus);
        }

        store.jdbc.update("""
                UPDATE casms_core.cruise_sync_source
                SET source_status = 'RECONCILED', declared_event_count = ?,
                    declared_event_ids = CAST(? AS jsonb), manifest_checksum = ?,
                    acknowledged_at = ?, updated_at = ?
                WHERE id = ?
                """, req.declaredEventCount(), manifestJson, manifestChecksum,
                Timestamp.from(now), Timestamp.from(now), sourceId);

        String syncStatus = recomputeSyncState(cruiseId, cruiseStatus, now);
        return new SourceCompletionView(sourceId, cruiseId, actorType, deviceId, actorUserId,
                "RECONCILED", req.declaredEventCount(), reconciledCount, manifestChecksum, now, syncStatus);
    }

    @Transactional(readOnly = true)
    CruiseSyncStatusView getCruiseSyncStatus(CorePrincipal actor, UUID cruiseId) {
        authorizeSyncViewer(actor, cruiseId);
        var cruise = store.one("SELECT id, code, ship_id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        String cruiseStatus = string(cruise, "status");

        var stateRows = store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        String syncStatus = stateRows.isEmpty() ? "NOT_STARTED" : string(stateRows.getFirst(), "sync_status");

        var sources = store.jdbc.queryForList("""
                SELECT * FROM casms_core.cruise_sync_source
                WHERE cruise_id = ? ORDER BY created_at ASC
                """, cruiseId).stream().map(r -> new SyncSourceSummary(
                uuid(r, "id"), string(r, "source_type"), uuid(r, "device_id"), uuid(r, "actor_user_id"),
                uuid(r, "latest_session_id"), uuid(r, "latest_snapshot_id"), string(r, "source_status"),
                r.get("declared_event_count") == null ? null : ((Number) r.get("declared_event_count")).intValue(),
                string(r, "manifest_checksum"), instant(r, "acknowledged_at"), string(r, "diagnostic_note"))).toList();

        int expected = sources.size();
        int reconciled = (int) sources.stream().filter(s -> "RECONCILED".equals(s.sourceStatus())).count();
        int missing = expected - reconciled;
        int openReviews = countInbox(cruiseId, "NEEDS_REVIEW");
        int acceptedCnt = countInbox(cruiseId, "ACCEPTED");
        int rejectedCnt = countInbox(cruiseId, "REJECTED");

        List<String> blockers = new ArrayList<>();
        if (!"COMPLETED".equals(cruiseStatus)) blockers.add("CRUISE_NOT_COMPLETED:" + cruiseStatus);
        if (missing > 0) blockers.add("UNRECONCILED_EXPECTED_SOURCES:" + missing);
        if (openReviews > 0) blockers.add("OPEN_OFFLINE_REVIEWS:" + openReviews);
        if ("CLOSED".equals(syncStatus)) blockers.add("ALREADY_CLOSED");

        var st = stateRows.isEmpty() ? Map.<String, Object>of() : stateRows.getFirst();
        return new CruiseSyncStatusView(
                cruiseId, string(cruise, "code"), cruiseStatus, syncStatus,
                expected, reconciled, missing, openReviews, acceptedCnt, rejectedCnt,
                blockers.isEmpty(), List.copyOf(blockers),
                instant(st, "closed_at"), uuid(st, "closed_by"), string(st, "closure_note"),
                instant(st, "reopened_at"), uuid(st, "reopened_by"), string(st, "reopen_reason"),
                sources);
    }

    @Transactional
    SyncSourceSummary markSourceDiagnostic(CorePrincipal actor, UUID cruiseId, UUID sourceId, SourceDiagnosticRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER);
        var cruise = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(cruise, "ship_id"));
        }
        if (req == null || req.note() == null || req.note().isBlank()) throw error(BAD_REQUEST);
        var src = store.one("SELECT * FROM casms_core.cruise_sync_source WHERE id = ? AND cruise_id = ? FOR UPDATE",
                sourceId, cruiseId);
        if ("RECONCILED".equals(string(src, "source_status"))) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        // Records MISSING_DIAGNOSTIC without silently marking RECONCILED (C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED)
        store.jdbc.update("""
                UPDATE casms_core.cruise_sync_source
                SET source_status = 'MISSING_DIAGNOSTIC', diagnostic_note = ?, updated_at = ?
                WHERE id = ?
                """, req.note().trim(), Timestamp.from(now), sourceId);
        var updated = store.one("SELECT * FROM casms_core.cruise_sync_source WHERE id = ?", sourceId);
        return new SyncSourceSummary(
                uuid(updated, "id"), string(updated, "source_type"), uuid(updated, "device_id"),
                uuid(updated, "actor_user_id"), uuid(updated, "latest_session_id"), uuid(updated, "latest_snapshot_id"),
                string(updated, "source_status"),
                updated.get("declared_event_count") == null ? null : ((Number) updated.get("declared_event_count")).intValue(),
                string(updated, "manifest_checksum"), instant(updated, "acknowledged_at"), string(updated, "diagnostic_note"));
    }

    @Transactional(readOnly = true)
    List<OfflineReviewItemView> listOfflineReviews(CorePrincipal actor, UUID cruiseId, String statusFilter) {
        authorizeSyncViewer(actor, cruiseId);
        String sql = """
                SELECT * FROM casms_core.offline_event_inbox
                WHERE cruise_id = ? AND (CAST(? AS varchar) IS NULL OR status = CAST(? AS varchar))
                ORDER BY received_at DESC
                """;
        String f = (statusFilter == null || statusFilter.isBlank()) ? "NEEDS_REVIEW" : statusFilter.trim().toUpperCase();
        if ("ALL".equals(f)) f = null;
        return store.jdbc.queryForList(sql, cruiseId, f, f).stream().map(this::toReviewView).toList();
    }

    @Transactional(readOnly = true)
    OfflineReviewItemView getOfflineReview(CorePrincipal actor, UUID cruiseId, UUID reviewId) {
        authorizeSyncViewer(actor, cruiseId);
        var row = store.one("SELECT * FROM casms_core.offline_event_inbox WHERE id = ? AND cruise_id = ?", reviewId, cruiseId);
        return toReviewView(row);
    }

    @Transactional
    OfflineReviewItemView resolveOfflineReview(CorePrincipal actor, UUID cruiseId, UUID reviewId, OfflineReviewResolveRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, STAFF_MANAGER);
        if (req == null || req.action() == null || req.note() == null || req.note().isBlank()) {
            throw error(BAD_REQUEST);
        }
        String action = req.action().trim().toUpperCase();
        if (!List.of("REJECT_CLOSE", "APPROVE_REPROCESS").contains(action)) {
            throw error(BAD_REQUEST);
        }
        var cruise = store.one("SELECT id, ship_id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        var row = store.one("SELECT * FROM casms_core.offline_event_inbox WHERE id = ? AND cruise_id = ? FOR UPDATE",
                reviewId, cruiseId);
        if (!"NEEDS_REVIEW".equals(string(row, "status"))) {
            throw error(CONFLICT);
        }
        String evType = string(row, "event_type");
        if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, "ACTIVITY_SERVICE_MANAGER");
            if (!List.of("SERVICE_USAGE", "ACTIVITY_ATTENDANCE").contains(evType)) throw error(FORBIDDEN);
        } else if (actor.role() == STAFF_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, "STAFF_MANAGER");
            if (!List.of("CHECK_IN", "ACTIVITY_ATTENDANCE").contains(evType)) throw error(FORBIDDEN);
        }

        // Prevent mutating finalized/paid financial records
        long finalizedStl = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.supplier_settlement WHERE cruise_id = ? AND status IN ('FINALIZED','PAID')",
                Long.class, cruiseId);
        if (finalizedStl > 0) throw error(CONFLICT);

        Instant now = clock.now();
        if ("REJECT_CLOSE".equals(action)) {
            store.jdbc.update("""
                    UPDATE casms_core.offline_event_inbox
                    SET status = 'REJECTED', resolution_status = 'REJECTED_CLOSED',
                        resolved_by = ?, resolved_at = ?, resolution_note = ?
                    WHERE id = ?
                    """, actor.id(), Timestamp.from(now), req.note().trim(), reviewId);
        } else {
            // APPROVE_REPROCESS: requires recoverable sanitized normalized_payload (rejects legacy V34 rows cleanly!)
            if (Boolean.TRUE.equals(row.get("is_legacy_v34")) || row.get("normalized_payload") == null) {
                throw new ResponseStatusException(CONFLICT, "LEGACY_V34_UNRECOVERABLE_PAYLOAD");
            }
            UUID domainId = reprocessSanitizedEvent(row, uuid(cruise, "ship_id"), now);
            store.jdbc.update("""
                    UPDATE casms_core.offline_event_inbox
                    SET status = 'ACCEPTED', domain_entity_id = ?, resolution_status = 'APPROVED_REPROCESSED',
                        resolved_by = ?, resolved_at = ?, resolution_note = ?
                    WHERE id = ?
                    """, domainId, actor.id(), Timestamp.from(now), req.note().trim(), reviewId);
        }

        recomputeSyncState(cruiseId, string(cruise, "status"), now);
        return toReviewView(store.one("SELECT * FROM casms_core.offline_event_inbox WHERE id = ?", reviewId));
    }

    @Transactional
    CruiseSyncStatusView closeCruiseSync(CorePrincipal actor, UUID cruiseId, CruiseSyncCloseRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (!"COMPLETED".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        int missingSources = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND source_status <> 'RECONCILED'",
                Integer.class, cruiseId);
        int openReviews = countInbox(cruiseId, "NEEDS_REVIEW");
        if (missingSources > 0 || openReviews > 0) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        String note = (req == null || req.note() == null || req.note().isBlank()) ? "Voyage data synchronization closed" : req.note().trim();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, closed_at, closed_by, closure_note, updated_at)
                VALUES (?, 'CLOSED', ?, ?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE
                SET sync_status = 'CLOSED', closed_at = EXCLUDED.closed_at,
                    closed_by = EXCLUDED.closed_by, closure_note = EXCLUDED.closure_note, updated_at = EXCLUDED.updated_at
                """, cruiseId, Timestamp.from(now), actor.id(), note, Timestamp.from(now));
        return getCruiseSyncStatus(actor, cruiseId);
    }

    @Transactional
    CruiseSyncStatusView reopenCruiseSync(CorePrincipal actor, UUID cruiseId, CruiseSyncReopenRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (req == null || req.reason() == null || req.reason().isBlank()) throw error(BAD_REQUEST);
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        // Never reopen after any settlement for this cruise is FINALIZED or PAID!
        long finalizedStl = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.supplier_settlement WHERE cruise_id = ? AND status IN ('FINALIZED','PAID')",
                Long.class, cruiseId);
        if (finalizedStl > 0) {
            throw error(CONFLICT);
        }
        var state = store.one("SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE", cruiseId);
        if (!"CLOSED".equals(string(state, "sync_status"))) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        store.jdbc.update("""
                UPDATE casms_core.cruise_sync_state
                SET sync_status = 'AWAITING_SYNC', reopened_at = ?, reopened_by = ?, reopen_reason = ?, updated_at = ?
                WHERE cruise_id = ?
                """, Timestamp.from(now), actor.id(), req.reason().trim(), Timestamp.from(now), cruiseId);
        recomputeSyncState(cruiseId, string(cruise, "status"), now);
        return getCruiseSyncStatus(actor, cruiseId);
    }

    /**
     * Hook called by TripOperationsService.completeCruise() inside the same transaction.
     * Extends post-voyage upload grace period from actual_return_at and updates cruise_sync_state.
     */
    void onCruiseCompleted(UUID cruiseId, Instant actualReturnAt) {
        Instant now = actualReturnAt != null ? actualReturnAt : clock.now();
        Instant graceEnd = now.plus(Duration.ofDays(uploadGraceDays));
        store.jdbc.update("""
                UPDATE casms_core.offline_session
                SET upload_valid_until = GREATEST(COALESCE(upload_valid_until, expires_at), ?),
                    expires_at = GREATEST(expires_at, ?)
                WHERE cruise_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(graceEnd), Timestamp.from(graceEnd), cruiseId);
        long hasState = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_state WHERE cruise_id = ?", Long.class, cruiseId);
        if (hasState > 0) {
            recomputeSyncState(cruiseId, "COMPLETED", now);
        }
    }

    // =========================================================================
    // Internal Helpers: Snapshot, Execution, Validation & Sync State Machine
    // =========================================================================

    private OperationalSnapshotPayload buildSnapshotPayload(
            UUID cruiseId, String cruiseCode, UUID shipId, String actorType,
            UUID deviceId, UUID actorUserId, UUID posPlacementId, UUID shipAreaId,
            Instant departureAt, Instant returnAt) {
        // Determine permitted offering IDs for DEVICE (if device offering scope exists)
        Set<UUID> scopedOfferingIds = new LinkedHashSet<>();
        if ("DEVICE".equals(actorType) && deviceId != null) {
            scopedOfferingIds.addAll(store.jdbc.queryForList(
                    "SELECT offering_id FROM casms_core.pos_device_offering_scope WHERE device_id = ?",
                    UUID.class, deviceId));
        }

        var coRows = store.jdbc.queryForList("""
                SELECT co.id, co.offering_id, co.offering_name, co.description_snapshot,
                       co.menu_id, co.ship_area_id_snapshot, o.location_type, op.ship_area_id AS placement_area_id
                FROM casms_core.cruise_offering co
                JOIN casms_core.offering o ON o.id = co.offering_id
                LEFT JOIN casms_core.offering_placement op ON op.id = co.placement_id
                WHERE co.cruise_id = ?
                ORDER BY co.offering_name ASC, co.id ASC
                """, cruiseId);

        List<SnapshotOffering> offerings = new ArrayList<>();
        Set<UUID> includedCoIds = new LinkedHashSet<>();
        for (var r : coRows) {
            UUID coId = uuid(r, "id");
            UUID offId = uuid(r, "offering_id");
            String locType = string(r, "location_type");
            UUID areaId = uuid(r, "ship_area_id_snapshot");
            if (areaId == null) areaId = uuid(r, "placement_area_id");

            if ("DEVICE".equals(actorType)) {
                if (!"ONBOARD".equals(locType)) continue;
                if (areaId != null && shipAreaId != null && !shipAreaId.equals(areaId)) continue;
                if (!scopedOfferingIds.isEmpty() && !scopedOfferingIds.contains(offId)) continue;
            }
            includedCoIds.add(coId);
            UUID menuId = uuid(r, "menu_id");
            List<SnapshotMenuItem> menuItems = menuId == null ? List.of()
                    : store.jdbc.queryForList("""
                            SELECT product_id, display_name, portion_description, enabled
                            FROM casms_core.supplier_menu_item
                            WHERE menu_id = ? AND enabled = true
                            ORDER BY sort_order ASC, display_name ASC
                            """, menuId).stream().map(m -> new SnapshotMenuItem(
                            uuid(m, "product_id"), string(m, "display_name"),
                            string(m, "portion_description"), Boolean.TRUE.equals(m.get("enabled")))).toList();
            List<SnapshotWindow> windows = store.jdbc.queryForList("""
                    SELECT id, seq, cruise_port_id, starts_at, ends_at, capacity
                    FROM casms_core.offering_window
                    WHERE cruise_offering_id = ?
                    ORDER BY seq ASC
                    """, coId).stream().map(w -> new SnapshotWindow(
                    uuid(w, "id"), ((Number) w.get("seq")).intValue(),
                    uuid(w, "cruise_port_id"), instant(w, "starts_at"), instant(w, "ends_at"),
                    ((Number) w.get("capacity")).intValue())).toList();

            offerings.add(new SnapshotOffering(coId, offId, string(r, "offering_name"),
                    string(r, "description_snapshot"), locType, areaId, menuId, menuItems, windows));
        }

        // Minimized passenger manifest: ONLY confirmed+paid passengers of THIS cruise with SHA-256 QR hash!
        var paxRows = store.jdbc.queryForList("""
                SELECT bp.id AS pax_id, bp.booking_id, bp.full_name, bp.checkin_status,
                       qr.token_hash, qr.issued_at AS qr_issued_at, qr.expires_at AS qr_expires_at
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                LEFT JOIN LATERAL (
                    SELECT token_hash, issued_at, expires_at
                    FROM casms_core.passenger_qr_credential
                    WHERE booking_passenger_id = bp.id AND cruise_id = b.cruise_id AND status = 'ACTIVE'
                    ORDER BY issued_at DESC LIMIT 1
                ) qr ON true
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND b.payment_status = 'PAID'
                ORDER BY bp.id ASC
                """, cruiseId);

        List<SnapshotPassengerEntry> passengers = new ArrayList<>();
        for (var p : paxRows) {
            UUID paxId = uuid(p, "pax_id");
            List<UUID> eligibleCo = store.jdbc.queryForList("""
                    SELECT cruise_offering_id FROM casms_core.passenger_entitlement
                    WHERE booking_passenger_id = ? AND status = 'ACTIVE'
                    ORDER BY cruise_offering_id ASC
                    """, UUID.class, paxId).stream().filter(includedCoIds::contains).toList();
            if ("DEVICE".equals(actorType) && eligibleCo.isEmpty()) continue;
            passengers.add(new SnapshotPassengerEntry(
                    paxId, uuid(p, "booking_id"), string(p, "full_name"), string(p, "checkin_status"),
                    string(p, "token_hash"), instant(p, "qr_issued_at"), instant(p, "qr_expires_at"), eligibleCo));
        }

        return new OperationalSnapshotPayload(
                cruiseId, cruiseCode, shipId, actorType, deviceId, actorUserId,
                posPlacementId, shipAreaId, departureAt, returnAt, offerings, passengers);
    }

    private UUID executeCanonicalOfflineEvent(
            UUID cruiseId, UUID shipId, String cruiseStatus, UUID snapshotId,
            UUID deviceId, UUID actorUserId, String evType, OfflineEventEnvelope ev, Instant now) {
        if (!List.of("IN_PROGRESS", "COMPLETED").contains(cruiseStatus)) {
            throw error(CONFLICT);
        }
        if ("SERVICE_USAGE".equals(evType)) {
            return executeOfflineServiceUsage(cruiseId, shipId, snapshotId, deviceId, ev, now);
        }
        if ("ACTIVITY_ATTENDANCE".equals(evType)) {
            return executeOfflineAttendance(cruiseId, snapshotId, actorUserId, ev, now);
        }
        if ("CHECK_IN".equals(evType)) {
            return executeOfflineCheckIn(cruiseId, actorUserId, ev, now);
        }
        throw error(BAD_REQUEST);
    }

    private UUID executeOfflineServiceUsage(
            UUID cruiseId, UUID shipId, UUID snapshotId, UUID deviceId, OfflineEventEnvelope ev, Instant now) {
        if (ev.cruiseOfferingId() == null || ev.qrToken() == null || ev.qrToken().isBlank()) {
            throw error(BAD_REQUEST);
        }
        Instant occurredAt = ev.occurredAt();

        // Historical POS placement at occurredAt (C07-F07)
        var placements = store.jdbc.queryForList("""
                SELECT id, ship_area_id FROM casms_core.pos_placement
                WHERE device_id = ? AND ship_id = ?
                  AND placed_at <= ? AND (released_at IS NULL OR released_at > ?)
                ORDER BY placed_at DESC LIMIT 1
                """, deviceId, shipId, Timestamp.from(occurredAt), Timestamp.from(occurredAt));
        if (placements.isEmpty()) {
            throw new OfflineReviewException("HISTORICAL_PLACEMENT_CONFLICT",
                    "Device was not placed in an active area at occurrence time");
        }
        UUID posPlacementId = uuid(placements.getFirst(), "id");
        UUID deviceAreaId = uuid(placements.getFirst(), "ship_area_id");

        var co = store.one("""
                SELECT co.id, co.offering_id, co.placement_id, co.supplier_id, co.menu_id,
                       co.ship_area_id_snapshot, o.location_type
                FROM casms_core.cruise_offering co
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE co.id = ? AND co.cruise_id = ?
                """, ev.cruiseOfferingId(), cruiseId);
        if (!"ONBOARD".equals(string(co, "location_type"))) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        UUID targetAreaId = uuid(co, "ship_area_id_snapshot");
        if (targetAreaId == null && uuid(co, "placement_id") != null) {
            targetAreaId = uuid(store.one("SELECT ship_area_id FROM casms_core.offering_placement WHERE id = ?",
                    uuid(co, "placement_id")), "ship_area_id");
        }
        if (targetAreaId != null && !deviceAreaId.equals(targetAreaId)) {
            throw new OfflineReviewException("HISTORICAL_PLACEMENT_CONFLICT",
                    "Offering area does not match device placement at occurrence time");
        }

        // Device offering scope check
        UUID masterOfferingId = uuid(co, "offering_id");
        long scopeCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ?", Long.class, deviceId);
        if (scopeCount > 0) {
            long allowed = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ? AND offering_id = ?",
                    Long.class, deviceId, masterOfferingId);
            if (allowed == 0) throw error(FORBIDDEN);
        }

        // Occurrence-time QR validation (C07-F03): valid at occurredAt even if expired at upload time!
        var qr = resolveQrAtOccurrence(ev.qrToken(), cruiseId, occurredAt);
        UUID bookingId = uuid(qr, "booking_id");
        UUID passengerId = uuid(qr, "booking_passenger_id");

        var bp = store.one("""
                SELECT bp.checkin_status, b.booking_status, b.payment_status
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE bp.id = ? AND bp.booking_id = ?
                """, passengerId, bookingId);
        if (!"CONFIRMED".equals(string(bp, "booking_status")) || !"PAID".equals(string(bp, "payment_status"))
                || !"CHECKED_IN".equals(string(bp, "checkin_status"))) {
            throw error(CONFLICT);
        }

        var ents = store.jdbc.queryForList("""
                SELECT id FROM casms_core.passenger_entitlement
                WHERE booking_passenger_id = ? AND cruise_offering_id = ? AND status = 'ACTIVE'
                """, passengerId, ev.cruiseOfferingId());
        if (ents.isEmpty()) throw error(FORBIDDEN);
        UUID entitlementId = uuid(ents.getFirst(), "id");

        UUID supplierId = uuid(co, "supplier_id");
        UUID menuId = uuid(co, "menu_id");
        List<UsageItemInput> items = ev.items() == null ? List.of() : ev.items();
        if (menuId != null && items.isEmpty()) {
            throw error(BAD_REQUEST);
        }
        Set<UUID> seenProd = new LinkedHashSet<>();
        for (UsageItemInput item : items) {
            if (item == null || item.productId() == null || item.quantity() == null
                    || item.quantity() <= 0 || item.quantity() > MAX_ITEM_QUANTITY
                    || !seenProd.add(item.productId())) {
                throw error(BAD_REQUEST);
            }
            if (menuId != null) {
                long inMenu = store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.supplier_menu_item WHERE menu_id = ? AND product_id = ? AND enabled = true",
                        Long.class, menuId, item.productId());
                if (inMenu == 0) throw error(UNPROCESSABLE_ENTITY);
            } else if (supplierId != null) {
                long owned = store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.product WHERE id = ? AND supplier_id = ? AND status = 'ACTIVE'",
                        Long.class, item.productId(), supplierId);
                if (owned == 0) throw error(UNPROCESSABLE_ENTITY);
            }
        }

        UUID usageId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.service_usage_event(
                    id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                    cruise_offering_id, supplier_id, menu_id, device_id, pos_placement_id, ship_id,
                    snapshot_id, occurred_at, received_at, sync_status, reversed)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OFFLINE_SYNCED', false)
                """, usageId, ev.clientEventId(), cruiseId, bookingId, passengerId, entitlementId,
                ev.cruiseOfferingId(), supplierId, menuId, deviceId, posPlacementId, shipId,
                snapshotId, Timestamp.from(occurredAt), Timestamp.from(now));

        for (UsageItemInput item : items) {
            store.jdbc.update("""
                    INSERT INTO casms_core.service_usage_item(id, usage_event_id, product_id, quantity)
                    VALUES (?, ?, ?, ?)
                    """, UUID.randomUUID(), usageId, item.productId(), item.quantity());
        }
        return usageId;
    }

    private UUID executeOfflineAttendance(
            UUID cruiseId, UUID snapshotId, UUID actorUserId, OfflineEventEnvelope ev, Instant now) {
        if (ev.cruiseOfferingId() == null || ev.offeringWindowId() == null
                || ev.qrToken() == null || ev.qrToken().isBlank()) {
            throw error(BAD_REQUEST);
        }
        Instant occurredAt = ev.occurredAt();
        var qr = resolveQrAtOccurrence(ev.qrToken(), cruiseId, occurredAt);
        UUID bookingId = uuid(qr, "booking_id");
        UUID passengerId = uuid(qr, "booking_passenger_id");

        var bp = store.one("""
                SELECT bp.checkin_status, b.booking_status, b.payment_status
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE bp.id = ? AND bp.booking_id = ?
                """, passengerId, bookingId);
        if (!"CONFIRMED".equals(string(bp, "booking_status")) || !"PAID".equals(string(bp, "payment_status"))
                || !"CHECKED_IN".equals(string(bp, "checkin_status"))) {
            throw error(CONFLICT);
        }

        var ents = store.jdbc.queryForList("""
                SELECT id FROM casms_core.passenger_entitlement
                WHERE booking_passenger_id = ? AND cruise_offering_id = ? AND status = 'ACTIVE'
                """, passengerId, ev.cruiseOfferingId());
        if (ents.isEmpty()) throw error(FORBIDDEN);
        UUID entitlementId = uuid(ents.getFirst(), "id");

        var win = store.one("""
                SELECT ow.id, ow.cruise_port_id, ow.starts_at, ow.ends_at, o.location_type
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE ow.id = ? AND ow.cruise_offering_id = ? AND ow.cruise_id = ?
                """, ev.offeringWindowId(), ev.cruiseOfferingId(), cruiseId);
        if (occurredAt.isBefore(instant(win, "starts_at")) || occurredAt.isAfter(instant(win, "ends_at"))) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        String locCtx = string(win, "location_type");
        UUID portId = uuid(win, "cruise_port_id");
        if ("ONSHORE".equals(locCtx) && portId == null) throw error(UNPROCESSABLE_ENTITY);

        UUID id = UUID.randomUUID();
        try {
            store.jdbc.update("""
                    INSERT INTO casms_core.activity_attendance(
                        id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                        cruise_offering_id, offering_window_id, location_context, cruise_port_id,
                        attendance_status, actor_user_id, snapshot_id, occurred_at, received_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ATTENDED', ?, ?, ?, ?)
                    """, id, ev.clientEventId(), cruiseId, bookingId, passengerId, entitlementId,
                    ev.cruiseOfferingId(), ev.offeringWindowId(), locCtx, portId,
                    actorUserId, snapshotId, Timestamp.from(occurredAt), Timestamp.from(now));
        } catch (DataIntegrityViolationException ex) {
            throw error(CONFLICT);
        }
        return id;
    }

    private UUID executeOfflineCheckIn(UUID cruiseId, UUID actorUserId, OfflineEventEnvelope ev, Instant now) {
        if (ev.bookingPassengerId() == null) throw error(BAD_REQUEST);
        var rows = store.jdbc.queryForList("""
                SELECT bp.id, bp.booking_id, bp.checkin_status, b.booking_status, b.payment_status
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE bp.id = ? AND b.cruise_id = ? FOR UPDATE OF bp
                """, ev.bookingPassengerId(), cruiseId);
        if (rows.isEmpty()) throw error(NOT_FOUND);
        var p = rows.getFirst();
        if (!"CONFIRMED".equals(string(p, "booking_status")) || !"PAID".equals(string(p, "payment_status"))) {
            throw error(CONFLICT);
        }
        if ("CHECKED_IN".equals(string(p, "checkin_status"))) throw error(CONFLICT);
        UUID bookingId = uuid(p, "booking_id");
        long verifiedTx = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.verified_bank_transaction WHERE booking_id = ?", Long.class, bookingId);
        if (verifiedTx == 0) throw error(CONFLICT);

        UUID eventId = UUID.randomUUID();
        store.jdbc.update("UPDATE casms_core.booking_passenger SET checkin_status = 'CHECKED_IN' WHERE id = ?",
                ev.bookingPassengerId());
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_checkin_event(
                    id, cruise_id, booking_id, booking_passenger_id, action, source, actor_user_id, occurred_at, note, created_at)
                VALUES (?, ?, ?, ?, 'CHECK_IN', 'OFFLINE_SYNC', ?, ?, ?, ?)
                """, eventId, cruiseId, bookingId, ev.bookingPassengerId(), actorUserId,
                Timestamp.from(ev.occurredAt()), trimOrNull(ev.note()), Timestamp.from(now));
        return eventId;
    }

    private UUID reprocessSanitizedEvent(Map<String, Object> inboxRow, UUID shipId, Instant now) {
        try {
            var node = json.readTree(string(inboxRow, "normalized_payload"));
            String evType = string(inboxRow, "event_type");
            UUID cruiseId = uuid(inboxRow, "cruise_id");
            UUID clientEventId = uuid(inboxRow, "client_event_id");
            UUID snapshotId = uuid(inboxRow, "snapshot_id");
            UUID deviceId = uuid(inboxRow, "device_id");
            UUID actorUserId = uuid(inboxRow, "actor_user_id");
            Instant occurredAt = instant(inboxRow, "occurred_at");

            if ("SERVICE_USAGE".equals(evType)) {
                UUID coId = UUID.fromString(node.path("cruiseOfferingId").asText());
                String qrHash = node.path("qrTokenHash").asText(null);
                if (qrHash == null || deviceId == null) throw error(CONFLICT);
                var qr = resolveQrByHashAtOccurrence(qrHash, cruiseId, occurredAt);
                UUID bookingId = uuid(qr, "booking_id");
                UUID passengerId = uuid(qr, "booking_passenger_id");
                var co = store.one("SELECT supplier_id, menu_id FROM casms_core.cruise_offering WHERE id = ? AND cruise_id = ?", coId, cruiseId);
                var ents = store.jdbc.queryForList(
                        "SELECT id FROM casms_core.passenger_entitlement WHERE booking_passenger_id = ? AND cruise_offering_id = ? AND status = 'ACTIVE'",
                        passengerId, coId);
                if (ents.isEmpty()) throw error(FORBIDDEN);
                var pls = store.jdbc.queryForList(
                        "SELECT id FROM casms_core.pos_placement WHERE device_id = ? AND ship_id = ? ORDER BY placed_at DESC LIMIT 1",
                        deviceId, shipId);
                if (pls.isEmpty()) throw error(CONFLICT);
                UUID usageId = UUID.randomUUID();
                store.jdbc.update("""
                        INSERT INTO casms_core.service_usage_event(
                            id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                            cruise_offering_id, supplier_id, menu_id, device_id, pos_placement_id, ship_id,
                            snapshot_id, occurred_at, received_at, sync_status, reversed)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OFFLINE_SYNCED', false)
                        """, usageId, clientEventId, cruiseId, bookingId, passengerId, uuid(ents.getFirst(), "id"),
                        coId, uuid(co, "supplier_id"), uuid(co, "menu_id"), deviceId, uuid(pls.getFirst(), "id"), shipId,
                        snapshotId, Timestamp.from(occurredAt), Timestamp.from(now));
                if (node.has("items") && node.get("items").isArray()) {
                    for (var it : node.get("items")) {
                        store.jdbc.update("""
                                INSERT INTO casms_core.service_usage_item(id, usage_event_id, product_id, quantity)
                                VALUES (?, ?, ?, ?)
                                """, UUID.randomUUID(), usageId,
                                UUID.fromString(it.path("productId").asText()), it.path("quantity").asInt());
                    }
                }
                return usageId;
            }
            if ("CHECK_IN".equals(evType)) {
                UUID paxId = UUID.fromString(node.path("bookingPassengerId").asText());
                return executeOfflineCheckIn(cruiseId, actorUserId,
                        new OfflineEventEnvelope(clientEventId, evType, occurredAt, null, null, paxId, null, null,
                                node.path("note").asText(null)), now);
            }
            throw error(CONFLICT);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw error(CONFLICT);
        }
    }

    private Map<String, Object> resolveQrAtOccurrence(String qrToken, UUID expectedCruiseId, Instant occurredAt) {
        return resolveQrByHashAtOccurrence(sha256Hex(qrToken.trim()), expectedCruiseId, occurredAt);
    }

    private Map<String, Object> resolveQrByHashAtOccurrence(String tokenHash, UUID expectedCruiseId, Instant occurredAt) {
        var rows = store.jdbc.queryForList(
                "SELECT * FROM casms_core.passenger_qr_credential WHERE token_hash = ?", tokenHash);
        if (rows.isEmpty()) throw error(UNAUTHORIZED);
        var qr = rows.getFirst();
        if (!expectedCruiseId.equals(uuid(qr, "cruise_id"))) {
            throw error(FORBIDDEN);
        }
        Instant issuedAt = instant(qr, "issued_at");
        Instant expiresAt = instant(qr, "expires_at");
        Instant revokedAt = instant(qr, "revoked_at");
        String status = string(qr, "status");
        if (revokedAt != null && !occurredAt.isBefore(revokedAt)) {
            throw new OfflineReviewException("QR_REVOKED_BEFORE_OCCURRENCE",
                    "Passenger QR was revoked before event occurrence time");
        }
        if ("REVOKED".equals(status) && revokedAt == null) {
            throw new OfflineReviewException("QR_REVOKED_BEFORE_OCCURRENCE",
                    "Passenger QR is revoked");
        }
        if ((issuedAt != null && occurredAt.isBefore(issuedAt))
                || (expiresAt != null && !occurredAt.isBefore(expiresAt))) {
            throw error(UNAUTHORIZED); // Invalid at occurrence time!
        }
        return qr;
    }

    private Map<String, Object> authenticateSession(
            CorePrincipal actor, String deviceToken, String sessionToken, boolean allowPostGraceUpload) {
        var sessions = store.jdbc.queryForList(
                "SELECT * FROM casms_core.offline_session WHERE session_token_hash = ?",
                sha256Hex(sessionToken.trim()));
        if (sessions.isEmpty()) throw error(UNAUTHORIZED);
        var session = sessions.getFirst();
        if (!"ACTIVE".equals(string(session, "status"))) throw error(UNAUTHORIZED);
        Instant uploadUntil = instant(session, "upload_valid_until");
        if (uploadUntil == null) uploadUntil = instant(session, "expires_at");
        if (!allowPostGraceUpload && !clock.now().isBefore(uploadUntil)) {
            throw error(UNAUTHORIZED);
        }
        String actorType = string(session, "actor_type");
        if ("DEVICE".equals(actorType)) {
            var dev = authenticateDevice(deviceToken);
            if (!dev.deviceId().equals(uuid(session, "device_id"))) throw error(FORBIDDEN);
        } else {
            if (actor == null || !actor.id().equals(uuid(session, "actor_user_id"))) throw error(FORBIDDEN);
            store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
            if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
                requireAssignedRole(actor.id(), uuid(session, "cruise_id"), actor.role().name());
            }
        }
        return session;
    }

    private record DevicePrincipal(UUID deviceId, UUID shipId) {}

    private DevicePrincipal authenticateDevice(String deviceToken) {
        if (deviceToken == null || deviceToken.isBlank()) throw error(UNAUTHORIZED);
        var rows = store.jdbc.queryForList("""
                SELECT c.device_id, c.ship_id, c.status AS cred_status, c.expires_at, d.status AS dev_status
                FROM casms_core.pos_device_credential c
                JOIN casms_core.pos_device d ON d.id = c.device_id
                WHERE c.secret_hash = ?
                """, sha256Hex(deviceToken.trim()));
        if (rows.isEmpty()) throw error(UNAUTHORIZED);
        var r = rows.getFirst();
        if (!"ACTIVE".equals(string(r, "cred_status")) || !"ACTIVE".equals(string(r, "dev_status"))
                || !clock.now().isBefore(instant(r, "expires_at"))) {
            throw error(UNAUTHORIZED);
        }
        return new DevicePrincipal(uuid(r, "device_id"), uuid(r, "ship_id"));
    }

    private void authorizeSyncViewer(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER, ACTIVITY_SERVICE_MANAGER, STAFF_MANAGER, FINANCE_OFFICER);
        var c = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(c, "ship_id"));
        } else if (actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }
    }

    private void requireAssignedRole(UUID userId, UUID cruiseId, String assignmentType) {
        long cnt = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.cruise_manager
                WHERE cruise_id = ? AND manager_user_id = ? AND assignment_type = ? AND active = true
                """, Long.class, cruiseId, userId, assignmentType);
        if (cnt == 0) throw error(FORBIDDEN);
    }

    private boolean isAuthorizedForEventType(String actorType, HumanRole role, String evType) {
        if ("DEVICE".equals(actorType)) return "SERVICE_USAGE".equals(evType);
        if (role == OPERATIONS_MANAGER || role == STAFF_MANAGER) {
            return "CHECK_IN".equals(evType) || "ACTIVITY_ATTENDANCE".equals(evType);
        }
        if (role == ACTIVITY_SERVICE_MANAGER) {
            return "ACTIVITY_ATTENDANCE".equals(evType);
        }
        return false;
    }

    private long computeNextSnapshotVersion(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId) {
        Long maxVer = "DEVICE".equals(actorType)
                ? store.jdbc.queryForObject(
                        "SELECT COALESCE(MAX(snapshot_version), 0) FROM casms_core.offline_operational_snapshot WHERE cruise_id = ? AND device_id = ?",
                        Long.class, cruiseId, deviceId)
                : store.jdbc.queryForObject(
                        "SELECT COALESCE(MAX(snapshot_version), 0) FROM casms_core.offline_operational_snapshot WHERE cruise_id = ? AND actor_user_id = ?",
                        Long.class, cruiseId, actorUserId);
        return (maxVer == null ? 0L : maxVer) + 1L;
    }

    private void ensureSyncStateAndSource(
            UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId,
            UUID sessionId, UUID snapshotId, Instant now) {
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, updated_at)
                VALUES (?, 'COLLECTING', ?)
                ON CONFLICT (cruise_id) DO NOTHING
                """, cruiseId, Timestamp.from(now));

        var existing = findSyncSource(cruiseId, actorType, deviceId, actorUserId);
        if (existing.isEmpty()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_sync_source(
                        id, cruise_id, source_type, device_id, actor_user_id,
                        latest_session_id, latest_snapshot_id, source_status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'EXPECTED', ?, ?)
                    """, UUID.randomUUID(), cruiseId, actorType, deviceId, actorUserId,
                    sessionId, snapshotId, Timestamp.from(now), Timestamp.from(now));
        } else {
            store.jdbc.update("""
                    UPDATE casms_core.cruise_sync_source
                    SET latest_session_id = ?, latest_snapshot_id = ?, updated_at = ?
                    WHERE id = ?
                    """, sessionId, snapshotId, Timestamp.from(now), uuid(existing.getFirst(), "id"));
        }
    }

    private void markSourceUploadingIfExpected(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId, Instant now) {
        var existing = findSyncSource(cruiseId, actorType, deviceId, actorUserId);
        if (!existing.isEmpty() && "EXPECTED".equals(string(existing.getFirst(), "source_status"))) {
            store.jdbc.update("UPDATE casms_core.cruise_sync_source SET source_status = 'UPLOADING', updated_at = ? WHERE id = ?",
                    Timestamp.from(now), uuid(existing.getFirst(), "id"));
        }
    }

    private List<Map<String, Object>> findSyncSource(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId) {
        return "DEVICE".equals(actorType)
                ? store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND device_id = ?", cruiseId, deviceId)
                : store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND actor_user_id = ?", cruiseId, actorUserId);
    }

    private String recomputeSyncState(UUID cruiseId, String cruiseStatus, Instant now) {
        var states = store.jdbc.queryForList("SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        if (!states.isEmpty() && "CLOSED".equals(string(states.getFirst(), "sync_status"))) {
            return "CLOSED";
        }
        int openReviews = countInbox(cruiseId, "NEEDS_REVIEW");
        int unrecSources = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND source_status <> 'RECONCILED'",
                Integer.class, cruiseId);
        String next;
        if (!"COMPLETED".equals(cruiseStatus)) {
            next = "COLLECTING";
        } else if (openReviews > 0) {
            next = "REVIEW_REQUIRED";
        } else if (unrecSources > 0) {
            next = "AWAITING_SYNC";
        } else {
            next = "READY_TO_CLOSE";
        }
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET sync_status = EXCLUDED.sync_status, updated_at = EXCLUDED.updated_at
                """, cruiseId, next, Timestamp.from(now));
        return next;
    }

    private String currentSyncStatus(UUID cruiseId) {
        var rows = store.jdbc.queryForList("SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        return rows.isEmpty() ? "NOT_STARTED" : string(rows.getFirst(), "sync_status");
    }

    private int countInbox(UUID cruiseId, String status) {
        Integer c = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND status = ?",
                Integer.class, cruiseId, status);
        return c == null ? 0 : c;
    }

    private void recordInbox(
            UUID clientEventId, UUID sessionId, UUID snapshotId, UUID cruiseId, String eventType,
            String actorType, UUID deviceId, UUID actorUserId, String fp,
            Instant occurredAt, Instant receivedAt, String status, String reasonCode,
            String note, UUID domainEntityId, String normalizedPayloadJson, String resolutionStatus) {
        String clippedNote = note == null ? null : (note.length() > 380 ? note.substring(0, 380) : note);
        store.jdbc.update("""
                INSERT INTO casms_core.offline_event_inbox(
                    id, client_event_id, session_id, snapshot_id, cruise_id, event_type,
                    actor_type, device_id, actor_user_id, payload_fingerprint,
                    occurred_at, received_at, status, reason_code, note,
                    domain_entity_id, normalized_payload, is_legacy_v34, resolution_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), false, ?)
                """, UUID.randomUUID(), clientEventId, sessionId, snapshotId, cruiseId, eventType,
                actorType, deviceId, actorUserId, fp,
                Timestamp.from(occurredAt), Timestamp.from(receivedAt), status, reasonCode, clippedNote,
                domainEntityId, normalizedPayloadJson, resolutionStatus);
    }

    private OfflineReviewItemView toReviewView(Map<String, Object> r) {
        return new OfflineReviewItemView(
                uuid(r, "id"), uuid(r, "client_event_id"), uuid(r, "session_id"), uuid(r, "snapshot_id"),
                uuid(r, "cruise_id"), string(r, "event_type"), string(r, "actor_type"),
                uuid(r, "device_id"), uuid(r, "actor_user_id"),
                instant(r, "occurred_at"), instant(r, "received_at"),
                string(r, "status"), string(r, "reason_code"), string(r, "note"),
                uuid(r, "domain_entity_id"), Boolean.TRUE.equals(r.get("is_legacy_v34")),
                string(r, "resolution_status"), uuid(r, "resolved_by"), instant(r, "resolved_at"),
                string(r, "resolution_note"), string(r, "normalized_payload"));
    }

    private String buildSanitizedPayloadJson(String evType, OfflineEventEnvelope ev) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eventType", evType);
        if (ev.cruiseOfferingId() != null) m.put("cruiseOfferingId", ev.cruiseOfferingId().toString());
        if (ev.offeringWindowId() != null) m.put("offeringWindowId", ev.offeringWindowId().toString());
        if (ev.bookingPassengerId() != null) m.put("bookingPassengerId", ev.bookingPassengerId().toString());
        // NEVER store plaintext qrToken — store SHA-256 hash only!
        if (ev.qrToken() != null && !ev.qrToken().isBlank()) {
            m.put("qrTokenHash", sha256Hex(ev.qrToken().trim()));
        }
        if (ev.items() != null && !ev.items().isEmpty()) {
            List<Map<String, Object>> cleanItems = new ArrayList<>();
            for (UsageItemInput it : ev.items()) {
                if (it != null) {
                    Map<String, Object> im = new LinkedHashMap<>();
                    im.put("productId", it.productId() == null ? null : it.productId().toString());
                    im.put("quantity", it.quantity());
                    cleanItems.add(im);
                }
            }
            m.put("items", cleanItems);
        }
        if (ev.note() != null && !ev.note().isBlank()) m.put("note", ev.note().trim());
        return toJson(m);
    }

    private String computeCanonicalFingerprint(
            UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId,
            UUID snapshotId, String evType, OfflineEventEnvelope ev) {
        StringBuilder sb = new StringBuilder();
        sb.append(ev.clientEventId()).append('|').append(evType).append('|')
                .append(cruiseId).append('|').append(actorType).append('|')
                .append(deviceId).append('|').append(actorUserId).append('|')
                .append(snapshotId).append('|').append(ev.occurredAt()).append('|')
                .append(ev.cruiseOfferingId()).append('|').append(ev.offeringWindowId()).append('|')
                .append(ev.bookingPassengerId()).append('|')
                .append(ev.qrToken() == null || ev.qrToken().isBlank() ? "null" : sha256Hex(ev.qrToken().trim()));
        if (ev.items() != null) {
            ev.items().stream()
                    .filter(Objects::nonNull)
                    .sorted(Comparator.comparing(i -> String.valueOf(i.productId())))
                    .forEach(i -> sb.append('|').append(i.productId()).append(':').append(i.quantity()));
        }
        return sha256Hex(sb.toString());
    }

    private String signSnapshot(
            UUID snapshotId, UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId,
            long version, String payloadChecksum, Instant captureValidUntil) {
        String data = snapshotId + "|" + cruiseId + "|" + actorType + "|" + deviceId + "|"
                + actorUserId + "|" + version + "|" + payloadChecksum + "|" + captureValidUntil;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] sig = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : sig) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Snapshot HMAC failed", ex);
        }
    }

    private String toJson(Object obj) {
        try {
            return json.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON serialization failed", ex);
        }
    }

    private static String classifySanitizedReason(Exception ex) {
        if (ex instanceof ResponseStatusException rse) {
            int code = rse.getStatusCode().value();
            if (code == 400) return "INVALID_PAYLOAD";
            if (code == 401) return "INVALID_CREDENTIAL_OR_QR";
            if (code == 403) return "NOT_ENTITLED_OR_FORBIDDEN";
            if (code == 404) return "RESOURCE_NOT_FOUND";
            if (code == 409) return "STATE_CONFLICT";
            if (code == 422) return "BUSINESS_RULE_VIOLATION";
        }
        if (ex instanceof DataIntegrityViolationException) return "DATA_INTEGRITY_CONFLICT";
        return "VALIDATION_FAILED";
    }

    private static String sanitizeErrorMessage(String reasonCode) {
        return switch (reasonCode) {
            case "INVALID_PAYLOAD" -> "Invalid event payload or item quantities";
            case "INVALID_CREDENTIAL_OR_QR" -> "Invalid or expired QR credential at occurrence time";
            case "NOT_ENTITLED_OR_FORBIDDEN" -> "Passenger or device lacks entitlement/scope for offering";
            case "RESOURCE_NOT_FOUND" -> "Referenced offering, passenger or window not found";
            case "STATE_CONFLICT" -> "Passenger check-in or voyage state conflict";
            case "BUSINESS_RULE_VIOLATION" -> "Offering menu/location or window rule violated";
            case "DATA_INTEGRITY_CONFLICT" -> "Duplicate or conflicting domain record";
            default -> "Event validation failed";
        };
    }

    private static final class OfflineReviewException extends RuntimeException {
        final String reasonCode;
        OfflineReviewException(String reasonCode, String message) {
            super(message);
            this.reasonCode = reasonCode;
        }
    }

    private static String randomOpaqueToken() {
        byte[] buf = new byte[32];
        new java.security.SecureRandom().nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    private static String sha256Hex(String input) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : d) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String trimOrNull(String v) { return (v == null || v.isBlank()) ? null : v.trim(); }
    private static UUID uuid(Map<String, Object> r, String k) { return (UUID) r.get(k); }
    private static String string(Map<String, Object> r, String k) { return r.get(k) == null ? null : r.get(k).toString(); }
    private static Instant instant(Map<String, Object> r, String k) {
        Object v = r.get(k);
        return v == null ? null : ((Timestamp) v).toInstant();
    }
}
