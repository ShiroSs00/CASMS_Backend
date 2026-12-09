package com.casms.edge;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class EdgeSyncDtos {
    private EdgeSyncDtos() {}

    public enum SyncApplyStatus {
        APPLIED,
        ALREADY_APPLIED,
        CONFLICT,
        RETRYABLE_ERROR,
        REJECTED
    }

    public record EdgeHealthResponse(
            String status,
            String deploymentMode,
            String nodeId,
            boolean syncEnabled,
            Instant serverTime) {}

    public record ClaimOwnershipRequest(
            @NotNull UUID cruiseId,
            @NotBlank String nodeId,
            Long expectedEpoch,
            String manifestChecksum,
            boolean confirmReady) {}

    public record ReturnOwnershipRequest(
            @NotNull UUID cruiseId,
            @NotBlank String nodeId,
            @NotNull Long ownershipEpoch,
            @PositiveOrZero int reportedPendingCount) {}

    public record OwnershipView(
            UUID cruiseId,
            String nodeId,
            long ownershipEpoch,
            String status,
            Instant snapshotWatermark,
            String manifestChecksum,
            Instant claimedAt,
            Instant activatedAt,
            Instant returnedAt,
            Instant lastContactAt,
            long lastAppliedSequence,
            int lastReportedPendingCount) {}

    public record SyncEventEnvelope(
            @NotNull UUID eventId,
            @NotBlank String nodeId,
            @NotNull UUID cruiseId,
            long ownershipEpoch,
            @NotBlank String eventType,
            @NotBlank String aggregateType,
            @NotNull UUID aggregateId,
            long aggregateRevision,
            long sequenceNo,
            int schemaVersion,
            UUID actorId,
            @NotNull Instant occurredAt,
            @NotNull Map<String, Object> payload,
            @NotBlank String payloadHash) {}

    public record SyncPushRequest(
            @NotBlank String nodeId,
            @NotNull UUID cruiseId,
            long ownershipEpoch,
            @PositiveOrZero int remainingPendingCount,
            @NotEmpty @Valid List<SyncEventEnvelope> events) {}

    public record SyncAckItem(
            UUID eventId,
            long sequenceNo,
            SyncApplyStatus status,
            String errorCode,
            String errorMessage,
            Map<String, Object> canonicalResult) {}

    public record SyncPushResponse(
            UUID cruiseId,
            String nodeId,
            long ownershipEpoch,
            int totalReceived,
            int appliedCount,
            int alreadyAppliedCount,
            int conflictCount,
            int rejectedCount,
            int retryableErrorCount,
            Instant processedAt,
            List<SyncAckItem> results) {}

    public record SyncPullResponse(
            UUID cruiseId,
            String nodeId,
            long afterSequence,
            long lastReturnedSequence,
            boolean hasMore,
            List<SyncEventEnvelope> events) {}

    public record SyncAckRequest(
            @NotBlank String nodeId,
            @NotNull UUID cruiseId,
            @NotEmpty @Valid List<SyncAckItem> results) {}

    public record SyncConflictSummary(
            UUID eventId,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            String status,
            String lastError,
            int attempts,
            Instant occurredAt) {}

    public record SyncStatusView(
            String deploymentMode,
            String nodeId,
            boolean syncEnabled,
            OwnershipView ownership,
            long pendingOutboxCount,
            long syncingOutboxCount,
            long syncedOutboxCount,
            long conflictOutboxCount,
            long rejectedOutboxCount,
            long appliedInboxCount,
            List<SyncConflictSummary> recentConflicts,
            List<ScheduleChangeProposalView> scheduleChangeProposals) {}

    public record BootstrapManifest(
            int schemaVersion,
            UUID cruiseId,
            String nodeId,
            long ownershipEpoch,
            Instant snapshotWatermark,
            Map<String, Integer> rowCounts,
            String checksum) {}

    public record BootstrapBundle(
            BootstrapManifest manifest,
            Map<String, List<Map<String, Object>>> tables) {}

    public record CreateScheduleChangeProposalRequest(
            @NotNull UUID affectedStopId,
            @NotBlank String changeType,
            UUID proposedPortId,
            Instant proposedArrival,
            Instant proposedDeparture,
            @NotBlank String reason,
            long expectedRevision) {}

    public record DecideScheduleChangeProposalRequest(
            @NotBlank String decision, // APPROVE or REJECT
            String decisionNote,
            long expectedRevision) {}

    public record ScheduleChangeProposalView(
            UUID requestId,
            UUID cruiseId,
            UUID affectedStopId,
            String changeType,
            UUID proposedPortId,
            Instant proposedArrival,
            Instant proposedDeparture,
            String reason,
            UUID requestedBy,
            long expectedRevision,
            String businessStatus,
            UUID decisionBy,
            String decisionNote,
            Instant decidedAt,
            Instant appliedAt,
            long revision,
            Instant createdAt) {}
}
