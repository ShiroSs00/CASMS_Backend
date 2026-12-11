# WF-S08-R01 integration acceptance report

Verdict B: `WF-S08-R01 SOURCE RECONCILED — REGRESSION PASS — DATABASE/LIVE VERIFICATION PENDING`.

Source reconciliation is committed. This verdict records no new failure in the scoped regression set; it does **not** claim a completely green Frontend unit suite. Three existing source-contract assertions still fail and were reproduced on the latest clean main. PostgreSQL runtime, concurrent activation, transactional rollback and live acceptance remain unverified. Main integration and WF-S09 acceptance are withheld.

## Checkpoint preservation

- Backend: checkpoint `9d00376e83e6ff9fad2b64531e04546c42218bd6`, backup `backup/wf-simplify-pre-reconcile-20261211`, remote main `712fda8acc0040c0af59c1ddc4d3729bdbe88303`, merge base `0a4a4df805f0ff30981f139cb10014343bedd030`.

### Backend unrelated work manifest

Preserve these tracked dirty files byte-for-byte; untracked inventory below remains outside commits.

- `docs/sequence-diagrams/SHIP-STAFFING-HANDOFF.md` SHA256 `0d1a347bffa8b46f9a9b5adb46ff24fecaacfcf039e37db1d6398fcd353e54e3`
- `scripts/seed-demo-scenarios.ps1` SHA256 `ea3e059491840e955f32c1c3737eb48351b53a23403932bfa2f80efdd8fc4634`
- `specs/asm-package-program-check/qa.md` SHA256 `9a5b5970980960e5c3900f56224937533747912d9c1430c2043bb0c38bb5e5b7`

```text
M docs/sequence-diagrams/SHIP-STAFFING-HANDOFF.md
 M scripts/seed-demo-scenarios.ps1
 M specs/asm-package-program-check/qa.md
?? .casms-demo-be.pid
?? .casms-demo-state.json
?? .casms-review/
?? .merge-pr58/
?? .specify/feature.json
?? reports/d07/
?? src/test/java/com/casms/payment/service/BookingPaymentAudit20261204Test.java
```

- Frontend: checkpoint `08e3c956a1ebd8809c7a10ea5eaabd810794bfa7`, backup `backup/wf-simplify-pre-reconcile-20261211`, remote main `9c7cf810522dea21b35dd8510c0eb300b563f2e9`, merge base `9661052578a4225422bda31a345e1a51875d61e2`.

### Frontend unrelated work manifest

Preserve these tracked dirty files byte-for-byte; untracked inventory below remains outside commits.

- `CASMS_WebAdmin/src/features/booking/api/real-booking-api.ts` SHA256 `ed422dd04c6237e4bf4827a44e3a262f9632d49d0715495221d67edcba1db98f`
- `CASMS_WebAdmin/src/features/booking/components/BookingShipModel.tsx` SHA256 `3ff83148904d5935362480d05b0f233af30139337c602afd156fb951d4ee427c`
- `CASMS_WebAdmin/src/features/booking/components/LiveBookingFields.tsx` SHA256 `d8abd9c8e1f67d5d9d033181fa27193337e861cb03b3f616c2dc46620cd2c34d`
- `CASMS_WebAdmin/src/features/booking/model/booking-cabin-selection.ts` SHA256 `50553e9c054d03d2a9a2639e9d344520af100166f15a523ddffe963897ef7a60`
- `CASMS_WebAdmin/src/features/booking/model/booking-mutation.ts` SHA256 `3b95a4c59e2dc1af9067c4d6e7f4b08335be3e0879d502af06ee724bb766d012`
- `CASMS_WebAdmin/src/features/trip-planning/components/SourcePicker.tsx` SHA256 `a849ec7156a59f53ee468e3185f374b3d02f787c768aa5d9421f666f30fb5f24`

