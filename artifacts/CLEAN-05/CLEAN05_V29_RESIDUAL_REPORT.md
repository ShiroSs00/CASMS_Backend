# CASMS CLEAN-05 — V29 Residual Closure Report (F01–F05)

## F01 — Mandatory Precondition (`If-Match`)
- **Before:** `CruisePlanningService.lockEditableCruise()` treated `If-Match` as optional.
- **After:** Mandatory on all `DRAFT` cruise sub-resource mutations (`PATCH /api/cruises/{id}`, `PUT /ports`, `PUT/DELETE /cabin-prices`, `PUT /manager` for ASM/CM, `PUT/DELETE /teams`, `POST/PATCH/DELETE /offerings`, `POST/PATCH/DELETE /windows`, `POST/PATCH/DELETE /packages`, `POST/PATCH/DELETE /costs`, `POST /ship-replacement`, `POST /cabins/reconcile`).
- **Status Codes:** Missing/blank `If-Match` -> `428 PRECONDITION_REQUIRED`; malformed -> `400 BAD_REQUEST`; stale -> `409 CONFLICT`.
- **Scope:** Body-revision endpoints (`PUT /itinerary`, `POST /submit`, `approve`, `reject`, `cancel`, `sale/*`) continue using exact body `revision`. Public booking, SePay webhook, and POS/offline device endpoints are NOT forced to send `If-Match`.

## F02 — Revision Response Integrity & CORS
- **Before:** `CruiseRevisionResponseAdvice` ran on all `POST/PUT/PATCH/DELETE` under `/api/cruises/{id}/...` including read-only `POST /economics` and preview endpoints, could fire on non-2xx responses, and skipped `204 No Content`.
- **After:**
  - Strictly emits `X-Cruise-Revision` and `ETag` ONLY on `2xx` responses (`>= 200 && < 300`); zero header leak on `400/401/403/404/409/422/428/500`.
  - Excludes read-only POST endpoints (`/economics`, `/itinerary/preview`, `/itinerary/insert-stop-preview`, `/offering-window-preview`, `/ship-replacement/preview`).
  - Uses canonical `CruiseDetail.revision()` or request-scoped transaction-captured revision (`recordCommittedRevision`).
  - Handles `204 No Content` via `HandlerInterceptor.postHandle`.
  - `CoreSecurity.corsConfigurationSource()` exposes `X-Cruise-Revision` and `ETag` and permits `If-Match`.

## F03 — Removal of Global Confirmation Bypass
- **Before:** `ItineraryService.validateOfferingWindowRules()` OR'd `shore_trip_confirmation` with master `shore_offering_terms.trip_specific_confirmed`.
- **After:** Legacy global boolean `trip_specific_confirmed` no longer bypasses availability. A shore window is valid iff covered by EITHER general `availability_windows_json` (with sufficient capacity) OR an exact `CONFIRMED` row in `casms_core.shore_trip_confirmation` matching `(cruise_id, cruise_port_id, offering_id, interval, capacity)`.

## F04 — Unified Shore Eligibility
- `ItineraryService.eligibleActivitiesForStop()` now unions valid general `availability_windows_json` with exact `CONFIRMED` `shore_trip_confirmation` rows for `(cruiseId, stopId, offeringId)` and passes `tripSpecificConfirmed = false` to `ItineraryFeasibilityEngine.evaluateTourEligibility()`.
- Discovery, window preview, window create/update, itinerary preview/commit, readiness, submit, and approve share identical availability semantics while preserving CF-09.

## F05 — Confirmation Lifecycle Integrity
- `createShoreConfirmation()` locks `cruise FOR UPDATE`, requires `DRAFT`, validates stop `shore_access_applicable` + `[earliest_disembark_at, all_aboard_deadline_at]`, verifies active `ONSHORE ACTIVITY` offering + `ACTIVE` supplier + `SHORE_ACTIVITY` capability + `ACTIVE` placement matching `stop.port_id` + `APPROVED` rate on `ACTIVE` contract covering dates + capacity `<= offering.capacity`, and requires non-blank `sourceReference` when ASM confirms on supplier's behalf.
- Added `POST /api/cruises/{id}/shore-confirmations/{confirmationId}/revoke` (DRAFT only; rolls back with `409` if revoking would break any persisted `offering_window`).
- `V30` attaches `bump_cruise_aggregate_revision()` to `shore_trip_confirmation`, `cruise_cabin`, and `cruise_manager`.
