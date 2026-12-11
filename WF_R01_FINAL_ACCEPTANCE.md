# WF-R01 — Final acceptance

Date: 2026-12-11 (Asia/Saigon).

**Publication: pushed to `codex/wf-r01-residual-contract-alignment` in both repositories after explicit user authorization. No main merge or deployment.**

**Verdict: IMPLEMENTED — LIVE ACCEPTANCE PENDING.** Residual patches are now integrated locally with explicit user authorization, preserving the latest BE ownership model. PostgreSQL migration history, fresh/upgrade execution, R01-02 policy evidence and live cross-role acceptance remain pending. MF2/MF3 are **not declared PASS**.

## R01-00 — Baseline and Git safety

| Repository | Initial shared checkout HEAD | Initial fetched main | Final verified source baseline |
|---|---|---|---|
| BE | `91cbb3af51d42e7b15f4f7d4e56bd9caf05484cf` | `fefe56669e12544a26552b40fc946f4ade62c30e` | `9ab306be701ca097c5675a970484216765778f95` |
| FE | `dc26dab7c7a129e0bbd5de33e5708587eb595528` | `4dc019d564556cd7091d4dadd8f2a7549f61e970` | `4dc019d564556cd7091d4dadd8f2a7549f61e970` |

Final BE checkout HEAD: `9ab306be701ca097c5675a970484216765778f95` on `main`, with the 8-file WF-R01 patch uncommitted. Final FE checkout HEAD: `f680abdf69c7ec153e7608997f9db347e9f01326` on existing branch `feat/mf3-fe-01-v3-cabin-selection`; this is a local merge commit retaining both the 3 original local commits and `origin/main`. WF-R01 and restored working changes remain unstaged/uncommitted. No new worktree or branch was created. Patch artifacts remain available against the declared source baselines. BE initially lagged main by 91 commits; FE diverged by 3 local commits versus 134 remote commits. Both checkouts had substantial pre-existing changes. The tracked BE changes did not overlap the initial main delta; FE had extensive tracked and untracked overlap. Existing worktrees were inventoried; none was created, removed or pruned. Existing worktree registrations and dirty files were preserved. No reset, clean, push, PR merge, deployment or database reset was performed in the shared repositories. After user authorization, a deliberate FE safety stash and a local integration merge commit were created; details below. Maven clean was confined to generated build output in the exported source snapshot.

Automatic approval review rejected `git merge --ff-only origin/main` for BE because the request prohibits automatic merges without permission for this run. The user subsequently explicitly approved “Cho phép tích hợp local; không push/deploy”. BE was then fast-forwarded, FE integrated on its existing branch, and both patches applied. The earlier rejection is resolved by that authorization; it is no longer a blocker.

During final fetch BE main advanced to `9ab306be` through `137bf7e3`, `0afdb1e2` and merge `9ab306be`. All overlapping work was re-evaluated. Superseded captain, scope, archival coordinator and DTO changes were dropped. Final BE tests were rerun on the new baseline with only the remaining deltas.

### Migration safety

Compared `92df9b71` with `fefe5666`: native V65 and legacy V215 were renamed from `repair_historical_trip_enums_and_stop_evidence` to `supplier_personnel_ownership_integrity`, and their content/checksums changed. The final main additionally contains V66/V216 historical read repair and V67/V217 ownership guards. Forward versions do not, by themselves, resolve an already-applied V65/V215 checksum mismatch.

No migration, checksum-lock entry, Flyway repair, schema-history record or historical business data was changed by this patch. The static checksum lock tests pass for the current committed migration files; that is **not** proof of compatibility with an existing database. `CASMS_TEST_POSTGRES_URL` was unset, Docker's Linux engine was unavailable and local PostgreSQL ports 5432/5433 were not listening. No authenticated database connection was established. Final read-only checks outside the sandbox confirmed Docker engine unavailable and local ports 5432/5433/8080/8081/5174 not listening; `.env.local`, `.env.clean` and `.env.demo` point to local PostgreSQL, also unreachable. No secrets were included in evidence. Fresh installation, old-V65 upgrade and new-V65 upgrade paths remain **NOT RUN**. Obtain read-only `flyway_schema_history` evidence (version, script, description, checksum, success) before choosing the forward/reconciliation path; never repair automatically.

