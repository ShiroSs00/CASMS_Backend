# CLEAN-04 — API Changelog (V28 → V29)

- **Total Runtime HTTP Operations:** `246` (+7 CLEAN-04 endpoints; `246/246` OpenAPI & Sequence Diagram parity).
- **New Endpoints:**
  1. `GET /api/internal/ship-activities/{id}` — `SHIP_INCLUDED` activity detail (ASM, OPS, CM, SM, StaffMgr).
  2. `GET /api/ships/{id}/offering-placements/{placementId}` — Placement detail with `status`, `revision`, `affectedCruiseIds`, `affectedWindowCount`, `affectedPosCount`.
  3. `PATCH /api/ships/{id}/offering-placements/{placementId}` — Update `operatingConditions` (ASM only, optimistic `revision`, `409` on committed cruises).
  4. `POST /api/ships/{id}/offering-placements/{placementId}/retire` — Retire placement preserving historical snapshots (ASM only, `409` on committed cruises).
  5. `DELETE /api/ships/{id}/offering-placements/{placementId}` — Safe delete only when 0 cruise & 0 active POS references (ASM only, `409` otherwise).
  6. `GET /api/cruises/{id}/shore-confirmations` — List trip-specific shore supplier confirmations.
  7. `POST /api/cruises/{id}/shore-confirmations` — Create trip-specific shore supplier confirmation (owning SUPPLIER or assigned ASM).
- **Response Headers (`D01`):**
  - All successful `POST`/`PUT`/`PATCH`/`DELETE` mutations on `/api/cruises/{id}/...` now return `X-Cruise-Revision` and `ETag: "<revision>"` headers.
- **Documentation Fixes (`D02`):**
  - Replaced all references to `/itinerary/commit` with canonical `PUT /api/cruises/{id}/itinerary`.
