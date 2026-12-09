package com.casms.edge;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
@RequiredArgsConstructor
public class EdgeSyncService {

    public static final String DIR_EDGE_TO_CLOUD = "EDGE_TO_CLOUD";
    public static final String DIR_CLOUD_TO_EDGE = "CLOUD_TO_EDGE";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final EdgeModeProperties props;
    private final EdgeOwnershipService ownership;

    /**
     * Records a canonical event into SyncOutbox inside the caller's business transaction.
     * No-op when applying a remote sync event (prevents echo loops).
     * Never performs HTTP calls.
     */
    public UUID recordOutboxEvent(
            UUID cruiseId,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            long aggregateRevision,
            UUID actorId,
            Map<String, Object> payload) {
        if (EdgeSyncContext.isApplyingRemoteEvent() || cruiseId == null || jdbc == null) {
            return null;
        }
        String direction = props.isEdgeMode() ? DIR_EDGE_TO_CLOUD : DIR_CLOUD_TO_EDGE;
        // On Cloud mode, only enqueue CLOUD_TO_EDGE outbox when the cruise is actively owned by an Edge node
        if (DIR_CLOUD_TO_EDGE.equals(direction)) {
            var own = ownership.findOwnership(cruiseId);
            if (own.isEmpty() || !Set.of("HANDED_OVER", "EDGE_ACTIVE", "RETURNING").contains(own.get().status())) {
                return null;
            }
        }
        UUID eventId = UUID.randomUUID();
        long epoch = ownership.currentEpoch(cruiseId);
        Instant now = Instant.now();
        String json = serializeCanonical(payload);
        String hash = sha256Hex(json);

        jdbc.update("""
                INSERT INTO "SyncOutbox" (
                    event_id, direction, node_id, cruise_id, ownership_epoch,
                    event_type, aggregate_type, aggregate_id, aggregate_revision,
                    schema_version, actor_id, occurred_at, payload, payload_hash,
                    status, attempts, next_retry_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, CAST(? AS jsonb), ?, 'PENDING', 0, ?)
                """,
                eventId, direction, props.getNodeId(), cruiseId, epoch,
                eventType, aggregateType, aggregateId, aggregateRevision,
                actorId, Timestamp.from(now), json, hash, Timestamp.from(now));
        return eventId;
    }

    /**
     * Claims a batch of eligible PENDING outbox events (and recovers expired SYNCING leases)
     * in strict sequence order, skipping aggregates blocked by an unresolved CONFLICT while
     * allowing independent aggregates to proceed.
     */
    @Transactional
    public List<EdgeSyncDtos.SyncEventEnvelope> claimOutboxBatch(String direction, int requestedBatchSize) {
        int limit = Math.max(1, Math.min(requestedBatchSize, Math.max(1, props.getBatchSize())));
        Instant now = Instant.now();
        Instant leaseUntil = now.plusSeconds(Math.max(30, props.getLeaseSeconds()));

        // Recover stuck SYNCING events whose lease expired (e.g. after crash/restart)
        jdbc.update("""
                UPDATE "SyncOutbox"
                SET status = 'PENDING', lease_expires_at = NULL
                WHERE direction = ? AND status = 'SYNCING'
                  AND (lease_expires_at IS NULL OR lease_expires_at <= ?)
                """, direction, Timestamp.from(now));

        List<UUID> candidateIds = jdbc.queryForList("""
                SELECT o.event_id
                FROM "SyncOutbox" o
                WHERE o.direction = ?
                  AND o.status = 'PENDING'
                  AND o.next_retry_at <= ?
                  AND NOT EXISTS (
                      SELECT 1 FROM "SyncOutbox" blocker
                      WHERE blocker.direction = o.direction
                        AND blocker.aggregate_type = o.aggregate_type
                        AND blocker.aggregate_id = o.aggregate_id
                        AND blocker.status = 'CONFLICT'
                        AND blocker.sequence_no < o.sequence_no
                  )
                ORDER BY o.sequence_no ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
                """, UUID.class, direction, Timestamp.from(now), limit);

        if (candidateIds.isEmpty()) {
            return List.of();
        }

        for (UUID id : candidateIds) {
            jdbc.update("""
                    UPDATE "SyncOutbox"
                    SET status = 'SYNCING', attempts = attempts + 1, lease_expires_at = ?
                    WHERE event_id = ?
                    """, Timestamp.from(leaseUntil), id);
        }

        return loadOutboxEnvelopes(candidateIds);
    }

