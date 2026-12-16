# CLEAN-07 Voyage Operational Data Closure Contract

- **Lifecycle States (`cruise_sync_state.sync_status`):**
  - `NOT_STARTED` -> `COLLECTING` (offline session issued during `IN_PROGRESS`) -> `AWAITING_SYNC` (on `completeCruise`) -> `REVIEW_REQUIRED` (if open `NEEDS_REVIEW` exists) -> `READY_TO_CLOSE` (all expected sources `RECONCILED` and `openReviews == 0`) -> `CLOSED`.
- **Source Reconciliation (`cruise_sync_source`):**
  - `POST /api/offline/sources/acknowledge`: Source declares `declaredEventCount` and `declaredEventIds` (supports `declaredEventCount = 0` for valid zero-event devices). Backend verifies every declared `clientEventId` exists in `offline_event_inbox` for that source/cruise; missing events return `409 Conflict`. Idempotent on identical replay.
  - `POST /api/cruises/{cruiseId}/sync/sources/{sourceId}/diagnostic`: OPS marks a lost/broken source `MISSING_DIAGNOSTIC` with mandatory `note`. **NEVER** forces `RECONCILED` and does **NOT** silently unblock closure (`C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED`).
- **Closure & Reopen:**
  - `POST /api/cruises/{cruiseId}/sync/close` (`OPERATIONS_MANAGER`): Requires cruise `COMPLETED`, `openReviews == 0`, and all expected sources `RECONCILED`. Transitions to `CLOSED`.
  - `POST /api/cruises/{cruiseId}/sync/reopen` (`OPERATIONS_MANAGER`): Requires mandatory `reason`. BLOCKED (`409 Conflict`) if any `supplier_settlement` for the cruise is `FINALIZED` or `PAID`.
