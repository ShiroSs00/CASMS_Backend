# CLEAN-03 API Changelog (`206 -> 219` Operations)

## New Endpoints (+13)
1. `GET /api/ship-models/{id}` — Model detail with `latestVersion`, `versionCount`, and `mappingCompleteness` (`binaryAssetAvailable`, counts).
2. `POST /api/ship-models/{id}/retire` — Retire unused ship model (`ADMIN` only; `409` if active ships/cruises reference it).
3. `GET /api/ships/availability?departureAt&returnAt` — Dynamic fleet availability & capacity projection (`CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER` scoped).
4. `GET /api/ships/{id}/availability?departureAt&returnAt` — Per-ship dynamic capacity breakdown & area summary.
5. `GET /api/ships/{id}/model-binding` — Canonical 3D scene binding (decks, areas with geometry, bound cabins with geometry, `assetUrl`, `mappingCompleteness`).
6. `GET /api/ships/{id}/maintenance-blocks` — List time-based maintenance blocks (`?status=SCHEDULED|CANCELLED`).
7. `POST /api/ships/{id}/maintenance-blocks` — Schedule `SHIP`/`CABIN`/`AREA` maintenance block (`SHIP_MANAGER` only; `409` with affected cruise blockers).
8. `POST /api/ships/{id}/maintenance-blocks/{blockId}/cancel` — Cancel `SCHEDULED` maintenance block (`SHIP_MANAGER` only).
9. `GET /api/ships/{id}/areas/{areaId}` — Area detail with geometry, `modelCapacity`, `capacitySpecified`, `exclusiveOccupancy`, placement & POS counts.
10. `PATCH /api/cabin-types/{id}` — Update global cabin type `name`/`status` (`ADMIN` only).
11. `PATCH /api/ships/{shipId}/cabins/{cabinId}` — Update physical cabin `cabinTypeId`/`status`/`modelCabinCode` (`SHIP_MANAGER` only; returns `affectedDraftCruiseIds`; blocks committed cruises/bookings).
12. `POST /api/fleet-capabilities/{userId}` — Grant OPS governance capability (`SHIP_MANAGER_REASSIGN`/`SHIP_DECOMMISSION`, `ADMIN` only, no self-grant).
13. `DELETE /api/fleet-capabilities/{userId}/{capability}` — Revoke OPS governance capability (`ADMIN` only).

## Behavioral & Contract Updates on Existing Endpoints
- `POST /api/cabin-types`: Reconciled from `OPERATIONS_MANAGER` -> **`ADMIN`**.
- `POST /api/ships/{shipId}/cabins`: Reconciled from `OPERATIONS_MANAGER|SHIP_MANAGER` -> **assigned `SHIP_MANAGER` only**; accepts optional `modelCabinCode`.
- `GET /api/ships` & `GET /api/ships/{id}` & `GET /api/ships/{shipId}/cabins`: `STAFF_MANAGER` now strictly scoped to ships of their assigned cruises.
- `GET /api/ships/{id}/manager/history`: Now also readable by the currently assigned `SHIP_MANAGER`.
- `PATCH /api/ships/{id}/areas/{areaId}`: Accepts optional `exclusiveOccupancy`; blocks inactivation/capacity reduction conflicting with `APPROVED`/`IN_PROGRESS` cruise offering windows.
- `GET /api/ships/{id}/pos-devices` & detail: Now also readable by assigned `STAFF_MANAGER` and `ACTIVITY_SERVICE_MANAGER`.
- `GET /api/dashboards/ship-manager`: Additively enriched `ships[]` with `modelVersionId`, `operatingCapacity`, `binaryAssetAvailable`, `inactiveCabins`, `cabinCountByType`, `activeAreas`, `inactiveAreas`, `inactivePosCount`, `retiredPosCount`, `upcomingCruises`, `scheduledMaintenanceCount`, `resourceBlockers`.