## R01-01 — Employee eligibility

**IMPLEMENTED IN PATCH; service tests PASS.** `staffOptions()` already filtered ACTIVE Employee on main. Kept that filter. Mutation now requires ACTIVE Employee for every allowed internal assignment role, including coordinators and managers; coordinator duties require the same ONBOARD_STAFF account eligibility exposed by company options. Closed cruises and HR stages outside SENT_TO_HR no longer return assignable users. Manager/company options exclude current-cruise role combinations that the corresponding mutation would reject. Existing user/cruise locks, duplicate checks, role checks, stage checks, half-open schedule checks and no-op retries remain in use. No account role or permission was granted.

## R01-02 — Operating-window workforce needs

**PARTIAL — policy evidence still required; existing behavior preserved.** Verified `requiredStaffCount >= 1` in service validation and DB constraint; no change. It denotes execution staffing, not necessarily additional internal staff. Sources are selected per ServiceSchedule, and operational windows are independently represented. Fulfillment modes SERVICE_ONLY/MENU_ONLY/HYBRID describe service/product delivery; a verified personnel-responsibility rule for every supported service/window combination was not available.

`readServiceNeeds()` still exempts a service when any matching source is CONFIRMED and suppresses uncovered-window checks for that service. It is unsafe to redefine this as mixed workforce without the missing contract. Cases A–G were inspected in source but were **not executed against PostgreSQL/live data**. Required external decision/evidence: whether each confirmed commercial source assumes all execution windows of the service, which fulfillment modes include personnel, and how remaining internal support is represented. No service-wide zero-count behavior was silently changed and no mixed-workforce schema was invented.

## R01-03 — Supplier personnel ownership

**VERIFIED — NO ADDITIONAL BE OWNERSHIP REWRITE REQUIRED on 9ab306be.** Latest main supplies standalone captain guards, HOUSEKEEPING captain rejection, ownership DB guards and archived-only internal captain fallback. Latest TourGroup separates supplier guide members from internal coordinators and keeps legacy guide_id archival. Earlier local implementations of these fixes were removed in favor of upstream. FE excludes standalone CAPTAIN from new individual selection while preserving historical duty decoding and recovery. No historical assignment, salary, supplier price or system role was rewritten.

## R01-04 — Tour groups and coordinators

**IMPLEMENTED RESIDUAL CONFIRMATION FIX; upstream coordinator/scope changes preserved.** Latest main already has separate `coordinatorOptions()` / `assignCoordinator()`, canonical coordinator schedule checks, supplier guide fields and ACTIVITY_SERVICE_MANAGER scope. These are kept.

Latest `confirm()` still accepted the mere presence of a supplier or archival guide_id. The residual patch allows the existing internal-coordinator route, or verifies actual CONFIRMED excursion supply with the same cruise, supplier, occurrence interval, live contract/supplier and cost-snapshot predicates used by commercial supply policy. Supplier identity alone and legacy guide_id alone no longer bypass the gate. No new mandatory internal coordinator is imposed. Supplier-only confirmation with valid source is covered by a service test.

## R01-05 — Mutation integrity

**IMPLEMENTED fingerprint and FE recovery deltas; database concurrency acceptance pending.** Fingerprint now includes service-level sources without service_schedule_id, confirmation status, revision, supplier/offering, interval and fulfillment mode; active operational windows and staffing requirements; and service default staffing requirements. Existing revision/workflow mechanisms are retained. Area/POS inputs remain covered by their existing fingerprint components.