```text
M CASMS_WebAdmin/src/features/booking/api/real-booking-api.ts
 M CASMS_WebAdmin/src/features/booking/components/BookingShipModel.tsx
 M CASMS_WebAdmin/src/features/booking/components/LiveBookingFields.tsx
 M CASMS_WebAdmin/src/features/booking/model/booking-cabin-selection.ts
 M CASMS_WebAdmin/src/features/booking/model/booking-mutation.ts
 M CASMS_WebAdmin/src/features/trip-planning/components/SourcePicker.tsx
?? .env.wf-baseline.tar
?? .wf-simplify-baseline/
?? CASMS_WebAdmin/artifacts/
?? CASMS_WebAdmin/playwright/asm-ux00-audit/
?? CASMS_WebAdmin/playwright/asm01/
?? CASMS_WebAdmin/playwright/asm02/
?? CASMS_WebAdmin/playwright/asm03/
?? CASMS_WebAdmin/playwright/fixtures/
?? CASMS_WebAdmin/playwright/program-supply.spec.ts
?? CASMS_WebAdmin/playwright/service-location/
?? CASMS_WebAdmin/playwright/service-supply.config.ts
?? CASMS_WebAdmin/playwright/service-supply.spec.ts
?? CASMS_WebAdmin/playwright/supplier-operations.config.ts
?? CASMS_WebAdmin/playwright/supplier-operations.spec.ts
?? CASMS_WebAdmin/r01-1440.png
?? CASMS_WebAdmin/r01-390.png
?? CASMS_WebAdmin/src/features/booking/api/cabin-price-preview-api.ts
?? CASMS_WebAdmin/src/features/cruises/api/service-supply-api.ts
?? CASMS_WebAdmin/src/features/cruises/components/ProgramSupplySummary.tsx
?? CASMS_WebAdmin/src/features/cruises/components/ServiceSupplyDrawer.tsx
?? CASMS_WebAdmin/src/features/cruises/components/ServiceSupplyWorkspace.tsx
?? CASMS_WebAdmin/test-results/
?? CASMS_WebAdmin/tests/fe02f-acceptance.test.mjs
?? CASMS_WebAdmin/tests/program-supply.test.mjs
?? CASMS_WebAdmin/tests/service-supply.test.mjs
?? CASMS_WebAdmin/tests/supplier-operations-v3.test.mjs
?? CASMS_WebAdmin/tests/v3-booking-draft.test.mjs
?? CASMS_WebAdmin/tests/v3-cabin-selection.test.mjs
?? CASMS_WebAdmin/tests/v3-contract-payment.test.mjs
?? CASMS_WebAdmin/tests/v3-preview-quote.test.mjs
?? CASMS_WebBooking/tests/booking-payment/audit-2026-12-04.mjs
?? CASMS_WebBooking/tests/booking-redesign/v3-booking-draft.test.mjs
?? CASMS_WebBooking/tests/booking-redesign/v3-cabin-selection.test.mjs
?? CASMS_WebBooking/tests/booking-redesign/v3-contract-payment.test.mjs
?? CASMS_WebBooking/tests/booking-redesign/v3-preview-quote.test.mjs
?? FE_02_FINAL_ACCEPTANCE_AND_PUSH_REPORT.md
?? FE_02_INTEGRATION_PRE_REPORT.md
?? FE_02_INTEGRATION_R1_REPORT.md
?? SDD_TASK05_SCREENSHOTS/
?? docs/antigravity-remaining-ux/
?? docs/reports/CASMS-PROJECT-UX/
?? docs/reports/E2E-MF23-20261210/
?? docs/reports/FE_03_04_05_FINAL_MERGE_REPORT.md
?? docs/reports/FE_03_FINANCE_INSURANCE_FINAL_REPORT.md
?? docs/reports/FE_04_SHIP_MANAGER_AREA_PLACEMENT_FINAL_REPORT.md
?? docs/reports/FE_05_POS_MOVE_DETACH_FINAL_REPORT.md
?? docs/reports/GIT_RECOVERY/
?? docs/reports/MF1_MF3_FINAL_PUSH_MERGE_REPORT.md
?? docs/reports/MF3_BE_CONTRACT_HANDOFF_MASTER.md
?? docs/reports/MF3_BE_RELOCATION_HANDOFF.md
?? docs/reports/MF3_FE_01_FINAL_REPORT.md
?? docs/reports/MF3_FE_02_FINAL_REPORT.md
?? docs/reports/MF3_FE_03_FINAL_REPORT.md
?? docs/reports/MF3_FE_04_FINAL_REPORT.md
?? docs/reports/MF3_FE_05_FINAL_REPORT.md
?? docs/reports/MF3_FE_05_MAIN_RECONCILIATION.md
?? docs/reports/MF3_FE_06_FINAL_REPORT.md
?? docs/reports/MF3_FINAL_ACCEPTANCE_REPORT.md
?? docs/reports/MF3_FINAL_GIT_SAFETY_REPORT.md
?? docs/reports/MF3_GIT_02_CHECKPOINT_REPORT.md
?? docs/reports/MF3_HOTFIX_01_FINAL_REPORT.md
?? docs/reports/MF3_MF4_HANDOFF_MANIFEST.md
?? docs/reports/MF3_REG_01_BE_CONTRACT_HANDOFF.md
?? docs/reports/MF3_REG_01_BUSINESS_DECISIONS.md
?? docs/reports/MF3_REG_01_CROSS_MAINFLOW_AUDIT.md
?? docs/reports/MF3_SUP_01_FINAL_REPORT.md
?? docs/reports/MF3_SUP_02_FINAL_REPORT.md
?? docs/reports/MF3_SUP_03_FINAL_REPORT.md
?? docs/reports/PUX-00/
?? docs/reports/PUX-01/
?? docs/reports/PUX-02/
?? docs/reports/PUX-03/
?? docs/reports/PUX-04/
?? docs/reports/PUX-05-07/
?? docs/reports/PUX-08-12/
?? docs/reports/PUX-GLOBAL/
?? docs/reports/TR_00_SCREENSHOT_INDEX.md
?? docs/reports/TR_00_TAX_REGULATION_LIVE_AUDIT.md
?? docs/reports/TR_01_TAX_PORT_FEE_FINAL_REPORT.md
?? docs/reports/TR_02_COMMERCIAL_TERMS_FINAL_REPORT.md
?? docs/reports/TR_03_REGULATION_DOCUMENT_WORKSPACE_FINAL_REPORT.md
?? docs/reports/TR_04_CRUISE_REGULATION_SNAPSHOT_FINAL_REPORT.md
?? docs/reports/TR_05_BOOKING_TAX_REGULATION_FINAL_REPORT.md
?? docs/reports/TR_06_FINAL_INTEGRATION_AND_MERGE_REPORT.md
?? docs/reports/fe-wf-final/
?? "e --show-toplevel"
?? node_modules/
?? reports/asm-workspace/
?? reports/booking-payment/
?? reports/d07/
?? reports/fe02f-acceptance-baseline-head-231a92ea/
?? reports/flow-r01-final/
?? reports/flow-r01a/
?? reports/flow-r01b/
?? reports/flow-r01c/
?? reports/flow-r01d/
?? reports/flow-r02-final/
?? reports/flow-r02a/
?? reports/flow-r02b/
?? reports/flow-r03a/
?? reports/flow-r03b/
?? reports/flow-r03c/
?? reports/flow-r04a/
?? reports/flow-r04b/
?? reports/flow-r05/
?? reports/full-happy-path/FE_01N_IMPLEMENTATION_REPORT.md
?? reports/full-happy-path/FE_01N_R1_LIVE_E2E_REPORT.md
?? reports/full-happy-path/FE_01N_R2_CREDENTIAL_READINESS.md
?? reports/full-happy-path/fe-01n-r1-readiness/
?? reports/full-lifecycle-e2e/
?? reports/hf01/
?? reports/independent-acceptance/
?? reports/live-e2e/
?? reports/ops-ui-hotfix-01/
?? reports/ops-ui-hotfix-02/
?? reports/presentation-readiness-20261211/
?? reports/product-ux-v2/
?? reports/production-readiness/
?? reports/reg-ui-01/
?? reports/sup-r01/
?? reports/sup-reg-master/
?? reports/tr-00/
?? reports/tr-01/
?? reports/tr-02/
?? reports/tr-03/
?? reports/tr-04/
?? reports/tr-05/
?? reports/tr-06/
?? reports/ux-global/
?? reports/v3-fe-01/
?? reports/v3-fe-02/
?? reports/v3-fe-03/
?? reports/v3-fe-04/
?? reports/v3-fe-05/
?? reports/v3-fe-06/
?? reports/v3-final-web-integration/
```


