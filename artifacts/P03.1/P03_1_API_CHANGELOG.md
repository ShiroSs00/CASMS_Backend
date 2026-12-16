# P03.1 — API Changelog (V27 → V28)

- **Total Runtime HTTP Operations:** `239` (unchanged from V27; zero phantom endpoints; `239/239` OpenAPI & Sequence parity).
- **Additive DTO Extensions:**
  - `GET /api/cruises/{id}/stops/{stopId}/eligible-activities` (`EligibleActivityItem`): added `placementId` (UUID), `candidateRateId` (UUID), `feasibleIntervalStart` (Instant), `feasibleIntervalEnd` (Instant).
- **Optimistic Concurrency Header (`R06`):**
  - All DRAFT cruise planning mutation endpoints now support optional `If-Match: "<revision>"` header (`409 Conflict` if stale, `400 Bad Request` if non-numeric).
  - Every DRAFT child mutation automatically increments `cruise.revision` via `V28` triggers.
- **Validation & Error Contract Hardening:**
  - `POST /api/cruise-templates/{id}/materialize-preview` & `POST /api/cruises`: `422` when `templateVersionId` does not belong to `templateId` or `returnAt` mismatches 2-stop `computedReturnAt`; `409` when version is `RETIRED` or ship/all cabins under maintenance.
  - `PATCH /api/cruises/{id}/offerings/{offeringId}`: `409 OFFERING_UPDATE_WINDOW_CONFLICT` with structured conflicting `OFFERING_WINDOW` blockers when persisted windows conflict with updated rate/mode/placement.
  - `POST/PATCH /api/cruises/{id}/offerings/{offeringId}/windows` & `/windows/{windowId}`: `422 TOUR_DURATION_INSUFFICIENT`, `SHORE_TERMS_EXPIRED`, `SHORE_WINDOW_INCOMPLETE`, `SUPPLIER_AVAILABILITY_UNCONFIRMED`.
  - `POST /api/cruises/{id}/itinerary/preview` & `PUT /api/cruises/{id}/itinerary`: CF-09 `SCHEDULED_WINDOWS` contract+rate validation, `TOUR_LOCATION_MISMATCH` / `STOP_NOT_ELIGIBLE` on `REMAP`, confirmed `REMOVE` exclusion.
- **Documentation Fixes (`R09`):**
  - Removed phantom `GET /api/cruises/{id}/windows/{windowId}` from P03 coverage & handoff docs.
  - Reconciled commercial planning write roles to assigned `CRUISE_MANAGER` + assigned `ACTIVITY_SERVICE_MANAGER`.
