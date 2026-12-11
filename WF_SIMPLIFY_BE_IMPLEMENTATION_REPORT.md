# WF-SIMPLIFY backend implementation checkpoint

## Outcome

WF-S01–S05 source delta implemented on baseline 0a4a4df8. Integration acceptance is blocked by the later overlapping workforce campaign on origin/main 712fda8a and unavailable PostgreSQL execution. No batch is declared ACCEPTED from method presence alone.

## Changed behavior

- Explicit SAVE_DRAFT (including omitted intent) and atomic SAVE_AND_APPLY on existing create/update endpoints. Existing activation validator and approve endpoint retained. An update using save/apply needs expectedRevision. Catalog mutations acquire one consistent table lock before row locks to serialize overlap validation. Duplicate codes cannot reuse optimistic revisions as business versions.
- Immutable approved/retired records remain locked. Successors use a new ID/code, predecessor_id and business_version; source revision is checked. No predecessor interval, historical assignment or approval evidence is rewritten. An open-ended predecessor still blocks overlapping successor activation; a policy for deliberate interval closure is not invented.
- Lifecycle is date-aware with exclusive end; resolver retains ship/type/scope/capacity hierarchy and gains distinct missing/capacity/scope/window/estimate reason codes.
- V3 internal assignment is bounded to SHIP_REVIEWED before plan submission. Existing HR permissions preserved. Enrollment supports actual-window onboard staff instead of whole-voyage exclusion; manager/coordinator roles retain their conservative constraints. Supplier captain/housekeeping/guide ownership remains protected.
- IN_HOUSE service windows and independent internal-guidance windows form read-only demand projections. Outsourced assignments including DRAFT and requires_staff=false do not become HR tasks. Missing suppliers stay supply problems. Current employee/role/qualification coverage and independent guidance are counted without duplicate CruiseStaff creation.
- Operational-window candidates accept optional windowId. Exact window assignment retains [start,end) overlap checks across cruises, including independent guidance. Consecutive V3 service windows can use the same employee; legacy one-service behavior stays unchanged.
- Existing atomic whole-plan staffing approval retained. Unified plans fail closed for absent service or missing request. Submission, approval and current readiness check internal coverage/conflicts. Return workflow unchanged.
- Business lineage propagates to future dossier snapshots. Compatibility strips only newly additive lineage fields when comparing old snapshot shapes; real ID/revision changes still invalidate them.

## Production files

- `src/main/java/com/casms/ship/controller/CruiseStaffWorkController.java`
- `src/main/java/com/casms/ship/controller/SupplierWorkforceTeamController.java`
- `src/main/java/com/casms/ship/service/CruiseMainflowService.java`
- `src/main/java/com/casms/ship/service/CruiseStaffService.java`
- `src/main/java/com/casms/ship/service/CruiseStaffWorkService.java`
- `src/main/java/com/casms/ship/service/CruiseSupplierWorkforceService.java`
- `src/main/java/com/casms/ship/service/SupplierWorkforceTeamService.java`
- `src/main/java/com/casms/staffing/StaffingWorkflowService.java`
- `src/main/java/com/casms/ship/service/InternalStaffingStage.java`
- `src/main/resources/db/migration/V70__workforce_requirement_successors.sql`
- `src/main/resources/db/legacy-migration/V220__workforce_requirement_successors.sql`

## Migration

New native V70 / legacy V220 only, including lineage columns and internal work/coverage/duty projections. Initially selected V69/V219 were renumbered BEFORE application after final fetch found those numbers taken by incoming main. Existing V68/V218 ECO-R2 and every old checksum remain unchanged. No repair or data backfill. SQL migration has NOT run against PostgreSQL; checksum consistency is verified, not SQL/runtime correctness.

## Validation

Maven compile completed. Targeted JUnit suite covers lifecycle, stale update/source revision, snapshot compatibility, existing approve blockers, HR stage, employee eligibility, window assignment/conflicts, staffing workflow, handoff and economics. The latest exact counts are in the final acceptance report. PostgreSQL integration fixture added for atomic failure rollback, save/apply, lineage, original immutability and unauthorized role; all four tests in that class are skipped without CASMS_TEST_POSTGRES_URL. Docker engine and local PostgreSQL listener were unavailable. No live roles, transactions or deployment claimed.

## Final reconciliation

Incoming a86b097a changes create/update to automatic ACTIVE, uses ACTIVE in resolution/readiness, retires external roster CRUD and changes historical workforce reads. That automatic activation conflicts with SAVE_DRAFT semantics required here. Mainflow, resolver, catalog service, staffing and checksum lock overlap directly. No blind merge, push-to-main or deployment. Reconcile against 712fda8a and rerun database/integration tests before acceptance.