## Three-way semantic overlap matrix

A = 0a4a4df8; B = 9d00376e; C = 712fda8a (latest fetched backend main).

| Business capability | Original baseline A | Local checkpoint B | Latest main C | Final integration decision / classification |
|---|---|---|---|---|
| New requirement lifecycle | DRAFT → APPROVED | Explicit draft/apply → APPROVED | Valid create/update auto ACTIVE | SEMANTIC_CONFLICT: ACTIVE is canonical for new activation; APPROVED remains historical. Explicit intent wins; omitted intent retains C auto-valid compatibility. |
| Activation validation | One approval validator | Same validator, transaction + catalog lock | Same validator, ACTIVE support | EQUIVALENT_IMPLEMENTATION: one activation method and one blocker evaluator; retain table-before-row lock. |
| Provenance | approved_by/at | Actual approval actor/time | ACTIVE has no confirmation evidence | CONTRACT_DRIFT: new activated_by/at plus real audit_log event; never fabricate approval. Existing ACTIVE without provenance stays unverified; explicit confirmation records now. |
| Versioning | Approved immutable, revision only | predecessor + business_version, successors | ACTIVE editable directly | CHECKPOINT_ONLY / SEMANTIC_CONFLICT: preserve successors and freeze activated rows; no silent evidence rewrites. |
| Migration lifecycle | V68/V218 latest | V70/V220 lineage/views | V69/V219 adds ACTIVE | DATABASE_CONFLICT resolved: keep C V69/V219 byte-for-byte; B V70/V220 unchanged; add V71/V221 provenance only. |
| Effective resolution | Single APPROVED resolver | Same resolver + detailed reasons | Renamed canonical resolveEffectiveRequirement supports ACTIVE/APPROVED | EQUIVALENT_IMPLEMENTATION: use C canonical name, keep deprecated alias and B diagnostics/lineage. ACTIVE must have real provenance. |
| Requirement hierarchy | Ship then type; exact scope; tightest adequate cap | Preserved, no unsafe fallback | Same hierarchy | MAIN_ALREADY_IMPLEMENTED: preserve one implementation; test ambiguity and insufficient ship-specific tier. |
| Preparation submission | Operational blockers too early | Same original preparation call | preparationBlockers excludes missing coverage/safety | MAIN_ALREADY_IMPLEMENTED: retain C split at dispatch, stage summary and scale-change recheck. |
| Final operational gates | Effective requirement + required roles | Fail closed, internal coverage | Missing requirement tolerated; legacy crew fallback=1 | SEMANTIC_CONFLICT: preparation stays permissive; final gates require effective verified requirement until an alternate policy is explicitly approved. Never accept legacy credential count as fallback for a new V3 trip. |
| Historical chronology | APPROVED approved_at <= as-of | No timestamp weakening | ACTIVE bypasses timestamp | SEMANTIC_CONFLICT: retain ACTIVE support but require activated_by/at <= as-of; no backfill inferred dates. |
| Commercial supplier roster | Package validation; roster read | Preserved | Empty members; replaceMembers returns GONE | MAIN_ALREADY_IMPLEMENTED: retain C retirement; package headcount/roles remain capacity authority; legacy history/safety queries retained where appropriate. |
| Demand separation | Existing actual-window demand calculator | Canonical IN_HOUSE/guidance read projections | calculateSeparated method, no actual consumers | CHECKPOINT_ONLY + MAIN_ALREADY_IMPLEMENTED: retain both compatible tools; do not invent a second demand route to call an unused method. Actual HR demand uses existing canonical window projection. |
| HR stage | Legacy SENT_TO_HR; V3 uses SHIP_REVIEWED | Shared bounded SHIP_REVIEWED gate + internal window UI | No equivalent HR fix | CHECKPOINT_ONLY: retain enrollment, candidate, mutation and readiness gates. |
| Atomic plan approval | OQ-11 staffing + plan transaction | Missing-dependency fail closed; internal coverage | Preparation split only | EQUIVALENT_IMPLEMENTATION + CHECKPOINT_ONLY: preserve one final approval, B safety guards and C preparation behavior. |
| Return/resubmit | Existing fingerprints and transitions | Preserve plus old snapshot shape compatibility | No replacement | CHECKPOINT_ONLY: preserve real revision drift and additive shape compatibility. |
| Workforce audit SQL | Catalog audit | No change | Reference-readiness audit updates | MAIN_ALREADY_IMPLEMENTED: retain C script unchanged; no execution on live DB. |
| New FE planning/disembarkation layout | Prior layout | No campaign edits | 9c7cf810 Planning.module.css/DayPane.tsx | OUT_OF_SCOPE: merge unchanged C files; do not include local SourcePicker edits. |
| Tests | Existing integrity tests | 75 checkpoint tests + fixtures | No new workforce tests in incoming commit | TEST_ONLY_DELTA: retain checkpoint tests; add R01 semantics tests and real concurrent/chronology PostgreSQL fixtures; update activation assertions only for approved ACTIVE policy. |

