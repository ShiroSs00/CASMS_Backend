# CLEAN-07 Source Audit (Pre-Implementation Gaps vs. Resolution)

## Audited Files
- `be01a/src/main/java/com/casms/coreiam/TripOperationsService.java`
- `be01a/src/main/java/com/casms/coreiam/TripOperationsApi.java`
- `be01a/src/main/java/com/casms/coreiam/TripOperationsDtos.java`
- `be01a/src/main/java/com/casms/coreiam/CoreSecurity.java`
- `be01a/src/main/java/com/casms/coreiam/PassengerWorkspaceService.java`
- `be01a/src/main/java/com/casms/coreiam/ReportingSettlementService.java`
- `be01a/src/main/resources/db/core-migration/V20__be06_trip_operations.sql`
- `be01a/src/main/resources/db/core-migration/V21__be07_dashboards_reporting_settlement.sql`
- `be01a/src/main/resources/db/core-migration/V34__p04_2_passenger_workspace_and_identity_hardening.sql`

## Critical Pre-CLEAN-07 Findings & Fixes
1. **72h Offline Session Cap Broke Multi-Day Voyages:** `TripOperationsService.createOfflineSession` capped TTL to 72h (`max(1, min(ttl, 72))`). **Fixed:** `OfflineSyncService.createOfflineSession` derives `captureValidFrom = departureAt - 12h`, `captureValidUntil = returnAt + 6h` (capped at `30d` / 720h), and `uploadValidUntil = captureValidUntil + 7d` post-voyage grace period.
2. **Missing Signed Operational Snapshot:** No snapshot API existed for offline POS/Staff capture. **Fixed:** Added immutable append-only `offline_operational_snapshot` (protected by `guard_be05_append_only()`) with HMAC-SHA256 `server_signature` and minimized payload (SHA-256 QR token hashes only; zero plaintext QR, passwords, PII, or supplier costs), served via `GET /api/offline/snapshots/current`.
3. **Post-Voyage `COMPLETED` Sync Routed Valid In-Voyage Events to `NEEDS_REVIEW`:** Previously, `syncOfflineBatch` marked every event on a `COMPLETED` cruise as `NEEDS_REVIEW`. **Fixed:** Valid in-voyage events uploaded within `uploadValidUntil` are `ACCEPTED` and applied into canonical `service_usage_event` / `activity_attendance` / `check_in_record`; QR validity is evaluated at `occurredAt` (detecting `QR_REVOKED_BEFORE_OCCURRENCE` -> `NEEDS_REVIEW`, while allowing QRs that expired only after `occurredAt`).
4. **No Per-Event Transaction Isolation:** A single invalid event could roll back an entire offline batch. **Fixed:** Each batch event executes inside a JDBC `SAVEPOINT` (`Connection.setSavepoint` / `rollback(sp)`), ensuring partial-batch durability.
5. **Cross-Device / Online-to-Offline Replay & Payload Mutation:** Unified canonical SHA-256 fingerprint across `offline_event_inbox` and online `executeServiceUsage`; rejects cross-device/cross-voyage replay (`CROSS_SOURCE_REPLAY_REJECTED` / HTTP 403 online) and payload mutation (`IDEMPOTENCY_PAYLOAD_CONFLICT`).
6. **No Offline Review Resolution Workflow:** `offline_event_inbox` stored `NEEDS_REVIEW` with no payload or resolution endpoints. **Fixed:** Extended `offline_event_inbox` with `normalized_payload`, `is_legacy_v34`, `resolution_status`, `resolved_by`, `resolved_at`, `resolution_note` and added list/detail/resolve endpoints (`REJECT_CLOSE`, `APPROVE_REPROCESS`), blocking legacy V34 rows without payload and blocking resolution once any settlement is `FINALIZED`/`PAID`.
7. **No Source Manifest Acknowledgment or Voyage Operational Closure:** Added `cruise_sync_state` and `cruise_sync_source`, `POST /api/offline/sources/acknowledge` (including valid zero-event acknowledgment), `POST /api/cruises/{id}/sync/sources/{sourceId}/diagnostic` (`MISSING_DIAGNOSTIC`), `GET /api/cruises/{id}/sync-status`, `POST /api/cruises/{id}/sync/close`, and `POST /api/cruises/{id}/sync/reopen`.
8. **Finance Settlement & Passenger Workspace Coupling:** `ReportingSettlementService.evaluateSettlementReadinessInternal()` now blocks on `VOYAGE_SYNC_NOT_CLOSED` and `MISSING_EXPECTED_OFFLINE_SOURCES` whenever offline sync tracking exists, and `finalizeSettlement()` locks parent `cruise FOR UPDATE`. `PassengerWorkspaceService.loadUsageHistory()` derives honest `syncCompleteness` (`NOT_STARTED`, `IN_PROGRESS_SYNC_INCOMPLETE`, `COMPLETED_AWAITING_POS_SYNC`, `UNDER_RECONCILIATION`, `SYNCHRONIZED_AND_CLOSED`) and incorporates `activity_attendance.received_at` into `lastSyncedAt`.
