package com.casms.coreiam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static com.casms.coreiam.OfflineEventFingerprint.normalizeText;
import static com.casms.coreiam.OfflineEventFingerprint.sha256Hex;
import static com.casms.coreiam.OfflineSyncDtos.*;
import static com.casms.coreiam.TripOpsDtos.*;
import static org.springframework.http.HttpStatus.*;

@Service
class OfflineSyncService {
    private static final int MAX_OFFLINE_BATCH = 200;
    private static final int MAX_MANIFEST_EVENTS = 5000;
    private static final int MAX_ITEM_QUANTITY = 100;
    private static final Duration FUTURE_CLOCK_SKEW = Duration.ofSeconds(30);
    private static final Duration CHECKIN_PRE_DEPARTURE_WINDOW = Duration.ofHours(12);

    private final CatalogStore store;
    private final FleetAccess fleet;
    private final BookingClock clock;
    private final ObjectMapper json;
    private final ObjectMapper canonicalJson;
    private final SnapshotSigningKeyProvider keyProvider;
    private final String legacyHmacSecret;
    private final int maxCaptureDays;
    private final int uploadGraceDays;

    OfflineSyncService(
            CatalogStore store,
            FleetAccess fleet,
            BookingClock clock,
            ObjectMapper json,
            SnapshotSigningKeyProvider keyProvider,
            @Value("${coreiam.token-secret:dev-secret-change-me}") String legacyHmacSecret,
            @Value("${coreiam.offline.max-capture-days:30}") int maxCaptureDays,
            @Value("${coreiam.offline.upload-grace-days:7}") int uploadGraceDays) {
        this.store = store;
        this.fleet = fleet;
        this.clock = clock;
        this.json = json;
        this.canonicalJson = json.copy().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        this.keyProvider = keyProvider;
        this.legacyHmacSecret = legacyHmacSecret;
        this.maxCaptureDays = Math.max(1, maxCaptureDays);
        this.uploadGraceDays = Math.max(1, uploadGraceDays);
    }

    // =========================================================================
    // R08: Asymmetric Public Key Distribution for Offline POS Verification
    // =========================================================================