## Policy and source decisions

- No supported alternate safe-manning policy for new voyages without an effective requirement was found in the incoming refactor. Final gates retain a specific requirement blocker. This is intentionally stricter than C's generic captain/crew/certificate fallback and follows R01-04B; preparation remains free from those final blockers.
- ACTIVE rows are immutable after confirmation; use a successor. This preserves records even before an assignment uses them and avoids direct update changing evidence unnoticed. Existing APPROVED is never converted.
- Legacy missing-intent calls retain C's valid→ACTIVE/incomplete→DRAFT behavior through the SAME activation engine with actual principal evidence. Explicit SAVE_DRAFT remains draft even if complete. Explicit SAVE_AND_APPLY rolls back on any activation validation failure.
- Historical ACTIVE without real timestamp cannot prove existence in the past. Existing rows are not backfilled. Reconfirmation can record the actual present actor/time; it cannot manufacture historical validity.
- `calculateSeparated` currently has zero production callers (rg inventory). Existing canonical read projections already separate IN_HOUSE/internal guidance from OUTSOURCED, including DRAFT suppliers and requires_staff=false. Keep the calculator as a compatible utility; do not claim its existence proves automatic demand integration.

## Preserved implementations and removed duplication

- Main: ACTIVE lifecycle, canonical effective resolver name, preparation/readiness split, preparation consumers in CruiseService and StaffingWorkflowService, package-based roster retirement, reference audit SQL and separated-demand utility. The two incoming Frontend planning/disembarkation layout files are identical to latest main.
- Checkpoint: explicit save intent, atomic save/apply, successor lineage, immutable confirmed requirements, detailed resolver diagnostics, historical snapshot compatibility, internal operational-window demand and HR assignment, permission rules and fail-closed single whole-plan approval. All checkpoint test classes remain present.
- Removed duplication: implicit activation branches in low-level create/update. The save-intent adapter and legacy `/approve` now use one activation engine. There is one effective resolver; the old approved-resolver name is only a compatibility adapter. No additional staffing approval or second demand pipeline was introduced.
- Contract drift repaired: new confirmations return ACTIVE with actual activation actor/time; APPROVED remains readable historical data. ACTIVE without provenance is UNVERIFIED and is not operational/historical proof. Frontend handles ACTIVE before estimate fallback, preserves retirement/successor actions, and reads actual save results. Preparation uses authoritative stage blockers rather than treating all option diagnostics as blocking. Empty commercial rosters display package headcount and role composition.
- Concurrency design: catalog SHARE ROW EXCLUSIVE lock precedes row locking for all catalog mutations. Parallel overlapping save/apply tests were added, but database execution is pending. No claim of demonstrated runtime serialization is made.

