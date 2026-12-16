# CLEAN-03 Frontend Handoff (Page-by-Page)

> Backend main baseline: `clean/03-fleet-dynamic-capacity` (`V1–V26`, `219` operations, OpenAPI at `artifacts/CLEAN-03/CLEAN03_OPENAPI.json`).

## 1. ADMIN Pages
- **Ship Model List & Detail:** `GET /api/ship-models`, `GET /api/ship-models/{id}`, `GET /api/ship-models/{id}/versions`, `POST /api/ship-models/{id}/retire`. Show `mappingCompleteness.binaryAssetAvailable` badge; disable retire when active ships/cruises exist (`409`).
- **Model Import & 3D Asset Management:** `POST /api/ship-models/import-bundle`, `POST /api/ship-models/{id}/versions/import-bundle`, `GET /api/ship-models/{id}/versions/{versionId}/asset`. Render GLB only when `binaryAssetAvailable === true`.
- **Cabin Type Master:** `GET /api/cabin-types`, `POST /api/cabin-types`, `PATCH /api/cabin-types/{id}` (moved from OPS to **ADMIN**).
- **OPS Governance Capabilities:** `POST /api/fleet-capabilities/{userId}` (`{ "capability": "SHIP_MANAGER_REASSIGN" | "SHIP_DECOMMISSION" }`), `DELETE /api/fleet-capabilities/{userId}/{capability}`.

## 2. SHIP_MANAGER Pages
- **Dashboard:** `GET /api/dashboards/ship-manager` — renders managed ships with `operatingCapacity`, `binaryAssetAvailable`, `activeCabins`/`inactiveCabins`, `cabinCountByType`, `activeAreas`/`inactiveAreas`, `posDeviceCount`/`inactivePosCount`/`retiredPosCount`, `upcomingCruises`, `scheduledMaintenanceCount`, `pendingInspections`, `resourceBlockers[]`.
- **Managed Ship List & Create Ship:** `GET /api/ships`, `POST /api/ships` (do NOT send another user's `managerUserId`; self-provisioned automatically), `GET /api/ships/{id}`, `PATCH /api/ships/{id}`, `GET /api/ships/{id}/manager/history`.
- **3D Ship Visualization:** `GET /api/ships/{id}/model-binding` -> load `assetUrl` if `binaryAssetAvailable === true`, bind meshes by `modelAreaCode` and `modelCabinCode` (never by display name or array index), render deck selector from `decks[]`.
- **Cabin Management:** `GET /api/ships/{shipId}/cabins`, `POST /api/ships/{shipId}/cabins` (with optional `modelCabinCode` picker from model-binding), `PATCH /api/ships/{shipId}/cabins/{cabinId}`. Display warning banner if `affectedDraftCruiseIds` is non-empty; show conflict error on `409` for committed cruises/bookings.
- **Area Management:** `GET /api/ships/{id}/areas`, `GET /api/ships/{id}/areas/{areaId}` (geometry, `modelCapacity`, `capacitySpecified`, `exclusiveOccupancy`, placement/POS counts), `PATCH /api/ships/{id}/areas/{areaId}`.
- **POS Management:** `GET/POST /api/ships/{id}/pos-devices`, `PATCH /api/ships/{id}/pos-devices/{deviceId}`, `GET/POST /api/ships/{id}/pos-devices/{deviceId}/placements`, `POST/DELETE /api/ships/{id}/pos-devices/{deviceId}/credentials`. Warn operator that moving a POS prunes incompatible offering scopes and inactivating/retiring revokes active credentials & offline sessions.
- **Maintenance / Availability:** `GET/POST /api/ships/{id}/maintenance-blocks`, `POST /api/ships/{id}/maintenance-blocks/{blockId}/cancel`. On `409 MAINTENANCE_OVERLAPS_COMMITTED_CRUISE`, render `blockers[]` (affected cruise codes & statuses).

## 3. CRUISE_MANAGER Pages
- **Select Available Ship & Capacity Breakdown:** `GET /api/ships/availability?departureAt&returnAt` and `GET /api/ships/{id}/availability?departureAt&returnAt`. Display `available`, `unavailabilityReasons[]`, `modelDesignCapacity`, `shipOperatingCapacity`, `availableCabinCapacity`, `feasibleGuestUpperBound`, `cabinBreakdown[]`, and `areaSummary`. Do NOT recompute availability client-side.

## 4. OPERATIONS_MANAGER Pages
- **Ship Monitoring, Handover & Decommission:** `GET /api/ships`, `GET /api/ships/{id}/manager/history`, `POST /api/ships/{id}/manager/reassign`, `POST /api/ships/{id}/decommission`, `GET /api/ships/{id}/maintenance-blocks`. Hide create-ship, create-cabin-type, and create-cabin actions from OPS.

## 5. ACTIVITY_SERVICE_MANAGER Pages
- **Area Selection & Offering Placement:** `GET /api/ships`, `GET /api/ships/{id}/areas`, `GET /api/ships/{id}/areas/{areaId}`, `GET/POST /api/ships/{id}/offering-placements`, `GET /api/ships/{id}/pos-devices`, `PUT /api/ships/{shipId}/pos-devices/{deviceId}/offering-scope`.

## 6. STAFF_MANAGER Pages
- **Assigned Cruise Ship Overview:** `GET /api/ships` (returns only assigned cruise ships), `GET /api/ships/{id}`, `GET /api/ships/{id}/cabins`, `GET /api/ships/{id}/areas`, `GET /api/ships/{id}/pos-devices`, `GET /api/ships/{id}/maintenance-blocks`.
