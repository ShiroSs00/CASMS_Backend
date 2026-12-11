# WF-SIMPLIFY final acceptance checkpoint

## Verdict

`WF-S01..S08 CHECKPOINT PRESERVED — INTEGRATION BLOCKED`

This is not full campaign acceptance. Implementation exists on `codex/wf-simplify` in both repositories. Required real PostgreSQL/multi-role tests remain pending, and latest backend main introduces a directly overlapping workforce lifecycle campaign with incompatible automatic activation semantics. No merge or deployment is claimed.

## Latest remote main

- Backend: `712fda8acc0040c0af59c1ddc4d3729bdbe88303` (incoming workforce a86b097a; V69/V219).
- Frontend: `9c7cf810522dea21b35dd8510c0eb300b563f2e9` (planning presentation changes).
- Implementation bases: backend `0a4a4df805f0ff30981f139cb10014343bedd030`; frontend `9661052578a4225422bda31a345e1a51875d61e2`.

The final fetch was performed after implementation. Backend overlaps catalog create/update/activation, resolver, mainflow, staffing, historical reads and checksum lock. Incoming automatic activation of valid create/update conflicts with this request's explicit SAVE_DRAFT intent and confirmation evidence. New checkpoint migrations are V70/V220 to avoid colliding with incoming V69/V219. They remain unapplied. Integration requires a reviewed reconciliation and a real database gate; no blind merge performed.

## Preserved and simplified behavior

Preserved supplier package ownership/captain checks, insurance, cabin/pricing/booking contracts, actual handoff/ready/open-sale actions, OQ-11 whole-plan approval, historical snapshots and both ECO-R2 engines. No Mobile source changes. Existing dirty booking/demo/report files remain unrelated.

Simplified catalog save/apply into one explicit business transaction; added separate successor lineage and effective lifecycle; restored internal HR assignments in a bounded V3 stage and made internal demand a canonical projection. No new HR approval state or separate staffing approval action was added. Legacy SENT_TO_HR, HR_SUBMITTED, HR_APPROVED, SHIP_CONFIRMED, PLANNER_CONFIRMED and OPS_APPROVED remain readable in their existing workflows. No legacy state rows deleted. Current V3 plan confirmation and staffing approval still occur within whole-plan actions.

## Backend validation

| Suite | Tests | Failures | Errors |
|---|---:|---:|---:|
| WorkforceSimplifyTest | 5 | 0 | 0 |
| CruiseStaffWorkServiceTest | 12 | 0 | 0 |
| CruiseStaffServiceTest | 22 | 0 | 0 |
| StaffingWorkflowServiceTest | 14 | 0 | 0 |
| V55WorkforceMenuPosUnitTest | 6 | 0 | 0 |
| CruiseEconomicsForecastAuditTest | 8 | 0 | 0 |
| MigrationChecksumLockTest | 3 | 0 | 0 |
| CruiseWorkHandoffServiceTest | 5 | 0 | 0 |

Total: 75 passed. Evidence: reports/wf-simplify/backend-targeted-tests.log and target/surefire-reports. Four PostgreSQL integration tests skipped because CASMS_TEST_POSTGRES_URL is unavailable. No local PostgreSQL service/listener or Docker engine was found. Migration checksum validation passes; it does not prove SQL execution or transaction rollback.

## Frontend validation

Typecheck, targeted ESLint and production build pass (bundle-size warning remains). Focused workforce/supplier/economics tests: 21/21. Broader targeted suite: 29/32. All three failures reproduce on an unchanged `git archive` export of 96610525: crm-v3-dispatch.test.mjs lines 217 and 249, crm-v3-dossier.test.mjs line 367. No failing test deleted/disabled. This is a baseline-failure comparison, not a claim that the whole unit suite is green.

Browser fixture: 2/2 primary flows pass, including actual login UI, a single save/apply mutation, canonical requirement detail/list readback, internal window assignment/readback and absence of redundant approval. Baseline captures pass separately. Desktop (1440) and narrow (390) screenshots inspected. Latest dossier-only version-label changes passed build/unit/lint; they are not independently covered by the primary fixture flows.

Evidence is preserved under frontend `docs/reports/WF-SIMPLIFY/` (logs and screenshots/before, screenshots/after). Test sources: `CASMS_WebAdmin/tests/wf-simplify.test.mjs`, `CASMS_WebAdmin/playwright/wf-simplify.spec.ts` and config. These are mocked API browser tests; no real credentials, live transaction or multi-role acceptance was performed.

