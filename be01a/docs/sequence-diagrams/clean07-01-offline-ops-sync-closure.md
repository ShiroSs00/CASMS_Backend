# CLEAN-07 — Offline Operational Foundation, Post-Voyage Sync & Data Closure Sequence Diagrams

## 1. POS Preparation Before Departure
```mermaid
sequenceDiagram
    participant POS as POS Device
    participant API as OfflineSyncApi / TripOperationsApi
    participant SVC as OfflineSyncService
    participant DB as PostgreSQL (casms_core)
    POS->>API: POST /api/offline/sessions (X-Pos-Device-Token, cruiseId)
    API->>SVC: createOfflineSession()
    SVC->>DB: Verify active device, ship match, active placement, cruise APPROVED/IN_PROGRESS
    SVC->>DB: Build minimized scoped snapshot (SHA-256 QR hashes, offerings, entitlements)
    SVC->>DB: INSERT offline_operational_snapshot (immutable + HMAC-SHA256 signature)
    SVC->>DB: INSERT offline_session (captureValidUntil + 7d uploadValidUntil)
    SVC->>DB: UPSERT cruise_sync_state (COLLECTING) & cruise_sync_source (EXPECTED)
    SVC-->>POS: 201 OfflineSessionView (sessionToken, snapshotId, capture/upload windows)
    POS->>API: GET /api/offline/snapshots/public-key (X-Pos-Device-Token)
    API->>SVC: getSnapshotPublicKey()
    SVC-->>POS: 200 SnapshotPublicKeyView (Ed25519 X.509 SPKI public key)
    POS->>API: GET /api/offline/snapshots/current (X-Pos-Device-Token, X-Offline-Session-Token)
    API->>SVC: getOperationalSnapshot()
    SVC->>DB: Recompute SHA-256(canonical_payload) & verify Ed25519 signature
    SVC-->>POS: 200 OperationalSnapshotView
    Note over API,SVC: For zero-POS voyages: POST /api/cruises/{id}/sync/confirm-zero-sources (OPS)
```

## 2. Service Usage Capture Without Internet & 3. Offline QR Validation
```mermaid
sequenceDiagram
    participant Pax as Passenger
    participant POS as POS Local App (Offline)
    Pax->>POS: Present Personal QR Token
    POS->>POS: Compute SHA-256(qrToken) & lookup in signed snapshot
    POS->>POS: Verify cruiseId, offering eligibility, check-in status, capture window
    POS->>POS: Generate clientEventId once & persist to durable local queue
    POS-->>Pax: Confirm service counter capture locally
```

## 4. Post-Voyage Batch Synchronization & 5. Idempotent Replay
```mermaid
sequenceDiagram
    participant POS as POS Device (Reconnected)
    participant API as TripOperationsApi
    participant SVC as OfflineSyncService
    participant DB as PostgreSQL (casms_core)
    POS->>API: POST /api/offline/sync-batch (X-Pos-Device-Token, sessionToken, events[])
    API->>SVC: syncOfflineBatch()
    SVC->>DB: Lock cruise FOR UPDATE & check cruise_sync_state != CLOSED
    loop For each event (isolated by SAVEPOINT casms_offline_ev)
        SVC->>DB: Advisory lock clientEventId & check cross-source/online replay
        alt Duplicate identical payload (same source)
            SVC-->>SVC: Return DUPLICATE + originalOutcome + domainEntityId
        else Altered payload or cross-source replay
            SVC-->>SVC: Return REJECTED (zero cross-source data disclosure)
        else Valid in-voyage event within grace period (even after COMPLETED & QR upload-time expiry)
            SVC->>DB: Validate historical placement + occurrence-time QR + entitlement
            SVC->>DB: INSERT service_usage_event (OFFLINE_SYNCED, snapshot_id) + items + inbox (ACCEPTED)
        else Out-of-window / post-grace / placement conflict
            SVC->>DB: INSERT offline_event_inbox (NEEDS_REVIEW, sanitized normalized_payload)
        end
    end
    SVC->>DB: Recompute cruise_sync_state (AWAITING_SYNC / REVIEW_REQUIRED / READY_TO_CLOSE)
    SVC-->>POS: 200 OfflineSyncBatchResponse
```

## 6. Exception Review & Resolution
```mermaid
sequenceDiagram
    participant ASM as ASM / STAFF_MANAGER / OPS
    participant API as OfflineSyncApi
    participant SVC as OfflineSyncService
    participant DB as PostgreSQL (casms_core)
    ASM->>API: GET /api/cruises/{id}/offline-reviews
    API-->>ASM: 200 List<OfflineReviewItemView> (sanitized, zero raw QR)
    ASM->>API: GET /api/cruises/{id}/offline-reviews/{reviewId}
    API-->>ASM: 200 OfflineReviewItemView
    ASM->>API: POST /api/cruises/{id}/offline-reviews/{reviewId}/resolve (APPROVE_REPROCESS | REJECT_CLOSE)
    API->>SVC: resolveOfflineReview()
    SVC->>DB: Verify role scope & no FINALIZED/PAID settlements
    alt APPROVE_REPROCESS (non-legacy)
        SVC->>DB: Re-run canonical validation & commit domain event -> ACCEPTED
    else REJECT_CLOSE
        SVC->>DB: Mark REJECTED_CLOSED
    end
    SVC->>DB: Recompute cruise_sync_state
    SVC-->>ASM: 200 OfflineReviewItemView
```

## 7. Source Reconciliation, Voyage Data Closure & 8. Finance Settlement Readiness
```mermaid
sequenceDiagram
    participant POS as POS Device
    participant SM as SHIP_MANAGER
    participant OPS as OPERATIONS_MANAGER
    participant FIN as FINANCE_OFFICER
    participant API as OfflineSyncApi / ReportingSettlementApi
    participant DB as PostgreSQL (casms_core)
    SM->>API: GET /api/cruises/{id}/sync-status
    API-->>SM: 200 CruiseSyncStatusView (expected/missing sources)
    opt Missing or damaged POS
        SM->>API: POST /api/cruises/{id}/sync/sources/{sourceId}/diagnostic
        API->>DB: Mark MISSING_DIAGNOSTIC (does NOT force RECONCILED)
    end
    POS->>API: POST /api/offline/sources/acknowledge (declaredEventCount, declaredEventIds[])
    API->>DB: Verify all declaredEventIds exist -> mark source RECONCILED -> READY_TO_CLOSE
    OPS->>API: POST /api/cruises/{id}/sync/close
    API->>DB: Verify COMPLETED + 0 missing sources + 0 NEEDS_REVIEW -> sync_status = CLOSED
    opt Audited reopen prior to finance finalization
        OPS->>API: POST /api/cruises/{id}/sync/reopen
        API->>DB: Verify zero FINALIZED/PAID settlements -> reopen sync_status
    end
    FIN->>API: GET /api/internal/finance/cruises/{id}/settlement-readiness
    API->>DB: Verify COMPLETED + sync_status == CLOSED + 0 missing sources + 0 open reviews + verified costs
    FIN->>API: POST /api/internal/finance/cruises/{id}/settlements/generate
    FIN->>API: POST /api/internal/finance/settlements/{id}/finalize (locks cruise FOR UPDATE)
```
