# P03-01 — CF-09 Supply-Interval Contract & Rate Coverage

## Implementation Summary
- **Schema (`V27__p03_cruise_planning_completion.sql`):** Added `coverage_mode varchar(24) NOT NULL DEFAULT 'FULL_VOYAGE' CHECK (coverage_mode IN ('FULL_VOYAGE', 'SCHEDULED_WINDOWS'))` to `casms_core.cruise_offering`.
- **Hibernate Mapping (`CruiseSchemaMappings.java`):** Mapped `coverage_mode` on `CruiseOfferingMapping`.
- **DTOs (`CruiseDtos.java`):** Added `CoverageMode` enum (`FULL_VOYAGE`, `SCHEDULED_WINDOWS`) on `CruiseOfferingInput`, `CruiseOfferingPatch`, and `CruiseOfferingView`.
- **Business Logic (`CruisePlanningService.java`, `ItineraryService.java`):**
  - Default `coverageMode` is `FULL_VOYAGE` when omitted.
  - `FULL_VOYAGE`: contract (`valid_from..valid_to`) and rate (`effective_from..effective_to`) must cover the full voyage date range in `Asia/Ho_Chi_Minh` (`[departureAt, returnAt)`).
  - `SCHEDULED_WINDOWS`: allowed in `DRAFT` when contract/rate does not cover the full voyage; every scheduled `offering_window` is validated in `Asia/Ho_Chi_Minh` `[startsAt, endsAt)` against both contract and rate validity dates (`CONTRACT_DATE_OUT_OF_RANGE`, `RATE_DATE_OUT_OF_RANGE`).
  - Zero windows on a `SCHEDULED_WINDOWS` offering is permitted in `DRAFT` but emits `OFFERING_WINDOWS_REQUIRED` blocker at `evaluateReadiness()`, `submit()`, and `approve()`.
  - `SHIP_INCLUDED` offerings require no supplier contract or rate.
  - Rental crew teams (`SHIP_CREW`, `HOUSEKEEPING_CREW`) retain full-voyage contract coverage.
- **Verification:** Proven end-to-end in `PostgresP03CruisePlanningCompletionTest` (Day-2-only contract/rate rejected on `FULL_VOYAGE` with `409`, accepted on `SCHEDULED_WINDOWS` with `201`, readiness emits `OFFERING_WINDOWS_REQUIRED` with 0 windows, Day 1 window rejected with `422`, Day 2 window accepted with `201`).
