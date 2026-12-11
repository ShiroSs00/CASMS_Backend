# WF-SIMPLIFY reconciled backend contract — WF-S08-R01

## Baseline and compatibility

Integrated checkpoint 9d00376e with main 712fda8acc0040c0af59c1ddc4d3729bdbe88303. This manifest replaces the checkpoint-only contract. API paths are beneath the configured /api context. No extra HR or OPS staffing approval is introduced. PostgreSQL runtime and Live gates remain pending; source/regression status is recorded in WF_S08_R01_INTEGRATION_ACCEPTANCE_REPORT.md.

## Requirement lifecycle and save intent

Technical statuses: ACTIVE (new confirmed configuration), APPROVED (historical compatibility), DRAFT, ESTIMATE, RETIRED. Never migrate APPROVED to ACTIVE and never auto-promote ESTIMATE. Display state is date-aware: DRAFT, ESTIMATE, SCHEDULED, EFFECTIVE, EXPIRED, RETIRED, UNVERIFIED, UNKNOWN. End date is exclusive; dates use Asia/Ho_Chi_Minh. ACTIVE without real activation provenance is UNVERIFIED and cannot prove historical effectiveness.

GET /workforce-requirements and GET /workforce-requirements/{id}: existing OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER read policy unchanged.
POST /workforce-requirements and PUT /workforce-requirements/{id}: OPERATIONS_MANAGER. Request keeps existing fields and optional enum intent:
```json
{"requirementCode":"WF-02","shipId":"<uuid>","shipTypeId":null,"trafficScope":"DOMESTIC","maxServicePassengers":300,"minCrew":20,"minHousekeeping":10,"minimumRoleCounts":{"CAPTAIN":1,"DECK_RATING":19},"credentialRequirements":{},"evidence":"Vessel safe-manning reference","effectiveFrom":"2036-01-01","effectiveTo":"2036-06-01","expectedRevision":2,"intent":"SAVE_AND_APPLY"}
```
SAVE_DRAFT always keeps DRAFT even if complete. SAVE_AND_APPLY stores and validates through the single canonical activation method in the same transaction; failure rolls back the insert/update, not a leftover draft. Existing update validation/concurrency is preserved; SAVE_AND_APPLY update requires expectedRevision. Missing/null intent retains main compatibility: valid configuration becomes ACTIVE, incomplete activation conditions remain DRAFT, overlap rejects. Actual authenticated principal is required for activation; no fabricated approval fields. All catalog writes take the same table lock before row locks to serialize concurrent overlapping activation.

POST /{id}/approve remains a role-protected adapter using the same canonical activation path and expectedRevision. It returns ACTIVE for newly activated records; approvedBy/approvedAt are not filled to imitate approval. Real activatedBy/activatedAt and audit_log WORKFORCE_REQUIREMENT_APPLIED are recorded in the transaction. Existing proven ACTIVE/APPROVED is an idempotent read after revision check. An unverified ACTIVE may be explicitly reconfirmed with real present actor/time; this does not prove prior historical existence.

Response retains all existing catalog fields and adds predecessorId, businessVersion, effectiveStatus, activatedBy, activatedAt. revision is optimistic concurrency, not business version. canEdit only allows draft/reference editing. canApprove denotes ability to confirm an eligible draft/reference/unverified ACTIVE, additionally constrained by role. operationalReady on the catalog means currently EFFECTIVE; voyage resolution independently checks the full voyage. approvedBy/approvedAt remain historical only.

POST /{id}/successors (OPERATIONS_MANAGER): same request, expectedRevision refers to source. ACTIVE/APPROVED source is copied into a new ID/code, predecessorId source, businessVersion source+1. All confirmed versions are immutable; no direct ACTIVE edits, automatic retirement, interval truncation or snapshot overwrite. Source revision must match. Successor activation uses exactly the same overlap gate. An open-ended predecessor cannot be overlapped; interval-closure policy is not invented. POST /{id}/retire unchanged, including ACTIVE availability.

Errors preserved: WORKFORCE_REQUIREMENT_REVISION_STALE, IMMUTABLE, SCOPE_OVERLAP, EVIDENCE_REQUIRED, TARGET_REQUIRED, DATES_INVALID, NUMBERS_INVALID, ROLES_REQUIRED, SHIP_NOT_FOUND, SHIP_TYPE_NOT_FOUND, DUPLICATE, RETIRED, SUCCESSOR_SOURCE_INVALID. No raw-code UI fallback.

## One effective resolver

Canonical resolveEffectiveRequirement() / resolveEffectiveRequirementForCruise() support ACTIVE with real provenance and historical APPROVED. resolveApprovedRequirementForCruise() remains only a backward-compatible alias. ESTIMATE/DRAFT never satisfy operational resolution. Priority is ship-specific, then type; exact traffic scope then ALL; full departure-to-return effective window; maxSellablePassengers sufficient; tightest capacity; exactly one match. An inadequate ship-specific tier does not fall back to type to manufacture readiness.

