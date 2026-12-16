package com.casms.coreiam;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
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
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.HumanRole.*;
import static com.casms.coreiam.TripOpsDtos.*;
import static org.springframework.http.HttpStatus.*;

@Service
class TripOperationsService {
    private static final SecureRandom RNG = new SecureRandom();
    private static final int MAX_OFFLINE_BATCH = 100;

    private final CatalogStore store;
    private final FleetAccess fleet;
    private final BookingClock clock;

    TripOperationsService(CatalogStore store, FleetAccess fleet, BookingClock clock) {
        this.store = store;
        this.fleet = fleet;
        this.clock = clock;
    }

    // --- BE06-A: Departure Readiness & Cruise Lifecycle (Start / Complete) ---

    @Transactional(readOnly = true)
    DepartureReadiness departureReadiness(CorePrincipal actor, UUID cruiseId) {
        authorizeOpsOrAssigned(actor, cruiseId);
        return evaluateDepartureReadiness(cruiseId);
    }

    @Transactional
    CruiseLifecycleView startCruise(CorePrincipal actor, UUID cruiseId, LifecycleCommand cmd) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (cmd == null || cmd.revision() == null) throw error(BAD_REQUEST);

        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                Object.class, cruiseId.toString());
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        store.revision(cruise, cmd.revision());
        if (!"APPROVED".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        var readiness = evaluateDepartureReadiness(cruiseId);
        if (!readiness.ready()) {
            throw error(UNPROCESSABLE_ENTITY);
        }
        Instant now = clock.now();
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'IN_PROGRESS', sale_control = 'CLOSED',
                    actual_departure_at = ?, started_by = ?, updated_by = ?, updated_at = ?
                WHERE id = ? AND revision = ? AND status = 'APPROVED'
                """, Timestamp.from(now), actor.id(), actor.id(), Timestamp.from(now), cruiseId, cmd.revision()));
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_lifecycle_event(
                    id, cruise_id, event_type, from_status, to_status, actor_user_id, occurred_at, note, created_at)
                VALUES (?, ?, 'START', 'APPROVED', 'IN_PROGRESS', ?, ?, ?, ?)
                """, UUID.randomUUID(), cruiseId, actor.id(), Timestamp.from(now), trimOrNull(cmd.note()), Timestamp.from(now));

        var updated = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        return lifecycleView(updated);
    }

    @Transactional
    CruiseLifecycleView completeCruise(CorePrincipal actor, UUID cruiseId, LifecycleCommand cmd) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (cmd == null || cmd.revision() == null) throw error(BAD_REQUEST);

        store.jdbc.queryForObject(
                "SELECT pg_advisory_xact_lock(hashtextextended('casms-cruise-inventory:' || ?, 0))",
                Object.class, cruiseId.toString());
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        store.revision(cruise, cmd.revision());
        if (!"IN_PROGRESS".equals(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        Instant actualDep = instant(cruise, "actual_departure_at");
        Instant actualRet = (actualDep != null && now.isBefore(actualDep)) ? actualDep : now;
        store.changed(store.jdbc.update("""
                UPDATE casms_core.cruise
                SET status = 'COMPLETED', actual_return_at = ?, completed_by = ?, updated_by = ?, updated_at = ?
                WHERE id = ? AND revision = ? AND status = 'IN_PROGRESS'
                """, Timestamp.from(actualRet), actor.id(), actor.id(), Timestamp.from(now), cruiseId, cmd.revision()));
        store.jdbc.update("""
                INSERT INTO casms_core.cruise_lifecycle_event(
                    id, cruise_id, event_type, from_status, to_status, actor_user_id, occurred_at, note, created_at)
                VALUES (?, ?, 'COMPLETE', 'IN_PROGRESS', 'COMPLETED', ?, ?, ?, ?)
                """, UUID.randomUUID(), cruiseId, actor.id(), Timestamp.from(actualRet), trimOrNull(cmd.note()), Timestamp.from(now));

        var updated = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        return lifecycleView(updated);
    }

    // --- BE06-B: Passenger Check-in & Opaque QR Credentials ---

    @Transactional
    CheckinView checkInPassenger(CorePrincipal actor, UUID cruiseId, UUID passengerId, CheckinRequest req) {
        authorizeCheckIn(actor, cruiseId);
        // R06: lock cruise row and re-verify live assignment inside transaction
        store.one("SELECT id FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        authorizeCheckIn(actor, cruiseId);
        return performCheckIn(actor.id(), cruiseId, passengerId, "ONLINE", clock.now(),
                req == null ? null : req.note());
    }

    @Transactional
    QrIssueResponse issuePassengerQr(CorePrincipal actor, UUID bookingId, UUID passengerId) {
        var booking = store.one("SELECT id, cruise_id, booker_user_id, booking_status, payment_status FROM casms_core.booking WHERE id = ?", bookingId);
        UUID cruiseId = uuid(booking, "cruise_id");
        if (actor == null) throw error(UNAUTHORIZED);
        if (actor.role() == PASSENGER) {
            store.authorize(actor, PASSENGER);
            if (!actor.id().equals(uuid(booking, "booker_user_id")) && !isActiveLinkedPassenger(actor.id(), passengerId)) {
                throw error(FORBIDDEN);
            }
        } else {
            authorizeCheckIn(actor, cruiseId);
        }
        if (!"CONFIRMED".equals(string(booking, "booking_status")) || !"PAID".equals(string(booking, "payment_status"))) {
            throw error(CONFLICT);
        }
        // Verify passenger belongs to booking
        store.one("SELECT id FROM casms_core.booking_passenger WHERE id = ? AND booking_id = ?", passengerId, bookingId);
        var cruise = store.one("SELECT return_at FROM casms_core.cruise WHERE id = ?", cruiseId);
        Instant now = clock.now();
        Instant retAt = instant(cruise, "return_at");
        Instant expiresAt = retAt.isAfter(now) ? retAt.plus(Duration.ofHours(12)) : now.plus(Duration.ofHours(24));

        // Rotate any existing ACTIVE QR credential for this passenger
        store.jdbc.update("""
                UPDATE casms_core.passenger_qr_credential
                SET status = 'ROTATED', revoked_at = ?
                WHERE booking_passenger_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(now), passengerId);

        String plainToken = "QR-" + randomOpaqueToken();
        String hash = sha256Hex(plainToken);
        UUID credId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_qr_credential(
                    id, cruise_id, booking_id, booking_passenger_id, token_hash, status, issued_by, issued_at, expires_at)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?)
                """, credId, cruiseId, bookingId, passengerId, hash, actor.id(), Timestamp.from(now), Timestamp.from(expiresAt));
        return new QrIssueResponse(credId, cruiseId, passengerId, plainToken, expiresAt, "ACTIVE");
    }

    @Transactional
    void revokePassengerQr(CorePrincipal actor, UUID bookingId, UUID passengerId) {
        var booking = store.one("SELECT cruise_id, booker_user_id FROM casms_core.booking WHERE id = ?", bookingId);
        if (actor == null) throw error(UNAUTHORIZED);
        if (actor.role() == PASSENGER) {
            store.authorize(actor, PASSENGER);
            if (!actor.id().equals(uuid(booking, "booker_user_id")) && !isActiveLinkedPassenger(actor.id(), passengerId)) {
                throw error(FORBIDDEN);
            }
        } else {
            authorizeCheckIn(actor, uuid(booking, "cruise_id"));
        }
        store.jdbc.update("""
                UPDATE casms_core.passenger_qr_credential
                SET status = 'REVOKED', revoked_at = ?
                WHERE booking_id = ? AND booking_passenger_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(clock.now()), bookingId, passengerId);
    }

    private boolean isActiveLinkedPassenger(UUID userId, UUID bookingPassengerId) {
        Long cnt = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_passenger_account_link
                WHERE booking_passenger_id = ? AND linked_user_id = ? AND link_status = 'ACTIVE'
                """, Long.class, bookingPassengerId, userId);
        return cnt != null && cnt > 0;
    }

    // --- BE06-C: POS Device Credential Provisioning & Revocation ---

    @Transactional
    DeviceCredentialResponse provisionDeviceCredential(CorePrincipal actor, UUID shipId, UUID deviceId,
                                                       DeviceCredentialRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, shipId);
        }
        var device = store.one("SELECT id, ship_id, status FROM casms_core.pos_device WHERE id = ? AND ship_id = ?", deviceId, shipId);
        if (!"ACTIVE".equals(string(device, "status"))) {
            throw error(CONFLICT);
        }
        int ttlHours = (req == null || req.ttlHours() == null) ? 24 : req.ttlHours();
        if (ttlHours < 1 || ttlHours > 720) throw error(BAD_REQUEST);

        Instant now = clock.now();
        Instant expiresAt = now.plus(Duration.ofHours(ttlHours));
        store.jdbc.update("""
                UPDATE casms_core.pos_device_credential
                SET status = 'ROTATED', revoked_at = ?
                WHERE device_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(now), deviceId);

        String plainSecret = "POS-" + randomOpaqueToken();
        String hash = sha256Hex(plainSecret);
        UUID credId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.pos_device_credential(
                    id, device_id, ship_id, secret_hash, status, issued_by, issued_at, expires_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?, ?)
                """, credId, deviceId, shipId, hash, actor.id(), Timestamp.from(now), Timestamp.from(expiresAt));
        return new DeviceCredentialResponse(credId, deviceId, shipId, plainSecret, expiresAt, "ACTIVE");
    }

    @Transactional
    void revokeDeviceCredential(CorePrincipal actor, UUID shipId, UUID deviceId) {
        store.authorize(actor, OPERATIONS_MANAGER, SHIP_MANAGER);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, shipId);
        }
        store.jdbc.update("""
                UPDATE casms_core.pos_device_credential
                SET status = 'REVOKED', revoked_at = ?
                WHERE device_id = ? AND ship_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(clock.now()), deviceId, shipId);
    }

    // --- BE06-D: Onboard Service Usage & Reversal (Device Principal Only — NO Retail Price!) ---

    @Transactional
    ServiceUsageView recordServiceUsage(String deviceToken, String authHeader, ServiceUsageRequest req) {
        // Human JWT can NEVER impersonate a POS device!
        if (authHeader != null && !authHeader.isBlank()) {
            throw error(FORBIDDEN);
        }
        var device = authenticateDevice(deviceToken);
        return executeServiceUsage(device, req, "ONLINE");
    }

    @Transactional
    UsageReversalView reverseServiceUsage(CorePrincipal actor, String deviceToken, UUID usageId, UsageReversalRequest req) {
        if (req == null || req.clientReversalId() == null || req.reason() == null || req.reason().isBlank()) {
            throw error(BAD_REQUEST);
        }
        UUID actorUserId = null;
        UUID deviceId = null;
        if (deviceToken != null && !deviceToken.isBlank()) {
            var dev = authenticateDevice(deviceToken);
            deviceId = dev.deviceId();
        } else if (actor != null) {
            store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
            actorUserId = actor.id();
        } else {
            throw error(UNAUTHORIZED);
        }

        // Idempotent reversal check
        var existingRev = store.jdbc.queryForList(
                "SELECT * FROM casms_core.service_usage_reversal WHERE client_reversal_id = ?",
                req.clientReversalId());
        if (!existingRev.isEmpty()) {
            var r = existingRev.getFirst();
            return new UsageReversalView(uuid(r, "id"), uuid(r, "usage_event_id"),
                    uuid(r, "client_reversal_id"), string(r, "reason"), instant(r, "reversed_at"));
        }

        var usage = store.one("SELECT * FROM casms_core.service_usage_event WHERE id = ? FOR UPDATE", usageId);
        if (actor != null && (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER)) {
            requireAssignedRole(actor.id(), uuid(usage, "cruise_id"), actor.role().name());
        }
        if (deviceId != null && !deviceId.equals(uuid(usage, "device_id"))) {
            throw error(FORBIDDEN);
        }
        if (Boolean.TRUE.equals(usage.get("reversed"))) {
            throw error(CONFLICT);
        }
        Instant now = clock.now();
        UUID revId = UUID.randomUUID();
        store.jdbc.update("UPDATE casms_core.service_usage_event SET reversed = true WHERE id = ?", usageId);
        store.jdbc.update("""
                INSERT INTO casms_core.service_usage_reversal(
                    id, usage_event_id, client_reversal_id, reason, actor_user_id, device_id, reversed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, revId, usageId, req.clientReversalId(), req.reason().trim(),
                actorUserId, deviceId, Timestamp.from(now));
        return new UsageReversalView(revId, usageId, req.clientReversalId(), req.reason().trim(), now);
    }

    // --- BE06-E: Activity Attendance (ONBOARD & ONSHORE Unified) ---

    @Transactional
    AttendanceView recordAttendance(CorePrincipal actor, UUID cruiseId, AttendanceRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }
        return executeAttendance(actor.id(), cruiseId, req);
    }

    // --- BE06-F: Offline Session & Batch Synchronization ---

    @Transactional
    OfflineSessionView createOfflineSession(CorePrincipal actor, String deviceToken, OfflineSessionRequest req) {
        if (req == null || req.cruiseId() == null) throw error(BAD_REQUEST);
        UUID cruiseId = req.cruiseId();
        var cruise = store.one("SELECT id, ship_id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (!List.of("APPROVED", "IN_PROGRESS").contains(string(cruise, "status"))) {
            throw error(CONFLICT);
        }

        String actorType;
        UUID actorUserId = null;
        UUID deviceId = null;
        if (deviceToken != null && !deviceToken.isBlank()) {
            var dev = authenticateDevice(deviceToken);
            if (!dev.shipId().equals(uuid(cruise, "ship_id"))) throw error(FORBIDDEN);
            actorType = "DEVICE";
            deviceId = dev.deviceId();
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

        int ttlHours = (req.ttlHours() == null) ? 24 : req.ttlHours();
        if (ttlHours < 1 || ttlHours > 72) throw error(BAD_REQUEST);

        Instant now = clock.now();
        Instant expiresAt = now.plus(Duration.ofHours(ttlHours));
        String plain = "OFF-" + randomOpaqueToken();
        UUID sessionId = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.offline_session(
                    id, actor_type, actor_user_id, device_id, cruise_id, session_token_hash,
                    snapshot_version, status, issued_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, 'ACTIVE', ?, ?)
                """, sessionId, actorType, actorUserId, deviceId, cruiseId, sha256Hex(plain),
                Timestamp.from(now), Timestamp.from(expiresAt));
        return new OfflineSessionView(sessionId, actorType, cruiseId, plain, 1L, expiresAt, "ACTIVE");
    }

    @Transactional
    OfflineSyncBatchResponse syncOfflineBatch(CorePrincipal actor, String deviceToken, OfflineSyncBatchRequest req) {
        if (req == null || req.sessionToken() == null || req.sessionToken().isBlank() || req.events() == null) {
            throw error(BAD_REQUEST);
        }
        if (req.events().size() > MAX_OFFLINE_BATCH) {
            throw error(BAD_REQUEST);
        }
        var sessions = store.jdbc.queryForList(
                "SELECT * FROM casms_core.offline_session WHERE session_token_hash = ?",
                sha256Hex(req.sessionToken().trim()));
        if (sessions.isEmpty()) throw error(UNAUTHORIZED);
        var session = sessions.getFirst();
        Instant now = clock.now();
        if (!"ACTIVE".equals(string(session, "status")) || !now.isBefore(instant(session, "expires_at"))) {
            throw error(UNAUTHORIZED);
        }

        UUID sessionId = uuid(session, "id");
        UUID cruiseId = uuid(session, "cruise_id");
        String actorType = string(session, "actor_type");
        DevicePrincipal devPrincipal = null;
        UUID humanActorId = null;

        if ("DEVICE".equals(actorType)) {
            devPrincipal = authenticateDevice(deviceToken);
            if (!devPrincipal.deviceId().equals(uuid(session, "device_id"))) throw error(FORBIDDEN);
        } else {
            if (actor == null || !actor.id().equals(uuid(session, "actor_user_id"))) throw error(FORBIDDEN);
            // R02/R06: Re-verify live user role/status & active cruise assignment on offline replay
            store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
            if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
                requireAssignedRole(actor.id(), cruiseId, actor.role().name());
            }
            humanActorId = actor.id();
        }

        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ?", cruiseId);
        String cruiseStatus = string(cruise, "status");

        int accepted = 0, duplicate = 0, rejected = 0, needsReview = 0;
        List<OfflineEventResult> results = new ArrayList<>();

        for (OfflineEventEnvelope ev : req.events()) {
            if (ev == null || ev.clientEventId() == null || ev.eventType() == null || ev.occurredAt() == null) {
                rejected++;
                results.add(new OfflineEventResult(ev == null ? null : ev.clientEventId(), "REJECTED", null, "Missing required envelope fields"));
                continue;
            }
            String fp = computeOfflineFingerprint(ev);
            // F07-09: Serialize concurrent retries of the same clientEventId
            store.jdbc.queryForObject(
                    "SELECT pg_advisory_xact_lock(hashtextextended('casms-offline-ev:' || ?, 0))",
                    Object.class, ev.clientEventId().toString());
            var existing = store.jdbc.queryForList(
                    "SELECT id, payload_fingerprint, status FROM casms_core.offline_event_inbox WHERE client_event_id = ?",
                    ev.clientEventId());
            if (!existing.isEmpty()) {
                String oldFp = string(existing.getFirst(), "payload_fingerprint");
                if (oldFp.equals(fp)) {
                    duplicate++;
                    results.add(new OfflineEventResult(ev.clientEventId(), "DUPLICATE", uuid(existing.getFirst(), "id"), "Duplicate offline event ignored"));
                } else {
                    rejected++;
                    results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", uuid(existing.getFirst(), "id"), "Conflict: same clientEventId with different payload"));
                }
                continue;
            }

            // Late sync after cruise COMPLETED -> route to NEEDS_REVIEW (never silently drop!)
            if ("COMPLETED".equals(cruiseStatus)) {
                recordInbox(ev.clientEventId(), sessionId, cruiseId, ev.eventType(), fp, ev.occurredAt(), now,
                        "NEEDS_REVIEW", "Late event arrived after cruise completion");
                needsReview++;
                results.add(new OfflineEventResult(ev.clientEventId(), "NEEDS_REVIEW", null, "Late event after cruise completion queued for OPS review"));
                continue;
            }

            // F07-09: Isolate each event with a PostgreSQL SAVEPOINT so one failure never poisons valid events in mixed batch
            store.jdbc.execute("SAVEPOINT casms_offline_ev");
            try {
                UUID createdId;
                if ("SERVICE_USAGE".equals(ev.eventType())) {
                    if (devPrincipal == null) throw error(FORBIDDEN);
                    var u = executeServiceUsage(devPrincipal,
                            new ServiceUsageRequest(ev.clientEventId(), cruiseId, ev.cruiseOfferingId(),
                                    ev.qrToken(), ev.occurredAt(), ev.items()), "OFFLINE_SYNCED");
                    createdId = u.id();
                } else if ("ACTIVITY_ATTENDANCE".equals(ev.eventType())) {
                    if (humanActorId == null) throw error(FORBIDDEN);
                    var a = executeAttendance(humanActorId, cruiseId,
                            new AttendanceRequest(ev.clientEventId(), ev.cruiseOfferingId(),
                                    ev.offeringWindowId(), ev.qrToken(), ev.occurredAt()));
                    createdId = a.id();
                } else if ("CHECK_IN".equals(ev.eventType())) {
                    if (humanActorId == null || ev.bookingPassengerId() == null) throw error(BAD_REQUEST);
                    var c = performCheckIn(humanActorId, cruiseId, ev.bookingPassengerId(), "OFFLINE_SYNC",
                            ev.occurredAt(), ev.note());
                    createdId = c.eventId();
                } else {
                    throw error(BAD_REQUEST);
                }
                store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                recordInbox(ev.clientEventId(), sessionId, cruiseId, ev.eventType(), fp, ev.occurredAt(), now,
                        "ACCEPTED", "Synced successfully");
                accepted++;
                results.add(new OfflineEventResult(ev.clientEventId(), "ACCEPTED", createdId, "Synced"));
            } catch (Exception ex) {
                store.jdbc.execute("ROLLBACK TO SAVEPOINT casms_offline_ev");
                store.jdbc.execute("RELEASE SAVEPOINT casms_offline_ev");
                String msg = ex.getMessage() == null ? "Validation failed" : ex.getMessage();
                recordInbox(ev.clientEventId(), sessionId, cruiseId, ev.eventType(), fp, ev.occurredAt(), now,
                        "REJECTED", msg.length() > 380 ? msg.substring(0, 380) : msg);
                rejected++;
                results.add(new OfflineEventResult(ev.clientEventId(), "REJECTED", null, msg));
            }
        }

        store.jdbc.update("UPDATE casms_core.offline_session SET last_sync_at = ? WHERE id = ?", Timestamp.from(now), sessionId);
        return new OfflineSyncBatchResponse(sessionId, req.events().size(), accepted, duplicate, rejected, needsReview, results);
    }

    // --- BE06-G: Operational Actual Costs, Usage Metrics & BE07 Settlement Handoff ---

    @Transactional
    CruiseDtos.CruiseCostView updateActualCost(CorePrincipal actor, UUID cruiseId, UUID costId, ActualCostUpdateRequest req) {
        store.authorize(actor, OPERATIONS_MANAGER);
        if (req == null || req.actualVnd() == null || req.actualVnd() < 0) throw error(BAD_REQUEST);
        var cost = store.one("SELECT * FROM casms_core.cruise_cost WHERE id = ? AND cruise_id = ?", costId, cruiseId);
        // Updates ONLY actual_vnd — approved estimated_vnd remains 100% immutable!
        store.jdbc.update("UPDATE casms_core.cruise_cost SET actual_vnd = ? WHERE id = ?", req.actualVnd(), costId);
        var updated = store.one("SELECT * FROM casms_core.cruise_cost WHERE id = ?", costId);
        return new CruiseDtos.CruiseCostView(
                uuid(updated, "id"),
                CruiseDtos.CostGroup.valueOf(string(updated, "cost_group")),
                CruiseDtos.CostType.valueOf(string(updated, "cost_type")),
                string(updated, "description"),
                ((Number) updated.get("estimated_vnd")).longValue(),
                ((Number) updated.get("actual_vnd")).longValue(),
                string(updated, "derived_source"));
    }

    @Transactional(readOnly = true)
    List<OfferingUsageMetric> usageMetrics(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, FINANCE_OFFICER, ACTIVITY_SERVICE_MANAGER, STAFF_MANAGER, SUPPLIER);
        store.one("SELECT id FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }
        UUID supplierFilter = actor.role() == SUPPLIER ? actor.supplierId() : null;
        if (actor.role() == SUPPLIER && supplierFilter == null) throw error(FORBIDDEN);

        var offerings = store.jdbc.queryForList("""
                SELECT id, offering_name, supplier_id
                FROM casms_core.cruise_offering
                WHERE cruise_id = ? AND (CAST(? AS uuid) IS NULL OR supplier_id = CAST(? AS uuid))
                ORDER BY offering_name
                """, cruiseId, supplierFilter, supplierFilter);

        List<OfferingUsageMetric> out = new ArrayList<>();
        for (var co : offerings) {
            UUID coId = uuid(co, "id");
            int eligible = store.jdbc.queryForObject("""
                    SELECT count(DISTINCT pe.booking_passenger_id)
                    FROM casms_core.passenger_entitlement pe
                    JOIN casms_core.booking b ON b.id = pe.booking_id
                    WHERE pe.cruise_offering_id = ? AND pe.status = 'ACTIVE' AND b.booking_status = 'CONFIRMED'
                    """, Integer.class, coId);

            var uAgg = store.one("""
                    SELECT count(DISTINCT booking_passenger_id) AS served_pax,
                           count(*) AS events
                    FROM casms_core.service_usage_event
                    WHERE cruise_offering_id = ? AND reversed = false
                    """, coId);
            int served = ((Number) uAgg.get("served_pax")).intValue();
            int events = ((Number) uAgg.get("events")).intValue();

            long qty = store.jdbc.queryForObject("""
                    SELECT coalesce(sum(sui.quantity), 0)
                    FROM casms_core.service_usage_item sui
                    JOIN casms_core.service_usage_event sue ON sue.id = sui.usage_event_id
                    WHERE sue.cruise_offering_id = ? AND sue.reversed = false
                    """, Long.class, coId);

            // Financial snapshot from confirmed booking_offering_snapshot (NEVER scaled by usage quantity!)
            var fin = store.one("""
                    SELECT coalesce(sum(bos.gross_total_vnd), 0) AS gross,
                           coalesce(sum(bos.commission_total_vnd), 0) AS comm,
                           coalesce(sum(bos.supplier_payable_total_vnd), 0) AS payable
                    FROM casms_core.booking_offering_snapshot bos
                    JOIN casms_core.booking b ON b.id = bos.booking_id
                    WHERE bos.cruise_offering_id = ? AND b.booking_status = 'CONFIRMED'
                    """, coId);

            // F07-03: Zero-denominator returns null (NOT_APPLICABLE) instead of misleading 0.00%
            BigDecimal utilPct = eligible == 0 ? null
                    : BigDecimal.valueOf(served).multiply(BigDecimal.valueOf(100))
                            .divide(BigDecimal.valueOf(eligible), 2, RoundingMode.HALF_UP);
            BigDecimal avgQty = served == 0 ? null
                    : BigDecimal.valueOf(qty).divide(BigDecimal.valueOf(served), 2, RoundingMode.HALF_UP);

            out.add(new OfferingUsageMetric(
                    coId, string(co, "offering_name"), uuid(co, "supplier_id"),
                    eligible, served, utilPct, events, qty, avgQty,
                    ((Number) fin.get("gross")).longValue(),
                    ((Number) fin.get("comm")).longValue(),
                    ((Number) fin.get("payable")).longValue()));
        }
        return out;
    }

    @Transactional(readOnly = true)
    CruiseSettlementHandoff settlementHandoff(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, FINANCE_OFFICER, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER);
        if (actor.role() == ACTIVITY_SERVICE_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, "ACTIVITY_SERVICE_MANAGER");
        }
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        String status = string(cruise, "status");

        var bAgg = store.one("""
                SELECT count(*) AS cnt,
                       coalesce(sum(passenger_count), 0) AS pax,
                       coalesce(sum(room_total_vnd), 0) AS room_rev
                FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status = 'CONFIRMED'
                """, cruiseId);
        int checkedIn = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bp.checkin_status = 'CHECKED_IN'
                """, Integer.class, cruiseId);
        var cAgg = store.one("""
                SELECT coalesce(sum(bos.commission_total_vnd), 0) AS comm,
                       coalesce(sum(bos.supplier_payable_total_vnd), 0) AS payable
                FROM casms_core.booking_offering_snapshot bos
                JOIN casms_core.booking b ON b.id = bos.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED'
                """, cruiseId);

        long roomRev = ((Number) bAgg.get("room_rev")).longValue();
        long comm = ((Number) cAgg.get("comm")).longValue();
        long payable = ((Number) cAgg.get("payable")).longValue();
        long companyRev = Math.addExact(roomRev, comm);

        var costs = store.jdbc.queryForList("SELECT cost_type, estimated_vnd, actual_vnd FROM casms_core.cruise_cost WHERE cruise_id = ?", cruiseId);
        long estTotal = 0L;
        long actTotal = 0L;
        List<String> missingActuals = new ArrayList<>();
        for (var c : costs) {
            estTotal += ((Number) c.get("estimated_vnd")).longValue();
            if (c.get("actual_vnd") == null) {
                missingActuals.add(string(c, "cost_type"));
            } else {
                actTotal += ((Number) c.get("actual_vnd")).longValue();
            }
        }
        boolean actualsComplete = !costs.isEmpty() && missingActuals.isEmpty();
        Long actualCostOut = actualsComplete ? actTotal : null;
        // Never report realized profit before cruise COMPLETED or when actual costs are incomplete!
        Long actualProfitOut = ("COMPLETED".equals(status) && actualsComplete)
                ? (companyRev - actTotal) : null;

        int openReviews = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.offline_event_inbox WHERE cruise_id = ? AND status = 'NEEDS_REVIEW'",
                Integer.class, cruiseId);

        // F07-06: Derive real settlement status from supplier_settlement rows (PENDING_BE07 if none generated yet)
        var settlements = store.jdbc.queryForList(
                "SELECT status FROM casms_core.supplier_settlement WHERE cruise_id = ?", cruiseId);
        String settlementStatus;
        if (settlements.isEmpty()) {
            settlementStatus = "PENDING_BE07";
        } else if (settlements.stream().allMatch(s -> "PAID".equals(string(s, "status")))) {
            settlementStatus = "PAID";
        } else if (settlements.stream().allMatch(s -> List.of("FINALIZED", "PAID").contains(string(s, "status")))) {
            settlementStatus = "FINALIZED";
        } else {
            settlementStatus = "IN_PROGRESS";
        }

        return new CruiseSettlementHandoff(
                cruiseId, status, instant(cruise, "actual_departure_at"), instant(cruise, "actual_return_at"),
                ((Number) bAgg.get("cnt")).intValue(), ((Number) bAgg.get("pax")).intValue(), checkedIn,
                roomRev, comm, payable, companyRev, estTotal, actualCostOut, actualProfitOut,
                actualsComplete, List.copyOf(new LinkedHashSet<>(missingActuals)),
                openReviews, settlementStatus);
    }

    // --- BE06-B Actual Stop Events & BE06-C POS Device Offering Scope ---

    @Transactional
    ActualStopEventView recordActualStopEvent(CorePrincipal actor, UUID cruiseId, UUID stopId, ActualStopEventInput body) {
        store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER, ACTIVITY_SERVICE_MANAGER);
        if (body == null || body.eventType() == null || body.eventType().isBlank()) throw error(BAD_REQUEST);
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ? FOR UPDATE", cruiseId);
        if (actor.role() == STAFF_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, actor.role().name());
        }
        if (!"IN_PROGRESS".equals(string(cruise, "status"))) throw error(CONFLICT);
        var stop = store.one("SELECT * FROM casms_core.cruise_port WHERE id = ? AND cruise_id = ?", stopId, cruiseId);
        String eventType = body.eventType().trim().toUpperCase();
        if (!List.of("ACTUAL_ARRIVAL", "ACTUAL_DISEMBARK", "ACTUAL_RETURN_TO_SHIP", "ACTUAL_DEPARTURE").contains(eventType)) {
            throw error(BAD_REQUEST);
        }
        Instant actualAt = body.actualAt() == null ? clock.now() : body.actualAt();
        boolean deviates = ("ACTUAL_ARRIVAL".equals(eventType) && actualAt.isAfter(instant(stop, "arrival_at")))
                || ("ACTUAL_DEPARTURE".equals(eventType) && actualAt.isAfter(instant(stop, "departure_at")));
        String note = trimOrNull(body.operationalNote());
        if (note != null && note.length() > 1000) throw error(BAD_REQUEST);
        UUID id = UUID.randomUUID();
        store.jdbc.update("""
                INSERT INTO casms_core.actual_stop_event(
                    id, cruise_id, cruise_port_id, event_type, actual_at, deviates_from_plan,
                    operational_note, recorded_by, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, cruiseId, stopId, eventType, Timestamp.from(actualAt), deviates,
                note, actor.id(), Timestamp.from(clock.now()));
        return toActualStopEventView(store.one("SELECT * FROM casms_core.actual_stop_event WHERE id = ?", id));
    }

    @Transactional(readOnly = true)
    List<ActualStopEventView> listActualStopEvents(CorePrincipal actor, UUID cruiseId) {
        authorizeOpsOrAssigned(actor, cruiseId);
        return store.jdbc.queryForList(
                "SELECT * FROM casms_core.actual_stop_event WHERE cruise_id = ? ORDER BY actual_at ASC", cruiseId)
                .stream().map(this::toActualStopEventView).toList();
    }

    @Transactional
    PosDeviceOfferingScopeView setDeviceOfferingScope(CorePrincipal actor, UUID shipId, UUID deviceId, PosDeviceOfferingScopeInput body) {
        store.authorize(actor, OPERATIONS_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER);
        if (actor.role() == SHIP_MANAGER) {
            fleet.authorizeShip(actor, shipId);
        }
        if (body == null) throw error(BAD_REQUEST);
        store.one("SELECT id FROM casms_core.pos_device WHERE id = ? AND ship_id = ?", deviceId, shipId);
        var activePlacement = store.jdbc.queryForList("""
                SELECT ship_area_id FROM casms_core.pos_placement
                WHERE device_id = ? AND ship_id = ? AND released_at IS NULL
                """, deviceId, shipId);
        UUID currentAreaId = activePlacement.isEmpty() ? null : uuid(activePlacement.getFirst(), "ship_area_id");
        List<UUID> ids = body.offeringIds() == null ? List.of() : body.offeringIds().stream().distinct().toList();
        for (UUID offId : ids) {
            var off = store.one("SELECT id, location_type FROM casms_core.offering WHERE id = ?", offId);
            if (!"ONBOARD".equals(string(off, "location_type"))) {
                throw error(UNPROCESSABLE_ENTITY);
            }
            if (currentAreaId != null) {
                long placedInArea = store.jdbc.queryForObject("""
                        SELECT count(*) FROM casms_core.offering_placement
                        WHERE offering_id = ? AND ship_id = ? AND ship_area_id = ?
                        """, Long.class, offId, shipId, currentAreaId);
                if (placedInArea == 0) {
                    throw error(UNPROCESSABLE_ENTITY);
                }
            }
        }
        store.jdbc.update("DELETE FROM casms_core.pos_device_offering_scope WHERE device_id = ?", deviceId);
        for (UUID offId : ids) {
            store.jdbc.update("""
                    INSERT INTO casms_core.pos_device_offering_scope(device_id, ship_id, offering_id, assigned_by)
                    VALUES (?, ?, ?, ?)
                    """, deviceId, shipId, offId, actor.id());
        }
        return new PosDeviceOfferingScopeView(deviceId, shipId, ids);
    }

    private ActualStopEventView toActualStopEventView(Map<String, Object> r) {
        return new ActualStopEventView(
                uuid(r, "id"), uuid(r, "cruise_id"), uuid(r, "cruise_port_id"), string(r, "event_type"),
                instant(r, "actual_at"), Boolean.TRUE.equals(r.get("deviates_from_plan")),
                string(r, "operational_note"), uuid(r, "recorded_by"), instant(r, "recorded_at"));
    }

    // --- Core Execution Helpers ---

    private DepartureReadiness evaluateDepartureReadiness(UUID cruiseId) {
        var cruise = store.one("SELECT * FROM casms_core.cruise WHERE id = ?", cruiseId);
        String status = string(cruise, "status");
        UUID shipId = uuid(cruise, "ship_id");
        List<String> blockers = new ArrayList<>();

        if (!"APPROVED".equals(status)) blockers.add("CRUISE_NOT_APPROVED");
        var ship = store.one("SELECT status FROM casms_core.ship WHERE id = ?", shipId);
        if (!"ACTIVE".equals(string(ship, "status"))) blockers.add("SHIP_NOT_ACTIVE");

        var inspRows = store.jdbc.queryForList("SELECT status FROM casms_core.ship_inspection WHERE cruise_id = ?", cruiseId);
        boolean inspReady = !inspRows.isEmpty() && "READY".equals(string(inspRows.getFirst(), "status"));
        if (!inspReady) blockers.add("T3_INSPECTION_NOT_READY");

        long activeAsm = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_manager WHERE cruise_id = ? AND assignment_type = 'ACTIVITY_SERVICE_MANAGER' AND active = true",
                Long.class, cruiseId);
        if (activeAsm != 1) blockers.add("CRUISE_ASM_MISSING");

        long activeStaff = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.cruise_manager WHERE cruise_id = ? AND assignment_type = 'STAFF_MANAGER' AND active = true",
                Long.class, cruiseId);
        if (activeStaff != 1) blockers.add("CRUISE_STAFF_MANAGER_MISSING");

        long teamCount = store.jdbc.queryForObject(
                "SELECT count(DISTINCT team_role) FROM casms_core.cruise_team WHERE cruise_id = ?",
                Long.class, cruiseId);
        if (teamCount < 2) blockers.add("RENTAL_TEAMS_INCOMPLETE");

        int pendingHolds = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status = 'PENDING_PAYMENT' AND hold_expires_at > ?
                """, Integer.class, cruiseId, Timestamp.from(clock.now()));
        if (pendingHolds > 0) blockers.add("ACTIVE_PENDING_BOOKING_HOLDS");

        int confirmedPax = store.jdbc.queryForObject("""
                SELECT coalesce(sum(passenger_count), 0) FROM casms_core.booking
                WHERE cruise_id = ? AND booking_status = 'CONFIRMED'
                """, Integer.class, cruiseId);
        int checkedInPax = store.jdbc.queryForObject("""
                SELECT count(*) FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE b.cruise_id = ? AND b.booking_status = 'CONFIRMED' AND bp.checkin_status = 'CHECKED_IN'
                """, Integer.class, cruiseId);

        return new DepartureReadiness(cruiseId, status, blockers.isEmpty(), inspReady,
                confirmedPax, checkedInPax, pendingHolds, List.copyOf(blockers));
    }

    private CheckinView performCheckIn(UUID actorUserId, UUID cruiseId, UUID passengerId,
                                       String source, Instant occurredAt, String note) {
        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (!List.of("APPROVED", "IN_PROGRESS").contains(string(cruise, "status"))) {
            throw error(CONFLICT);
        }
        var rows = store.jdbc.queryForList("""
                SELECT bp.id, bp.booking_id, bp.checkin_status, b.cruise_id, b.booking_status, b.payment_status
                FROM casms_core.booking_passenger bp
                JOIN casms_core.booking b ON b.id = bp.booking_id
                WHERE bp.id = ? AND b.cruise_id = ?
                FOR UPDATE OF bp
                """, passengerId, cruiseId);
        if (rows.isEmpty()) throw error(NOT_FOUND);
        var p = rows.getFirst();
        if (!"CONFIRMED".equals(string(p, "booking_status")) || !"PAID".equals(string(p, "payment_status"))) {
            throw error(CONFLICT);
        }
        if ("CHECKED_IN".equals(string(p, "checkin_status"))) {
            throw error(CONFLICT); // Duplicate check-in rejected
        }
        UUID bookingId = uuid(p, "booking_id");
        long verifiedTx = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.verified_bank_transaction WHERE booking_id = ?",
                Long.class, bookingId);
        if (verifiedTx == 0) throw error(CONFLICT);

        UUID eventId = UUID.randomUUID();
        store.jdbc.update("UPDATE casms_core.booking_passenger SET checkin_status = 'CHECKED_IN' WHERE id = ?", passengerId);
        store.jdbc.update("""
                INSERT INTO casms_core.passenger_checkin_event(
                    id, cruise_id, booking_id, booking_passenger_id, action, source, actor_user_id, occurred_at, note, created_at)
                VALUES (?, ?, ?, ?, 'CHECK_IN', ?, ?, ?, ?, ?)
                """, eventId, cruiseId, bookingId, passengerId, source, actorUserId,
                Timestamp.from(occurredAt), trimOrNull(note), Timestamp.from(clock.now()));
        return new CheckinView(eventId, cruiseId, bookingId, passengerId, "CHECKED_IN", occurredAt, actorUserId);
    }

    private ServiceUsageView executeServiceUsage(DevicePrincipal device, ServiceUsageRequest req, String syncStatus) {
        if (req == null || req.clientEventId() == null || req.cruiseId() == null
                || req.cruiseOfferingId() == null || req.qrToken() == null || req.qrToken().isBlank()
                || req.items() == null || req.items().isEmpty()) {
            throw error(BAD_REQUEST);
        }
        // Idempotent on client_event_id
        var existing = store.jdbc.queryForList(
                "SELECT id FROM casms_core.service_usage_event WHERE client_event_id = ?", req.clientEventId());
        if (!existing.isEmpty()) {
            return loadUsageView(uuid(existing.getFirst(), "id"));
        }

        UUID cruiseId = req.cruiseId();
        var cruise = store.one("SELECT ship_id, status FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (!"IN_PROGRESS".equals(string(cruise, "status"))) throw error(CONFLICT);
        UUID shipId = uuid(cruise, "ship_id");
        if (!shipId.equals(device.shipId())) throw error(FORBIDDEN);

        Instant occurredAt = req.occurredAt() == null ? clock.now() : req.occurredAt();

        // Resolve historical POS placement at occurredAt (NEVER rely solely on current placement!)
        var placements = store.jdbc.queryForList("""
                SELECT id, ship_area_id FROM casms_core.pos_placement
                WHERE device_id = ? AND ship_id = ?
                  AND placed_at <= ? AND (released_at IS NULL OR released_at > ?)
                ORDER BY placed_at DESC LIMIT 1
                """, device.deviceId(), shipId, Timestamp.from(occurredAt), Timestamp.from(occurredAt));
        if (placements.isEmpty()) throw error(CONFLICT);
        UUID posPlacementId = uuid(placements.getFirst(), "id");
        UUID deviceAreaId = uuid(placements.getFirst(), "ship_area_id");

        // Validate offering belongs to cruise, is ONBOARD, and is placed in the device's ship_area_id!
        var co = store.one("""
                SELECT co.id, co.offering_id, co.placement_id, co.supplier_id, co.menu_id, o.location_type
                FROM casms_core.cruise_offering co
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE co.id = ? AND co.cruise_id = ?
                """, req.cruiseOfferingId(), cruiseId);
        if (!"ONBOARD".equals(string(co, "location_type"))) {
            throw error(UNPROCESSABLE_ENTITY); // Onboard POS cannot record onshore tour attendance!
        }
        UUID offeringPlacementId = uuid(co, "placement_id");
        if (offeringPlacementId != null) {
            var op = store.one("SELECT ship_area_id FROM casms_core.offering_placement WHERE id = ?", offeringPlacementId);
            if (!deviceAreaId.equals(uuid(op, "ship_area_id"))) {
                throw error(FORBIDDEN); // Device not assigned to offering's area!
            }
        }

        // Resolve passenger via opaque QR credential
        var qr = resolveActiveQr(req.qrToken(), cruiseId);
        UUID bookingId = uuid(qr, "booking_id");
        UUID passengerId = uuid(qr, "booking_passenger_id");

        // Verify confirmed payment & checked-in status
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

        // Verify active entitlement for this passenger + offering
        var ents = store.jdbc.queryForList("""
                SELECT id FROM casms_core.passenger_entitlement
                WHERE booking_passenger_id = ? AND cruise_offering_id = ? AND status = 'ACTIVE'
                """, passengerId, req.cruiseOfferingId());
        if (ents.isEmpty()) throw error(FORBIDDEN);
        UUID entitlementId = uuid(ents.getFirst(), "id");

        UUID supplierId = uuid(co, "supplier_id");
        UUID menuId = uuid(co, "menu_id");
        UUID masterOfferingId = uuid(co, "offering_id");

        // BE06-C: Enforce device-to-offering scope if configured for this POS device!
        long scopeCount = store.jdbc.queryForObject(
                "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ?",
                Long.class, device.deviceId());
        if (scopeCount > 0) {
            long allowed = store.jdbc.queryForObject(
                    "SELECT count(*) FROM casms_core.pos_device_offering_scope WHERE device_id = ? AND offering_id = ?",
                    Long.class, device.deviceId(), masterOfferingId);
            if (allowed == 0) throw error(FORBIDDEN);
        }

        // Validate items: quantity > 0, no duplicate products, product belongs to menu/supplier!
        Set<UUID> seenProd = new LinkedHashSet<>();
        for (UsageItemInput item : req.items()) {
            if (item == null || item.productId() == null || item.quantity() == null || item.quantity() <= 0
                    || !seenProd.add(item.productId())) {
                throw error(BAD_REQUEST);
            }
            if (menuId != null) {
                long inMenu = store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.supplier_menu_item WHERE menu_id = ? AND product_id = ? AND enabled = true",
                        Long.class, menuId, item.productId());
                if (inMenu == 0) throw error(UNPROCESSABLE_ENTITY);
            } else if (supplierId != null) {
                long ownProd = store.jdbc.queryForObject(
                        "SELECT count(*) FROM casms_core.product WHERE id = ? AND supplier_id = ? AND status = 'ACTIVE'",
                        Long.class, item.productId(), supplierId);
                if (ownProd == 0) throw error(UNPROCESSABLE_ENTITY);
            }
        }

        UUID usageId = UUID.randomUUID();
        Instant now = clock.now();
        store.jdbc.update("""
                INSERT INTO casms_core.service_usage_event(
                    id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                    cruise_offering_id, supplier_id, menu_id, device_id, pos_placement_id, ship_id,
                    occurred_at, received_at, sync_status, reversed)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, false)
                """, usageId, req.clientEventId(), cruiseId, bookingId, passengerId, entitlementId,
                req.cruiseOfferingId(), supplierId, menuId, device.deviceId(), posPlacementId, shipId,
                Timestamp.from(occurredAt), Timestamp.from(now), syncStatus);

        for (UsageItemInput item : req.items()) {
            store.jdbc.update("""
                    INSERT INTO casms_core.service_usage_item(id, usage_event_id, product_id, quantity)
                    VALUES (?, ?, ?, ?)
                    """, UUID.randomUUID(), usageId, item.productId(), item.quantity());
        }
        return loadUsageView(usageId);
    }

    private AttendanceView executeAttendance(UUID actorUserId, UUID cruiseId, AttendanceRequest req) {
        if (req == null || req.clientEventId() == null || req.cruiseOfferingId() == null
                || req.offeringWindowId() == null || req.qrToken() == null || req.qrToken().isBlank()) {
            throw error(BAD_REQUEST);
        }
        var existing = store.jdbc.queryForList(
                "SELECT * FROM casms_core.activity_attendance WHERE client_event_id = ?", req.clientEventId());
        if (!existing.isEmpty()) return attendanceView(existing.getFirst());

        var cruise = store.one("SELECT status FROM casms_core.cruise WHERE id = ?", cruiseId);
        if (!"IN_PROGRESS".equals(string(cruise, "status"))) throw error(CONFLICT);

        var qr = resolveActiveQr(req.qrToken(), cruiseId);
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
                """, passengerId, req.cruiseOfferingId());
        if (ents.isEmpty()) throw error(FORBIDDEN);
        UUID entitlementId = uuid(ents.getFirst(), "id");

        var win = store.one("""
                SELECT ow.id, ow.cruise_port_id, ow.starts_at, ow.ends_at, o.location_type
                FROM casms_core.offering_window ow
                JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
                JOIN casms_core.offering o ON o.id = co.offering_id
                WHERE ow.id = ? AND ow.cruise_offering_id = ? AND ow.cruise_id = ?
                """, req.offeringWindowId(), req.cruiseOfferingId(), cruiseId);

        Instant occurredAt = req.occurredAt() == null ? clock.now() : req.occurredAt();
        Instant startsAt = instant(win, "starts_at");
        Instant endsAt = instant(win, "ends_at");
        if (occurredAt.isBefore(startsAt) || occurredAt.isAfter(endsAt)) {
            throw error(UNPROCESSABLE_ENTITY); // Outside offering window!
        }

        String locCtx = string(win, "location_type");
        UUID portId = uuid(win, "cruise_port_id");
        if ("ONSHORE".equals(locCtx) && portId == null) {
            throw error(UNPROCESSABLE_ENTITY);
        }

        UUID id = UUID.randomUUID();
        Instant now = clock.now();
        try {
            store.jdbc.update("""
                    INSERT INTO casms_core.activity_attendance(
                        id, client_event_id, cruise_id, booking_id, booking_passenger_id, entitlement_id,
                        cruise_offering_id, offering_window_id, location_context, cruise_port_id,
                        attendance_status, actor_user_id, occurred_at, received_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ATTENDED', ?, ?, ?)
                    """, id, req.clientEventId(), cruiseId, bookingId, passengerId, entitlementId,
                    req.cruiseOfferingId(), req.offeringWindowId(), locCtx, portId,
                    actorUserId, Timestamp.from(occurredAt), Timestamp.from(now));
        } catch (DataIntegrityViolationException ex) {
            throw error(CONFLICT); // Duplicate attendance in same window
        }
        return attendanceView(store.one("SELECT * FROM casms_core.activity_attendance WHERE id = ?", id));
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

    private Map<String, Object> resolveActiveQr(String qrToken, UUID expectedCruiseId) {
        var rows = store.jdbc.queryForList(
                "SELECT * FROM casms_core.passenger_qr_credential WHERE token_hash = ?",
                sha256Hex(qrToken.trim()));
        if (rows.isEmpty()) throw error(UNAUTHORIZED);
        var qr = rows.getFirst();
        if (!"ACTIVE".equals(string(qr, "status")) || !clock.now().isBefore(instant(qr, "expires_at"))) {
            throw error(UNAUTHORIZED);
        }
        if (!expectedCruiseId.equals(uuid(qr, "cruise_id"))) {
            throw error(FORBIDDEN); // Cross-cruise QR rejected!
        }
        return qr;
    }

    private void authorizeCheckIn(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, STAFF_MANAGER);
        if (actor.role() == STAFF_MANAGER) {
            requireAssignedRole(actor.id(), cruiseId, "STAFF_MANAGER");
        }
    }

    private void authorizeOpsOrAssigned(CorePrincipal actor, UUID cruiseId) {
        store.authorize(actor, OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, ACTIVITY_SERVICE_MANAGER, STAFF_MANAGER);
        if (actor.role() == SHIP_MANAGER) {
            var c = store.one("SELECT ship_id FROM casms_core.cruise WHERE id = ?", cruiseId);
            fleet.authorizeShip(actor, uuid(c, "ship_id"));
        } else if (actor.role() == CRUISE_MANAGER || actor.role() == ACTIVITY_SERVICE_MANAGER || actor.role() == STAFF_MANAGER) {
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

    private void recordInbox(UUID clientEventId, UUID sessionId, UUID cruiseId, String eventType,
                             String fp, Instant occurredAt, Instant receivedAt, String status, String note) {
        store.jdbc.update("""
                INSERT INTO casms_core.offline_event_inbox(
                    id, client_event_id, session_id, cruise_id, event_type,
                    payload_fingerprint, occurred_at, received_at, status, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), clientEventId, sessionId, cruiseId, eventType,
                fp, Timestamp.from(occurredAt), Timestamp.from(receivedAt), status, note);
    }

    private ServiceUsageView loadUsageView(UUID usageId) {
        var r = store.one("SELECT * FROM casms_core.service_usage_event WHERE id = ?", usageId);
        var items = store.jdbc.queryForList(
                "SELECT product_id, quantity FROM casms_core.service_usage_item WHERE usage_event_id = ? ORDER BY product_id",
                usageId).stream().map(i -> new ServiceUsageItemView(uuid(i, "product_id"), ((Number) i.get("quantity")).intValue())).toList();
        return new ServiceUsageView(
                uuid(r, "id"), uuid(r, "client_event_id"), uuid(r, "cruise_id"), uuid(r, "booking_passenger_id"),
                uuid(r, "entitlement_id"), uuid(r, "cruise_offering_id"), uuid(r, "menu_id"),
                uuid(r, "device_id"), uuid(r, "pos_placement_id"), uuid(r, "ship_id"),
                instant(r, "occurred_at"), instant(r, "received_at"), string(r, "sync_status"),
                Boolean.TRUE.equals(r.get("reversed")), items);
    }

    private AttendanceView attendanceView(Map<String, Object> r) {
        return new AttendanceView(
                uuid(r, "id"), uuid(r, "client_event_id"), uuid(r, "cruise_id"), uuid(r, "booking_passenger_id"),
                uuid(r, "entitlement_id"), uuid(r, "cruise_offering_id"), uuid(r, "offering_window_id"),
                string(r, "location_context"), uuid(r, "cruise_port_id"), string(r, "attendance_status"),
                instant(r, "occurred_at"), instant(r, "received_at"));
    }

    private CruiseLifecycleView lifecycleView(Map<String, Object> c) {
        return new CruiseLifecycleView(
                uuid(c, "id"), string(c, "status"), string(c, "sale_control"),
                instant(c, "actual_departure_at"), instant(c, "actual_return_at"),
                ((Number) c.get("revision")).longValue());
    }

    private static String computeOfflineFingerprint(OfflineEventEnvelope ev) {
        StringBuilder sb = new StringBuilder();
        sb.append(ev.eventType()).append('|').append(ev.occurredAt()).append('|')
                .append(ev.cruiseOfferingId()).append('|').append(ev.offeringWindowId()).append('|')
                .append(ev.bookingPassengerId());
        if (ev.items() != null) {
            ev.items().stream()
                    .sorted(Comparator.comparing(i -> String.valueOf(i.productId())))
                    .forEach(i -> sb.append('|').append(i.productId()).append(':').append(i.quantity()));
        }
        return sha256Hex(sb.toString());
    }

    private static String randomOpaqueToken() {
        byte[] buf = new byte[32];
        RNG.nextBytes(buf);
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
