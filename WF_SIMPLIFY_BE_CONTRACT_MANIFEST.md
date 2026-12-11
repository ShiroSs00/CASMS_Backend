# WF-SIMPLIFY backend contract manifest

Checkpoint source contract validated against the starting baseline; NOT an integration freeze against latest main. Latest backend main 712fda8a introduces conflicting ACTIVE lifecycle and auto-activation semantics. Reconcile before FE integration/deployment. PostgreSQL execution and live acceptance remain pending (no running PostgreSQL or Docker engine found). API paths below are under the configured /api context.

## Requirement catalog (all workflow versions)

GET /workforce-requirements?shipId=&shipTypeId=&status= and GET /workforce-requirements/{id}: existing read roles OPERATIONS_MANAGER, CRUISE_MANAGER, SHIP_MANAGER, FINANCE_OFFICER.
POST /workforce-requirements; PUT /workforce-requirements/{id}; POST /workforce-requirements/{id}/successors: OPERATIONS_MANAGER. Existing role policy is preserved; no new permission granted.

Request example:
```json
{"requirementCode":"WF-NEW-02","shipId":"<uuid>","shipTypeId":null,"trafficScope":"DOMESTIC","maxServicePassengers":300,"minCrew":20,"minHousekeeping":10,"minimumRoleCounts":{"CAPTAIN":1,"DECK_RATING":19},"credentialRequirements":{},"evidence":"Approved vessel evidence reference","effectiveFrom":"2036-06-01","effectiveTo":"2036-12-01","expectedRevision":2,"intent":"SAVE_AND_APPLY"}
```
Omitted/null intent retains SAVE_DRAFT behavior. SAVE_AND_APPLY persists and activates in the same Spring transaction; a thrown validation exception rolls back the insert/update. Canonical readback is returned after activation, including approvedBy/approvedAt and incremented revision. Do not compose two requests in the client. Updates using SAVE_AND_APPLY require expectedRevision. Successor expectedRevision is the source revision; source must be APPROVED. The successor needs a distinct code compatible with existing code/revision uniqueness. It receives a new ID and businessVersion=source+1. Its predecessorId is persisted. The predecessor interval and approval evidence are unchanged; overlapping activation is rejected, including an open-ended predecessor. No implicit retire/cutoff policy.

Existing POST /{id}/approve accepts optional {expectedRevision}; remains a compatibility adapter through the exact common activation method. POST /{id}/retire remains available. Activation is serialized before catalog writes to close concurrent overlap races.

Response example (existing fields retained):
```json
{"requirementId":"<uuid>","requirementCode":"WF-NEW-02","revision":2,"shipId":"<uuid>","shipTypeId":null,"trafficScope":"DOMESTIC","maxServicePassengers":300,"minCrew":20,"minHousekeeping":10,"minimumRoleCounts":{"CAPTAIN":1,"DECK_RATING":19},"credentialRequirements":{},"evidence":"Approved vessel evidence reference","effectiveFrom":"2036-06-01","effectiveTo":"2036-12-01","status":"APPROVED","approvedBy":"<uuid>","approvedAt":"<instant>","planningReady":false,"operationalReady":false,"dataOrigin":"OPERATIONAL","canEdit":false,"canApprove":false,"blockers":[],"predecessorId":"<uuid>","businessVersion":2,"effectiveStatus":"SCHEDULED"}
```
Effective statuses: ESTIMATE, DRAFT, SCHEDULED, EFFECTIVE, EXPIRED, RETIRED, UNKNOWN. Today uses Asia/Ho_Chi_Minh; effectiveTo is exclusive. Database enums unchanged. Catalog operationalReady means currently effective; cruise resolution independently requires the entire voyage interval. canEdit/canApprove are business capabilities, additionally restricted by role in the client/server.

Errors retained: WORKFORCE_REQUIREMENT_REVISION_STALE, IMMUTABLE, SCOPE_OVERLAP, EVIDENCE_REQUIRED, TARGET_REQUIRED, DATES_INVALID, NUMBERS_INVALID, ROLES_REQUIRED, SHIP_NOT_FOUND, SHIP_TYPE_NOT_FOUND, ALREADY_APPROVED, RETIRED, DUPLICATE (each with WORKFORCE_REQUIREMENT_ prefix). Added WORKFORCE_REQUIREMENT_SUCCESSOR_SOURCE_INVALID. Intent enum rejects unsupported values via request decoding.