## Scenario coverage (01–16)

| Scenario | Evidence and remaining gate |
|---|---|
| 01 Draft | Source intent and lifecycle unit; real insert pending |
| 02 Save/apply | Browser single mutation/readback; DB atomic success pending |
| 03 Invalid activation | Existing blocker unit and new rollback integration fixture; DB execution skipped |
| 04 Successor | Stale-source unit, linked version source and DB fixture; real execution pending |
| 05 Automatic requirement | Canonical resolver preserved; real ship/type matrix pending |
| 06 Missing requirement | Distinct reason mapping unit; live failure cases pending |
| 07 Supplier teams | Existing ownership/capacity checks retained; live package selection pending |
| 08 Internal/outsourced | IN_HOUSE/guidance SQL projection; real ownership/DRAFT supplier cases pending |
| 09 HR | Stage unit + actual UI against fixture; real role session pending |
| 10 Overlap | Existing overlap tests plus V3 window tests; real adjacent/cross-trip SQL pending |
| 11 Handoff | Existing handoff unit passes; actual departments pending |
| 12 Atomic approval | Existing transaction and fail-closed source; full plan/staffing DB commit pending |
| 13 Failed approval | Missing-request checks unit; actual transaction rollback pending |
| 14 Return/resubmit | Existing policy retained; real revision/fingerprint lifecycle pending |
| 15 History | Snapshot shape compatibility unit; real approved historical cruise pending |
| 16 Economics | Backend and frontend targeted regression pass; live economics read pending |

## Acceptance matrix

Statuses are evidence levels, not blanket PASS from source existence.