## Migration inventory and checksum evidence

| Native track | Legacy track | Purpose | Locked checksum |
|---|---|---|---|
| V68 | V218 | Existing ECO-R2 forecast modes, unchanged | 775276719 / 775276719 |
| V69 | V219 | Incoming ACTIVE/effective lifecycle, byte-for-byte main | 592760727 / -667972442 |
| V70 | V220 | Checkpoint successors/business version/internal-window views, unchanged | -864591796 / -864591796 |
| V71 | V221 | Add actual activated_by FK and activated_at; no backfill | 1814548996 / 1814548996 |

Migration checksum lock tests: 3 PASS. No existing migration or existing lock was rewritten to conceal a conflict. No Flyway repair. Native and legacy tracks were not run together or against production. Runtime schema validation remains pending on the configured track of an isolated PostgreSQL database.

## Actual Backend production delta against latest main

The following is `git diff --name-only 712fda8a 4f18bb9f -- src/main database/scripts`; it includes retained checkpoint changes, not unrelated working-tree edits:

```text
src/main/java/com/casms/historical/HistoricalWorkforceResolver.java
src/main/java/com/casms/ship/controller/CruiseStaffWorkController.java
src/main/java/com/casms/ship/controller/SupplierWorkforceTeamController.java
src/main/java/com/casms/ship/service/CruiseMainflowService.java
src/main/java/com/casms/ship/service/CruiseStaffService.java
src/main/java/com/casms/ship/service/CruiseStaffWorkService.java
src/main/java/com/casms/ship/service/CruiseSupplierWorkforceService.java
src/main/java/com/casms/ship/service/InternalStaffingStage.java
src/main/java/com/casms/ship/service/SupplierWorkforceTeamService.java
src/main/java/com/casms/staffing/StaffingWorkflowService.java
src/main/resources/db/legacy-migration/V220__workforce_requirement_successors.sql
src/main/resources/db/legacy-migration/V221__workforce_activation_provenance.sql
src/main/resources/db/migration/V70__workforce_requirement_successors.sql
src/main/resources/db/migration/V71__workforce_activation_provenance.sql
```

