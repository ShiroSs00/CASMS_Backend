# CLEAN-07 Admin / Operations / Finance FE Handoff

## New Screens & Actions
1. **Cruise Sync Monitor (`OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`):**
   - `GET /api/cruises/{cruiseId}/sync-status` — displays `syncStatus`, `uploadGraceUntil`, `eligibleToClose`, `openReviewsCount`, and per-source reconciliation status (`EXPECTED`, `UPLOADING`, `RECONCILED`, `MISSING_DIAGNOSTIC`).
2. **Missing Source Diagnostic (`OPERATIONS_MANAGER`):**
   - `POST /api/cruises/{cruiseId}/sync/sources/{sourceId}/diagnostic` — records diagnostic note for lost/offline POS device (marks `MISSING_DIAGNOSTIC`, does not force closure).
3. **Offline Review Queue (`OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER` read-only):**
   - `GET /api/cruises/{cruiseId}/offline-reviews` & `GET /api/cruises/{cruiseId}/offline-reviews/{reviewId}` (zero raw QR tokens exposed).
   - `POST /api/cruises/{cruiseId}/offline-reviews/{reviewId}/resolve` — actions `REJECT_CLOSE` or `APPROVE_REPROCESS` with mandatory `note`.
4. **Operational Closure & Reopen (`OPERATIONS_MANAGER`):**
   - `POST /api/cruises/{cruiseId}/sync/close` — enabled when `eligibleToClose == true`.
   - `POST /api/cruises/{cruiseId}/sync/reopen` — requires `reason`; disabled once Finance finalizes any settlement.
5. **Finance Settlement Readiness (`FINANCE_OFFICER`):**
   - `GET /api/internal/finance/cruises/{cruiseId}/settlement-readiness` — surfaces new `blockingIssues`: `VOYAGE_SYNC_NOT_CLOSED`, `MISSING_EXPECTED_OFFLINE_SOURCES` alongside `OPEN_OFFLINE_REVIEWS`.