    private List<EdgeSyncDtos.SyncEventEnvelope> loadOutboxEnvelopes(List<UUID> ids) {
        List<EdgeSyncDtos.SyncEventEnvelope> out = new ArrayList<>(ids.size());
        for (UUID id : ids) {
            jdbc.query("""
                    SELECT event_id, node_id, cruise_id, ownership_epoch, event_type,
                           aggregate_type, aggregate_id, aggregate_revision, sequence_no,
                           schema_version, actor_id, occurred_at, payload::text, payload_hash
                    FROM "SyncOutbox" WHERE event_id = ?
                    """, rs -> {
                out.add(new EdgeSyncDtos.SyncEventEnvelope(
                        rs.getObject("event_id", UUID.class),
                        rs.getString("node_id"),
                        rs.getObject("cruise_id", UUID.class),
                        rs.getLong("ownership_epoch"),
                        rs.getString("event_type"),
                        rs.getString("aggregate_type"),
                        rs.getObject("aggregate_id", UUID.class),
                        rs.getLong("aggregate_revision"),
                        rs.getLong("sequence_no"),
                        rs.getInt("schema_version"),
                        rs.getObject("actor_id", UUID.class),
                        toInstant(rs.getTimestamp("occurred_at")),
                        deserializeMap(rs.getString("payload")),
                        rs.getString("payload_hash")));
            }, id);
        }
        return out;
    }

    /**
     * Applies per-event ACK results returned by Cloud after Cloud has committed.
     * ONLY marks SyncOutbox (and linked OnboardTransaction) as SYNCED on APPLIED / ALREADY_APPLIED.
     */
    @Transactional
    public void applyAckResults(List<EdgeSyncDtos.SyncAckItem> results) {
        if (results == null || results.isEmpty()) return;
        Instant now = Instant.now();
        for (EdgeSyncDtos.SyncAckItem item : results) {
            if (item == null || item.eventId() == null || item.status() == null) continue;
            switch (item.status()) {
                case APPLIED, ALREADY_APPLIED -> {
                    jdbc.update("""
                            UPDATE "SyncOutbox"
                            SET status = 'SYNCED', acknowledged_at = ?, lease_expires_at = NULL, last_error = NULL
                            WHERE event_id = ?
                            """, Timestamp.from(now), item.eventId());
                    // Propagate confirmed ACK to linked OnboardTransaction if this event is a financial transaction
                    markLinkedOnboardTransactionSynced(item.eventId(), now);
                }
                case CONFLICT -> jdbc.update("""
                        UPDATE "SyncOutbox"
                        SET status = 'CONFLICT', lease_expires_at = NULL, last_error = ?
                        WHERE event_id = ?
                        """, formatError(item), item.eventId());
                case REJECTED -> jdbc.update("""
                        UPDATE "SyncOutbox"
                        SET status = 'REJECTED', lease_expires_at = NULL, last_error = ?
                        WHERE event_id = ?
                        """, formatError(item), item.eventId());
                case RETRYABLE_ERROR -> scheduleRetry(item.eventId(), formatError(item));
            }
        }
    }

    @Transactional
    public void releaseBatchForRetry(List<UUID> eventIds, String errorMessage) {
        if (eventIds == null || eventIds.isEmpty()) return;
        for (UUID id : eventIds) {
            scheduleRetry(id, errorMessage);
        }
    }

    private void scheduleRetry(UUID eventId, String errorMessage) {
        Integer attempts = jdbc.queryForList(
                "SELECT attempts FROM \"SyncOutbox\" WHERE event_id = ?", Integer.class, eventId)
                .stream().findFirst().orElse(1);
        long delaySec = computeBackoffSeconds(attempts == null ? 1 : attempts, props.getMaxRetryDelaySeconds());
        Instant nextRetry = Instant.now().plusSeconds(delaySec);
        jdbc.update("""
                UPDATE "SyncOutbox"
                SET status = 'PENDING', lease_expires_at = NULL, next_retry_at = ?, last_error = ?
                WHERE event_id = ? AND status IN ('SYNCING', 'PENDING')
                """, Timestamp.from(nextRetry), errorMessage, eventId);
    }

    public static long computeBackoffSeconds(int attempts, int maxDelaySeconds) {
        int exp = Math.min(Math.max(0, attempts - 1), 10);
        long base = Math.min(maxDelaySeconds, 5L * (1L << exp));
        long jitter = base > 2 ? ThreadLocalRandom.current().nextLong(0, Math.max(1, base / 4)) : 0;
        return Math.min(maxDelaySeconds, base + jitter);
    }

