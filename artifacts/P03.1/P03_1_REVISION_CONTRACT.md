# P03.1 — Cruise Aggregate Revision & Concurrency Contract (`R06`)

## 1. Aggregate Revision Triggers (`V28__p03_1_residual_hardening.sql`)
- Every `INSERT`, `UPDATE`, or `DELETE` on `DRAFT` cruise planning child tables automatically bumps `casms_core.cruise.revision` via `bump_cruise_aggregate_revision()` -> `cruise_revision`:
  1. `cruise_offering`
  2. `offering_window`
  3. `service_package`
  4. `service_package_offering`
  5. `cruise_cost`
  6. `cruise_cabin_price`
  7. `cruise_team`
  8. `cruise_port`
  9. `cruise_leg`
- Approved/non-DRAFT cruises are NOT bumped by operational child updates (e.g., `cruise_cost.actual_vnd`).

## 2. Optimistic Concurrency & Stale-Write Protection
- **`POST /api/cruises/{id}/submit`, `/approve`, `/reject`, `PUT /api/cruises/{id}/itinerary`:** Require exact `revision` in request body (`409 Conflict` if stale). When ASM modifies offerings/windows/packages, `cruise.revision` increments automatically so CM submitting with a pre-edit revision is guaranteed to receive `409 Conflict`.
- **All DRAFT planning mutations (`CruisePlanningService.lockEditableCruise`):** Support standard `If-Match: "<revision>"` HTTP header (optional for backward compatibility; when supplied, validated inside `SELECT ... FOR UPDATE` under canonical `ship -> cruise` lock order; returns `409 Conflict` on mismatch, `400 Bad Request` on malformed header).
- **Reload Mechanism:** FE reads authoritative `revision` from `GET /api/cruises/{id}` (or `GET /api/cruises/{id}/itinerary`) after reload or `409` conflict recovery.
