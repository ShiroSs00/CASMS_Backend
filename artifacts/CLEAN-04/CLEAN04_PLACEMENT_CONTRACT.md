# CLEAN04-05 — Offering Placement Lifecycle Contract (`V29`)

## 1. Schema & Trigger (`V29`)
- Added `status` (`ACTIVE` | `RETIRED`, default `ACTIVE`) and `revision` (`bigint >= 0`, auto-incremented by `catalog_revision()` trigger) to `casms_core.offering_placement`.
- Partial unique index `one_onboard_placement_per_area` enforces uniqueness on `(ship_id, offering_id, ship_area_id) WHERE ship_id IS NOT NULL AND status = 'ACTIVE'`, permitting a retired historical placement to coexist with a fresh replacement placement on the same area.
- `guard_offering_placement()` strictly freezes placement identity (`id`, `offering_id`, `ship_id`, `ship_area_id`, `destination_id`, `created_by`, `created_at`) and restricts onboard mutations to `ACTIVITY_SERVICE_MANAGER`.

## 2. Endpoints
- `GET /api/ships/{id}/offering-placements?status=ACTIVE|RETIRED|ALL` (defaults to `ACTIVE`).
- `GET /api/ships/{id}/offering-placements/{placementId}`: returns `PlacementDetail` including `status`, `revision`, `affectedCruiseIds`, `affectedWindowCount`, `affectedPosCount`.
- `PATCH /api/ships/{id}/offering-placements/{placementId}`: ASM only; updates `operatingConditions` with optimistic `revision`; returns `409 OPERATIONAL_BLOCKER` if committed on `APPROVED`/`IN_PROGRESS` cruises or already `RETIRED`.
- `POST /api/ships/{id}/offering-placements/{placementId}/retire`: ASM only; transitions `ACTIVE -> RETIRED` preserving historical snapshots; returns `409 OPERATIONAL_BLOCKER` if committed on `APPROVED`/`IN_PROGRESS` cruises.
- `DELETE /api/ships/{id}/offering-placements/{placementId}`: ASM only; hard-deletes ONLY when `0` `cruise_offering` and `0` active `pos_placement` references exist (`409` otherwise).
- `CruisePlanningService.updateOffering()` rejects `RETIRED` placements (`409`).