Supplier-team recovery from PR #137 remains intact: scoped persistence, canonical assignment IDs, team revision comparison and no immediate resend. Company staff/manager controls previously cleared uncertainty without verified readback. They now persist intent by actor/cruise, survive remount/reload, block further mutations, read the canonical summary and unlock only when the requested people/roles or removal match. A Playwright lost-response test verifies one mutation request and no resend, including reload and mismatching readback.

Cruise/user locks, DRAFT assignment reuse, team revision, deterministic capacity locks and DB uniqueness already exist. No idempotency table was added. Simultaneous requests, cancellation-versus-assignment, CONFIRMED retry and overlapping-cruise transactions were **not run against PostgreSQL**; no concurrency PASS is claimed.

## R01-06 — FE contract alignment

**IMPLEMENTED IN PATCH; targeted checks PASS.** CRM keeps BE-provided allowedRoles and canonical summary; new standalone captain choices are hidden; TOUR_COORDINATOR has a proper display label. HR already reads options and service needs from BE; no client-side Employee inference or readiness gate was introduced. ASM/Ship Manager consumers of supply/placement were inspected and existing contract consumers preserved. No app-wide redesign, ship model, cabin count, physical equipment or unrelated booking module was changed.

## R01-07 — Tour group and onboard web

**IMPLEMENTED IN PATCH; fixture desktop/mobile web checks PASS.** FE reads internalCoordinatorUserId/internalCoordinatorName separately from supplier guide and archival guide fields. Canonical coordinator ID does not fall back to archival guide_id. Historical fields remain decoded/readable. API now uses GET coordinator-options and PATCH coordinator with `{ coordinatorUserId }`, verified against **9ab306be**; old BE accepted `{ guideId }` and the latest still accepts it as a fallback. CRUD uses `internalCoordinatorUserId`, as verified in TourGroupRequest.

Removed the conflicting start-time guideId requirement while retaining status, roster, timing and passenger checks. Group progress no longer asserts a missing internal guide blocks supplier-only confirmation. UI distinguishes coordinator, supplier guide reference and current supply confirmation. No Mobile App source was changed.

## R01-08 — OPS, Finance and cross-role regression

**PARTIAL — isolated regression only.** Relevant staffing transition, permissions, economics/supplier and Ship Manager tests pass. Current atomic approval/state machine was not replaced. No financial calculation, price, tax, insurance, payment or historical cruise data was edited. Live CRM → ASM → Ship Manager → HR → Planner → OPS → open sale → WebBooking was **NOT RUN**. No real payment was attempted. Fresh DB/runtime access and safe fixture authorization are required for final acceptance.

## Contract delta

- Additive `TourGroupResponse.supplierCoverageConfirmed: Boolean`: current canonical CONFIRMED supply validity, separate from upstream `supplierGuideConfirmed`, which records the guide confirmation tuple. No schema migration is required for this computed field.
- Existing coordinator endpoints/DTOs are consumed as implemented by final main; no endpoint or permission is renamed in BE.
- All internal staffing mutation roles now enforce the same ACTIVE Employee policy as options.
- Tour confirmation rejects supplier identity/archival-guide-only bypass; existing valid internal-coordinator and supplier-source routes remain.
- Fingerprint invalidates previously checked plans when the newly included business inputs change; approved workflow states are not automatically reassigned by this patch.

## Exact changed files

The following paths are relative to each repository and are contained in the exported patches and **applied to the shared checkouts**.

### BACKEND

- `src/main/java/com/casms/activity/dto/response/TourGroupResponse.java`
- `src/main/java/com/casms/activity/service/TourGroupService.java`
- `src/main/java/com/casms/ship/service/CruiseStaffService.java`
- `src/main/java/com/casms/ship/service/CruiseSupplierWorkforceService.java`
- `src/main/java/com/casms/ship/service/ItineraryProgramPolicy.java`
- `src/main/java/com/casms/staffing/StaffingWorkflowService.java`
- `src/test/java/com/casms/activity/service/TourGroupServiceTest.java`
- `src/test/java/com/casms/ship/service/CruiseStaffServiceTest.java`

### FRONTEND