Incoming main-only audit SQL, CruiseService and StaffingDemandCalculator changes are preserved through the merge and therefore absent from this residual delta. Actual contract is frozen in `WF_SIMPLIFY_BE_CONTRACT_MANIFEST.md`.

## Actual Frontend production delta against latest main

The following is `git diff --name-only 9c7cf810 6e3af114 -- CASMS_WebAdmin/src`; it excludes unrelated Booking/SourcePicker working-tree edits:

```text
CASMS_WebAdmin/src/app/router.tsx
CASMS_WebAdmin/src/features/cruises/api/supplier-workforce-api.ts
CASMS_WebAdmin/src/features/cruises/components/CrmDossierWorkforce.tsx
CASMS_WebAdmin/src/features/cruises/components/CrmV3Preparation.tsx
CASMS_WebAdmin/src/features/cruises/components/CrmWorkforceTeamPicker.tsx
CASMS_WebAdmin/src/features/cruises/components/CrmWorkforceWorkspace.tsx
CASMS_WebAdmin/src/features/cruises/model/crm-v3-workflow.ts
CASMS_WebAdmin/src/features/cruises/model/supplier-workforce.ts
CASMS_WebAdmin/src/features/cruises/model/v3-dossier-snapshot.ts
CASMS_WebAdmin/src/features/cruises/staffing/StaffingInboxPage.tsx
CASMS_WebAdmin/src/features/cruises/staffing/staffing-api.ts
CASMS_WebAdmin/src/features/suppliers/operations/api/workforce-requirement-api.ts
CASMS_WebAdmin/src/features/suppliers/operations/pages/WorkforceRequirementsPage.tsx
CASMS_WebAdmin/src/shared/api/business-errors.ts
CASMS_WebAdmin/src/shared/auth/api-permissions.json
CASMS_WebAdmin/src/shared/lib/workforce-roles.ts
CASMS_WebAdmin/src/shared/routing/workspace-registry.ts
CASMS_WebAdmin/src/shared/ui/admin-shell/admin-navigation.ts
```

