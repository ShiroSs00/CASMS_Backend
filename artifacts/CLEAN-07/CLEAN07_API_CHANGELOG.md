# CLEAN-07 API Changelog (`281 -> 290` HTTP Operations)

## Added Endpoints (+9)
1. `GET /api/offline/snapshots/current` — Download/verify HMAC-SHA256 signed minimized operational snapshot (`POS_DEVICE`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`).
2. `POST /api/offline/sources/acknowledge` — Submit manifest event count & IDs (supports valid zero-event acknowledgment) to transition source to `RECONCILED`.
3. `GET /api/cruises/{id}/sync-status` — Retrieve voyage operational sync state, grace deadline, review count, closure eligibility, and per-source status.
4. `POST /api/cruises/{id}/sync/sources/{sourceId}/diagnostic` — Record `MISSING_DIAGNOSTIC` investigation note for missing POS/staff source.
5. `GET /api/cruises/{id}/offline-reviews` — List sanitized offline review items (zero raw QR tokens).
6. `GET /api/cruises/{id}/offline-reviews/{reviewId}` — View sanitized offline review detail.
7. `POST /api/cruises/{id}/offline-reviews/{reviewId}/resolve` — Resolve review via `REJECT_CLOSE` or `APPROVE_REPROCESS`.
8. `POST /api/cruises/{id}/sync/close` — Close voyage operational sync (`READY_TO_CLOSE -> CLOSED`).
9. `POST /api/cruises/{id}/sync/reopen` — Reopen closed operational sync prior to settlement finalization.

## Behavioral Enhancements (Existing Endpoints)
- `POST /api/cruises/{id}/offline-sessions`: Supports multi-day voyages up to 30 days + 7-day upload grace window; binds signed snapshot & registers expected source.
- `POST /api/offline/sync-batches`: Per-event JDBC `SAVEPOINT` isolation; accepts valid in-voyage events on `COMPLETED` cruises within grace window; validates QR at `occurredAt`.
- `POST /api/cruises/{id}/service-usage`: Rejects cross-device/cross-voyage `clientEventId` replay (`403`); supports menu-less offerings.
- `GET /api/internal/finance/cruises/{id}/settlement-readiness`: Adds `VOYAGE_SYNC_NOT_CLOSED` and `MISSING_EXPECTED_OFFLINE_SOURCES` blockers when offline sync state exists.
- `POST /api/internal/finance/settlements/{id}/finalize`: Locks parent `cruise FOR UPDATE` to prevent race with sync reopen/review resolution.
- `GET /api/passenger/me/trips/{bookingId}`: Accurate `syncCompleteness` from `cruise_sync_state` and `lastSyncedAt` including `activity_attendance.received_at`.