- `CASMS_WebAdmin/playwright/wf-r01-browser.mjs`
- `CASMS_WebAdmin/src/features/cruises/components/CrmAssignedManagers.tsx`
- `CASMS_WebAdmin/src/features/cruises/components/CrmWorkforceTeamPicker.tsx`
- `CASMS_WebAdmin/src/features/cruises/model/operations-workflow.ts`
- `CASMS_WebAdmin/src/features/cruises/model/workforce-pending.ts`
- `CASMS_WebAdmin/src/features/tour-groups/api/tour-group-api.ts`
- `CASMS_WebAdmin/src/features/tour-groups/components/ExcursionTourGroupsPanel.tsx`
- `CASMS_WebAdmin/src/features/tour-groups/components/GroupControls.tsx`
- `CASMS_WebAdmin/src/features/tour-groups/components/GroupForm.tsx`
- `CASMS_WebAdmin/src/features/tour-groups/model/tour-group.ts`
- `CASMS_WebAdmin/src/features/tour-groups/pages/TourGroupPages.tsx`
- `CASMS_WebAdmin/src/shared/lib/workforce-roles.ts`
- `CASMS_WebAdmin/tests/helpers/r01-harness.html`
- `CASMS_WebAdmin/tests/helpers/r01-harness.tsx`
- `CASMS_WebAdmin/tests/wf-r01-contract.test.mjs`

## Backend checks

- Final latest-main service/unit suite: **60 tests, 0 failures, 0 errors, 0 skipped**. Classes: CruiseStaffServiceTest, TourGroupServiceTest, StaffingWorkflowServiceTest, MigrationChecksumLockTest, ItineraryProgramPolicyTest, V55WorkforceMenuPosUnitTest.
- Command: `mvn -o clean -Pjunit -DargLine=-javaagent:<host-byte-buddy-agent.jar> -Dtest=<classes-above> test`.
- Mockito dynamic attachment was blocked by the sandbox; preloading the existing Byte Buddy agent resolved it without changing product dependencies.
- Maven package: **PASS**, both in the source snapshot and the integrated BE checkout (`WF_R01_LOCAL_BE_BUILD.log`). The 60-test suite was also rerun successfully on the integrated checkout (`WF_R01_LOCAL_BE_TEST.log`).
- PostgreSQL integration, fresh/upgrade migration and real concurrent transaction tests: **NOT RUN**.

## Frontend checks

- Production `npm run build` (includes `tsc -b`): **PASS** in the validated WF-R01 snapshot. Integrated WebAdmin and WebBooking builds also **PASS**; evidence is recorded below. Existing large-chunk warnings remain.
- Targeted ESLint on changed product consumers: **PASS**, no suppressions added.
- Node contract/economics/ship regression: **32 PASS, 0 FAIL**, rerun on integrated source. Additional booking-agent, booking-contract and D06 commercial regression: **36 PASS, 0 FAIL**, without assertion changes.
- Playwright localhost fixtures: **3 PASS**, including 1440px, 390px and lost-response/reload recovery. These are fixture tests, not deployed E2E.
- Mobile-web screenshot inspected; no horizontal overflow in the tested fixture. No claim of full-app accessibility or all-route visual acceptance.
- No new product dependency was installed; existing host node_modules and browser binaries were reused/copied for isolated validation.

## Artifacts and reviewable integration

