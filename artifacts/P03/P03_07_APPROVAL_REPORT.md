# P03-07 — Maker-Checker & Persistent Review History

## Implementation Summary
- **Schema (`V27__p03_cruise_planning_completion.sql`):**
  - Created `casms_core.cruise_review_event(id, cruise_id, decision, actor_user_id, reviewed_revision, reason, created_at)`.
  - Enforced `decision IN ('SUBMITTED', 'APPROVED', 'RETURNED')`.
  - Enforced DB-level `CHECK (decision <> 'RETURNED' OR nullif(btrim(reason), '') IS NOT NULL)`.
  - Enforced append-only immutability via trigger `guard_be05_append_only()`.
  - Granted `SELECT, INSERT` to `casms_be01a_runtime`.
- **Application Logic (`CruisePlanningService.java`, `CruiseApi.java`, `CruiseDtos.java`):**
  - `POST /api/cruises/{id}/submit` records `SUBMITTED`.
  - `POST /api/cruises/{id}/approve` records `APPROVED`.
  - `POST /api/cruises/{id}/reject` requires non-blank `reason` (`400 Bad Request` if null/blank), transitions cruise back to `DRAFT`, and records `RETURNED` with persisted `reason`.
  - Added `GET /api/cruises/{id}/review-history` (ordered newest-first) and `CruiseDetail.latestReviewEvent`.
- **Verification:** `PostgresP03CruisePlanningCompletionTest` verifies blank reject reason `400`, persisted return reason readable by `CRUISE_MANAGER` via both `CruiseDetail.latestReviewEvent` and `GET /api/cruises/{id}/review-history`, resubmit, and final approval (`4` append-only events).