No residual change to Planning.module.css or DayPane.tsx. No Mobile change. No Mainflow 3 redesign or ECO-R2 implementation restart.

## Regression results and reproducibility

| Check | Checkpoint / before integration | Reconciled result |
|---|---|---|
| Backend compilation | Previously reported PASS | PASS, `mvn -q -DskipTests compile` |
| Backend scoped tests | 75 PASS | 91 PASS: retained 75 + 5 existing BeWfFinalIntegrity tests + 11 R01 tests |
| Backend PostgreSQL integration | Not executed | 6 SKIPPED by environment prerequisite; not runtime PASS |
| Migration lock tests | Included in prior regression | 3 PASS, included in 91 |
| Economics audit regression | Prior selected regression | 8 PASS, included in 91; no ECO campaign rerun |
| Frontend typecheck | PASS | PASS |
| Frontend ESLint | PASS for campaign files | PASS for nine R01 production files; no full-repo clean claim |
| Frontend production build | PASS | PASS, existing large-chunk warning only |
| Frontend relevant unit/contract set | Three failures on old baseline | 37 tests: 34 PASS, same 3 failures reproduced on latest main below |
| Existing browser fixtures | 2/2 PASS | 2/2 PASS, extended for ACTIVE and explicit complete draft |
| New preparation browser fixtures | Not present | 2/2 PASS; 4/4 combined |

Backend command (JUnit profile):

```powershell
mvn -q -Pjunit '-Dtest=WorkforceSimplifyTest,WorkforceReconciliationTest,CruiseStaffWorkServiceTest,CruiseStaffServiceTest,StaffingWorkflowServiceTest,V55WorkforceMenuPosUnitTest,CruiseEconomicsForecastAuditTest,MigrationChecksumLockTest,CruiseWorkHandoffServiceTest,BeWfFinalIntegrityTest,WorkforceSupplierAndServiceBundlePostgresIntegrationTest' test
```

Per-class counts: 5, 11, 12, 22, 14, 6, 8, 3, 5, 5 PASS respectively; final PostgreSQL class has 6 skipped. Evidence: `reports/wf-s08-r01/TEST-*.xml` and `reports/wf-s08-r01/wf-r01-backend-tests.log`. Tests retain atomicity, revision, historical snapshot, bounded HR stage and canonical demand assertions. New real PostgreSQL cases cover simultaneous overlapping activation/loser rollback and ACTIVE chronology, but are not executed here.

Frontend commands (CASMS_WebAdmin):

```powershell
npm run typecheck
npm run build
node --import ./tests/helpers/import-loader.mjs --test tests/wf-s08-r01.test.mjs tests/wf-simplify.test.mjs tests/wf-r01-contract.test.mjs tests/crm-v3-dispatch.test.mjs tests/crm-v3-dossier.test.mjs tests/eco-r1-economics-supplier.test.mjs
npx playwright test --config playwright/wf-s08-r01.config.ts
```

The five new R01 unit cases cover lifecycle/unknown/unverified decoding, actual activation evidence, stage blocker ownership, actual React package picker with no roster, and historical APPROVED read compatibility. Browser cases use mocked API fixtures with the real components; they are not live FE/BE acceptance. Evidence logs and six screenshots are committed under Frontend `docs/reports/WF-S08-R01/`.

