package com.casms.edge;

import com.casms.common.response.ApiResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Background Edge-Cloud Sync Worker (Edge Mode only).
 * - Polls SyncOutbox every 5s (configurable) when syncEnabled=true & deploymentMode=edge.
 * - Never holds a database transaction during HTTP calls.
 * - Splits oversized batches by maxBatchBytes.
 * - Updates SyncOutbox / OnboardTransaction to SYNCED ONLY after receiving per-event ACK from Cloud.
 * - Pulls Cloud-to-Edge decisions/updates by cursor and ACKs after local commit.
 */
@Slf4j
@Component
public class EdgeSyncWorker {

    public static final String HEADER_NODE_ID = "X-Edge-Node-Id";
    public static final String HEADER_SYNC_TOKEN = "X-Edge-Sync-Token";

    public record SyncRunSummary(int claimed, int synced, int conflicts, int retryable, boolean inProgress, Instant timestamp) {}

    private final EdgeModeProperties props;
    private final EdgeSyncService syncService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile RestClient restClient;

    public EdgeSyncWorker(
            EdgeModeProperties props,
            EdgeSyncService syncService,
            JdbcTemplate jdbc,
            ObjectMapper mapper) {
        this.props = props;
        this.syncService = syncService;
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Scheduled(fixedDelayString = "${casms.edge.poll-interval-ms:5000}")
    public void scheduledSync() {
        if (!props.isEdgeMode() || !props.isSyncEnabled()) {
            return;
        }
        if (props.getCloudBaseUrl() == null || props.getCloudBaseUrl().isBlank()) {
            return;
        }
        triggerSyncNow(props.getBatchSize());
    }

    public SyncRunSummary triggerSyncNow(int batchSize) {
        if (!running.compareAndSet(false, true)) {
            return new SyncRunSummary(0, 0, 0, 0, true, Instant.now());
        }
        try {
            int effectiveBatch = Math.max(1, batchSize);
            int totalClaimed = 0;
            int totalSynced = 0;
            int totalConflicts = 0;
            int totalRetryable = 0;

            List<EdgeSyncDtos.SyncEventEnvelope> claimed =
                    syncService.claimOutboxBatch(EdgeSyncService.DIR_EDGE_TO_CLOUD, effectiveBatch);
            totalClaimed = claimed.size();

            // Group by (cruiseId, ownershipEpoch) and split by maxBatchBytes
            Map<String, List<EdgeSyncDtos.SyncEventEnvelope>> grouped = new LinkedHashMap<>();
            for (var ev : claimed) {
                String k = ev.cruiseId() + ":" + ev.ownershipEpoch();
                grouped.computeIfAbsent(k, ignored -> new ArrayList<>()).add(ev);
            }

            for (List<EdgeSyncDtos.SyncEventEnvelope> groupEvents : grouped.values()) {
                for (List<EdgeSyncDtos.SyncEventEnvelope> chunk : splitByPayloadBytes(groupEvents)) {
                    var first = chunk.getFirst();
                    List<UUID> chunkIds = chunk.stream().map(EdgeSyncDtos.SyncEventEnvelope::eventId).toList();
                    try {
                        int remaining = (int) Math.min(Integer.MAX_VALUE, syncService.countPendingOutbox(first.cruiseId()));
                        var req = new EdgeSyncDtos.SyncPushRequest(
                                props.getNodeId(), first.cruiseId(), first.ownershipEpoch(), remaining, chunk);
                        EdgeSyncDtos.SyncPushResponse resp = pushToCloud(req);
                        if (resp == null || resp.results() == null) {
                            syncService.releaseBatchForRetry(chunkIds, "EMPTY_CLOUD_ACK_RESPONSE");
                            totalRetryable += chunkIds.size();
                            continue;
                        }
                        syncService.applyAckResults(resp.results());
                        Set<UUID> ackedIds = new HashSet<>();
                        for (var r : resp.results()) {
                            ackedIds.add(r.eventId());
                            if (r.status() == EdgeSyncDtos.SyncApplyStatus.APPLIED
                                    || r.status() == EdgeSyncDtos.SyncApplyStatus.ALREADY_APPLIED) {
                                totalSynced++;
                            } else if (r.status() == EdgeSyncDtos.SyncApplyStatus.CONFLICT
                                    || r.status() == EdgeSyncDtos.SyncApplyStatus.REJECTED) {
                                totalConflicts++;
                            } else {
                                totalRetryable++;
                            }
                        }
                        // Any event missing from Cloud's per-event ACK stays pending for retry
                        List<UUID> unacked = chunkIds.stream().filter(id -> !ackedIds.contains(id)).toList();
                        if (!unacked.isEmpty()) {
                            syncService.releaseBatchForRetry(unacked, "MISSING_EVENT_ACK");
                            totalRetryable += unacked.size();
                        }
                    } catch (Exception ex) {
                        log.warn("Edge push failed for cruise {}: {}", first.cruiseId(), ex.getMessage());
                        syncService.releaseBatchForRetry(chunkIds, "HTTP_PUSH_FAILED: " + ex.getMessage());
                        totalRetryable += chunkIds.size();
                    }
                }
            }

            // Reverse direction: pull Cloud-to-Edge updates for all EDGE_ACTIVE cruises on this node
            if (props.isEdgeMode() && props.getCloudBaseUrl() != null && !props.getCloudBaseUrl().isBlank()) {
                pullActiveCruisesFromCloud();
            }

            return new SyncRunSummary(totalClaimed, totalSynced, totalConflicts, totalRetryable, false, Instant.now());
        } finally {
            running.set(false);
        }
    }

    private void pullActiveCruisesFromCloud() {
        List<UUID> activeCruises = jdbc.queryForList("""
                SELECT cruise_id FROM "CruiseEdgeOwnership"
                WHERE node_id = ? AND status IN ('HANDED_OVER', 'EDGE_ACTIVE', 'RETURNING')
                """, UUID.class, props.getNodeId());
        for (UUID cruiseId : activeCruises) {
            try {
                long cursor = syncService.getCheckpointSequence(EdgeSyncService.DIR_CLOUD_TO_EDGE, props.getNodeId(), cruiseId);
                EdgeSyncDtos.SyncPullResponse pull = pullFromCloud(cruiseId, cursor);
                if (pull == null || pull.events() == null || pull.events().isEmpty()) {
                    continue;
                }
                List<EdgeSyncDtos.SyncAckItem> acks = new ArrayList<>();
                for (var ev : pull.events()) {
                    var ack = syncService.applySingleIncomingEvent(
                            EdgeSyncService.DIR_CLOUD_TO_EDGE, ev.nodeId(), cruiseId, ev.ownershipEpoch(), ev);
                    acks.add(ack);
                    // Stop on retryable error to avoid skipping sequence gaps
                    if (ack.status() == EdgeSyncDtos.SyncApplyStatus.RETRYABLE_ERROR) {
                        break;
                    }
                }
                if (!acks.isEmpty()) {
                    ackCloud(new EdgeSyncDtos.SyncAckRequest(props.getNodeId(), cruiseId, acks));
                }
            } catch (Exception ex) {
                log.warn("Edge pull failed for cruise {}: {}", cruiseId, ex.getMessage());
            }
        }
    }

    protected EdgeSyncDtos.SyncPushResponse pushToCloud(EdgeSyncDtos.SyncPushRequest req) {
        String body = client().post()
                .uri("/edge/sync/push")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HEADER_NODE_ID, props.getNodeId())
                .header(HEADER_SYNC_TOKEN, props.getSyncToken())
                .body(req)
                .retrieve()
                .body(String.class);
        return unwrap(body, new TypeReference<ApiResponse<EdgeSyncDtos.SyncPushResponse>>() {});
    }