## Automatic resolution

Existing options/summary/readiness endpoints retain their shapes. The canonical resolver selects approved records covering departure through return, matching scope and ship/type; ship-specific → type, exact scope → ALL, sufficient maxSellablePassengers → tightest capacity → unique candidate. An insufficient ship tier does not silently fall back to type. Additive blocker codes: WORKFORCE_REQUIREMENT_CAPACITY_INSUFFICIENT, NOT_YET_EFFECTIVE, EXPIRED, WINDOW_NOT_COVERED, SCOPE_MISMATCH, ESTIMATE_ONLY. Existing MISSING and AMBIGUOUS remain. Planning estimates never satisfy operating safety.

## Internal HR work (V3)

GET /staff/internal-work-inbox: HR_MANAGER + CRUISE_STAFF_ASSIGN; enabled/unlocked account. Returns [{cruiseId,cruiseCode,cruiseName}] for SHIP_REVIEWED V3 cruises with actual internal work.
GET /cruise/{cruiseId}/staff/work-plan (plural alias retained): existing read/assign permission policy. Returns {windows:[{windowId,resourceId,definitionId,kind,name,startsAt,endsAt,userIds,requiredStaffCount,operationalWindow,staff:[{userId,fullName}]}],serviceAssignments:[...],allowedActions:["ASSIGN_INTERNAL_STAFF"]}. No action when frozen. V3 windows use canonical IN_HOUSE ownership and requires_staff; outsourced assignments including DRAFT and missing supplier sources do not become HR work. Existing internal-guidance responsible staff count once in coverage.
Existing GET /cruise/{id}/staff/candidates?kind=SERVICE|ONBOARD|SHORE&resourceId=<uuid>&windowId=<optional uuid> retains candidate status contract. Existing enrollment through /cruise/{id}/staff retains permission/role checks and active employee eligibility. V3 enrollment roles are limited to ONBOARD_STAFF/TOUR_COORDINATOR/PORT_COORDINATOR.
PUT /cruise/{id}/staff/{user}/operational-windows/{window}: HR_MANAGER + CRUISE_STAFF_ASSIGN, no body, 204; exact service operational-window assignment. Existing service/activity mutation paths remain.

V3 assignment stage: SHIP_REVIEWED, Cruise DRAFT, plan absent/DRAFT/WITHDRAWN/REVISION_REQUESTED. Frozen after submission and approval. Legacy HR-before-ship remains SENT_TO_HR. Mutations and candidates share the stage gate; wrong-stage code CRUISE_STAFFING_NOT_WITH_HR. STAFF_INTERNAL_TASK_REQUIRED rejects supplier/zero-demand resources. STAFF_INTERNAL_ASSIGNMENT_INCOMPLETE blocks plan confirmation/approval when internal windows are uncovered. Employee ACTIVE, User ACTIVE, correct role, qualification, non-admin and [start,end) conflicts remain enforced. HR has no supplier approval action.

## Whole-plan approval

Existing confirmForPlanSubmission and approveForPlanReview are retained. For unified dossiers missing required staffing service/request fails closed. Internal coverage and supplier/program readiness run before approval. Failure rolls back both plan and staffing. Return/resubmit retains assignments and existing fingerprint policy. APPROVED, SET_READY and OPEN_FOR_SALE remain separate.

## Migration

Additive native V70 / legacy V220: predecessor_id, business_version and read-only internal demand/coverage views. No existing migration edits, no repair, no historical reassignment or evidence backfill. Checksum lock appended only. Apply/validate on isolated PostgreSQL before main integration/deployment.

## Final remote reconciliation blocker

Backend origin/main advanced to `712fda8acc0040c0af59c1ddc4d3729bdbe88303`; frontend to `9c7cf810522dea21b35dd8510c0eb300b563f2e9`. Backend a86b097a adds ACTIVE status, auto-activates valid creates/updates, changes readiness, retires roster CRUD and owns V69/V219. This conflicts with the explicit SAVE_DRAFT / SAVE_AND_APPLY and approval-evidence requirements in this request. No blind merge performed. New unapplied checkpoint migrations were renumbered V70/V220; no applied migrations changed. The contract above describes this branch only.

ResolvedRequirement now adds nullable businessVersion/predecessorId. Old submitted snapshot shapes omit these additive keys during comparison so historical plans are not falsely stale; actual requirement ID/revision changes remain detectable.
