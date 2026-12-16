# CASMS P03.1 — Frontend Handoff (Authoritative Cruise Planning Studio Contract)

Supersedes `artifacts/P03/P03_FE_HANDOFF.md` for all breaking/residual updates listed in `P03_1_BREAKING_CHANGES.md`.

## 1. Tour Discovery (`FE-F01` / `R01`)
- Call `GET /api/cruises/{id}/stops/{stopId}/eligible-activities`.
- Each `EligibleActivityItem` returns:
  - `offeringId`, `offeringCode`, `offeringName`, `supplierId`
  - `placementId`, `destinationId`, `destinationPortId`, `candidateRateId`
  - `status` (`FEASIBLE` | `BLOCKED` | `UNKNOWN`), `requiredTourMinutes`
  - `earliestStartAt`, `latestStartAt`, `feasibleIntervalStart`, `feasibleIntervalEnd`, `slackMinutes`
  - `confirmedCapacity`, `issues[]`
- Pass `placementId` and `candidateRateId` directly to `POST /api/cruises/{id}/offerings` with `"coverageMode": "SCHEDULED_WINDOWS"` when the rate only covers scheduled supply days. Never compute tour eligibility locally on FE.

## 2. Itinerary Preview & Commit (`FE-F02` / `R02`)
- `POST /api/cruises/{id}/itinerary/preview` and `PUT /api/cruises/{id}/itinerary` share identical semantics:
  - `KEEP`: existing window validated against new stop times & CF-09 contract/rate.
  - `REMAP` (`remapOfferingWindowToStopId`): validates target stop `shoreAccessApplicable`, `TOUR_LOCATION_MISMATCH` (port match), and shore window boundaries without shifting `startsAt`/`endsAt`.
  - `REMOVE` (`removeOfferingWindowIds`): skips removed window from orphan/coverage blockers; emits `REMOVED_BY_REQUEST`.
  - Extending cruise `returnAt` does NOT produce false `RATE_OUT_OF_RANGE` on valid `SCHEDULED_WINDOWS` offerings.

## 3. Template Materialization (`FE-F03` / `R04`)
- Always pass `templateId` + `templateVersionId` from `GET /api/cruise-templates/{id}/versions`.
- Use `computedReturnAt` from `POST /api/cruise-templates/{id}/materialize-preview` as `returnAt` on `POST /api/cruises` (multi-stop templates require exact `returnAt == computedReturnAt`).

## 4. Windows, Offerings & Commercial Roles (`FE-F04` / `R09`)
- **No `GET /api/cruises/{id}/windows/{windowId}` endpoint:** read all cruise windows via `GET /api/cruises/{id}/windows` and select by `id`.
- **Commercial Planning Write Permissions (`authorizeCruiseCommercialWrite`):**
  - Assigned `CRUISE_MANAGER` (planning owner) **OR** assigned `ACTIVITY_SERVICE_MANAGER` (coordinator) on that specific `cruiseId`.
  - Unassigned managers, `OPERATIONS_MANAGER`, `FINANCE_OFFICER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `SUPPLIER`, `ADMIN`, `PASSENGER` receive `403 Forbidden`.
- **Offering Update Conflict Recovery (`R03`):** `PATCH /api/cruises/{id}/offerings/{offeringId}` returns `409 OFFERING_UPDATE_WINDOW_CONFLICT` with `blockers[].entityId` listing conflicting windows; prompt user to edit/delete those windows before retrying.

## 5. Aggregate Revision & Optimistic Concurrency (`R06`)
- Every DRAFT planning mutation automatically bumps `cruise.revision` via `V28` triggers.
- Optionally send `If-Match: "<revision>"` on any DRAFT planning write to prevent silent overwrites (`409 Conflict` if stale).
- Always reload `GET /api/cruises/{id}` before `POST /api/cruises/{id}/submit` or after receiving `409 Conflict`.

## 6. Deferred to P04 (`FE-F05`)
- Public package benefit projection (`P04-DEP-01`) is tracked in `artifacts/P03.1/P04_WEBBOOKING_DEPENDENCIES.md` (`DEFERRED_TO_P04`, non-blocking).