    protected EdgeSyncDtos.SyncPullResponse pullFromCloud(UUID cruiseId, long afterSequence) {
        String body = client().get()
                .uri(uriBuilder -> uriBuilder.path("/edge/sync/pull")
                        .queryParam("cruiseId", cruiseId)
                        .queryParam("afterSequence", afterSequence)
                        .queryParam("limit", props.getBatchSize())
                        .build())
                .header(HEADER_NODE_ID, props.getNodeId())
                .header(HEADER_SYNC_TOKEN, props.getSyncToken())
                .retrieve()
                .body(String.class);
        return unwrap(body, new TypeReference<ApiResponse<EdgeSyncDtos.SyncPullResponse>>() {});
    }

    protected void ackCloud(EdgeSyncDtos.SyncAckRequest ackReq) {
        client().post()
                .uri("/edge/sync/ack")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HEADER_NODE_ID, props.getNodeId())
                .header(HEADER_SYNC_TOKEN, props.getSyncToken())
                .body(ackReq)
                .retrieve()
                .toBodilessEntity();
    }

    private List<List<EdgeSyncDtos.SyncEventEnvelope>> splitByPayloadBytes(List<EdgeSyncDtos.SyncEventEnvelope> events) {
        int maxBytes = Math.max(4096, props.getMaxBatchBytes());
        List<List<EdgeSyncDtos.SyncEventEnvelope>> chunks = new ArrayList<>();
        List<EdgeSyncDtos.SyncEventEnvelope> current = new ArrayList<>();
        int currentBytes = 0;
        for (var ev : events) {
            int evBytes;
            try {
                evBytes = mapper.writeValueAsBytes(ev).length;
            } catch (Exception e) {
                evBytes = 2048;
            }
            if (!current.isEmpty() && currentBytes + evBytes > maxBytes) {
                chunks.add(current);
                current = new ArrayList<>();
                currentBytes = 0;
            }
            current.add(ev);
            currentBytes += evBytes;
        }
        if (!current.isEmpty()) chunks.add(current);
        return chunks;
    }

    private RestClient client() {
        RestClient rc = this.restClient;
        if (rc == null) {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(props.getConnectTimeoutMs());
            rf.setReadTimeout(props.getReadTimeoutMs());
            String base = props.getCloudBaseUrl() == null ? "" : props.getCloudBaseUrl().replaceAll("/+$", "");
            rc = RestClient.builder().baseUrl(base).requestFactory(rf).build();
            this.restClient = rc;
        }
        return rc;
    }

    private <T> T unwrap(String json, TypeReference<ApiResponse<T>> typeRef) {
        if (json == null || json.isBlank()) return null;
        try {
            ApiResponse<T> resp = mapper.readValue(json, typeRef);
            return resp == null ? null : resp.getData();
        } catch (Exception e) {
            throw new IllegalStateException("Invalid sync response from Cloud", e);
        }
    }
}
