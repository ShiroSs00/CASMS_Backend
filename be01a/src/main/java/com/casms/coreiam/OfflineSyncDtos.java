package com.casms.coreiam;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

final class OfflineSyncDtos {
    private OfflineSyncDtos() {}

    // --- CLEAN-07A & R08 + BE-FINAL-02: Operational Snapshot & Public Key Verification ---
    record TrustedSnapshotPublicKey(
            String keyId, String algorithm, String format, String publicKeyBase64, boolean active) {}

    record SnapshotPublicKeyView(
            String keyId, String algorithm, String format, String publicKeyBase64,
            List<TrustedSnapshotPublicKey> trustedKeys) {}

    record SnapshotMenuItem(UUID productId, String displayName, String portionDescription, boolean enabled) {}

    record SnapshotWindow(UUID windowId, int seq, UUID cruisePortId, Instant startsAt, Instant endsAt, int capacity) {}

    record SnapshotOffering(
            UUID cruiseOfferingId, UUID offeringId, String offeringName, String description,
            String locationType, UUID shipAreaId, UUID menuId,
            List<SnapshotMenuItem> menuItems, List<SnapshotWindow> windows) {}

    // R08 PII audit: retains ONLY operational identifiers + initials (no raw fullName, no bookingId, no email/phone/DOB)
    record SnapshotPassengerEntry(
            UUID bookingPassengerId, String displayInitials,
            String checkinStatus, String qrTokenHash, Instant qrIssuedAt, Instant qrExpiresAt,
            List<UUID> eligibleCruiseOfferingIds) {}

    record OperationalSnapshotPayload(
            UUID cruiseId, String cruiseCode, UUID shipId,
            String actorType, UUID deviceId, UUID actorUserId,
            UUID posPlacementId, UUID shipAreaId,
            Instant departureAt, Instant returnAt,
            List<SnapshotOffering> offerings,
            List<SnapshotPassengerEntry> passengers) {}

    record OperationalSnapshotView(
            UUID snapshotId, long snapshotVersion, UUID sessionId,
            UUID cruiseId, UUID shipId, String actorType, UUID deviceId, UUID actorUserId,
            UUID posPlacementId, Instant issuedAt,
            Instant captureValidFrom, Instant captureValidUntil, Instant uploadValidUntil,
            String payloadChecksum, String signatureAlgorithm, String signingKeyId,
            String serverSignature,
            @JsonRawValue String payloadJson) {}

    // --- CLEAN-07B & R02: Final Source Manifest Reconciliation ---
    record SourceCompletionRequest(
            String sessionToken,
            Integer declaredEventCount,
            List<UUID> declaredEventIds) {}

    record SourceCompletionView(
            UUID sourceId, UUID cruiseId, String sourceType, UUID deviceId, UUID actorUserId,
            String sourceStatus, int declaredEventCount, int reconciledEventCount,
            String manifestChecksum, Instant acknowledgedAt, String cruiseSyncStatus) {}

    // --- CLEAN-07B & R01: Voyage Sync Status, Zero-Source Confirmation & Data Closure ---
    record SyncSourceSummary(
            UUID sourceId, String sourceType, String originKind, UUID deviceId, UUID actorUserId,
            UUID latestSessionId, UUID latestSnapshotId, String sourceStatus,
            Integer declaredEventCount, String manifestChecksum,
            Instant acknowledgedAt, String diagnosticNote) {}

    record CruiseSyncStatusView(
            UUID cruiseId, String cruiseCode, String cruiseStatus, String syncStatus,
            String sourceInventoryStatus,
            int expectedSourceCount, int reconciledSourceCount, int missingSourceCount,
            int openReviewCount, int acceptedOfflineCount, int rejectedOfflineCount,
            boolean eligibleToClose, List<String> closureBlockers,
            Instant closedAt, UUID closedBy, String closureNote,
            Instant reopenedAt, UUID reopenedBy, String reopenReason,
            List<SyncSourceSummary> sources) {}

    record CruiseSyncCloseRequest(String note) {}
    record CruiseSyncReopenRequest(String reason) {}
    record ZeroSourceConfirmRequest(String note) {}
    record SourceDiagnosticRequest(String note) {}

    // --- CLEAN-07B: Offline Review Workspace ---
    record OfflineReviewItemView(
            UUID reviewId, UUID clientEventId, UUID sessionId, UUID snapshotId, UUID cruiseId,
            String eventType, String actorType, UUID deviceId, UUID actorUserId,
            Instant occurredAt, Instant receivedAt, String status, String reasonCode,
            String note, UUID domainEntityId, boolean legacyV34,
            String resolutionStatus, UUID resolvedBy, Instant resolvedAt, String resolutionNote,
            @JsonRawValue String normalizedPayloadJson) {}

    record OfflineReviewResolveRequest(String action, String note) {}
}
