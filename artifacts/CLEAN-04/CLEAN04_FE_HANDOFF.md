# CASMS CLEAN-04 — Frontend Handoff (Activity, Service, Placement & Supplier Workspace)

## 1. Cruise Planning Precondition Headers (`D01`)
- Every successful `POST`/`PUT`/`PATCH`/`DELETE` on `/api/cruises/{id}/...` now returns:
  - `X-Cruise-Revision: <latest_revision>`
  - `ETag: "<latest_revision>"`
- Send `If-Match: "<revision>"` on DRAFT planning mutations to enforce optimistic concurrency (`409` stale, `400` malformed).
- Canonical itinerary save endpoint is **`PUT /api/cruises/{id}/itinerary`** (not `/itinerary/commit`).

## 2. SHIP_INCLUDED Activity Detail (`CLEAN04-04`)
- `GET /api/internal/ship-activities/{id}` returns full detail for ASM, OPS, CM, SM, StaffMgr.

## 3. Offering Placement Lifecycle (`CLEAN04-05`, `V29`)
- `GET /api/ships/{id}/offering-placements?status=ACTIVE|RETIRED|ALL` (defaults to `ACTIVE`).
- `GET /api/ships/{id}/offering-placements/{placementId}` returns `status`, `revision`, `affectedCruiseIds`, `affectedWindowCount`, `affectedPosCount`.
- `PATCH /api/ships/{id}/offering-placements/{placementId}` (`{ "operatingConditions": "...", "revision": 0 }`) — ASM only.
- `POST /api/ships/{id}/offering-placements/{placementId}/retire` (`{ "revision": 1 }`) — ASM only; preserves historical snapshots and allows creating a new `ACTIVE` placement on the same area.
- `DELETE /api/ships/{id}/offering-placements/{placementId}` — ASM only; succeeds (`204`) only when unreferenced by any cruise or active POS placement (`409` otherwise).

## 4. Trip-Specific Shore Supplier Confirmation (`CLEAN04-06` / `D04`, `V29`)
- `GET /api/cruises/{id}/shore-confirmations`
- `POST /api/cruises/{id}/shore-confirmations`:
  ```json
  {
    "cruisePortId": "<stop-uuid>",
    "offeringId": "<shore-offering-uuid>",
    "confirmedStartsAt": "2027-04-11T01:30:00Z",
    "confirmedEndsAt": "2027-04-11T05:00:00Z",
    "confirmedCapacity": 12,
    "sourceReference": "EMAIL-CONF-01"
  }
  ```
- Writable by owning `SUPPLIER` or assigned `ACTIVITY_SERVICE_MANAGER`.

## 5. Dashboards & Deferred P04 Dependency
- Supplier own analytics: `GET /api/supplier/me/analytics` (matches `GET /api/internal/suppliers/{supplierId}/dashboard` for ASM). `utilizationPercent` is `null` when `distinctEligiblePassengers == 0`.
- `P04-DEP-01` (Public Package Benefit Projection) remains `DEFERRED_TO_P04` (`artifacts/P03.1/P04_WEBBOOKING_DEPENDENCIES.md`).
- Authoritative OpenAPI (`246` ops): `artifacts/CLEAN-04/CLEAN04_OPENAPI.json`.