### Three unit baseline failures: latest-main control

A clean `git archive` of Frontend `9c7cf810522dea21b35dd8510c0eb300b563f2e9` was extracted to `.wf-s08-r01-main-baseline`; it uses the installed dependencies via junction, with no copied working-tree source. Both affected test files ran there with the same Node loader. Result: 11 tests, 8 PASS, 3 FAIL. Full evidence: Frontend `docs/reports/WF-S08-R01/latest-main-unit-control.log`; integrated evidence: `frontend-tests.log` in the same directory.

| Test | Latest main | Integration | Actual failing assertion |
|---|---|---|---|
| CRM13/15/16/17/18, crm-v3-dispatch.test.mjs:217 | FAIL | FAIL | Source-string expectation for the workflowVersion comparison |
| CRM23/26/27, crm-v3-dispatch.test.mjs:249 | FAIL | FAIL | Source-string expectation for previous missing-manager copy |
| DOS01-DOS30 source contracts, crm-v3-dossier.test.mjs:367 | FAIL | FAIL | Source-string expectation for previous ALL_IN copy |

These assertions were neither deleted nor weakened. The old baseline result alone was not used to classify them. Other test groups or untracked unrelated test suites were not represented as fully green.

## PostgreSQL, live gates and remaining decisions

- No `CASMS_TEST_POSTGRES_URL`, local PostgreSQL service/listener or usable Docker engine was available. No production database was accessed. Flyway runtime validate/migrate, actual track selection, overlap locking, transaction rollback and chronology fixtures await an isolated test database. Merely compiling these cases does not satisfy the gate.
- Live acceptance has not run. The mock browser fixtures do not replace actual migration/application integration.
- An alternate final safe-manning policy without effective requirements remains a business decision. Until evidence and authorization define that alternative, the effective-requirement blocker remains at final operational gates. Preparation is not blocked just by its absence.
- Existing ACTIVE without provenance requires real present confirmation; no automatic historical promotion/backdating. Business owners must review any such imported records before operational use.
- Successors cannot silently retire or rewrite a used predecessor. Activation requires a non-overlapping valid interval; an open-ended predecessor is deliberately not auto-shortened.
- Capacity selection retains the actual canonical cruise passenger context/ship-capacity fallback; no new economic sellable-capacity source was invented in recovery.

## Delivery and WF-S09 readiness

- Backend source merge commit: `4f18bb9f7efb61b5763d90edce335b0be9ca2f68` (parents include original checkpoint and latest main).
- Frontend source merge commit: `6e3af1149a22946de2c0e93c973104473d8f9e69` (parents include original checkpoint and latest main).
- Both branches: `codex/wf-simplify`. Backup refs retain the original checkpoint SHAs. No force push, reset, clean, blind stash, checkpoint deletion or new worktree.
- Final fetch reconfirmed the same remote main SHAs. Staged diff checks passed. All nine unrelated tracked-file SHA256 values matched the initial preservation manifest; those files and the pre-existing untracked inventory remain outside the integration commits.
- Backend source push completed first; remote branch verified at `4f18bb9f7efb61b5763d90edce335b0be9ca2f68`. Frontend push completed second; remote branch verified at `6e3af1149a22946de2c0e93c973104473d8f9e69`. This report is delivered in a subsequent Backend documentation-only commit (identify with `git log -1 -- WF_S08_R01_INTEGRATION_ACCEPTANCE_REPORT.md`).
- Review branches: [Backend](https://github.com/ShiroSs00/CASMS_Backend/tree/codex/wf-simplify), [Frontend](https://github.com/ShiroSs00/CASMS_Frontend/tree/codex/wf-simplify). No PR has been created. No main merge or production deployment. The branches are preserved integration checkpoints pending database/live gates.
- WF-S09: **NOT ACCEPTED / DO NOT START** until mandatory database/live acceptance and repository integration gates are satisfied. Source reconciliation alone is not final integration acceptance.