- BE source snapshot: `C:\Users\USER\.codex\visualizations\2026\12\11\01a26297-2758-7362-9b1b-fbef34b53e81\wf-r01-backend-main`.
- FE source snapshot: `C:\Users\USER\.codex\visualizations\2026\12\11\01a26297-2758-7362-9b1b-fbef34b53e81\wf-r01-frontend-main`.
- BE patch: `C:\Users\USER\.codex\visualizations\2026\12\11\01a26297-2758-7362-9b1b-fbef34b53e81\WF_R01_BACKEND.patch`.
- FE patch: `C:\Users\USER\.codex\visualizations\2026\12\11\01a26297-2758-7362-9b1b-fbef34b53e81\WF_R01_FRONTEND.patch`.
- Patch manifest: `C:\Users\USER\.codex\visualizations\2026\12\11\01a26297-2758-7362-9b1b-fbef34b53e81\WF_R01_manifest.json`.
- Both patches are checked with `git apply --check --whitespace=error` against exported files from the declared final baselines. After user authorization they were applied locally; every WF-R01 file matches the tested snapshot after line-ending normalization.
- Evidence logs remain in the snapshot directories: tests-r01-final.log, build-r01.log, regression-r01.log, lint-r01.log, playwright-r01.log; WebAdmin includes r01-1440.png and r01-390.png.

## Exact remaining blockers

1. Local integration is complete and authorization is recorded. No push/deployment is authorized. The retained safety stash/ZIP must not be dropped until the user is satisfied with reconciliation.
2. Authenticated migration history is missing; old versus rewritten V65/V215 application must be determined before any migration preservation/forward strategy.
3. Service/personnel responsibility across operational windows (R01-02) needs authoritative contract evidence before changing the service-wide staffing exemption.
4. PostgreSQL test endpoint and running test applications are needed for fresh/upgrade, concurrency and complete cross-role/open-sale/WebBooking regression. Build/fixtures cannot substitute for this evidence.

No full MF2/MF3, production migration or live deployment acceptance is claimed.

## Authorized local integration and preservation evidence

The user explicitly approved local integration and prohibited push/deploy. BE fast-forwarded to 9ab306be; the 3 pre-existing dirty tracked BE files were verified SHA256-identical afterward. FE retained its existing branch and original local commit ancestry; merge commit f680abdf also contains remote main. Six committed-source conflicts were reconciled to current canonical contracts (insurance catalogue/plan pricing and recovery, CRM scoped locks, nullable placement and source handling, employee scope/recovery, and current API permissions). No local-only permission entries were missing from main; no RBAC was expanded. See `WF_R01_FE_MERGE_RESOLUTIONS.json`.

Before FE integration, all **2,372** tracked-dirty/untracked files were saved byte-for-byte in `WF_R01_FE_PREINTEGRATION.zip` (139.6 MB), with SHA256 manifest `WF_R01_FE_PREINTEGRATION.json`. The original 38 tracked dirty files and all 2,334 untracked files are additionally retained in Git safety stash **`1c067f675760075da39ce470666031ffd7cd4dce`**. It was applied, **not dropped**. No original untracked path is missing. For 683 restored untracked files, original line endings were restored from the ZIP; no non-EOL differences existed among those still untracked. Sixteen previously untracked paths are now tracked upstream; their original bytes remain in the ZIP/stash while the working copy uses current upstream content.

Stash application produced 22 conflicts. Current main's quote/room classification, durable recovery, payment hold/outstanding guards, contract-review guards, currencies and bundle cost distinctions were retained; non-conflicting user edits were kept, and the user's SourcePicker search-layout condition was explicitly preserved. The active working versions of conflicting hunks can therefore differ from the original files; the originals are recoverable exactly, not discarded. Resolution records are in `WF_R01_FE_DIRTY_RESOLUTIONS.json` and the full original diff is `WF_R01_FE_PREINTEGRATION.diff`.

Dependent compatibility repairs restored the employee exports required by main, removed an obsolete booking-recovery call now handled by canonical recoverQuotedBooking verification, deduplicated an identical employee error key, and restored the retained user cabin-only adapter declarations/price helper. Current canonical VND and quote validation remains enforced. No tests were weakened. These integration repairs were necessary to combine the user's pending work with latest main; they are distinct from the WF-R01 patch.

### Exact FE working-copy stash reconciliation paths