Diagnostic codes: WORKFORCE_REQUIREMENT_MISSING, AMBIGUOUS, CAPACITY_INSUFFICIENT, NOT_YET_EFFECTIVE, EXPIRED, WINDOW_NOT_COVERED, SCOPE_MISMATCH, ESTIMATE_ONLY, PROVENANCE_REQUIRED. Diagnostics can be shown during preparation but are NOT all preparation blockers. Only ambiguity blocks that stage by itself. Historical resolver requires activatedBy + activatedAt <= as-of for ACTIVE, approvedAt <= as-of for APPROVED; no timestamp inference/backfill. New dossier evidence includes businessVersion/predecessorId. Old snapshot comparisons omit only missing additive lineage keys, not actual changed ID/revision.

## Preparation versus final operational readiness

preparationBlockers(): used by initial StaffingWorkflowService.submit(), draft pre-dispatch workforce summary and passenger-scale reevaluation. Checks required managers (when requested), selected supplier/package/contract/scope validity, ambiguous effective requirements and stale assignment windows. It does not require an effective requirement, complete crew/housekeeping coverage or verified departure safety handover upfront. Planning-estimate packages remain planning-only.

readinessBlockers(): final submission, whole-plan approval, ready, open sale/departure consumers retain their existing stage transitions and additionally validate effective requirement, package headcount/required roles, captain uniqueness, supplier eligibility, real verified safety evidence and internal coverage. New V3 voyages cannot use one legacy credential as a substitute. Until an explicit alternative safe-manning policy is supplied, missing effective requirement blocks final gates. Existing pre-V55 approved published/completed dossier exemption remains unchanged; no new historical-data promotion.

WorkforceSummary keeps stage-selected blockers and adds readinessStage='PREPARATION'|'OPERATIONAL'. Before dispatch on a draft cruise: PREPARATION. After dispatch/other statuses: OPERATIONAL. Requirement option diagnostics are informational; the client must use the server summary blockers for the stage action, not merge all option diagnostics into a preparation blocker.

## Supplier packages and internal demand

Commercial TeamView members=[] and actualRosterCount=0 are intentional; plannedHeadcount, roleCounts, package/contract eligibility, quota/shared capacity, pricing units and cost snapshots remain canonical. replaceMembers returns 410 WORKFORCE_EXTERNAL_ROSTER_RETIRED. Empty members never means zero commercial capacity. Historical member/credential queries remain available for actual historical evidence. Supplier captain/deck/housekeeping/guide ownership is unchanged.

Internal HR demand remains one canonical projection from IN_HOUSE service windows (requires_staff=true) and independent internal-guidance tasks. OUTSOURCED, including DRAFT, does not become internal demand; missing suppliers stay supply issues. Current coverage requires active employee/user, correct role/qualification and no overlapping duties. Legacy raw work-window views are not rewritten. calculateSeparated is retained from main as a compatible utility; production uses the existing projection and peak calculator where already canonical, not a duplicate engine.

## HR assignment and one final approval

GET /staff/internal-work-inbox: HR_MANAGER + CRUISE_STAFF_ASSIGN, enabled/unlocked. GET /cruise/{id}/staff/work-plan: existing read/assign permissions. WorkPlan={windows:[{windowId,resourceId,definitionId,kind,name,startsAt,endsAt,userIds,requiredStaffCount,staff,operationalWindow}],serviceAssignments,allowedActions}. ASSIGN_INTERNAL_STAFF only when editable. Existing singular/plural read aliases remain.

GET /cruise/{id}/staff/candidates?kind=SERVICE|ONBOARD|SHORE&resourceId=<uuid>&windowId=<optional uuid>: existing HR permission. windowId restricts service availability to the actual window. Existing enrollment /cruise/{id}/staff keeps active employee/role checks. V3 enrollment roles limited to internal ONBOARD_STAFF/TOUR_COORDINATOR/PORT_COORDINATOR.
PUT /cruise/{id}/staff/{userId}/operational-windows/{windowId}: HR_MANAGER + CRUISE_STAFF_ASSIGN, no body, 204, exact service window assignment. Existing activity/service mutations retained. V3 stage is SHIP_REVIEWED + Cruise DRAFT + plan absent/DRAFT/WITHDRAWN/REVISION_REQUESTED; frozen after submission. Legacy HR-before-ship remains SENT_TO_HR. [start,end) same/cross-trip conflicts retained, including independent guidance; sequential service windows may reuse onboard staff. Candidate/mutation/readiness use compatible eligibility. Errors: CRUISE_STAFFING_NOT_WITH_HR, STAFF_INTERNAL_TASK_REQUIRED, STAFF_INTERNAL_ASSIGNMENT_INCOMPLETE, STAFF_WORK_TIME_CONFLICT plus existing eligibility/qualification errors.

confirmForPlanSubmission() and approveForPlanReview() stay inside whole-plan transactions. Mandatory service or linked request absence fails closed for unified dossiers. Return/resubmit retains assignments and existing fingerprint/revision policy. APPROVED, SET_READY and OPEN_FOR_SALE remain distinct. Legacy HR states stay readable, with no new separate approval CTA.

## Migration inventory

Keep remote native V69 / legacy V219 lifecycle scripts unchanged (checksums 592760727 / -667972442). Keep checkpoint V70/V220 predecessor/version/internal-window views unchanged. Add V71/V221 activated_by/activated_at only, no synthetic backfill. Every old lock including ECO-R2 V68/V218 unchanged. Apply only the configured migration track to an isolated database, validate before deployment. No repair or production database execution authorized by this change.