    @Transactional(readOnly = true)
    SnapshotPublicKeyView getSnapshotPublicKey(CorePrincipal actor, String deviceToken) {
        if (deviceToken != null && !deviceToken.isBlank()) {
            authenticateDevice(deviceToken);
        } else if (actor != null) {
            store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER);
        } else {
            throw error(UNAUTHORIZED);
        }
        List<TrustedSnapshotPublicKey> trusted = keyProvider.trustedKeys().stream()
                .map(k -> new TrustedSnapshotPublicKey(k.keyId(), k.algorithm(), k.format(), k.publicKeyBase64(), k.active()))
                .toList();
        return new SnapshotPublicKeyView(
                keyProvider.keyId(), keyProvider.algorithm(), SnapshotSigningKeyProvider.PUBLIC_KEY_FORMAT,
                keyProvider.publicKeyBase64(), trusted);
    }

    // =========================================================================
    // R01: Freeze Expected POS Sources on Departure & Explicit Zero-Source Confirm
    // =========================================================================

    void freezeExpectedSourcesOnDeparture(UUID cruiseId, UUID shipId, UUID actorUserId, Instant now) {
        // Determine expected POS devices from active placed POS devices serving this cruise's ONBOARD offerings
        var onboardOfferings = store.jdbc.queryForList("""
                SELECT co.offering_id, COALESCE(co.ship_area_id_snapshot, op.ship_area_id) AS area_id
                FROM casms_core.cruise_offering co
                JOIN casms_core.offering o ON o.id = co.offering_id
                LEFT JOIN casms_core.offering_placement op ON op.id = co.placement_id
                WHERE co.cruise_id = ? AND o.location_type = 'ONBOARD'
                """, cruiseId);

        Set<UUID> offeringIds = new LinkedHashSet<>();
        Set<UUID> offeringAreas = new LinkedHashSet<>();
        for (var o : onboardOfferings) {
            if (uuid(o, "offering_id") != null) offeringIds.add(uuid(o, "offering_id"));
            if (uuid(o, "area_id") != null) offeringAreas.add(uuid(o, "area_id"));
        }

        int frozenCount = 0;
        if (!offeringIds.isEmpty()) {
            var activeDevices = store.jdbc.queryForList("""
                    SELECT d.id AS device_id, p.id AS placement_id, p.ship_area_id
                    FROM casms_core.pos_device d
                    JOIN casms_core.pos_placement p ON p.device_id = d.id AND p.ship_id = d.ship_id AND p.released_at IS NULL
                    WHERE d.ship_id = ? AND d.status = 'ACTIVE'
                    ORDER BY d.id ASC
                    """, shipId);

            for (var dev : activeDevices) {
                UUID devId = uuid(dev, "device_id");
                UUID devArea = uuid(dev, "ship_area_id");
                UUID placementId = uuid(dev, "placement_id");
                if (!offeringAreas.contains(devArea)) continue;

                var scopes = store.jdbc.queryForList(
                        "SELECT offering_id FROM casms_core.pos_device_offering_scope WHERE device_id = ?",
                        UUID.class, devId);
                if (!scopes.isEmpty() && scopes.stream().noneMatch(offeringIds::contains)) continue;

                var existing = findSyncSource(cruiseId, "DEVICE", devId, null);
                if (existing.isEmpty()) {
                    store.jdbc.update("""
                            INSERT INTO casms_core.cruise_sync_source(
                                id, cruise_id, source_type, origin_kind, device_id, preparation_placement_id,
                                source_status, created_at, updated_at)
                            VALUES (?, ?, 'DEVICE', 'PREPARATION_FROZEN', ?, ?, 'EXPECTED', ?, ?)
                            """, UUID.randomUUID(), cruiseId, devId, placementId, Timestamp.from(now), Timestamp.from(now));
                } else {
                    store.jdbc.update("""
                            UPDATE casms_core.cruise_sync_source
                            SET origin_kind = 'PREPARATION_FROZEN', preparation_placement_id = COALESCE(preparation_placement_id, ?),
                                updated_at = ?
                            WHERE id = ?
                            """, placementId, Timestamp.from(now), uuid(existing.getFirst(), "id"));
                }
                frozenCount++;
            }
        }

        store.jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(
                    cruise_id, sync_status, source_inventory_status, inventory_frozen_at, inventory_frozen_by, inventory_note, updated_at)
                VALUES (?, 'COLLECTING', 'FROZEN', ?, ?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE
                SET source_inventory_status = CASE
                        WHEN casms_core.cruise_sync_state.source_inventory_status = 'VERIFIED_ZERO_SOURCES' AND ? = 0
                        THEN 'VERIFIED_ZERO_SOURCES' ELSE 'FROZEN' END,
                    inventory_frozen_at = COALESCE(casms_core.cruise_sync_state.inventory_frozen_at, EXCLUDED.inventory_frozen_at),
                    inventory_frozen_by = COALESCE(casms_core.cruise_sync_state.inventory_frozen_by, EXCLUDED.inventory_frozen_by),
                    updated_at = EXCLUDED.updated_at
                """, cruiseId, Timestamp.from(now), actorUserId,
                "Frozen at voyage departure (" + frozenCount + " expected POS sources)", Timestamp.from(now), frozenCount);

        recordSyncAudit(cruiseId, "INVENTORY_FROZEN", "HUMAN", actorUserId, null, null, null,
                Map.of("frozenPosSourceCount", frozenCount), "Frozen expected POS inventory on departure", now);
    }

    @Transactional
    CruiseSyncStatusView confirmZeroSources(CorePrincipal actor, UUID cruiseId, ZeroSourceConfirmRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (req == null || req.note() == null || req.note().isBlank() || req.note().trim().length() > 500) {
            throw error(BAD_REQUEST);
        }
        if (isCruiseSyncClosed(cruiseId)) {
            throw error(CONFLICT);
        }
        // Canonical lock order: cruise row FIRST
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        long finalizedStl = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.supplier_settlement WHERE cruise_id = ? AND status IN ('FINALIZED','PAID')",
                Long.class, cruiseId);
        if (finalizedStl > 0) {
            throw new ResponseStatusException(CONFLICT, "FINALIZED_SETTLEMENT_EXISTS");
        }
        var existingStates = store.jdbc.queryForList(
                "SELECT sync_status, source_inventory_status FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE",
                cruiseId);
        if (!existingStates.isEmpty() && "CLOSED".equals(string(existingStates.getFirst(), "sync_status"))) {
            throw new ResponseStatusException(CONFLICT, "SYNC_ALREADY_CLOSED");
        }
        int srcCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ?", Integer.class, cruiseId);
        if (srcCount > 0) {
            throw new ResponseStatusException(CONFLICT, "EXPECTED_SOURCES_EXIST");
        }
        // Safe idempotent retry when already VERIFIED_ZERO_SOURCES and not CLOSED: preserve original evidence
        if (!existingStates.isEmpty()
                && "VERIFIED_ZERO_SOURCES".equals(string(existingStates.getFirst(), "source_inventory_status"))) {
            return getCruiseSyncStatus(actor, cruiseId);
        }
        Instant now = clock.now();
        String note = req.note().trim();
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_sync_state(
                    cruise_id, sync_status, source_inventory_status, inventory_frozen_at, inventory_frozen_by, inventory_note, updated_at)
                VALUES (?, 'COLLECTING', 'VERIFIED_ZERO_SOURCES', ?, ?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE
                SET source_inventory_status = 'VERIFIED_ZERO_SOURCES',
                    inventory_frozen_at = EXCLUDED.inventory_frozen_at,
                    inventory_frozen_by = EXCLUDED.inventory_frozen_by,
                    inventory_note = EXCLUDED.inventory_note,
                    updated_at = EXCLUDED.updated_at
                """, cruiseId, Timestamp.from(now), actor.id(), note, Timestamp.from(now));

        recordSyncAudit(cruiseId, "ZERO_SOURCES_VERIFIED", "HUMAN", actor.id(), null, null, null,
                Map.of("confirmedZeroSources", true), note, now);
        recomputeSyncState(cruiseId, string(cruise, "status"), now);
        return getCruiseSyncStatus(actor, cruiseId);
    }

    // =========================================================================
    // CLEAN-07A & R07/R08: Operational Snapshot & Extended Offline Session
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

        Instant now = clock.now().truncatedTo(ChronoUnit.MICROS);
        Instant depAt = instant(cruise, "departure_at");
        Instant retAt = instant(cruise, "return_at");
        int maxHours = maxCaptureDays * 24;
        // R07: Capture validity NEVER widens backward before session issuance!
        Instant captureValidFrom = now;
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
        captureValidUntil = captureValidUntil.truncatedTo(ChronoUnit.MICROS);
        Instant uploadValidUntil = captureValidUntil.plus(Duration.ofDays(uploadGraceDays));

        long nextVer = computeNextSnapshotVersion(cruiseId, actorType, deviceId, actorUserId);
        OperationalSnapshotPayload payload = buildSnapshotPayload(
                cruiseId, string(cruise, "code"), shipId, actorType, deviceId, actorUserId,
                posPlacementId, shipAreaId, depAt, retAt);
        String canonicalPayload = toCanonicalJson(payload);
        String payloadChecksum = sha256Hex(canonicalPayload);
        UUID snapshotId = UUID.randomUUID();
        String keyId = keyProvider.keyId();
        String sigEnvelope = snapshotSigningEnvelope(
                snapshotId, cruiseId, shipId, actorType, deviceId, actorUserId, posPlacementId,
                nextVer, now, captureValidFrom, captureValidUntil, payloadChecksum, keyId);
        String sig = keyProvider.sign(sigEnvelope);

        store.jdbc.update("""
                INSERT INTO casms_core.offline_operational_snapshot(
                    id, cruise_id, ship_id, actor_type, device_id, actor_user_id, pos_placement_id,
                    snapshot_version, payload_json, canonical_payload, payload_checksum,
                    signature_algorithm, signing_key_id, server_signature,
                    capture_valid_from, capture_valid_until, issued_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                """, snapshotId, cruiseId, shipId, actorType, deviceId, actorUserId, posPlacementId,
                nextVer, canonicalPayload, canonicalPayload, payloadChecksum,
                keyProvider.algorithm(), keyId, sig,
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
        var session = authenticateSession(actor, deviceToken, sessionToken, false, false);
        UUID snapshotId = uuid(session, "snapshot_id");
        if (snapshotId == null) throw error(NOT_FOUND);
        var snap = store.one("SELECT * FROM casms_core.offline_operational_snapshot WHERE id = ?", snapshotId);
        verifySnapshotIntegrity(snap);
        String payloadOut = string(snap, "canonical_payload");
        if (payloadOut == null) payloadOut = string(snap, "payload_json");

        return new OperationalSnapshotView(
                snapshotId, ((Number) snap.get("snapshot_version")).longValue(),
                uuid(session, "id"), uuid(snap, "cruise_id"), uuid(snap, "ship_id"),
                string(snap, "actor_type"), uuid(snap, "device_id"), uuid(snap, "actor_user_id"),
                uuid(snap, "pos_placement_id"), instant(snap, "issued_at"),
                instant(snap, "capture_valid_from"), instant(snap, "capture_valid_until"),
                instant(session, "upload_valid_until"), string(snap, "payload_checksum"),
                string(snap, "signature_algorithm"), string(snap, "signing_key_id"),
                string(snap, "server_signature"), payloadOut);
    }

    // =========================================================================
    // CLEAN-07.1 (R02/R04/R05/R06/R07): Batch Synchronization & Idempotency
    // =========================================================================

    @Transactional
    OfflineSyncBatchResponse syncOfflineBatch(CorePrincipal actor, String deviceToken, OfflineSyncBatchRequest req) {
        if (req == null || req.sessionToken() == null || req.sessionToken().isBlank() || req.events() == null) {
            throw error(BAD_REQUEST);
        }
        if (req.events().size() > MAX_OFFLINE_BATCH) {
            throw error(BAD_REQUEST);
        }
        // R04: Allow OPS historical recovery upload of an existing DEVICE session when device was revoked/damaged
        var session = authenticateSession(actor, deviceToken, req.sessionToken(), true, true);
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

        // R06: Consistent locking order — ALWAYS lock cruise row FIRST!
        var cruise = store.one("""
                SELECT id, ship_id, status, departure_at, return_at, actual_departure_at, actual_return_at
                FROM casms_core.cruise WHERE id = ? FOR UPDATE
                """, cruiseId);
        UUID shipId = uuid(cruise, "ship_id");
        String cruiseStatus = string(cruise, "status");
        Instant plannedDep = instant(cruise, "departure_at");
        Instant actDep = instant(cruise, "actual_departure_at");
        Instant actRet = instant(cruise, "actual_return_at");

        var syncStates = store.jdbc.queryForList(
                "SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE", cruiseId);
        boolean isClosed = !syncStates.isEmpty() && "CLOSED".equals(string(syncStates.getFirst(), "sync_status"));
        if (isClosed && req.events().isEmpty()) {
            throw error(CONFLICT);
        }

        // Load & verify snapshot once for this batch (R04 & R08)
        JsonNode snapshotNode = null;
        Instant snapFrom = captureFrom;
        Instant snapUntil = captureUntil;
        if (snapshotId != null) {
            var snapRow = store.one("SELECT * FROM casms_core.offline_operational_snapshot WHERE id = ?", snapshotId);
            verifySnapshotIntegrity(snapRow);
            if (!cruiseId.equals(uuid(snapRow, "cruise_id"))
                    || !actorType.equals(string(snapRow, "actor_type"))
                    || !Objects.equals(deviceId, uuid(snapRow, "device_id"))
                    || !Objects.equals(actorUserId, uuid(snapRow, "actor_user_id"))) {
                throw error(CONFLICT);
            }
            snapFrom = instant(snapRow, "capture_valid_from");
            snapUntil = instant(snapRow, "capture_valid_until");
            snapshotNode = parseJson(string(snapRow, "canonical_payload") != null
                    ? string(snapRow, "canonical_payload") : string(snapRow, "payload_json"));
        }

        HumanRole humanRole = "HUMAN".equals(actorType) ? resolveHumanRole(actor, actorUserId) : null;
        int accepted = 0, duplicate = 0, rejected = 0, needsReview = 0;
        boolean newCaptureAccepted = false;
        List<OfflineEventResult> results = new ArrayList<>();

        for (OfflineEventEnvelope ev : req.events()) {
            if (ev == null || ev.clientEventId() == null || ev.eventType() == null || ev.occurredAt() == null) {
                if (isClosed) throw error(CONFLICT);
                rejected++;
                results.add(new OfflineEventResult(
                        ev == null ? null : ev.clientEventId(), "REJECTED", null,
                        "Missing required envelope fields", null, "INVALID_ENVELOPE"));
                continue;
            }
            String evType = ev.eventType().trim().toUpperCase();
            if (!List.of("SERVICE_USAGE", "ACTIVITY_ATTENDANCE", "CHECK_IN").contains(evType)) {
                if (isClosed) throw error(CONFLICT);
                rejected++;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                        "Unsupported event type", null, "UNSUPPORTED_EVENT_TYPE"));
                continue;
            }

            // R05: Serialize concurrent retries of the same clientEventId across online & offline
            store.jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtextextended('casms-offline-ev:' || ?, 0))",
                    Object.class, ev.clientEventId().toString());

            String qrHash = (ev.qrToken() == null || ev.qrToken().isBlank()) ? null : sha256Hex(ev.qrToken().trim());
            String fp = OfflineEventFingerprint.compute(
                    evType, ev.clientEventId(), cruiseId, actorType, deviceId, actorUserId,
                    ev.occurredAt(), ev.cruiseOfferingId(), ev.offeringWindowId(), ev.bookingPassengerId(),
                    qrHash, ev.items(), ev.note());
            String normPayloadJson = buildSanitizedPayloadJson(evType, ev, qrHash);

            // 1. Check unified idempotency across inbox + service_usage_event + activity_attendance (R05)
            OfflineEventResult dupOrConflict = checkUnifiedIdempotencyForOffline(
                    ev.clientEventId(), evType, cruiseId, actorType, deviceId, actorUserId, fp, ev, qrHash);
            if (dupOrConflict != null) {
                if ("DUPLICATE".equals(dupOrConflict.status())) {
                    duplicate++;
                    results.add(dupOrConflict);
                } else {
                    if (isClosed) throw error(CONFLICT);
                    rejected++;
                    results.add(dupOrConflict);
                }
                continue;
            }

            // R02 & R06: Prohibit ANY new business effects after voyage synchronization is CLOSED
            if (isClosed) {
                throw error(CONFLICT);
            }

            // 2. Action-specific authorization
            if (!isAuthorizedForEventType(actorType, humanRole, evType)) {
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "REJECTED", "UNAUTHORIZED_EVENT_TYPE",
                        "Actor is not authorized to record " + evType, null, normPayloadJson, null);
                rejected++;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                        "Actor not authorized for event type", null, "UNAUTHORIZED_EVENT_TYPE"));
                continue;
            }

            // 3. Temporal & grace-period validation (R07)
            String temporalIssue = evaluateTemporalWindow(
                    evType, ev.occurredAt(), now, outsideGrace,
                    captureFrom, captureUntil, snapFrom, snapUntil, plannedDep, actDep, actRet);
            if (temporalIssue != null) {
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "NEEDS_REVIEW", temporalIssue,
                        sanitizeErrorMessage(temporalIssue), null, normPayloadJson, "PENDING");
                needsReview++;
                results.add(new OfflineEventResult(ev.clientEventId(), "NEEDS_REVIEW", null,
                        sanitizeErrorMessage(temporalIssue), "NEEDS_REVIEW", temporalIssue));
                continue;
            }

            // 4. Atomic execution of canonical domain record + inbox inside PostgreSQL SAVEPOINT (R09)
            boolean released = false;
            store.jdbc.execute("SAVEPOINT casms_offline_ev");
            try {
                UUID createdId = executeCanonicalEvent(
                        cruiseId, shipId, cruiseStatus, snapshotId, snapshotNode,
                        deviceId, actorUserId, evType, ev.clientEventId(), ev.occurredAt(),
                        ev.cruiseOfferingId(), ev.offeringWindowId(), ev.bookingPassengerId(),
                        qrHash, ev.items(), ev.note(), fp, now);
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "ACCEPTED", "SYNCED_OK",
                        "Synced successfully", createdId, normPayloadJson, null);
                store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                released = true;
                accepted++;
                newCaptureAccepted = true;
                results.add(new OfflineEventResult(ev.clientEventId(), "ACCEPTED", createdId,
                        "Synced successfully", "ACCEPTED", "SYNCED_OK"));
            } catch (OfflineReviewException revEx) {
                if (!released) {
                    store.jdbc.execute("ROLLBACK TO SAVEPOINT casms_offline_ev");
                    store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                }
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "NEEDS_REVIEW", revEx.reasonCode,
                        revEx.getMessage(), null, normPayloadJson, "PENDING");
                needsReview++;
                newCaptureAccepted = true;
                results.add(new OfflineEventResult(ev.clientEventId(), "NEEDS_REVIEW", null,
                        revEx.getMessage(), "NEEDS_REVIEW", revEx.reasonCode));
            } catch (Exception ex) {
                if (!released) {
                    store.jdbc.execute("ROLLBACK TO SAVEPOINT casms_offline_ev");
                    store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                }
                String reasonCode = classifySanitizedReason(ex);
                String safeMsg = sanitizeErrorMessage(reasonCode);
                recordInbox(ev.clientEventId(), sessionId, snapshotId, cruiseId, evType, actorType, deviceId, actorUserId,
                        fp, ev.occurredAt(), now, "REJECTED", reasonCode,
                        safeMsg, null, normPayloadJson, null);
                rejected++;
                newCaptureAccepted = true;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null,
                        safeMsg, "REJECTED", reasonCode));
            }
        }

        if (!isClosed) {
            store.jdbc.update("UPDATE casms_core.offline_session SET last_sync_at = ? WHERE id = ?", Timestamp.from(now), sessionId);
            if (newCaptureAccepted) {
                // R02: New event arrived -> invalidate stale RECONCILED manifest if previously acknowledged!
                invalidateReconciledSourceIfNeeded(cruiseId, actorType, deviceId, actorUserId, now,
                        "New offline batch events received after prior acknowledgment");
            }
            markSourceUploadingIfExpected(cruiseId, actorType, deviceId, actorUserId, now);
            recomputeSyncState(cruiseId, cruiseStatus, now);
        }

        return new OfflineSyncBatchResponse(sessionId, req.events().size(), accepted, duplicate, rejected, needsReview, results);
    }

    // =========================================================================
    // R02: Exact Bidirectional Source Manifest Reconciliation
    // =========================================================================

    @Transactional
    SourceCompletionView acknowledgeSourceCompletion(CorePrincipal actor, String deviceToken, SourceCompletionRequest req) {
        if (req == null || req.sessionToken() == null || req.sessionToken().isBlank()
                || req.declaredEventCount() == null || req.declaredEventCount() < 0
                || req.declaredEventIds() == null) {
            throw error(BAD_REQUEST);
        }
        if (req.declaredEventIds().size() > MAX_MANIFEST_EVENTS
                || req.declaredEventCount() != req.declaredEventIds().size()) {
            throw error(BAD_REQUEST);
        }
        if (req.declaredEventIds().stream().anyMatch(Objects::isNull)) {
            throw error(BAD_REQUEST);
        }

        // Allow OPS recovery acknowledgment for a revoked/damaged device's existing session
        var session = authenticateSession(actor, deviceToken, req.sessionToken(), true, true);
        UUID cruiseId = uuid(session, "cruise_id");
        String actorType = string(session, "actor_type");
        UUID deviceId = uuid(session, "device_id");
        UUID actorUserId = uuid(session, "actor_user_id");
        Instant now = clock.now();

        // R06: Consistent lock order — cruise row FIRST
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        String cruiseStatus = string(cruise, "status");
        if (!"COMPLETED".equals(cruiseStatus)) {
            throw error(CONFLICT);
        }

        List<UUID> sortedDeclared = req.declaredEventIds().stream().distinct().sorted().toList();
        if (sortedDeclared.size() != req.declaredEventCount()) {
            throw error(BAD_REQUEST); // Duplicate IDs inside manifest
        }
        String manifestJson = toCanonicalJson(sortedDeclared);
        String manifestChecksum = sha256Hex(cruiseId + "|" + actorType + "|" + deviceId + "|" + actorUserId + "|" + manifestJson);

        var srcRows = findSyncSourceForUpdate(cruiseId, actorType, deviceId, actorUserId);
        if (srcRows.isEmpty()) throw error(NOT_FOUND);
        var src = srcRows.getFirst();
        UUID sourceId = uuid(src, "id");

        var syncStates = store.jdbc.queryForList(
                "SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE", cruiseId);
        boolean isClosed = !syncStates.isEmpty() && "CLOSED".equals(string(syncStates.getFirst(), "sync_status"));

        // R02: Idempotent acknowledgment (including lost-ack retry after closure!)
        if ("RECONCILED".equals(string(src, "source_status"))) {
            if (!manifestChecksum.equals(string(src, "manifest_checksum"))) {
                throw error(CONFLICT);
            }
            String syncStatus = currentSyncStatus(cruiseId);
            return new SourceCompletionView(sourceId, cruiseId, actorType, deviceId, actorUserId,
                    "RECONCILED", req.declaredEventCount(), sortedDeclared.size(), manifestChecksum,
                    instant(src, "acknowledged_at"), syncStatus);
        }
        if (isClosed) {
            throw error(CONFLICT);
        }

        // R02: Reject acknowledgment if this source still has unresolved NEEDS_REVIEW events
        int unresolvedForSource = countUnresolvedReviewsForSource(cruiseId, actorType, deviceId, actorUserId);
        if (unresolvedForSource > 0) {
            throw new ResponseStatusException(CONFLICT, "SOURCE_HAS_UNRESOLVED_REVIEWS:" + unresolvedForSource);
        }

        // R02: Compute EXACT server-received event set (inbox UNION canonical online/offline events for this source & cruise)
        Set<UUID> serverEventIds = loadServerEventIdsForSource(cruiseId, actorType, deviceId, actorUserId);
        Set<UUID> declaredSet = new LinkedHashSet<>(sortedDeclared);

        // Direction 1: Every declared ID must exist on server
        for (UUID evId : declaredSet) {
            if (!serverEventIds.contains(evId)) {
                throw new ResponseStatusException(CONFLICT, "MANIFEST_MISSING_EVENTS:" + evId);
            }
        }
        // Direction 2: Every server-received ID for this source must be declared (no omissions, no fake 0-event ack!)
        for (UUID srvId : serverEventIds) {
            if (!declaredSet.contains(srvId)) {
                throw new ResponseStatusException(CONFLICT, "MANIFEST_OMITTED_SERVER_EVENTS:" + srvId);
            }
        }

        store.jdbc.update("""
                UPDATE casms_core.cruise_sync_source
                SET source_status = 'RECONCILED', declared_event_count = ?,
                    declared_event_ids = CAST(? AS jsonb), manifest_checksum = ?,
                    acknowledged_at = ?, updated_at = ?
                WHERE id = ?
                """, req.declaredEventCount(), manifestJson, manifestChecksum,
                Timestamp.from(now), Timestamp.from(now), sourceId);

        recordSyncAudit(cruiseId, "SOURCE_ACKNOWLEDGED", actorType, actorUserId, deviceId, sourceId, null,
                Map.of("declaredEventCount", req.declaredEventCount(), "manifestChecksum", manifestChecksum),
                "Exact bidirectional manifest reconciled", now);

        String syncStatus = recomputeSyncState(cruiseId, cruiseStatus, now);
        return new SourceCompletionView(sourceId, cruiseId, actorType, deviceId, actorUserId,
                "RECONCILED", req.declaredEventCount(), serverEventIds.size(), manifestChecksum, now, syncStatus);
    }

    // =========================================================================
    // Sync Status, Source Diagnostics, Review Workspace, Closure & Reopen
    // =========================================================================

    @Transactional(readOnly = true)
    CruiseSyncStatusView getCruiseSyncStatus(CorePrincipal actor, UUID cruiseId) {
        authorizeSyncViewer(actor, cruiseId);
        var cruise = store.one("SELECT id, code, ship_id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        String cruiseStatus = string(cruise, "status");

        var stateRows = store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        String syncStatus = stateRows.isEmpty() ? "NOT_STARTED" : string(stateRows.getFirst(), "sync_status");
        String invStatus = stateRows.isEmpty() ? "UNPREPARED" : string(stateRows.getFirst(), "source_inventory_status");

        var sources = store.jdbc.queryForList("""
                SELECT * FROM casms_core.cruise_sync_source
                WHERE cruise_id = ? ORDER BY created_at ASC
                """, cruiseId).stream().map(r -> new SyncSourceSummary(
                uuid(r, "id"), string(r, "source_type"), string(r, "origin_kind"),
                uuid(r, "device_id"), uuid(r, "actor_user_id"),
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
        if (stateRows.isEmpty()) blockers.add("MISSING_SYNC_STATE");
        if (expected == 0 && !"VERIFIED_ZERO_SOURCES".equals(invStatus) && !"LEGACY_PRE_V36".equals(invStatus)) {
            blockers.add("ZERO_SOURCES_NOT_CONFIRMED");
        }
        if (missing > 0) blockers.add("UNRECONCILED_EXPECTED_SOURCES:" + missing);
        if (openReviews > 0) blockers.add("OPEN_OFFLINE_REVIEWS:" + openReviews);
        if ("CLOSED".equals(syncStatus)) blockers.add("ALREADY_CLOSED");

        var st = stateRows.isEmpty() ? Map.<String, Object>of() : stateRows.getFirst();
        return new CruiseSyncStatusView(
                cruiseId, string(cruise, "code"), cruiseStatus, syncStatus, invStatus,
                expected, reconciled, missing, openReviews, acceptedCnt, rejectedCnt,
                blockers.isEmpty(), List.copyOf(blockers),
                instant(st, "closed_at"), uuid(st, "closed_by"), string(st, "closure_note"),
                instant(st, "reopened_at"), uuid(st, "reopened_by"), string(st, "reopen_reason"),
                sources);
    }

    @Transactional
    SyncSourceSummary markSourceDiagnostic(CorePrincipal actor, UUID cruiseId, UUID sourceId, SourceDiagnosticRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER);
        var cruise = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, uuid(cruise, "ship_id"));
        }
        if (req == null || req.note() == null || req.note().isBlank() || req.note().trim().length() > 500) {
            throw error(BAD_REQUEST);
        }
        if (isCruiseSyncClosed(cruiseId)) {
            throw error(CONFLICT);
        }
        var src = store.one("SELECT * FROM casms_core.cruise_sync_source WHERE id = ? AND cruise_id = ? FOR UPDATE",
                sourceId, cruiseId);
        if ("RECONCILED".equals(string(src, "source_status"))) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        store.jdbc.update("""
                UPDATE casms_core.cruise_sync_source
                SET source_status = 'MISSING_DIAGNOSTIC', diagnostic_note = ?, updated_at = ?
                WHERE id = ?
                """, req.note().trim(), Timestamp.from(now), sourceId);

        recordSyncAudit(cruiseId, "SOURCE_DIAGNOSTIC", "HUMAN", actor.id(), uuid(src, "device_id"), sourceId, null,
                Map.of("sourceStatus", "MISSING_DIAGNOSTIC"), req.note().trim(), now);

        var updated = store.one("SELECT * FROM casms_core.cruise_sync_source WHERE id = ?", sourceId);
        return new SyncSourceSummary(
                uuid(updated, "id"), string(updated, "source_type"), string(updated, "origin_kind"),
                uuid(updated, "device_id"), uuid(updated, "actor_user_id"),
                uuid(updated, "latest_session_id"), uuid(updated, "latest_snapshot_id"),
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
        // R06: Lock cruise row FIRST
        var cruise = store.one("""
                SELECT id, ship_id, status, departure_at, actual_departure_at, actual_return_at
                FROM casms_core.cruise WHERE id = ? FOR UPDATE
                """, cruiseId);
        var syncStates = store.jdbc.queryForList(
                "SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE", cruiseId);
        if (!syncStates.isEmpty() && "CLOSED".equals(string(syncStates.getFirst(), "sync_status"))) {
            throw error(CONFLICT);
        }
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

        // Prevent mutating finalized/paid financial records (R06)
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
            recordSyncAudit(cruiseId, "REVIEW_RESOLVED", "HUMAN", actor.id(), uuid(row, "device_id"), null, reviewId,
                    Map.of("action", "REJECT_CLOSE", "eventType", evType), req.note().trim(), now);
        } else {
            // R03: Canonical reprocessing path — NEVER bypasses business validation!
            if (Boolean.TRUE.equals(row.get("is_legacy_v34")) || row.get("normalized_payload") == null) {
                throw new ResponseStatusException(CONFLICT, "LEGACY_V34_UNRECOVERABLE_PAYLOAD");
            }
            UUID domainId = reprocessSanitizedEvent(row, cruise, now);
            store.jdbc.update("""
                    UPDATE casms_core.offline_event_inbox
                    SET status = 'ACCEPTED', domain_entity_id = ?, resolution_status = 'APPROVED_REPROCESSED',
                        resolved_by = ?, resolved_at = ?, resolution_note = ?
                    WHERE id = ?
                    """, domainId, actor.id(), Timestamp.from(now), req.note().trim(), reviewId);
            recordSyncAudit(cruiseId, "REVIEW_RESOLVED", "HUMAN", actor.id(), uuid(row, "device_id"), null, reviewId,
                    Map.of("action", "APPROVE_REPROCESS", "eventType", evType, "domainEntityId", domainId.toString()),
                    req.note().trim(), now);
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
        var states = store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_state WHERE cruise_id = ? FOR UPDATE", cruiseId);
        if (states.isEmpty()) {
            throw new ResponseStatusException(CONFLICT, "MISSING_SYNC_STATE");
        }
        var st = states.getFirst();
        // R06: Closing an already CLOSED voyage is idempotent without overwriting prior closure evidence!
        if ("CLOSED".equals(string(st, "sync_status"))) {
            return getCruiseSyncStatus(actor, cruiseId);
        }
        String invStatus = string(st, "source_inventory_status");
        int totalSources = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ?", Integer.class, cruiseId);
        if (totalSources == 0 && !"VERIFIED_ZERO_SOURCES".equals(invStatus)) {
            throw new ResponseStatusException(CONFLICT, "ZERO_SOURCES_NOT_CONFIRMED");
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
                UPDATE casms_core.cruise_sync_state
                SET sync_status = 'CLOSED', closed_at = ?, closed_by = ?, closure_note = ?, updated_at = ?
                WHERE cruise_id = ?
                """, Timestamp.from(now), actor.id(), note, Timestamp.from(now), cruiseId);
        recordSyncAudit(cruiseId, "SYNC_CLOSED", "HUMAN", actor.id(), null, null, null,
                Map.of("expectedSources", totalSources, "sourceInventoryStatus", invStatus), note, now);
        return getCruiseSyncStatus(actor, cruiseId);
    }

    @Transactional
    CruiseSyncStatusView reopenCruiseSync(CorePrincipal actor, UUID cruiseId, CruiseSyncReopenRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (req == null || req.reason() == null || req.reason().isBlank()) throw error(BAD_REQUEST);
        // R06: Lock cruise row FIRST (same order as finalizeSettlement & generateCruiseSettlements)
        var cruise = store.one("SELECT id, status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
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
        String reason = req.reason().trim();
        store.jdbc.update("""
                UPDATE casms_core.cruise_sync_state
                SET sync_status = 'AWAITING_SYNC', reopened_at = ?, reopened_by = ?, reopen_reason = ?, updated_at = ?
                WHERE cruise_id = ?
                """, Timestamp.from(now), actor.id(), reason, Timestamp.from(now), cruiseId);
        recordSyncAudit(cruiseId, "SYNC_REOPENED", "HUMAN", actor.id(), null, null, null,
                Map.of("previousStatus", "CLOSED"), reason, now);
        recomputeSyncState(cruiseId, string(cruise, "status"), now);
        return getCruiseSyncStatus(actor, cruiseId);
    }

    /**
     * Hook called by TripOperationsService.completeCruise() inside the same transaction.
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

    /**
     * R02/R06 helper called by TripOperationsService when an online event is recorded:
     * invalidates a stale RECONCILED source manifest if the cruise is not closed.
     */
    void onOnlineOperationalEventRecorded(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId, Instant now) {
        invalidateReconciledSourceIfNeeded(cruiseId, actorType, deviceId, actorUserId, now,
                "New online operational event recorded after prior acknowledgment");
    }

    boolean isCruiseSyncClosed(UUID cruiseId) {
        var rows = store.jdbc.queryForList(
                "SELECT sync_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        return !rows.isEmpty() && "CLOSED".equals(string(rows.getFirst(), "sync_status"));
    }

    // =========================================================================
    // R03 & R04: Shared Canonical Event Execution & Reprocessing
    // =========================================================================

    private UUID reprocessSanitizedEvent(Map<String, Object> inboxRow, Map<String, Object> cruise, Instant now) {
        try {
            JsonNode node = parseJson(string(inboxRow, "normalized_payload"));
            String evType = string(inboxRow, "event_type");
            UUID cruiseId = uuid(inboxRow, "cruise_id");
            UUID shipId = uuid(cruise, "ship_id");
            String cruiseStatus = string(cruise, "status");
            UUID clientEventId = uuid(inboxRow, "client_event_id");
            UUID snapshotId = uuid(inboxRow, "snapshot_id");
            UUID sessionId = uuid(inboxRow, "session_id");
            String actorType = string(inboxRow, "actor_type");
            UUID deviceId = uuid(inboxRow, "device_id");
            UUID actorUserId = uuid(inboxRow, "actor_user_id");
            Instant occurredAt = instant(inboxRow, "occurred_at");
            String fp = string(inboxRow, "payload_fingerprint");

            // Verify original actor authorization
            HumanRole origRole = "HUMAN".equals(actorType) ? resolveHumanRole(null, actorUserId) : null;
            if (!isAuthorizedForEventType(actorType, origRole, evType)) {
                throw error(FORBIDDEN);
            }

            // Load & verify snapshot + session temporal window (R03/R04/R07: review approval CANNOT override invalid timestamps!)
            JsonNode snapshotNode = null;
            Instant snapFrom = null, snapUntil = null, capFrom = null, capUntil = null;
            if (snapshotId != null) {
                var snapRow = store.one("SELECT * FROM casms_core.offline_operational_snapshot WHERE id = ?", snapshotId);
                verifySnapshotIntegrity(snapRow);
                if (!cruiseId.equals(uuid(snapRow, "cruise_id"))
                        || !actorType.equals(string(snapRow, "actor_type"))
                        || !Objects.equals(deviceId, uuid(snapRow, "device_id"))
                        || !Objects.equals(actorUserId, uuid(snapRow, "actor_user_id"))) {
                    throw error(CONFLICT);
                }
                snapFrom = instant(snapRow, "capture_valid_from");
                snapUntil = instant(snapRow, "capture_valid_until");
                snapshotNode = parseJson(string(snapRow, "canonical_payload") != null
                        ? string(snapRow, "canonical_payload") : string(snapRow, "payload_json"));
            }
            if (sessionId != null) {
                var sessRow = store.one("SELECT capture_valid_from, capture_valid_until, issued_at, expires_at FROM casms_core.offline_session WHERE id = ?", sessionId);
                capFrom = instant(sessRow, "capture_valid_from");
                capUntil = instant(sessRow, "capture_valid_until");
                if (capFrom == null) capFrom = instant(sessRow, "issued_at");
                if (capUntil == null) capUntil = instant(sessRow, "expires_at");
            }
            // Note: outsideGrace=false during review reprocessing (that's the legitimate reason a delayed upload was reviewed!)
            String temporalIssue = evaluateTemporalWindow(
                    evType, occurredAt, now, false, capFrom, capUntil, snapFrom, snapUntil,
                    instant(cruise, "departure_at"), instant(cruise, "actual_departure_at"), instant(cruise, "actual_return_at"));
            if (temporalIssue != null) {
                throw new ResponseStatusException(UNPROCESSABLE_ENTITY, temporalIssue);
            }

            UUID cruiseOfferingId = node.hasNonNull("cruiseOfferingId") ? UUID.fromString(node.get("cruiseOfferingId").asText()) : null;
            UUID offeringWindowId = node.hasNonNull("offeringWindowId") ? UUID.fromString(node.get("offeringWindowId").asText()) : null;
            UUID bookingPassengerId = node.hasNonNull("bookingPassengerId") ? UUID.fromString(node.get("bookingPassengerId").asText()) : null;
            String qrHash = node.hasNonNull("qrTokenHash") ? node.get("qrTokenHash").asText() : null;
            String note = node.hasNonNull("note") ? node.get("note").asText() : null;
            List<UsageItemInput> items = null;
            if (node.has("items") && node.get("items").isArray()) {
                items = new ArrayList<>();
                for (JsonNode it : node.get("items")) {
                    UUID pid = it.hasNonNull("productId") ? UUID.fromString(it.get("productId").asText()) : null;
                    Integer qty = it.hasNonNull("quantity") ? it.get("quantity").asInt() : null;
                    items.add(new UsageItemInput(pid, qty));
                }
            }

            return executeCanonicalEvent(
                    cruiseId, shipId, cruiseStatus, snapshotId, snapshotNode,
                    deviceId, actorUserId, evType, clientEventId, occurredAt,
                    cruiseOfferingId, offeringWindowId, bookingPassengerId,
                    qrHash, items, note, fp, now);
        } catch (OfflineReviewException revEx) {
            throw new ResponseStatusException(CONFLICT, revEx.reasonCode);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw error(CONFLICT);
        }
    }

    private UUID executeCanonicalEvent(
            UUID cruiseId, UUID shipId, String cruiseStatus, UUID snapshotId, JsonNode snapshotNode,
            UUID deviceId, UUID actorUserId, String evType, UUID clientEventId, Instant occurredAt,
            UUID cruiseOfferingId, UUID offeringWindowId, UUID bookingPassengerId,
            String qrHash, List<UsageItemInput> items, String note, String fp, Instant now) {
        if (!List.of("IN_PROGRESS", "COMPLETED").contains(cruiseStatus)) {
            throw error(CONFLICT);
        }
        return switch (evType) {
            case "SERVICE_USAGE" -> executeCanonicalServiceUsage(
                    cruiseId, shipId, snapshotId, snapshotNode, deviceId, clientEventId, occurredAt,
                    cruiseOfferingId, qrHash, items, fp, now);
            case "ACTIVITY_ATTENDANCE" -> executeCanonicalAttendance(
                    cruiseId, snapshotId, snapshotNode, actorUserId, clientEventId, occurredAt,
                    cruiseOfferingId, offeringWindowId, qrHash, fp, now);
            case "CHECK_IN" -> executeCanonicalCheckIn(
                    cruiseId, snapshotNode, actorUserId, occurredAt, bookingPassengerId, note, now);
            default -> throw error(BAD_REQUEST);
        };
    }

    private UUID executeCanonicalServiceUsage(
            UUID cruiseId, UUID shipId, UUID snapshotId, JsonNode snapshotNode, UUID deviceId,
            UUID clientEventId, Instant occurredAt, UUID cruiseOfferingId,
            String qrHash, List<UsageItemInput> items, String fp, Instant now) {
        if (cruiseOfferingId == null || qrHash == null || qrHash.isBlank() || deviceId == null) {
            throw error(BAD_REQUEST);
        }

        // R07: Verify POS device had a valid active credential at occurredAt
        long credAtOcc = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.pos_device_credential
                WHERE device_id = ? AND ship_id = ?
                  AND issued_at <= ? AND expires_at > ?
                  AND (revoked_at IS NULL OR revoked_at > ?)
                """, Long.class, deviceId, shipId, Timestamp.from(occurredAt), Timestamp.from(occurredAt), Timestamp.from(occurredAt));
        if (credAtOcc == 0) {
            throw new OfflineReviewException("CREDENTIAL_INVALID_AT_OCCURRENCE",
                    "POS device credential was not valid at occurrence time");
        }

        // R04: Historical POS placement at occurredAt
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
                """, cruiseOfferingId, cruiseId);
        if (!"ONBOARD".equals(string(co, "location_type"))) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        UUID targetAreaId = uuid(co, "ship_area_id_snapshot");
        if (targetAreaId == null && uuid(co, "placement_id") != null) {
            targetAreaId = uuid(store.one("SELECT ship_area_id FROM casms_core.offering_placement WHERE id = ?",
                    uuid(co, "placement_id")), "ship_area_id");
        }
        // R04: Fail closed for unresolvable onboard offering location mappings!
        if (targetAreaId == null) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        if (!deviceAreaId.equals(targetAreaId)) {
            throw new OfflineReviewException("HISTORICAL_PLACEMENT_CONFLICT",
                    "Offering area does not match device placement at occurrence time");
        }

        // R04: Snapshot offering & menu enforcement (honors historical snapshot even if live menu/scope changed later!)
        JsonNode snapOffering = null;
        if (snapshotNode != null) {
            snapOffering = findSnapshotOffering(snapshotNode, cruiseOfferingId);
            if (snapOffering == null) {
                throw new OfflineReviewException("OFFERING_NOT_IN_SNAPSHOT",
                        "Offering was not authorized in the issued operational snapshot");
            }
        } else {
            UUID masterOfferingId = uuid(co, "offering_id");
            long scopeCount = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ?", Long.class, deviceId);
            if (scopeCount > 0) {
                long allowed = store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ? AND offering_id = ?",
                        Long.class, deviceId, masterOfferingId);
                if (allowed == 0) throw error(FORBIDDEN);
            }
        }

        // Occurrence-time QR validation (R07)
        var qr = resolveQrByHashAtOccurrence(qrHash, cruiseId, occurredAt);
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

        // R04: Check entitlement in snapshot OR live entitlement (do not reject historical usage if entitlement status changed later)
        boolean entitledInSnapshot = snapshotNode != null && isPassengerEntitledInSnapshot(snapshotNode, passengerId, cruiseOfferingId);
        if (snapshotNode != null && !entitledInSnapshot) {
            throw new OfflineReviewException("PASSENGER_NOT_IN_SNAPSHOT",
                    "Passenger entitlement for offering was not present in issued snapshot");
        }
        var ents = store.jdbc.queryForList("""
                SELECT id, status FROM casms_core.passenger_entitlement
                WHERE booking_passenger_id = ? AND cruise_offering_id = ?
                ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END LIMIT 1
                """, passengerId, cruiseOfferingId);
        if (ents.isEmpty()) throw error(FORBIDDEN);
        if (!entitledInSnapshot && !"ACTIVE".equals(string(ents.getFirst(), "status"))) {
            throw error(FORBIDDEN);
        }
        UUID entitlementId = uuid(ents.getFirst(), "id");

        UUID supplierId = uuid(co, "supplier_id");
        UUID menuId = uuid(co, "menu_id");
        List<UsageItemInput> safeItems = items == null ? List.of() : items;
        if (menuId != null && safeItems.isEmpty()) {
            throw error(BAD_REQUEST);
        }
        Set<UUID> snapshotMenuProducts = extractSnapshotMenuProducts(snapOffering);
        Set<UUID> seenProd = new LinkedHashSet<>();
        for (UsageItemInput item : safeItems) {
            if (item == null || item.productId() == null || item.quantity() == null
                    || item.quantity() <= 0 || item.quantity() > MAX_ITEM_QUANTITY
                    || !seenProd.add(item.productId())) {
                throw error(BAD_REQUEST);
            }
            if (menuId != null) {
                // BE-FINAL-02 (BEF01-P2-03): When a valid operational snapshot exists, strictly enforce
                // the authorized snapshot menu; never fall back to post-snapshot live menu additions.
                if (snapshotNode != null) {
                    if (!snapshotMenuProducts.contains(item.productId())) {
                        throw new OfflineReviewException("PRODUCT_NOT_IN_SNAPSHOT",
                                "Product was not enabled in the issued operational snapshot menu");
                    }
                } else {
                    long inMenu = store.jdbc.queryForObject(
                            "SELECT count(*) FROM casms_core.supplier_menu_item WHERE menu_id = ? AND product_id = ? AND enabled = true",
                            Long.class, menuId, item.productId());
                    if (inMenu == 0) throw error(UNPROCESSABLE_ENTITY);
                }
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
                    snapshot_id, payload_fingerprint, occurred_at, received_at, sync_status, reversed)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'OFFLINE_SYNCED', false)
                """, usageId, clientEventId, cruiseId, bookingId, passengerId, entitlementId,
                cruiseOfferingId, supplierId, menuId, deviceId, posPlacementId, shipId,
                snapshotId, fp, Timestamp.from(occurredAt), Timestamp.from(now));

        for (UsageItemInput item : safeItems) {
            store.jdbc.update("""
                    INSERT INTO casms_core.service_usage_item(id, usage_event_id, product_id, quantity)
                    VALUES (?, ?, ?, ?)
                    """, UUID.randomUUID(), usageId, item.productId(), item.quantity());
        }
        return usageId;
    }

    private UUID executeCanonicalAttendance(
            UUID cruiseId, UUID snapshotId, JsonNode snapshotNode, UUID actorUserId,
            UUID clientEventId, Instant occurredAt, UUID cruiseOfferingId, UUID offeringWindowId,
            String qrHash, String fp, Instant now) {
        if (cruiseOfferingId == null || offeringWindowId == null || qrHash == null || qrHash.isBlank() || actorUserId == null) {
            throw error(BAD_REQUEST);
        }
        if (snapshotNode != null && findSnapshotOffering(snapshotNode, cruiseOfferingId) == null) {
            throw new OfflineReviewException("OFFERING_NOT_IN_SNAPSHOT",
                    "Offering was not authorized in the issued operational snapshot");
        }
        var qr = resolveQrByHashAtOccurrence(qrHash, cruiseId, occurredAt);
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

        boolean entitledInSnapshot = snapshotNode != null && isPassengerEntitledInSnapshot(snapshotNode, passengerId, cruiseOfferingId);
        if (snapshotNode != null && !entitledInSnapshot) {
            throw new OfflineReviewException("PASSENGER_NOT_IN_SNAPSHOT",
                    "Passenger entitlement for offering was not present in issued snapshot");
        }
        var ents = store.jdbc.queryForList("""
                SELECT id, status FROM casms_core.passenger_entitlement
                WHERE booking_passenger_id = ? AND cruise_offering_id = ?
                ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END LIMIT 1
                """, passengerId, cruiseOfferingId);
        if (ents.isEmpty()) throw error(FORBIDDEN);
        if (!entitledInSnapshot && !"ACTIVE".equals(string(ents.getFirst(), "status"))) {
            throw error(FORBIDDEN);
        }
        UUID entitlementId = uuid(ents.getFirst(), "id");

        var win = store.one("""
                SELECT ow.id, ow.cruise_port_id, ow.starts_at, ow.ends_at, o.location_type
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE ow.id = ? AND ow.cruise_offering_id = ? AND ow.cruise_id = ?
                """, offeringWindowId, cruiseOfferingId, cruiseId);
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
                        attendance_status, actor_user_id, snapshot_id, payload_fingerprint, occurred_at, received_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ATTENDED', ?, ?, ?, ?, ?)
                    """, id, clientEventId, cruiseId, bookingId, passengerId, entitlementId,
                    cruiseOfferingId, offeringWindowId, locCtx, portId,
                    actorUserId, snapshotId, fp, Timestamp.from(occurredAt), Timestamp.from(now));
        } catch (DataIntegrityViolationException ex) {
            throw error(CONFLICT);
        }
        return id;
    }

    private UUID executeCanonicalCheckIn(
            UUID cruiseId, JsonNode snapshotNode, UUID actorUserId, Instant occurredAt,
            UUID bookingPassengerId, String note, Instant now) {
        if (bookingPassengerId == null || actorUserId == null) throw error(BAD_REQUEST);
        if (snapshotNode != null && !isPassengerInSnapshot(snapshotNode, bookingPassengerId)) {
            throw new OfflineReviewException("PASSENGER_NOT_IN_SNAPSHOT",
                    "Passenger was not present in the issued operational snapshot");
        }
        var rows = store.jdbc.queryForList("""
                SELECT bp.id, bp.booking_id, bp.checkin_status, b.booking_status, b.payment_status
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE bp.id = ? AND b.cruise_id = ? FOR UPDATE OF bp
                """, bookingPassengerId, cruiseId);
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
                bookingPassengerId);
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_checkin_event(
                    id, cruise_id, booking_id, booking_passenger_id, action, source, actor_user_id, occurred_at, note, created_at)
                VALUES (?, ?, ?, ?, 'CHECK_IN', 'OFFLINE_SYNC', ?, ?, ?, ?)
                """, eventId, cruiseId, bookingId, bookingPassengerId, actorUserId,
                Timestamp.from(occurredAt), normalizeText(note), Timestamp.from(now));
        return eventId;
    }

    // =========================================================================
    // R05: Unified Idempotency Check for Offline Batch
    // =========================================================================

    private OfflineEventResult checkUnifiedIdempotencyForOffline(
            UUID clientEventId, String evType, UUID cruiseId, String actorType,
            UUID deviceId, UUID actorUserId, String fp, OfflineEventEnvelope ev, String qrHash) {
        // 1. Check offline_event_inbox
        var existingInbox = store.jdbc.queryForList("""
                SELECT id, cruise_id, event_type, actor_type, device_id, actor_user_id,
                       payload_fingerprint, status, reason_code, domain_entity_id
                FROM casms_core.offline_event_inbox WHERE client_event_id = ?
                """, clientEventId);
        if (!existingInbox.isEmpty()) {
            var ex = existingInbox.getFirst();
            boolean sameSource = cruiseId.equals(uuid(ex, "cruise_id"))
                    && (uuid(ex, "device_id") == null && uuid(ex, "actor_user_id") == null
                    || Objects.equals(deviceId, uuid(ex, "device_id")) && Objects.equals(actorUserId, uuid(ex, "actor_user_id")));
            if (!sameSource) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Event ID belongs to another source or voyage", null, "CROSS_SOURCE_REPLAY_REJECTED");
            }
            if (!evType.equals(string(ex, "event_type"))) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Event ID already used for another event type", null, "EVENT_TYPE_COLLISION");
            }
            if (fp.equals(string(ex, "payload_fingerprint"))) {
                return new OfflineEventResult(clientEventId, "DUPLICATE", uuid(ex, "domain_entity_id"),
                        "Duplicate offline event", string(ex, "status"), string(ex, "reason_code"));
            }
            return new OfflineEventResult(clientEventId, "REJECTED", null,
                    "Conflict: same clientEventId with altered payload", null, "IDEMPOTENCY_PAYLOAD_CONFLICT");
        }

        // 2. Check service_usage_event (catches online-to-offline replay AND cross-type collision!)
        var existingUsage = store.jdbc.queryForList("""
                SELECT id, cruise_id, device_id, cruise_offering_id, occurred_at, payload_fingerprint
                FROM casms_core.service_usage_event WHERE client_event_id = ?
                """, clientEventId);
        if (!existingUsage.isEmpty()) {
            var u = existingUsage.getFirst();
            if (!cruiseId.equals(uuid(u, "cruise_id")) || !"DEVICE".equals(actorType)
                    || !Objects.equals(deviceId, uuid(u, "device_id"))) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Event ID belongs to another source or voyage", null, "CROSS_SOURCE_REPLAY_REJECTED");
            }
            if (!"SERVICE_USAGE".equals(evType)) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Event ID already used for SERVICE_USAGE", null, "EVENT_TYPE_COLLISION");
            }
            String storedFp = string(u, "payload_fingerprint");
            if (storedFp != null ? !storedFp.equals(fp)
                    : (!Objects.equals(ev.cruiseOfferingId(), uuid(u, "cruise_offering_id"))
                        || !Objects.equals(ev.occurredAt(), instant(u, "occurred_at")))) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Conflict: online event exists with different payload", null, "IDEMPOTENCY_PAYLOAD_CONFLICT");
            }
            return new OfflineEventResult(clientEventId, "DUPLICATE", uuid(u, "id"),
                    "Already recorded online", "ACCEPTED", "ONLINE_REPLAY_DUPLICATE");
        }

        // 3. Check activity_attendance (catches online-to-offline replay AND cross-type collision!)
        var existingAtt = store.jdbc.queryForList("""
                SELECT id, cruise_id, actor_user_id, cruise_offering_id, offering_window_id, occurred_at, payload_fingerprint
                FROM casms_core.activity_attendance WHERE client_event_id = ?
                """, clientEventId);
        if (!existingAtt.isEmpty()) {
            var a = existingAtt.getFirst();
            if (!cruiseId.equals(uuid(a, "cruise_id")) || !"HUMAN".equals(actorType)
                    || !Objects.equals(actorUserId, uuid(a, "actor_user_id"))) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Event ID belongs to another source or voyage", null, "CROSS_SOURCE_REPLAY_REJECTED");
            }
            if (!"ACTIVITY_ATTENDANCE".equals(evType)) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Event ID already used for ACTIVITY_ATTENDANCE", null, "EVENT_TYPE_COLLISION");
            }
            String storedFp = string(a, "payload_fingerprint");
            if (storedFp != null ? !storedFp.equals(fp)
                    : (!Objects.equals(ev.cruiseOfferingId(), uuid(a, "cruise_offering_id"))
                        || !Objects.equals(ev.offeringWindowId(), uuid(a, "offering_window_id"))
                        || !Objects.equals(ev.occurredAt(), instant(a, "occurred_at")))) {
                return new OfflineEventResult(clientEventId, "REJECTED", null,
                        "Conflict: online attendance exists with different payload", null, "IDEMPOTENCY_PAYLOAD_CONFLICT");
            }
            return new OfflineEventResult(clientEventId, "DUPLICATE", uuid(a, "id"),
                    "Already recorded online", "ACCEPTED", "ONLINE_REPLAY_DUPLICATE");
        }
        return null;
    }

    // =========================================================================
    // R07: Temporal Window Validation
    // =========================================================================

    private String evaluateTemporalWindow(
            String evType, Instant occurredAt, Instant now, boolean outsideGrace,
            Instant captureFrom, Instant captureUntil, Instant snapFrom, Instant snapUntil,
            Instant plannedDep, Instant actDep, Instant actRet) {
        if (outsideGrace) return "UPLOAD_OUTSIDE_GRACE_PERIOD";
        if (occurredAt.isAfter(now.plus(FUTURE_CLOCK_SKEW))) return "FUTURE_OCCURRENCE_TIMESTAMP";
        if (captureFrom != null && occurredAt.isBefore(captureFrom)) return "OCCURRENCE_BEFORE_CAPTURE_AUTHORIZATION";
        if (snapFrom != null && occurredAt.isBefore(snapFrom)) return "OCCURRENCE_BEFORE_CAPTURE_AUTHORIZATION";
        if (captureUntil != null && occurredAt.isAfter(captureUntil)) return "OCCURRENCE_OUTSIDE_VOYAGE_WINDOW";
        if (snapUntil != null && occurredAt.isAfter(snapUntil)) return "OCCURRENCE_OUTSIDE_VOYAGE_WINDOW";
        if (actRet != null && occurredAt.isAfter(actRet)) return "OCCURRENCE_OUTSIDE_VOYAGE_WINDOW";
        if ("SERVICE_USAGE".equals(evType) && actDep != null && occurredAt.isBefore(actDep)) {
            return "OCCURRENCE_BEFORE_VOYAGE_START";
        }
        if ("CHECK_IN".equals(evType) && plannedDep != null
                && occurredAt.isBefore(plannedDep.minus(CHECKIN_PRE_DEPARTURE_WINDOW))) {
            return "OCCURRENCE_BEFORE_CHECKIN_WINDOW";
        }
        return null;
    }

    // =========================================================================
    // Snapshot Building, Canonicalization & Verification (R04 & R08)
    // =========================================================================

    private OperationalSnapshotPayload buildSnapshotPayload(
            UUID cruiseId, String cruiseCode, UUID shipId, String actorType,
            UUID deviceId, UUID actorUserId, UUID posPlacementId, UUID shipAreaId,
            Instant departureAt, Instant returnAt) {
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
                // R04: Fail closed — never include onboard offering with unresolved area!
                if (areaId == null || shipAreaId == null || !shipAreaId.equals(areaId)) continue;
                if (!scopedOfferingIds.isEmpty() && !scopedOfferingIds.contains(offId)) continue;
            }
            includedCoIds.add(coId);
            UUID menuId = uuid(r, "menu_id");
            List<SnapshotMenuItem> menuItems = menuId == null ? List.of()
                    : store.jdbc.queryForList("""
                            SELECT product_id, display_name, portion_description, enabled
                            FROM casms_core.supplier_menu_item
                            WHERE menu_id = ? AND enabled = true
                            ORDER BY sort_order ASC, display_name ASC, product_id ASC
                            """, menuId).stream().map(m -> new SnapshotMenuItem(
                            uuid(m, "product_id"), string(m, "display_name"),
                            string(m, "portion_description"), Boolean.TRUE.equals(m.get("enabled")))).toList();
            List<SnapshotWindow> windows = store.jdbc.queryForList("""
                    SELECT id, seq, cruise_port_id, starts_at, ends_at, capacity
                    FROM casms_core.offering_window
                    WHERE cruise_offering_id = ?
                    ORDER BY seq ASC, id ASC
                    """, coId).stream().map(w -> new SnapshotWindow(
                    uuid(w, "id"), ((Number) w.get("seq")).intValue(),
                    uuid(w, "cruise_port_id"), instant(w, "starts_at"), instant(w, "ends_at"),
                    ((Number) w.get("capacity")).intValue())).toList();

            offerings.add(new SnapshotOffering(coId, offId, string(r, "offering_name"),
                    string(r, "description_snapshot"), locType, areaId, menuId, menuItems, windows));
        }

        // R08 PII minimization: no raw fullName, no bookingId, no email/phone/DOB/passport; only initials + SHA-256 QR hash
        var paxRows = store.jdbc.queryForList("""
                SELECT bp.id AS pax_id, bp.full_name, bp.checkin_status,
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
                    paxId, toInitials(string(p, "full_name")), string(p, "checkin_status"),
                    string(p, "token_hash"), instant(p, "qr_issued_at"), instant(p, "qr_expires_at"), eligibleCo));
        }

        return new OperationalSnapshotPayload(
                cruiseId, cruiseCode, shipId, actorType, deviceId, actorUserId,
                posPlacementId, shipAreaId, departureAt, returnAt, offerings, passengers);
    }

    private void verifySnapshotIntegrity(Map<String, Object> snap) {
        String storedChecksum = string(snap, "payload_checksum");
        String storedSig = string(snap, "server_signature");
        String alg = string(snap, "signature_algorithm");
        String canonical = string(snap, "canonical_payload");

        if (canonical != null) {
            String recomputed = sha256Hex(canonical);
            if (!recomputed.equals(storedChecksum)) {
                throw error(CONFLICT); // Payload tampered!
            }
        }
        if ("Ed25519".equals(alg)) {
            String signingKeyId = string(snap, "signing_key_id");
            String envelope = snapshotSigningEnvelope(
                    uuid(snap, "id"), uuid(snap, "cruise_id"), uuid(snap, "ship_id"),
                    string(snap, "actor_type"), uuid(snap, "device_id"), uuid(snap, "actor_user_id"),
                    uuid(snap, "pos_placement_id"), ((Number) snap.get("snapshot_version")).longValue(),
                    instant(snap, "issued_at"), instant(snap, "capture_valid_from"), instant(snap, "capture_valid_until"),
                    storedChecksum, signingKeyId);
            if (!keyProvider.verify(signingKeyId, envelope, storedSig)) {
                throw error(CONFLICT); // Metadata, key ID, or signature tampered/untrusted!
            }
        } else {
            // Legacy V35 HMAC-SHA256 verification compatibility
            String expected = legacyHmacSign(
                    uuid(snap, "id"), uuid(snap, "cruise_id"), string(snap, "actor_type"),
                    uuid(snap, "device_id"), uuid(snap, "actor_user_id"),
                    ((Number) snap.get("snapshot_version")).longValue(), storedChecksum,
                    instant(snap, "capture_valid_until"));
            if (!expected.equals(storedSig)) {
                throw error(CONFLICT);
            }
        }
    }

    static String snapshotSigningEnvelope(
            UUID snapshotId, UUID cruiseId, UUID shipId, String actorType,
            UUID deviceId, UUID actorUserId, UUID posPlacementId,
            long version, Instant issuedAt, Instant captureValidFrom, Instant captureValidUntil,
            String payloadChecksum, String signingKeyId) {
        return snapshotId + "|" + cruiseId + "|" + shipId + "|" + actorType + "|" + deviceId + "|"
                + actorUserId + "|" + posPlacementId + "|" + version + "|" + issuedAt + "|"
                + captureValidFrom + "|" + captureValidUntil + "|" + payloadChecksum + "|" + signingKeyId;
    }

    // =========================================================================
    // Helpers: Snapshot Parsing, QR Validation, Auth, Sync State & Audit
    // =========================================================================

    private JsonNode findSnapshotOffering(JsonNode snapNode, UUID cruiseOfferingId) {
        if (snapNode == null || !snapNode.has("offerings")) return null;
        String target = cruiseOfferingId.toString();
        for (JsonNode off : snapNode.get("offerings")) {
            if (target.equals(off.path("cruiseOfferingId").asText(null))) return off;
        }
        return null;
    }

    private Set<UUID> extractSnapshotMenuProducts(JsonNode snapOffering) {
        Set<UUID> out = new LinkedHashSet<>();
        if (snapOffering == null || !snapOffering.has("menuItems")) return out;
        for (JsonNode mi : snapOffering.get("menuItems")) {
            if (mi.path("enabled").asBoolean(false) && mi.hasNonNull("productId")) {
                out.add(UUID.fromString(mi.get("productId").asText()));
            }
        }
        return out;
    }

    private boolean isPassengerEntitledInSnapshot(JsonNode snapNode, UUID passengerId, UUID cruiseOfferingId) {
        if (snapNode == null || !snapNode.has("passengers")) return false;
        String pStr = passengerId.toString();
        String coStr = cruiseOfferingId.toString();
        for (JsonNode p : snapNode.get("passengers")) {
            if (pStr.equals(p.path("bookingPassengerId").asText(null))) {
                for (JsonNode co : p.path("eligibleCruiseOfferingIds")) {
                    if (coStr.equals(co.asText(null))) return true;
                }
            }
        }
        return false;
    }

    private boolean isPassengerInSnapshot(JsonNode snapNode, UUID passengerId) {
        if (snapNode == null || !snapNode.has("passengers")) return false;
        String pStr = passengerId.toString();
        for (JsonNode p : snapNode.get("passengers")) {
            if (pStr.equals(p.path("bookingPassengerId").asText(null))) return true;
        }
        return false;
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
        if (issuedAt != null && occurredAt.isBefore(issuedAt)) {
            throw error(UNAUTHORIZED); // QR not yet issued at occurrence time!
        }
        if (revokedAt != null && !occurredAt.isBefore(revokedAt)) {
            throw new OfflineReviewException("QR_REVOKED_BEFORE_OCCURRENCE",
                    "Passenger QR was revoked before event occurrence time");
        }
        if ("REVOKED".equals(status) && revokedAt == null) {
            throw new OfflineReviewException("QR_REVOKED_BEFORE_OCCURRENCE",
                    "Passenger QR is revoked");
        }
        if (expiresAt != null && !occurredAt.isBefore(expiresAt)) {
            throw error(UNAUTHORIZED);
        }
        return qr;
    }

    private Map<String, Object> authenticateSession(
            CorePrincipal actor, String deviceToken, String sessionToken,
            boolean allowPostGraceUpload, boolean allowOpsDeviceRecovery) {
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
            if (deviceToken != null && !deviceToken.isBlank()) {
                var dev = authenticateDevice(deviceToken);
                if (!dev.deviceId().equals(uuid(session, "device_id"))) throw error(FORBIDDEN);
            } else if (allowOpsDeviceRecovery && actor != null && actor.role() == OPERATIONS_MANAGER) {
                // R04: Explicit OPS historical recovery path for revoked/replaced/damaged POS device!
                // Never reactivates device credential or authorizes new capture.
                store.authorize(actor, OPERATIONS_MANAGER);
            } else {
                throw error(UNAUTHORIZED);
            }
        } else {
            if (actor == null || !actor.id().equals(uuid(session, "actor_user_id"))) throw error(FORBIDDEN);
            store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
            if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
                requireAssignedRole(actor.id(), uuid(session, "cruise_id"), actor.role().name());
            }
        }
        return session;
    }

    private HumanRole resolveHumanRole(CorePrincipal actor, UUID actorUserId) {
        if (actor != null && actor.id().equals(actorUserId)) return actor.role();
        if (actorUserId == null) return null;
        var rows = store.jdbc.queryForList("SELECT role FROM casms_core.app_user WHERE id = ?", actorUserId);
        return rows.isEmpty() ? null : HumanRole.valueOf(string(rows.getFirst(), "role"));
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
                INSERT INTO casms_core.cruise_sync_state(cruise_id, sync_status, source_inventory_status, updated_at)
                VALUES (?, 'COLLECTING', 'FROZEN', ?)
                ON CONFLICT (cruise_id) DO UPDATE
                SET source_inventory_status = CASE
                        WHEN casms_core.cruise_sync_state.source_inventory_status = 'VERIFIED_ZERO_SOURCES' THEN 'FROZEN'
                        ELSE casms_core.cruise_sync_state.source_inventory_status END,
                    updated_at = EXCLUDED.updated_at
                """, cruiseId, Timestamp.from(now));

        var existing = findSyncSource(cruiseId, actorType, deviceId, actorUserId);
        if (existing.isEmpty()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.cruise_sync_source(
                        id, cruise_id, source_type, origin_kind, device_id, actor_user_id,
                        latest_session_id, latest_snapshot_id, source_status, created_at, updated_at)
                    VALUES (?, ?, ?, 'SESSION_REGISTERED', ?, ?, ?, ?, 'EXPECTED', ?, ?)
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

    private void invalidateReconciledSourceIfNeeded(
            UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId, Instant now, String note) {
        var existing = findSyncSourceForUpdate(cruiseId, actorType, deviceId, actorUserId);
        if (!existing.isEmpty() && "RECONCILED".equals(string(existing.getFirst(), "source_status"))) {
            UUID sourceId = uuid(existing.getFirst(), "id");
            store.jdbc.update("""
                    UPDATE casms_core.cruise_sync_source
                    SET source_status = 'UPLOADING', acknowledged_at = NULL, updated_at = ?
                    WHERE id = ?
                    """, Timestamp.from(now), sourceId);
            recordSyncAudit(cruiseId, "SOURCE_INVALIDATED", actorType, actorUserId, deviceId, sourceId, null,
                    Map.of("previousStatus", "RECONCILED", "newStatus", "UPLOADING"), note, now);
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

    private List<Map<String, Object>> findSyncSourceForUpdate(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId) {
        return "DEVICE".equals(actorType)
                ? store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND device_id = ? FOR UPDATE", cruiseId, deviceId)
                : store.jdbc.queryForList("SELECT * FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND actor_user_id = ? FOR UPDATE", cruiseId, actorUserId);
    }

    private int countUnresolvedReviewsForSource(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId) {
        Integer cnt = "DEVICE".equals(actorType)
                ? store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND device_id = ? AND status = 'NEEDS_REVIEW'",
                        Integer.class, cruiseId, deviceId)
                : store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND actor_user_id = ? AND status = 'NEEDS_REVIEW'",
                        Integer.class, cruiseId, actorUserId);
        return cnt == null ? 0 : cnt;
    }

    private Set<UUID> loadServerEventIdsForSource(UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId) {
        Set<UUID> out = new LinkedHashSet<>();
        if ("DEVICE".equals(actorType)) {
            out.addAll(store.jdbc.queryForList(
                    "SELECT client_event_id FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND device_id = ?",
                    UUID.class, cruiseId, deviceId));
            out.addAll(store.jdbc.queryForList(
                    "SELECT client_event_id FROM casms_core.service_usage_event WHERE cruise_id = ? AND device_id = ?",
                    UUID.class, cruiseId, deviceId));
        } else {
            out.addAll(store.jdbc.queryForList(
                    "SELECT client_event_id FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND actor_user_id = ?",
                    UUID.class, cruiseId, actorUserId));
            out.addAll(store.jdbc.queryForList(
                    "SELECT client_event_id FROM casms_core.activity_attendance WHERE cruise_id = ? AND actor_user_id = ?",
                    UUID.class, cruiseId, actorUserId));
        }
        return out;
    }

    private String recomputeSyncState(UUID cruiseId, String cruiseStatus, Instant now) {
        var states = store.jdbc.queryForList(
                "SELECT sync_status, source_inventory_status FROM casms_core.cruise_sync_state WHERE cruise_id = ?", cruiseId);
        if (!states.isEmpty() && "CLOSED".equals(string(states.getFirst(), "sync_status"))) {
            return "CLOSED";
        }
        String invStatus = states.isEmpty() ? "FROZEN" : string(states.getFirst(), "source_inventory_status");
        int totalSources = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ?", Integer.class, cruiseId);
        int openReviews = countInbox(cruiseId, "NEEDS_REVIEW");
        int unrecSources = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_sync_source WHERE cruise_id = ? AND source_status <> 'RECONCILED'",
                Integer.class, cruiseId);
        String next;
        if (!"COMPLETED".equals(cruiseStatus)) {
            next = "COLLECTING";
        } else if (openReviews > 0) {
            next = "REVIEW_REQUIRED";
        } else if (unrecSources > 0 || (totalSources == 0 && !"VERIFIED_ZERO_SOURCES".equals(invStatus))) {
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

    private void recordSyncAudit(
            UUID cruiseId, String eventType, String actorType, UUID actorUserId, UUID deviceId,
            UUID sourceId, UUID reviewId, Map<String, Object> detail, String note, Instant now) {
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_sync_audit_event(
                    id, cruise_id, event_type, actor_type, actor_user_id, device_id,
                    source_id, review_id, detail_json, note, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                """, UUID.randomUUID(), cruiseId, eventType, actorType, actorUserId, deviceId,
                sourceId, reviewId, detail == null ? null : toCanonicalJson(detail),
                clip(note, 480), Timestamp.from(now));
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
        store.jdbc.update("""
                INSERT INTO casms_core.offline_event_inbox(
                    id, client_event_id, session_id, snapshot_id, cruise_id, event_type,
                    actor_type, device_id, actor_user_id, payload_fingerprint,
                    occurred_at, received_at, status, reason_code, note,
                    domain_entity_id, normalized_payload, is_legacy_v34, resolution_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), false, ?)
                """, UUID.randomUUID(), clientEventId, sessionId, snapshotId, cruiseId, eventType,
                actorType, deviceId, actorUserId, fp,
                Timestamp.from(occurredAt), Timestamp.from(receivedAt), status, reasonCode, clip(note, 380),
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

    private String buildSanitizedPayloadJson(String evType, OfflineEventEnvelope ev, String qrHash) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eventType", evType);
        if (ev.cruiseOfferingId() != null) m.put("cruiseOfferingId", ev.cruiseOfferingId().toString());
        if (ev.offeringWindowId() != null) m.put("offeringWindowId", ev.offeringWindowId().toString());
        if (ev.bookingPassengerId() != null) m.put("bookingPassengerId", ev.bookingPassengerId().toString());
        if (qrHash != null) m.put("qrTokenHash", qrHash);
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
        String normNote = normalizeText(ev.note());
        if (normNote != null) m.put("note", normNote);
        return toCanonicalJson(m);
    }

    private String legacyHmacSign(
            UUID snapshotId, UUID cruiseId, String actorType, UUID deviceId, UUID actorUserId,
            long version, String payloadChecksum, Instant captureValidUntil) {
        String data = snapshotId + "|" + cruiseId + "|" + actorType + "|" + deviceId + "|"
                + actorUserId + "|" + version + "|" + payloadChecksum + "|" + captureValidUntil;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(legacyHmacSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] sig = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : sig) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("Legacy HMAC verification failed", ex);
        }
    }

    private String toCanonicalJson(Object obj) {
        try {
            return canonicalJson.writeValueAsString(obj);
        } catch (Exception ex) {
            throw new IllegalStateException("Canonical JSON serialization failed", ex);
        }
    }

    private JsonNode parseJson(String raw) {
        try {
            return json.readTree(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("JSON parse failed", ex);
        }
    }

    private static String toInitials(String fullName) {
        if (fullName == null || fullName.isBlank()) return "P";
        StringBuilder sb = new StringBuilder();
        for (String part : fullName.trim().split("\\s+")) {
            if (!part.isEmpty()) sb.append(Character.toUpperCase(part.charAt(0))).append('.');
        }
        return sb.length() == 0 ? "P" : sb.toString();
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
            case "UPLOAD_OUTSIDE_GRACE_PERIOD" -> "Uploaded after post-voyage grace period; queued for review";
            case "FUTURE_OCCURRENCE_TIMESTAMP" -> "Event timestamp is in the future; queued for review";
            case "OCCURRENCE_BEFORE_CAPTURE_AUTHORIZATION" -> "Event predates session/snapshot capture authorization; queued for review";
            case "OCCURRENCE_BEFORE_VOYAGE_START" -> "Service usage predates actual voyage departure; queued for review";
            case "OCCURRENCE_BEFORE_CHECKIN_WINDOW" -> "Check-in predates permitted pre-departure window; queued for review";
            case "OCCURRENCE_OUTSIDE_VOYAGE_WINDOW" -> "Event occurrence time is outside valid voyage capture window; queued for review";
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

    private static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static UUID uuid(Map<String, Object> r, String k) { return (UUID) r.get(k); }
    private static String string(Map<String, Object> r, String k) { return r.get(k) == null ? null : r.get(k).toString(); }
    private static Instant instant(Map<String, Object> r, String k) {
        Object v = r.get(k);
        return v == null ? null : ((Timestamp) v).toInstant();
    }
}