    private void markLinkedOnboardTransactionSynced(UUID eventId, Instant ackedAt) {
        var rows = jdbc.queryForList("""
                SELECT aggregate_type, aggregate_id, payload::text AS payload
                FROM "SyncOutbox" WHERE event_id = ?
                """, eventId);
        if (rows.isEmpty()) return;
        var row = rows.getFirst();
        String aggType = String.valueOf(row.get("aggregate_type"));
        UUID aggId = (UUID) row.get("aggregate_id");
        if ("ONBOARD_TRANSACTION".equalsIgnoreCase(aggType) && aggId != null) {
            jdbc.update("""
                    UPDATE "OnboardTransaction"
                    SET sync_status = 'SYNCED', synced_at = ?
                    WHERE transaction_id = ? AND sync_status = 'PENDING'
                    """, Timestamp.from(ackedAt), aggId);
        } else {
            Map<String, Object> payload = deserializeMap(String.valueOf(row.get("payload")));
            Object txIdObj = payload.get("transactionId");
            if (txIdObj != null) {
                try {
                    UUID txId = UUID.fromString(String.valueOf(txIdObj));
                    jdbc.update("""
                            UPDATE "OnboardTransaction"
                            SET sync_status = 'SYNCED', synced_at = ?
                            WHERE transaction_id = ? AND sync_status = 'PENDING'
                            """, Timestamp.from(ackedAt), txId);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    /**
     * Cloud receiver for POST /api/edge/sync/push.
     * Processes each event with independent per-event ACK & idempotency via SyncInbox.
     */
    public EdgeSyncDtos.SyncPushResponse receivePushBatch(EdgeSyncDtos.SyncPushRequest request) {
        // Verify node + epoch ownership on Cloud
        var ownOpt = ownership.findOwnership(request.cruiseId());
        if (ownOpt.isEmpty()
                || !ownOpt.get().nodeId().equals(request.nodeId().trim())
                || ownOpt.get().ownershipEpoch() != request.ownershipEpoch()
                || !Set.of("HANDED_OVER", "EDGE_ACTIVE", "RETURNING").contains(ownOpt.get().status())) {
            throw new BusinessException(HttpStatus.CONFLICT, "EDGE_OWNERSHIP_INVALID",
                    "Node hoặc epoch không có quyền đồng bộ cho chuyến này.");
        }

        List<EdgeSyncDtos.SyncAckItem> results = new ArrayList<>();
        int applied = 0, already = 0, conflict = 0, rejected = 0, retryable = 0;
        long maxAppliedSeq = ownOpt.get().lastAppliedSequence();

        for (EdgeSyncDtos.SyncEventEnvelope ev : request.events()) {
            EdgeSyncDtos.SyncAckItem ack = applySingleIncomingEvent(DIR_EDGE_TO_CLOUD, request.nodeId(), request.cruiseId(), request.ownershipEpoch(), ev);
            results.add(ack);
            switch (ack.status()) {
                case APPLIED -> { applied++; maxAppliedSeq = Math.max(maxAppliedSeq, ev.sequenceNo()); }
                case ALREADY_APPLIED -> { already++; maxAppliedSeq = Math.max(maxAppliedSeq, ev.sequenceNo()); }
                case CONFLICT -> conflict++;
                case REJECTED -> rejected++;
                case RETRYABLE_ERROR -> retryable++;
            }
        }

        jdbc.update("""
                UPDATE "CruiseEdgeOwnership"
                SET last_contact_at = now(),
                    last_applied_sequence = GREATEST(last_applied_sequence, ?),
                    last_reported_pending_count = ?,
                    updated_at = now()
                WHERE cruise_id = ?
                """, maxAppliedSeq, request.remainingPendingCount(), request.cruiseId());

        return new EdgeSyncDtos.SyncPushResponse(
                request.cruiseId(), request.nodeId(), request.ownershipEpoch(),
                request.events().size(), applied, already, conflict, rejected, retryable,
                Instant.now(), results);
    }

    /**
     * Applies a single event into SyncInbox + domain state inside one transaction.
     * Enforces:
     * - Payload hash verification.
     * - Replay idempotency: ALREADY_APPLIED ONLY when prior status == APPLIED and hash matches.
     * - Same eventId with different payloadHash -> CONFLICT.
     * - Prior CONFLICT/REJECTED -> returns prior status, NEVER duplicate success.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public EdgeSyncDtos.SyncAckItem applySingleIncomingEvent(
            String direction, String sourceNodeId, UUID expectedCruiseId, long expectedEpoch,
            EdgeSyncDtos.SyncEventEnvelope ev) {
        if (!expectedCruiseId.equals(ev.cruiseId())) {
            return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                    EdgeSyncDtos.SyncApplyStatus.REJECTED, "CRUISE_SCOPE_MISMATCH",
                    "Event cruiseId does not match batch cruiseId", null);
        }
        String computedHash = sha256Hex(serializeCanonical(ev.payload()));
        if (!computedHash.equalsIgnoreCase(ev.payloadHash())) {
            return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                    EdgeSyncDtos.SyncApplyStatus.REJECTED, "PAYLOAD_HASH_MISMATCH",
                    "Payload hash verification failed", null);
        }

        // Check SyncInbox for replay/conflict
        var existing = jdbc.queryForList("""
                SELECT payload_hash, apply_status, canonical_result::text AS canonical_result, error_code, error_message
                FROM "SyncInbox" WHERE event_id = ? FOR UPDATE
                """, ev.eventId());
        if (!existing.isEmpty()) {
            var row = existing.getFirst();
            String storedHash = String.valueOf(row.get("payload_hash"));
            String storedStatus = String.valueOf(row.get("apply_status"));
            if (!storedHash.equalsIgnoreCase(ev.payloadHash())) {
                return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                        EdgeSyncDtos.SyncApplyStatus.CONFLICT, "IDEMPOTENCY_PAYLOAD_MISMATCH",
                        "Same eventId received with different payload hash", null);
            }
            if ("APPLIED".equals(storedStatus)) {
                return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                        EdgeSyncDtos.SyncApplyStatus.ALREADY_APPLIED, null, null,
                        deserializeMap(row.get("canonical_result") == null ? null : String.valueOf(row.get("canonical_result"))));
            }
            EdgeSyncDtos.SyncApplyStatus priorStatus = "REJECTED".equals(storedStatus)
                    ? EdgeSyncDtos.SyncApplyStatus.REJECTED : EdgeSyncDtos.SyncApplyStatus.CONFLICT;
            return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(), priorStatus,
                    row.get("error_code") == null ? null : String.valueOf(row.get("error_code")),
                    row.get("error_message") == null ? null : String.valueOf(row.get("error_message")),
                    null);
        }

        try {
            Map<String, Object> canonicalResult = EdgeSyncContext.runAsRemoteApply(() -> applyDomainEvent(ev));
            String resultJson = serializeCanonical(canonicalResult);
            jdbc.update("""
                    INSERT INTO "SyncInbox" (
                        event_id, direction, source_node_id, cruise_id, ownership_epoch,
                        event_type, aggregate_type, aggregate_id, sequence_no,
                        payload_hash, apply_status, canonical_result
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'APPLIED', CAST(? AS jsonb))
                    """,
                    ev.eventId(), direction, sourceNodeId, ev.cruiseId(), expectedEpoch,
                    ev.eventType(), ev.aggregateType(), ev.aggregateId(), ev.sequenceNo(),
                    ev.payloadHash(), resultJson);
            upsertCheckpoint(direction, sourceNodeId, ev.cruiseId(), ev.sequenceNo(), ev.aggregateRevision());
            return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                    EdgeSyncDtos.SyncApplyStatus.APPLIED, null, null, canonicalResult);
        } catch (BusinessException be) {
            String applyStatus = be.getStatus() == HttpStatus.CONFLICT ? "CONFLICT" : "REJECTED";
            jdbc.update("""
                    INSERT INTO "SyncInbox" (
                        event_id, direction, source_node_id, cruise_id, ownership_epoch,
                        event_type, aggregate_type, aggregate_id, sequence_no,
                        payload_hash, apply_status, error_code, error_message
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    ev.eventId(), direction, sourceNodeId, ev.cruiseId(), expectedEpoch,
                    ev.eventType(), ev.aggregateType(), ev.aggregateId(), ev.sequenceNo(),
                    ev.payloadHash(), applyStatus, be.getCode(), be.getMessage());
            return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                    "CONFLICT".equals(applyStatus) ? EdgeSyncDtos.SyncApplyStatus.CONFLICT : EdgeSyncDtos.SyncApplyStatus.REJECTED,
                    be.getCode(), be.getMessage(), null);
        } catch (Exception ex) {
            log.warn("Retryable error applying sync event {}: {}", ev.eventId(), ex.getMessage());
            return new EdgeSyncDtos.SyncAckItem(ev.eventId(), ev.sequenceNo(),
                    EdgeSyncDtos.SyncApplyStatus.RETRYABLE_ERROR, "RETRYABLE_APPLY_ERROR", ex.getMessage(), null);
        }
    }

    /**
     * Domain-specific canonical event applicator (preserves UUIDs, prices, taxes, timestamps; never re-runs create).
     */
    private Map<String, Object> applyDomainEvent(EdgeSyncDtos.SyncEventEnvelope ev) {
        Map<String, Object> p = ev.payload();
        switch (ev.eventType()) {
            case "ONBOARD_TRANSACTION_POSTED" -> {
                UUID txId = ev.aggregateId();
                jdbc.update("""
                        INSERT INTO "OnboardTransaction" (
                            transaction_id, onboard_account_id, passenger_id, transaction_type,
                            amount, currency_code, transaction_time, posted_at, status,
                            source_type, source_reference_id, original_transaction_id,
                            idempotency_key, description, created_by_user_id, sync_status, synced_at
                        ) VALUES (?, ?::uuid, ?::uuid, ?, ?::numeric, ?, ?::timestamptz, ?::timestamptz, ?,
                                  ?, ?::uuid, ?::uuid, ?, ?, ?::uuid, 'SYNCED', now())
                        ON CONFLICT (transaction_id) DO UPDATE SET
                            sync_status = 'SYNCED', synced_at = COALESCE("OnboardTransaction".synced_at, now())
                        """,
                        txId,
                        str(p.get("onboardAccountId")),
                        str(p.get("passengerId")),
                        strOr(p.get("transactionType"), "CHARGE"),
                        str(p.get("amount")),
                        strOr(p.get("currencyCode"), "VND"),
                        strOr(p.get("transactionTime"), ev.occurredAt().toString()),
                        strOr(p.get("postedAt"), ev.occurredAt().toString()),
                        strOr(p.get("status"), "POSTED"),
                        str(p.get("sourceType")),
                        str(p.get("sourceReferenceId")),
                        str(p.get("originalTransactionId")),
                        str(p.get("idempotencyKey")),
                        str(p.get("description")),
                        str(p.get("createdByUserId")));
                return Map.of("transactionId", txId.toString(), "syncStatus", "SYNCED");
            }
            case "SCHEDULE_CHANGE_PROPOSED" -> {
                UUID reqId = ev.aggregateId();
                jdbc.update("""
                        INSERT INTO "CruiseScheduleChangeProposal" (
                            request_id, cruise_id, affected_stop_id, change_type,
                            proposed_port_id, proposed_arrival, proposed_departure,
                            reason, requested_by, expected_revision, business_status, revision
                        ) VALUES (?, ?, ?::uuid, ?, ?::uuid, ?::timestamptz, ?::timestamptz, ?, ?::uuid, ?, 'RECEIVED_BY_CLOUD', ?)
                        ON CONFLICT (request_id) DO UPDATE SET
                            business_status = CASE
                                WHEN "CruiseScheduleChangeProposal".business_status = 'PROPOSED' THEN 'RECEIVED_BY_CLOUD'
                                ELSE "CruiseScheduleChangeProposal".business_status END,
                            updated_at = now()
                        """,
                        reqId, ev.cruiseId(), str(p.get("affectedStopId")), str(p.get("changeType")),
                        str(p.get("proposedPortId")), str(p.get("proposedArrival")), str(p.get("proposedDeparture")),
                        strOr(p.get("reason"), ""), str(p.get("requestedBy")),
                        ev.aggregateRevision(), Math.max(1L, ev.aggregateRevision()));
                return Map.of("requestId", reqId.toString(), "businessStatus", "RECEIVED_BY_CLOUD");
            }
            case "SCHEDULE_CHANGE_DECIDED" -> {
                UUID reqId = ev.aggregateId();
                String decisionStatus = strOr(p.get("businessStatus"), "APPROVED");
                long expectedRev = p.get("expectedRevision") instanceof Number n ? n.longValue() : ev.aggregateRevision();
                var curRows = jdbc.queryForList(
                        "SELECT revision, business_status, affected_stop_id, change_type, proposed_arrival, proposed_departure FROM \"CruiseScheduleChangeProposal\" WHERE request_id = ?",
                        reqId);
                if (!curRows.isEmpty()) {
                    long localRev = ((Number) curRows.getFirst().get("revision")).longValue();
                    if (localRev > expectedRev) {
                        throw new BusinessException(HttpStatus.CONFLICT, "SCHEDULE_PROPOSAL_REVISION_CONFLICT",
                                "Đề xuất thay đổi lịch trình trên Edge đã có revision mới hơn (" + localRev + " > " + expectedRev + ").");
                    }
                }
                String appliedStatus = "APPROVED".equals(decisionStatus) ? "APPLIED_ON_EDGE" : decisionStatus;
                jdbc.update("""
                        INSERT INTO "CruiseScheduleChangeProposal" (
                            request_id, cruise_id, affected_stop_id, change_type,
                            proposed_port_id, proposed_arrival, proposed_departure,
                            reason, requested_by, expected_revision, business_status,
                            decision_by, decision_note, decided_at, applied_at, revision
                        ) VALUES (?, ?, ?::uuid, ?, ?::uuid, ?::timestamptz, ?::timestamptz, ?, ?::uuid, ?, ?, ?::uuid, ?, ?::timestamptz, now(), ?)
                        ON CONFLICT (request_id) DO UPDATE SET
                            business_status = excluded.business_status,
                            decision_by = excluded.decision_by,
                            decision_note = excluded.decision_note,
                            decided_at = excluded.decided_at,
                            applied_at = now(),
                            revision = GREATEST("CruiseScheduleChangeProposal".revision, excluded.revision),
                            updated_at = now()
                        """,
                        reqId, ev.cruiseId(), str(p.get("affectedStopId")), str(p.get("changeType")),
                        str(p.get("proposedPortId")), str(p.get("proposedArrival")), str(p.get("proposedDeparture")),
                        strOr(p.get("reason"), ""), str(p.get("requestedBy")),
                        expectedRev, appliedStatus, str(p.get("decisionBy")), str(p.get("decisionNote")),
                        str(p.get("decidedAt")), Math.max(1L, ev.aggregateRevision()));
                return Map.of("requestId", reqId.toString(), "businessStatus", appliedStatus);
            }
            default -> {
                // Canonical audit/event persistence in SyncInbox preserves full payload & sequence for all integrated domain events
                return Map.of("eventType", ev.eventType(), "aggregateId", ev.aggregateId().toString(), "applied", true);
            }
        }
    }

    @Transactional(readOnly = true)
    public EdgeSyncDtos.SyncPullResponse pullCloudEvents(String nodeId, UUID cruiseId, long afterSequence, int limit) {
        int capped = Math.max(1, Math.min(limit, Math.max(1, props.getBatchSize())));
        List<EdgeSyncDtos.SyncEventEnvelope> events = new ArrayList<>();
        jdbc.query("""
                SELECT event_id, node_id, cruise_id, ownership_epoch, event_type,
                       aggregate_type, aggregate_id, aggregate_revision, sequence_no,
                       schema_version, actor_id, occurred_at, payload::text, payload_hash
                FROM "SyncOutbox"
                WHERE direction = ? AND cruise_id = ? AND sequence_no > ?
                ORDER BY sequence_no ASC
                LIMIT ?
                """, rs -> {
            events.add(new EdgeSyncDtos.SyncEventEnvelope(
                    rs.getObject("event_id", UUID.class),
                    rs.getString("node_id"),
                    rs.getObject("cruise_id", UUID.class),
                    rs.getLong("ownership_epoch"),
                    rs.getString("event_type"),
                    rs.getString("aggregate_type"),
                    rs.getObject("aggregate_id", UUID.class),
                    rs.getLong("aggregate_revision"),
                    rs.getLong("sequence_no"),
                    rs.getInt("schema_version"),
                    rs.getObject("actor_id", UUID.class),
                    toInstant(rs.getTimestamp("occurred_at")),
                    deserializeMap(rs.getString("payload")),
                    rs.getString("payload_hash")));
        }, DIR_CLOUD_TO_EDGE, cruiseId, afterSequence, capped + 1);

        boolean hasMore = events.size() > capped;
        List<EdgeSyncDtos.SyncEventEnvelope> page = hasMore ? new ArrayList<>(events.subList(0, capped)) : events;
        long lastSeq = page.isEmpty() ? afterSequence : page.getLast().sequenceNo();
        return new EdgeSyncDtos.SyncPullResponse(cruiseId, nodeId, afterSequence, lastSeq, hasMore, page);
    }

    @Transactional
    public void ackCloudEvents(EdgeSyncDtos.SyncAckRequest request) {
        applyAckResults(request.results());
        jdbc.update("UPDATE \"CruiseEdgeOwnership\" SET last_contact_at = now(), updated_at = now() WHERE cruise_id = ?",
                request.cruiseId());
    }

    @Transactional(readOnly = true)
    public long getCheckpointSequence(String direction, String nodeId, UUID cruiseId) {
        String key = direction + ":" + cruiseId + ":" + nodeId;
        return jdbc.queryForList(
                "SELECT last_sequence_no FROM \"SyncCheckpoint\" WHERE checkpoint_key = ?", Long.class, key)
                .stream().findFirst().orElse(0L);
    }

    private void upsertCheckpoint(String direction, String nodeId, UUID cruiseId, long seqNo, long rev) {
        String key = direction + ":" + cruiseId + ":" + nodeId;
        jdbc.update("""
                INSERT INTO "SyncCheckpoint" (checkpoint_key, direction, node_id, cruise_id, last_sequence_no, last_aggregate_revision, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (checkpoint_key) DO UPDATE SET
                    last_sequence_no = GREATEST("SyncCheckpoint".last_sequence_no, excluded.last_sequence_no),
                    last_aggregate_revision = GREATEST("SyncCheckpoint".last_aggregate_revision, excluded.last_aggregate_revision),
                    updated_at = now()
                """, key, direction, nodeId, cruiseId, seqNo, rev);
    }

    // -------------------------------------------------------------------------
    // In-Cruise Schedule Change Proposal Workflow (Section 9)
    // -------------------------------------------------------------------------
    @Transactional
    public EdgeSyncDtos.ScheduleChangeProposalView createScheduleChangeProposal(
            UUID cruiseId, EdgeSyncDtos.CreateScheduleChangeProposalRequest req, UUID actorId) {
        ownership.requireWriteAllowed(cruiseId);
        // Verify affected stop belongs to this cruise
        Boolean stopMatches = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseStop" cs
                    JOIN "Itinerary" i ON i.itinerary_id = cs.itinerary_id
                    WHERE cs.cruise_stop_id = ? AND i.cruise_id = ?
                )
                """, Boolean.class, req.affectedStopId(), cruiseId);
        if (!Boolean.TRUE.equals(stopMatches)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "STOP_NOT_IN_CRUISE",
                    "Điểm dừng được chọn không thuộc chuyến khởi hành này.");
        }
        String changeType = req.changeType().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ETA_ETD_CHANGE", "OMIT_STOP", "SUBSTITUTE_PORT", "ACTIVITY_SCHEDULE_CHANGE").contains(changeType)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_CHANGE_TYPE",
                    "Loại đề xuất thay đổi lịch trình không hợp lệ.");
        }
        UUID requestId = UUID.randomUUID();
        String initialStatus = props.isEdgeMode() ? "PROPOSED" : "RECEIVED_BY_CLOUD";
        jdbc.update("""
                INSERT INTO "CruiseScheduleChangeProposal" (
                    request_id, cruise_id, affected_stop_id, change_type,
                    proposed_port_id, proposed_arrival, proposed_departure,
                    reason, requested_by, expected_revision, business_status, revision
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)
                """,
                requestId, cruiseId, req.affectedStopId(), changeType,
                req.proposedPortId(),
                req.proposedArrival() == null ? null : Timestamp.from(req.proposedArrival()),
                req.proposedDeparture() == null ? null : Timestamp.from(req.proposedDeparture()),
                req.reason().trim(), actorId, req.expectedRevision(), initialStatus);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", requestId.toString());
        payload.put("affectedStopId", req.affectedStopId().toString());
        payload.put("changeType", changeType);
        if (req.proposedPortId() != null) payload.put("proposedPortId", req.proposedPortId().toString());
        if (req.proposedArrival() != null) payload.put("proposedArrival", req.proposedArrival().toString());
        if (req.proposedDeparture() != null) payload.put("proposedDeparture", req.proposedDeparture().toString());
        payload.put("reason", req.reason().trim());
        payload.put("requestedBy", actorId.toString());
        payload.put("expectedRevision", req.expectedRevision());
        recordOutboxEvent(cruiseId, "SCHEDULE_CHANGE_PROPOSED", "SCHEDULE_CHANGE_PROPOSAL", requestId, 1L, actorId, payload);
        return getScheduleChangeProposal(requestId);
    }

    @Transactional
    public EdgeSyncDtos.ScheduleChangeProposalView decideScheduleChangeProposal(
            UUID requestId, EdgeSyncDtos.DecideScheduleChangeProposalRequest req, UUID actorId) {
        if (props.isEdgeMode()) {
            throw new BusinessException(HttpStatus.CONFLICT, "CLOUD_DECISION_REQUIRED",
                    "Quyết định phê duyệt thay đổi cảng/lịch trình phải được thực hiện trên Cloud Admin Portal.");
        }
        var cur = getScheduleChangeProposal(requestId);
        if (cur.revision() != req.expectedRevision()) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Phiên bản đề xuất thay đổi lịch trình đã thay đổi.");
        }
        String dec = req.decision().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("APPROVE", "REJECT").contains(dec)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_DECISION",
                    "Quyết định phải là APPROVE hoặc REJECT.");
        }
        String newStatus = "APPROVE".equals(dec) ? "APPROVED" : "REJECTED";
        long newRev = cur.revision() + 1;
        Instant now = Instant.now();
        jdbc.update("""
                UPDATE "CruiseScheduleChangeProposal"
                SET business_status = ?, decision_by = ?, decision_note = ?,
                    decided_at = ?, revision = ?, updated_at = ?
                WHERE request_id = ?
                """, newStatus, actorId, req.decisionNote(), Timestamp.from(now), newRev, Timestamp.from(now), requestId);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", requestId.toString());
        payload.put("affectedStopId", cur.affectedStopId().toString());
        payload.put("changeType", cur.changeType());
        if (cur.proposedPortId() != null) payload.put("proposedPortId", cur.proposedPortId().toString());
        if (cur.proposedArrival() != null) payload.put("proposedArrival", cur.proposedArrival().toString());
        if (cur.proposedDeparture() != null) payload.put("proposedDeparture", cur.proposedDeparture().toString());
        payload.put("reason", cur.reason());
        payload.put("requestedBy", cur.requestedBy().toString());
        payload.put("expectedRevision", cur.revision());
        payload.put("businessStatus", newStatus);
        payload.put("decisionBy", actorId.toString());
        if (req.decisionNote() != null) payload.put("decisionNote", req.decisionNote());
        payload.put("decidedAt", now.toString());
        recordOutboxEvent(cur.cruiseId(), "SCHEDULE_CHANGE_DECIDED", "SCHEDULE_CHANGE_PROPOSAL", requestId, newRev, actorId, payload);
        return getScheduleChangeProposal(requestId);
    }

    @Transactional(readOnly = true)
    public EdgeSyncDtos.ScheduleChangeProposalView getScheduleChangeProposal(UUID requestId) {
        return jdbc.query("""
                SELECT request_id, cruise_id, affected_stop_id, change_type, proposed_port_id,
                       proposed_arrival, proposed_departure, reason, requested_by, expected_revision,
                       business_status, decision_by, decision_note, decided_at, applied_at, revision, created_at
                FROM "CruiseScheduleChangeProposal" WHERE request_id = ?
                """, (rs, i) -> mapProposal(rs), requestId)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("CruiseScheduleChangeProposal", requestId));
    }

    @Transactional(readOnly = true)
    public List<EdgeSyncDtos.ScheduleChangeProposalView> listScheduleChangeProposals(UUID cruiseId) {
        return jdbc.query("""
                SELECT request_id, cruise_id, affected_stop_id, change_type, proposed_port_id,
                       proposed_arrival, proposed_departure, reason, requested_by, expected_revision,
                       business_status, decision_by, decision_note, decided_at, applied_at, revision, created_at
                FROM "CruiseScheduleChangeProposal"
                WHERE (?::uuid IS NULL OR cruise_id = ?::uuid)
                ORDER BY created_at DESC LIMIT 50
                """, (rs, i) -> mapProposal(rs), cruiseId, cruiseId);
    }

    private EdgeSyncDtos.ScheduleChangeProposalView mapProposal(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new EdgeSyncDtos.ScheduleChangeProposalView(
                rs.getObject("request_id", UUID.class),
                rs.getObject("cruise_id", UUID.class),
                rs.getObject("affected_stop_id", UUID.class),
                rs.getString("change_type"),
                rs.getObject("proposed_port_id", UUID.class),
                toInstant(rs.getTimestamp("proposed_arrival")),
                toInstant(rs.getTimestamp("proposed_departure")),
                rs.getString("reason"),
                rs.getObject("requested_by", UUID.class),
                rs.getLong("expected_revision"),
                rs.getString("business_status"),
                rs.getObject("decision_by", UUID.class),
                rs.getString("decision_note"),
                toInstant(rs.getTimestamp("decided_at")),
                toInstant(rs.getTimestamp("applied_at")),
                rs.getLong("revision"),
                toInstant(rs.getTimestamp("created_at")));
    }

    @Transactional(readOnly = true)
    public EdgeSyncDtos.SyncStatusView getSyncStatus(UUID cruiseId) {
        var own = cruiseId != null ? ownership.findOwnership(cruiseId).orElse(null) : null;
        long pending = countOutbox(cruiseId, "PENDING");
        long syncing = countOutbox(cruiseId, "SYNCING");
        long synced = countOutbox(cruiseId, "SYNCED");
        long conflict = countOutbox(cruiseId, "CONFLICT");
        long rejected = countOutbox(cruiseId, "REJECTED");
        Long appliedInbox = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "SyncInbox"
                WHERE (?::uuid IS NULL OR cruise_id = ?::uuid) AND apply_status = 'APPLIED'
                """, Long.class, cruiseId, cruiseId);

        List<EdgeSyncDtos.SyncConflictSummary> conflicts = jdbc.query("""
                SELECT event_id, event_type, aggregate_type, aggregate_id, status, last_error, attempts, occurred_at
                FROM "SyncOutbox"
                WHERE (?::uuid IS NULL OR cruise_id = ?::uuid) AND status IN ('CONFLICT', 'REJECTED')
                ORDER BY occurred_at DESC LIMIT 20
                """, (rs, i) -> new EdgeSyncDtos.SyncConflictSummary(
                rs.getObject("event_id", UUID.class),
                rs.getString("event_type"),
                rs.getString("aggregate_type"),
                rs.getObject("aggregate_id", UUID.class),
                rs.getString("status"),
                rs.getString("last_error"),
                rs.getInt("attempts"),
                toInstant(rs.getTimestamp("occurred_at"))), cruiseId, cruiseId);

        return new EdgeSyncDtos.SyncStatusView(
                props.getDeploymentMode(),
                props.getNodeId(),
                props.isSyncEnabled(),
                own,
                pending, syncing, synced, conflict, rejected,
                appliedInbox == null ? 0L : appliedInbox,
                conflicts,
                listScheduleChangeProposals(cruiseId));
    }

    public long countPendingOutbox(UUID cruiseId) {
        return countOutbox(cruiseId, "PENDING") + countOutbox(cruiseId, "SYNCING");
    }

    private long countOutbox(UUID cruiseId, String status) {
        Long c = jdbc.queryForObject("""
                SELECT COUNT(*) FROM "SyncOutbox"
                WHERE (?::uuid IS NULL OR cruise_id = ?::uuid) AND status = ?
                """, Long.class, cruiseId, cruiseId, status);
        return c == null ? 0L : c;
    }

    public String serializeCanonical(Map<String, Object> map) {
        try {
            TreeMap<String, Object> sorted = new TreeMap<>();
            if (map != null) sorted.putAll(map);
            return mapper.writeValueAsString(sorted);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize canonical sync payload", e);
        }
    }

    public Map<String, Object> deserializeMap(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String formatError(EdgeSyncDtos.SyncAckItem item) {
        String code = item.errorCode() != null ? item.errorCode() : item.status().name();
        return item.errorMessage() != null ? code + ": " + item.errorMessage() : code;
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String strOr(Object o, String fallback) {
        return o == null ? fallback : String.valueOf(o);
    }
}
