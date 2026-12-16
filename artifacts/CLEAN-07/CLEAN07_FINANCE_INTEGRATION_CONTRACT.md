# CLEAN-07 Finance & Settlement Integration Contract

- **Settlement Readiness Gate (`ReportingSettlementService.evaluateSettlementReadinessInternal`):**
  - When a cruise has offline sync tracking (`cruise_sync_state` or `cruise_sync_source` present):
    - `sync_status != 'CLOSED'` -> adds `VOYAGE_SYNC_NOT_CLOSED` to `blockingIssues` (`ready = false`).
    - Any `cruise_sync_source.source_status != 'RECONCILED'` -> adds `MISSING_EXPECTED_OFFLINE_SOURCES` to `blockingIssues` (`ready = false`).
    - Any open `NEEDS_REVIEW` -> existing `OPEN_OFFLINE_REVIEWS` blocker (`ready = false`).
  - Pure online/legacy cruises without offline sync rows retain full backward compatibility (no fabricated sync state).
- **Concurrency Serialization:**
  - `finalizeSettlement()`, `closeCruiseSync()`, `reopenCruiseSync()`, and `resolveOfflineReview()` all lock the parent `casms_core.cruise` row `FOR UPDATE`, preventing race conditions between settlement finalization and late sync reopen/review approval.
- **Post-Finalization Immutability:**
  - Once any settlement is `FINALIZED` or `PAID`, `reopenCruiseSync` and `resolveOfflineReview` are hard-blocked (`409 Conflict`).