| ID | Criterion | Status | Evidence / limitation |
|---|---|---|---|
| AC-01 | Latest baselines | PARTIAL | Starting main verified and fast-forwarded; final main advanced in both repositories; overlap inventoried. |
| AC-02 | Existing campaigns | PARTIAL | ECO-R2 and old migrations untouched; full existing campaign runtime regression pending. |
| AC-03 | Save draft | SOURCE + UNIT | Omitted intent and SAVE_DRAFT persist DRAFT; database scenario skipped. |
| AC-04 | Atomic save/apply | SOURCE + FIXTURE | Transactional service and single client mutation verified; PostgreSQL rollback scenario skipped. |
| AC-05 | Activation permission | SOURCE | Existing OPERATIONS_MANAGER annotations retained; negative database/security scenario skipped. |
| AC-06 | Safety validation | PARTIAL | Common approval blocker path reused; old blocker unit passes; comprehensive real safety/credential scenarios pending. |
| AC-07 | Revision conflict | UNIT PASS | Stale save/apply update and successor source rejected before writes. |
| AC-08 | Overlap prevention | PARTIAL | Activation serialized and existing overlap validator reused; concurrent PostgreSQL test pending. |
| AC-09 | Successor | SOURCE | New linked record, source revision and independent business version; PostgreSQL scenario skipped. |
| AC-10 | Historical immutability | UNIT + SOURCE | Approved updates blocked; additive snapshot shape test passes; real history read pending. |
| AC-11 | Effective dates | UNIT PASS | Scheduled/current/exclusive expiry/retired/unknown behavior verified; whole-voyage DB resolver pending. |
| AC-12 | Automatic resolution | SOURCE | Single canonical resolver retained; no selector duplication; full data matrix pending. |
| AC-13 | Ship/type/scope | SOURCE | Existing hierarchy retained; capacity failure conservative, no silent fallback. |
| AC-14 | Missing reason | UNIT + SOURCE | Distinct reason codes and non-raw Vietnamese error copy verified. |
| AC-15 | Estimate safety | PARTIAL | Estimate not automatically activated; operating resolver only APPROVED on this checkpoint. New main differs and must reconcile. |
| AC-16 | Supplier ownership | UNIT + SOURCE | Existing supplier-owned role rejections preserved; full supplier browser workflow pending. |
| AC-17 | Captain uniqueness | SOURCE | Existing supplier capacity/captain checks untouched; real supplier scenario pending. |
| AC-18 | Housekeeping ownership | SOURCE | Existing supplier team model retained; no HR workaround. |
| AC-19 | Guide/coordinator | UNIT + SOURCE | Existing guide-owned rejection and coordinator roles preserved; new main overlap unresolved. |
| AC-20 | Automatic internal demand | PARTIAL | Read projection from canonical IN_HOUSE/windows and guidance; SQL not executed. |
| AC-21 | No outsourced demand | PARTIAL | Projection explicitly excludes outsourced including DRAFT; real ownership SQL test pending. |
| AC-22 | Operational windows | UNIT + FIXTURE | Exact window endpoint, windowId candidate contract and fixture readback; database execution pending. |
| AC-23 | Active eligibility | UNIT PASS | CruiseStaffService and work-service tests pass; current coverage view requires active user/employee. |
| AC-24 | Same-trip conflicts | UNIT + SOURCE | Existing overlap rejection preserved and guidance included; actual SQL scenario pending. |
| AC-25 | Cross-trip conflicts | PARTIAL | Actual duty interval checks retained; V3 removes whole-voyage exclusion for onboard staff; real cross-trip evidence pending. |
| AC-26 | HR reachable stage | UNIT + FIXTURE | SHIP_REVIEWED editable gate and restored HR route exercised against fixture. |
| AC-27 | Assignment permissions | SOURCE | Existing HR permissions, account checks and role controls retained; real authorization matrix pending. |
| AC-28 | No extra approval | UNIT + FIXTURE | No new HR transition/button; existing invalid legacy transition tests pass. |
| AC-29 | Single atomic approval | UNIT + SOURCE | Existing transaction retained; missing service/request fails closed; actual role-based approval pending. |
| AC-30 | Rollback | PENDING DB | No PostgreSQL rollback proof; transactional intent alone is not acceptance. |
| AC-31 | Return/resubmit | PARTIAL | Existing policy retained, revision/fingerprint compatibility unit tested; real lifecycle pending. |
| AC-32 | Contract freeze | BLOCKED | Checkpoint manifest exists; latest main introduces conflicting ACTIVE/automatic activation semantics. |
| AC-33 | Canonical readback | FIXTURE PASS | Requirement and HR mutations exercised with canonical reads; lost-response handling source verified. |
| AC-34 | Requirement UX | FIXTURE + VISUAL | Two save actions, grouped fields, filters, lifecycle and linked-version actions. Only primary create/apply flow browser-tested. |
| AC-35 | Cruise workforce UX | PARTIAL | Existing picker and supplier/internal separation retained; precise reasons propagated; full cruise workspace browser regression pending. |
| AC-36 | HR UX | FIXTURE + VISUAL | Internal task counts, filters, candidates, window assignment and no approval button tested at desktop/narrow widths. |
| AC-37 | Lifecycle terminology | UNIT PASS | Scheduled/effective/expired/estimate/unknown tested; legacy statuses preserved. |
| AC-38 | Legacy history | PARTIAL | No historical writes; snapshot shape test and old revision fallback; real old dossiers not opened. |
| AC-39 | No raw terms | PARTIAL | New reason/status copy mapped; full navigation/notification/raw-text audit not runtime-complete. |
| AC-40 | Economics | TARGETED PASS | 8 backend economics tests and focused FE economics tests pass; engines and V68/V218 untouched; runtime pending. |
| AC-41 | Backend checks | TARGETED PASS | Compile and 75 JUnit tests pass. PostgreSQL integration class: 4 skipped. |
| AC-42 | Frontend checks | PARTIAL | Typecheck/lint/build pass; 29/32 targeted tests pass, same three failures reproduce on untouched baseline. Focused set 21/21. |
| AC-43 | Browser workflow | FIXTURE ONLY | 2/2 mocked API flows pass plus baseline captures; no live full-role workflow. |
| AC-44 | No Mobile changes | PASS | Authored diff contains no Mobile files. |
| AC-45 | Safe Git integration | CHECKPOINT | Existing workspace reused; unrelated dirty files preserved; latest overlap blocks main integration. |

## Deliverables and next gate

Baseline audit, backend implementation report and backend contract manifest are in the backend root; frontend implementation report is in the frontend root. This report is the consolidated handoff. Exact authored production files are listed in the implementation reports.

To complete: reconcile overlapping backend main (including ACTIVE lifecycle, direct create/update activation, historical resolver and roster retirement) against the explicit intent/evidence requirements; apply/validate V70/V220 on isolated native and legacy PostgreSQL; execute the skipped atomic tests and ownership/window scenarios; run all 16 scenarios through authorized real roles, then refresh remote heads and integrate. Do not use current checkpoint FE against the new backend main without contract reconciliation.
