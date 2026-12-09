package com.casms.edge;

import com.casms.common.exception.BusinessException;
import com.casms.common.response.ApiResponse;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.repository.*;
import com.casms.ship.service.CruiseStopService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EdgeSyncCoreTest {

    @Mock
    private JdbcTemplate jdbc;

    private ObjectMapper mapper;
    private EdgeModeProperties edgeProps;
    private EdgeModeProperties cloudProps;
    private EdgeOwnershipService edgeOwnership;
    private EdgeOwnershipService cloudOwnership;
    private EdgeSyncService edgeSyncService;
    private EdgeSyncService cloudSyncService;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper();
        mapper.findAndRegisterModules();

        edgeProps = new EdgeModeProperties();
        edgeProps.setDeploymentMode("edge");
        edgeProps.setNodeId("edge-laptop-01");
        edgeProps.setSyncToken("test-sync-token-12345");
        edgeProps.setBatchSize(50);

        cloudProps = new EdgeModeProperties();
        cloudProps.setDeploymentMode("cloud");
        cloudProps.setNodeId("CLOUD-CENTRAL");
        cloudProps.setSyncToken("test-sync-token-12345");
        cloudProps.setBatchSize(50);

        edgeOwnership = new EdgeOwnershipService(jdbc, edgeProps);
        cloudOwnership = new EdgeOwnershipService(jdbc, cloudProps);
        edgeSyncService = new EdgeSyncService(jdbc, mapper, edgeProps, edgeOwnership);
        cloudSyncService = new EdgeSyncService(jdbc, mapper, cloudProps, cloudOwnership);
    }

    @Test
    void echoLoopSuppression_skipsOutboxInsideRemoteApplyContext() {
        UUID cruiseId = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();

        UUID result = EdgeSyncContext.runAsRemoteApply(() ->
                edgeSyncService.recordOutboxEvent(
                        cruiseId, "ONBOARD_TRANSACTION_POSTED", "ONBOARD_TRANSACTION",
                        aggregateId, 1L, null, Map.of("amount", "50.00")));

        assertNull(result);
        assertFalse(EdgeSyncContext.isApplyingRemoteEvent());
        verifyNoInteractions(jdbc);
    }

    @Test
    void recordOutboxEvent_writesCanonicalHashAndReturnsEventIdInEdgeMode() {
        UUID cruiseId = UUID.randomUUID();
        UUID txId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        EdgeSyncDtos.OwnershipView activeView = new EdgeSyncDtos.OwnershipView(
                cruiseId, "edge-laptop-01", 2L, "EDGE_ACTIVE",
                Instant.now(), "abc", Instant.now(), Instant.now(), null, Instant.now(), 0L, 0);

        when(jdbc.query(contains("\"CruiseEdgeOwnership\""), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(activeView));

        UUID eventId = edgeSyncService.recordOutboxEvent(
                cruiseId, "ONBOARD_TRANSACTION_POSTED", "ONBOARD_TRANSACTION",
                txId, 1L, actorId, Map.of("amount", "125.00", "currencyCode", "USD"));

        assertNotNull(eventId);
        verify(jdbc).update(contains("INSERT INTO \"SyncOutbox\""), any(Object[].class));
    }

    @Test
    void applyAckResults_marksOnboardTransactionSyncedOnlyAfterAppliedOrAlreadyApplied() {
        UUID evApplied = UUID.randomUUID();
        UUID evRetry = UUID.randomUUID();
        UUID evConflict = UUID.randomUUID();
        UUID txApplied = UUID.randomUUID();
        UUID txRetry = UUID.randomUUID();

        when(jdbc.queryForList(contains("SELECT aggregate_type, aggregate_id, payload::text"), eq(evApplied)))
                .thenReturn(List.of(Map.of("aggregate_type", "ONBOARD_TRANSACTION", "aggregate_id", txApplied, "payload", "{}")));
        when(jdbc.queryForList(contains("SELECT attempts FROM \"SyncOutbox\""), eq(Integer.class), eq(evRetry)))
                .thenReturn(List.of(2));

        edgeSyncService.applyAckResults(List.of(
                new EdgeSyncDtos.SyncAckItem(evApplied, 1L, EdgeSyncDtos.SyncApplyStatus.APPLIED, null, null, Map.of()),
                new EdgeSyncDtos.SyncAckItem(evRetry, 2L, EdgeSyncDtos.SyncApplyStatus.RETRYABLE_ERROR, "TEMP_DB_LOCK", "Try again", null),
                new EdgeSyncDtos.SyncAckItem(evConflict, 3L, EdgeSyncDtos.SyncApplyStatus.CONFLICT, "PAYLOAD_HASH_MISMATCH", "Different payload", null)
        ));

        // Applied event updates outbox to SYNCED and OnboardTransaction to SYNCED
        verify(jdbc).update(contains("SET status = 'SYNCED'"), any(), eq(evApplied));
        verify(jdbc).update(contains("UPDATE \"OnboardTransaction\""), any(), eq(txApplied));

        // Retryable error NEVER marks OnboardTransaction as SYNCED; schedules backoff
        verify(jdbc, never()).update(contains("UPDATE \"OnboardTransaction\""), any(), eq(txRetry));
        verify(jdbc).update(contains("SET status = 'PENDING'"), any(), any(), eq(evRetry));

        // Conflict marks outbox CONFLICT without dropping data
        verify(jdbc).update(contains("SET status = 'CONFLICT'"), any(), eq(evConflict));
    }

    @Test
    void receivePushBatch_handlesReplayHashMismatchAndPriorConflict() {
        UUID cruiseId = UUID.randomUUID();
        UUID evReplay = UUID.randomUUID();
        UUID evMismatch = UUID.randomUUID();
        UUID evPriorConflict = UUID.randomUUID();

        EdgeSyncDtos.OwnershipView activeView = new EdgeSyncDtos.OwnershipView(
                cruiseId, "edge-laptop-01", 1L, "EDGE_ACTIVE",
                Instant.now(), "abc", Instant.now(), Instant.now(), null, Instant.now(), 0L, 0);
        when(jdbc.query(contains("\"CruiseEdgeOwnership\""), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(activeView));

        Map<String, Object> payload = Map.of("k", "v1");
        String hashV1 = EdgeSyncService.sha256Hex(cloudSyncService.serializeCanonical(payload));

        when(jdbc.queryForList(contains("FROM \"SyncInbox\" WHERE event_id = ?"), eq(evReplay)))
                .thenReturn(List.of(Map.of("payload_hash", hashV1, "apply_status", "APPLIED")));
        when(jdbc.queryForList(contains("FROM \"SyncInbox\" WHERE event_id = ?"), eq(evMismatch)))
                .thenReturn(List.of(Map.of("payload_hash", "other-hash", "apply_status", "APPLIED")));
        when(jdbc.queryForList(contains("FROM \"SyncInbox\" WHERE event_id = ?"), eq(evPriorConflict)))
                .thenReturn(List.of(Map.of("payload_hash", hashV1, "apply_status", "CONFLICT", "error_code", "PRIOR_CONFLICT", "error_message", "Prior conflict")));

        EdgeSyncDtos.SyncPushRequest req = new EdgeSyncDtos.SyncPushRequest(
                "edge-laptop-01", cruiseId, 1L, 0,
                List.of(
                        new EdgeSyncDtos.SyncEventEnvelope(evReplay, "edge-laptop-01", cruiseId, 1L,
                                "SERVICE_REQUEST_CREATED", "SERVICE_REQUEST", UUID.randomUUID(), 1L, 1L, 1, null, Instant.now(), payload, hashV1),
                        new EdgeSyncDtos.SyncEventEnvelope(evMismatch, "edge-laptop-01", cruiseId, 1L,
                                "SERVICE_REQUEST_CREATED", "SERVICE_REQUEST", UUID.randomUUID(), 1L, 2L, 1, null, Instant.now(), payload, hashV1),
                        new EdgeSyncDtos.SyncEventEnvelope(evPriorConflict, "edge-laptop-01", cruiseId, 1L,
                                "SERVICE_REQUEST_CREATED", "SERVICE_REQUEST", UUID.randomUUID(), 1L, 3L, 1, null, Instant.now(), payload, hashV1)
                ));

        EdgeSyncDtos.SyncPushResponse resp = cloudSyncService.receivePushBatch(req);
        assertEquals(3, resp.results().size());
        assertEquals(EdgeSyncDtos.SyncApplyStatus.ALREADY_APPLIED, resp.results().get(0).status());
        assertEquals(EdgeSyncDtos.SyncApplyStatus.CONFLICT, resp.results().get(1).status());
        assertEquals("IDEMPOTENCY_PAYLOAD_MISMATCH", resp.results().get(1).errorCode());
        // Prior CONFLICT must NOT return duplicate success
        assertEquals(EdgeSyncDtos.SyncApplyStatus.CONFLICT, resp.results().get(2).status());
        assertEquals("PRIOR_CONFLICT", resp.results().get(2).errorCode());
    }

    @Test
    void ownershipGuards_blockCloudWhenEdgeActiveAndBlockEdgeWhenNotActive() {
        UUID cruiseId = UUID.randomUUID();
        EdgeSyncDtos.OwnershipView activeView = new EdgeSyncDtos.OwnershipView(
                cruiseId, "edge-laptop-01", 1L, "EDGE_ACTIVE",
                Instant.now(), "abc", Instant.now(), Instant.now(), null, Instant.now(), 0L, 0);

        when(jdbc.query(contains("\"CruiseEdgeOwnership\""), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(activeView));

        // Cloud cannot mutate while EDGE_ACTIVE
        BusinessException cloudEx = assertThrows(BusinessException.class, () -> cloudOwnership.requireWriteAllowed(cruiseId));
        assertEquals("CRUISE_OWNED_BY_EDGE", cloudEx.getCode());
        assertEquals(HttpStatus.CONFLICT, cloudEx.getStatus());

        // Edge CAN mutate when EDGE_ACTIVE for same node
        assertDoesNotThrow(() -> edgeOwnership.requireWriteAllowed(cruiseId));

        // Edge CANNOT mutate before activation
        when(jdbc.query(contains("\"CruiseEdgeOwnership\""), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of());
        BusinessException edgeEx = assertThrows(BusinessException.class, () -> edgeOwnership.requireWriteAllowed(cruiseId));
        assertEquals("EDGE_OWNERSHIP_NOT_ACTIVE", edgeEx.getCode());
        assertEquals(HttpStatus.CONFLICT, edgeEx.getStatus());
    }

    @Test
    void ownershipReturn_blocksWhilePendingEventsRemain() {
        UUID cruiseId = UUID.randomUUID();
        EdgeSyncDtos.OwnershipView activeView = new EdgeSyncDtos.OwnershipView(
                cruiseId, "edge-laptop-01", 1L, "EDGE_ACTIVE",
                Instant.now(), "abc", Instant.now(), Instant.now(), null, Instant.now(), 0L, 0);
        when(jdbc.query(contains("\"CruiseEdgeOwnership\""), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(activeView));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> cloudOwnership.returnOwnership(new EdgeSyncDtos.ReturnOwnershipRequest(cruiseId, "edge-laptop-01", 1L, 3)));
        assertEquals("EDGE_PENDING_SYNC_REMAINING", ex.getCode());
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void bootstrapAccept_blocksWhenPendingOutboxExistsOrChecksumMismatches() {
        UUID cruiseId = UUID.randomUUID();
        BootstrapService bootstrap = new BootstrapService(jdbc, mapper, edgeOwnership, edgeSyncService);

        EdgeSyncDtos.BootstrapManifest manifest = new EdgeSyncDtos.BootstrapManifest(
                1, cruiseId, "edge-laptop-01", 1L, Instant.now(), Map.of("Cruise", 1), "bad-checksum");
        EdgeSyncDtos.BootstrapBundle bundle = new EdgeSyncDtos.BootstrapBundle(
                manifest, Map.of("Cruise", List.of(Map.of("cruise_id", cruiseId.toString()))));

        // 1) Pending outbox blocks overwrite
        EdgeSyncService mockSync = mock(EdgeSyncService.class);
        BootstrapService bootstrapMocked = new BootstrapService(jdbc, mapper, edgeOwnership, mockSync);
        when(mockSync.countPendingOutbox(cruiseId)).thenReturn(2L);
        BusinessException pendingEx = assertThrows(BusinessException.class, () -> bootstrapMocked.verifyAndAcceptBootstrap(bundle));
        assertEquals("EDGE_HAS_PENDING_EVENTS", pendingEx.getCode());

        // 2) Bad checksum rejected
        when(mockSync.countPendingOutbox(cruiseId)).thenReturn(0L);
        BusinessException checksumEx = assertThrows(BusinessException.class, () -> bootstrapMocked.verifyAndAcceptBootstrap(bundle));
        assertEquals("BOOTSTRAP_CHECKSUM_MISMATCH", checksumEx.getCode());
    }

    @Test
    void edgeSyncController_healthIsPublicAndSyncPushRequiresValidEdgeToken() {
        EdgeSyncWorker worker = mock(EdgeSyncWorker.class);
        BootstrapService bootstrap = mock(BootstrapService.class);
        EdgeSyncController controller = new EdgeSyncController(cloudProps, cloudOwnership, cloudSyncService, worker, bootstrap);

        ApiResponse<EdgeSyncDtos.EdgeHealthResponse> resp = controller.health();
        assertTrue(resp.isSuccess());
        assertEquals("UP", resp.getData().status());
        assertEquals("cloud", resp.getData().deploymentMode());
        assertEquals("CLOUD-CENTRAL", resp.getData().nodeId());

        EdgeSyncDtos.SyncPushRequest emptyReq = new EdgeSyncDtos.SyncPushRequest("edge-laptop-01", UUID.randomUUID(), 1L, 0, List.of());

        BusinessException unauth1 = assertThrows(BusinessException.class,
                () -> controller.push("edge-laptop-01", null, emptyReq));
        assertEquals(HttpStatus.UNAUTHORIZED, unauth1.getStatus());
        assertEquals("EDGE_NODE_AUTH_INVALID", unauth1.getCode());

        BusinessException unauth2 = assertThrows(BusinessException.class,
                () -> controller.push("edge-laptop-01", "wrong-token", emptyReq));
        assertEquals(HttpStatus.UNAUTHORIZED, unauth2.getStatus());
        assertEquals("EDGE_NODE_AUTH_INVALID", unauth2.getCode());
    }

    @Test
    void cruiseStopSubstitute_rejectsSelfSubstitutionAndCrossItinerarySubstitution() {
        CruiseStopRepository stopRepo = mock(CruiseStopRepository.class);
        CruiseStopService stopService = new CruiseStopService(
                stopRepo,
                mock(ItineraryRepository.class),
                mock(ItineraryDayRepository.class),
                mock(PortRepository.class),
                mock(DestinationRepository.class));

        UUID stopId = UUID.randomUUID();
        BusinessException selfEx = assertThrows(BusinessException.class,
                () -> stopService.substitute(stopId, stopId));
        assertEquals("INVALID_STOP_SUBSTITUTION", selfEx.getCode());

        UUID otherStopId = UUID.randomUUID();
        Itinerary it1 = new Itinerary();
        it1.setItineraryId(UUID.randomUUID());
        Itinerary it2 = new Itinerary();
        it2.setItineraryId(UUID.randomUUID());

        CruiseStop s1 = new CruiseStop();
        s1.setCruiseStopId(stopId);
        s1.setItinerary(it1);

        CruiseStop s2 = new CruiseStop();
        s2.setCruiseStopId(otherStopId);
        s2.setItinerary(it2);

        when(stopRepo.findById(stopId)).thenReturn(Optional.of(s1));
        when(stopRepo.findById(otherStopId)).thenReturn(Optional.of(s2));

        BusinessException scopeEx = assertThrows(BusinessException.class,
                () -> stopService.substitute(stopId, otherStopId));
        assertEquals("STOP_SUBSTITUTION_OUT_OF_SCOPE", scopeEx.getCode());
    }

    @Test
    void edgeSync_internetOutageReleasesBatchForRetryAndMarksSyncedOnlyAfterReconnectAck() {
        UUID evId = UUID.randomUUID();
        UUID txId = UUID.randomUUID();

        // 1) Simulate Internet outage: releaseBatchForRetry schedules exponential backoff, keeps OnboardTransaction PENDING
        when(jdbc.queryForList(contains("SELECT attempts FROM \"SyncOutbox\""), eq(Integer.class), eq(evId)))
                .thenReturn(List.of(1));
        edgeSyncService.releaseBatchForRetry(List.of(evId), "ConnectException: network unreachable");

        verify(jdbc).update(contains("SET status = 'PENDING'"), any(), contains("network unreachable"), eq(evId));
        verify(jdbc, never()).update(contains("UPDATE \"OnboardTransaction\""), any(), any());

        // 2) Simulate reconnect + Cloud ACK (APPLIED) -> marks Outbox and OnboardTransaction SYNCED
        when(jdbc.queryForList(contains("SELECT aggregate_type, aggregate_id, payload::text"), eq(evId)))
                .thenReturn(List.of(Map.of("aggregate_type", "ONBOARD_TRANSACTION", "aggregate_id", txId, "payload", "{}")));
        edgeSyncService.applyAckResults(List.of(
                new EdgeSyncDtos.SyncAckItem(evId, 1L, EdgeSyncDtos.SyncApplyStatus.APPLIED, null, null, Map.of())));

        verify(jdbc).update(contains("SET status = 'SYNCED'"), any(), eq(evId));
        verify(jdbc).update(contains("UPDATE \"OnboardTransaction\""), any(), eq(txId));
    }

    @Test
    void edgeSync_laptopRestartRecoversExpiredSyncingLeasesBeforeClaimingBatch() {
        when(jdbc.queryForList(contains("FROM \"SyncOutbox\""), eq(UUID.class), eq("EDGE_TO_CLOUD"), any(), eq(10)))
                .thenReturn(List.of());

        List<EdgeSyncDtos.SyncEventEnvelope> batch = edgeSyncService.claimOutboxBatch("EDGE_TO_CLOUD", 10);
        assertTrue(batch.isEmpty());
        // Verify expired SYNCING leases (e.g., after laptop crash/restart) are released back to PENDING first
        verify(jdbc).update(contains("lease_expires_at <="), eq("EDGE_TO_CLOUD"), any());
    }

    @Test
    void edgeOwnership_returnSucceedsOncePendingEventsReachZero() {
        UUID cruiseId = UUID.randomUUID();
        EdgeSyncDtos.OwnershipView activeView = new EdgeSyncDtos.OwnershipView(
                cruiseId, "edge-laptop-01", 1L, "EDGE_ACTIVE",
                Instant.now(), "abc", Instant.now(), Instant.now(), null, Instant.now(), 5L, 0);
        EdgeSyncDtos.OwnershipView returnedView = new EdgeSyncDtos.OwnershipView(
                cruiseId, "edge-laptop-01", 1L, "RETURNED",
                Instant.now(), "abc", Instant.now(), Instant.now(), Instant.now(), Instant.now(), 5L, 0);

        when(jdbc.query(contains("\"CruiseEdgeOwnership\""), any(RowMapper.class), eq(cruiseId)))
                .thenReturn(List.of(activeView))
                .thenReturn(List.of(returnedView));

        EdgeSyncDtos.OwnershipView result = cloudOwnership.returnOwnership(
                new EdgeSyncDtos.ReturnOwnershipRequest(cruiseId, "edge-laptop-01", 1L, 0));

        assertEquals("RETURNED", result.status());
        assertNotNull(result.returnedAt());
        verify(jdbc).update(contains("SET status = 'RETURNED'"), any(), any(), any(), eq(cruiseId));
    }
}
