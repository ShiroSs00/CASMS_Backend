package com.casms.coreiam;

import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import static com.casms.coreiam.CatalogStore.error;
import static com.casms.coreiam.OfflineSyncDtos.*;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

@RestController
@RequestMapping("/api")
class OfflineSyncApi {
    private static final String POS_HEADER = "X-Pos-Device-Token";
    private static final String SESSION_HEADER = "X-Offline-Session-Token";

    private final OfflineSyncService service;

    OfflineSyncApi(OfflineSyncService service) {
        this.service = service;
    }

    // --- CLEAN-07.1 (R08): Asymmetric Public Key for Offline POS Snapshot Verification ---
    @GetMapping("/offline/snapshots/public-key")
    SnapshotPublicKeyView snapshotPublicKey(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestHeader(value = POS_HEADER, required = false) String deviceToken) {
        return service.getSnapshotPublicKey(actor, deviceToken);
    }

    // --- CLEAN-07A & R08: Operational Snapshot Retrieval (Header-only session token!) ---
    @GetMapping("/offline/snapshots/current")
    OperationalSnapshotView currentSnapshot(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestHeader(value = POS_HEADER, required = false) String deviceToken,
            @RequestHeader(value = SESSION_HEADER, required = false) String sessionHeader,
            @RequestParam(value = "sessionToken", required = false) String deprecatedQuery) {
        if (deprecatedQuery != null && !deprecatedQuery.isBlank()) {
            // R08: Reject sessionToken in URL query parameters to prevent credential leakage in access logs
            throw error(BAD_REQUEST);
        }
        return service.getOperationalSnapshot(actor, deviceToken, sessionHeader);
    }

    // --- CLEAN-07B & R02: Final Source Manifest Reconciliation ---
    @PostMapping("/offline/sources/acknowledge")
    SourceCompletionView acknowledgeSourceCompletion(
            @AuthenticationPrincipal CorePrincipal actor,
            @RequestHeader(value = POS_HEADER, required = false) String deviceToken,
            @RequestBody SourceCompletionRequest body) {
        return service.acknowledgeSourceCompletion(actor, deviceToken, body);
    }

    // --- CLEAN-07B & R01: Voyage Sync Status, Zero-Source Confirmation & Diagnostics ---
    @GetMapping("/cruises/{id}/sync-status")
    CruiseSyncStatusView cruiseSyncStatus(@AuthenticationPrincipal CorePrincipal actor, @PathVariable UUID id) {
        return service.getCruiseSyncStatus(actor, id);
    }

    @PostMapping("/cruises/{id}/sync/confirm-zero-sources")
    CruiseSyncStatusView confirmZeroSources(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody ZeroSourceConfirmRequest body) {
        return service.confirmZeroSources(actor, id, body);
    }

    @PostMapping("/cruises/{id}/sync/sources/{sourceId}/diagnostic")
    SyncSourceSummary markSourceDiagnostic(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id, @PathVariable UUID sourceId,
            @RequestBody SourceDiagnosticRequest body) {
        return service.markSourceDiagnostic(actor, id, sourceId, body);
    }

    // --- CLEAN-07B: Offline Review Workspace ---
    @GetMapping("/cruises/{id}/offline-reviews")
    List<OfflineReviewItemView> listOfflineReviews(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestParam(required = false) String status) {
        return service.listOfflineReviews(actor, id, status);
    }

    @GetMapping("/cruises/{id}/offline-reviews/{reviewId}")
    OfflineReviewItemView getOfflineReview(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id, @PathVariable UUID reviewId) {
        return service.getOfflineReview(actor, id, reviewId);
    }

    @PostMapping("/cruises/{id}/offline-reviews/{reviewId}/resolve")
    OfflineReviewItemView resolveOfflineReview(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id, @PathVariable UUID reviewId,
            @RequestBody OfflineReviewResolveRequest body) {
        return service.resolveOfflineReview(actor, id, reviewId, body);
    }

    // --- CLEAN-07B: Voyage Data Closure & Audited Pre-Finalization Reopen ---
    @PostMapping("/cruises/{id}/sync/close")
    CruiseSyncStatusView closeCruiseSync(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody(required = false) CruiseSyncCloseRequest body) {
        return service.closeCruiseSync(actor, id, body);
    }

    @PostMapping("/cruises/{id}/sync/reopen")
    CruiseSyncStatusView reopenCruiseSync(
            @AuthenticationPrincipal CorePrincipal actor,
            @PathVariable UUID id,
            @RequestBody CruiseSyncReopenRequest body) {
        return service.reopenCruiseSync(actor, id, body);
    }
}