- `CASMS_WebAdmin/src/domain/cruise-package/purchase-contract.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/api/booking-quote-api.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/api/quote-contract.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/api/real-booking-api.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/components/BookingShipModel.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/components/LiveBookingFields.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/components/PaymentLedger.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/model/booking-agent.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/model/booking-mutation.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/pages/BookingSaleCruises.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/booking/pages/RealBookingCreatePage.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/suppliers/operations/components/SupplierOfferingsPanel.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebAdmin/src/features/trip-planning/components/SourcePicker.tsx` — user search-layout condition
- `CASMS_WebBooking/src/features/booking/api/booking-quote-api.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/api/quote-contract.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/api/real-booking-api.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/components/BookingPaymentActionCard.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/components/BookingReviewStep.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/components/CruisePackageCabinSelection.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/components/LiveCruiseCatalog.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/model/booking-mutation.ts` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP
- `CASMS_WebBooking/src/features/booking/pages/RealBookingCreatePage.tsx` — upstream contract and safety guards; user nonconflicting hunks retained; exact original in stash+ZIP

### Exact additional compatibility repair paths

- `CASMS_WebAdmin/src/features/employees/employee-model.ts`
- `CASMS_WebAdmin/src/shared/api/business-errors.ts`
- `CASMS_WebAdmin/src/features/booking/api/real-booking-api.ts`
- `CASMS_WebAdmin/src/features/booking/components/BookingShipModel.tsx`
- `CASMS_WebAdmin/src/features/booking/components/LiveBookingFields.tsx`
- `CASMS_WebAdmin/src/features/booking/pages/RealBookingCreatePage.tsx`

### Integrated-checkout validation

- BE: 60 tests PASS; Maven package PASS.
- FE: 32 WF-R01/economics/ship tests PASS; 36 booking/contract/commercial tests PASS; targeted WF-R01 ESLint PASS. No assertion was changed to force the booking regression green; integration compatibility errors were fixed in source.
- WebBooking production build PASS.
- WebAdmin final production build **PASS** (`WF_R01_LOCAL_ADMIN_BUILD.log`, includes TypeScript build). Both integrated web apps build successfully; existing large-chunk warnings remain.
- Playwright on integrated checkout: 3 PASS (1440px, 390px, lost-response/reload recovery).
- No unmerged files; index restored to the original unstaged state. WF-R01 changes remain available for review without creating a task-specific commit.

The local integration permission blocker is resolved. Migration history, R01-02 contract evidence and live PostgreSQL/cross-role acceptance remain pending; no full MF2/MF3 PASS is claimed.

Final delivery: local integration complete; no unmerged/staged files, no push or deployment. Keep safety stash `1c067f675760075da39ce470666031ffd7cd4dce` and ZIP until original-work reconciliation is accepted.

## User-authorized publication — 2026-12-11

After local acceptance the user explicitly requested “push len di”. This authorizes publication of code, not deployment or merging to main. Both repositories now use branch `codex/wf-r01-residual-contract-alignment` for reviewable publication.

- BE source commit: `99eee9144931db57ab9b4b519616c68c05b4f495` (8 WF-R01 source/test files).
- FE source commit: `52e63b6c9b005809de8b717ef1319b2de5c692f0` (15 WF-R01 files plus employee-model exports and duplicate-error-key compatibility fixes required by the local integration merge).
- The original unrelated BE documentation/seed changes and six remaining FE booking/layout working changes were excluded from these commits and remain local.
- The exact committed FE source was exported independently of the dirty checkout; 68 targeted tests PASS. Production build **PASS** on that exact committed source (`wf-r01-frontend-main/CASMS_WebAdmin/push-build-r01.log`).
- Safety stash `1c067f675760075da39ce470666031ffd7cd4dce` remains retained.
- Publication does not change the acceptance limits: PostgreSQL migration history, fresh/upgrade, database concurrency, R01-02 contract evidence and live MF2/MF3 remain pending. No deployment or main merge is authorized or performed.

Remote code publication succeeded for both repositories. Backend includes this acceptance report in a follow-up documentation commit. Main and deployment remain unchanged; the earlier no-push statements describe the preceding local-only stage and are superseded by the user-authorized publication record above.
