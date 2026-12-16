# P03-05 — Itinerary Candidate Preview & Atomic Commit

## Implementation Summary
- **Ship Maintenance Check (`ItineraryService.java`):**
  - `evaluateItineraryCandidate(...)` verifies `fleet_maintenance_block` (`scope_type = 'SHIP'`, `status = 'SCHEDULED'`) overlapping candidate `[departureAt, returnAt)` and emits `SHIP_MAINTENANCE_CONFLICT` blocker.
- **CF-09 Coverage Alignment:**
  - Candidate schedule shifts re-check `FULL_VOYAGE` and `SCHEDULED_WINDOWS` contract/rate coverage in `Asia/Ho_Chi_Minh`.
- **Preview vs Atomic Commit Guarantees:**
  - Preview endpoints remain strictly `@Transactional(readOnly = true)` with zero database writes.
  - Commit remains atomic in one transaction, preserving stable `cruise_port.id` stop identities, bumping aggregate `cruise.revision`, invalidating `REVIEWED` weather reviews to `NEEDS_RE_REVIEW`, and recording `itinerary_change_audit`.
- **Verification:** Verified by `PostgresItineraryPlanningTest`, `PostgresHitxHardeningTest`, and `PostgresP03CruisePlanningCompletionTest`.
