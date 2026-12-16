# CLEAN-03 Source & Entity Audit

## 1. Audited Clean Core (`be01a/`) Components
- `FleetApi.java`, `FleetModels.java`, `FleetShips.java`, `FleetLocations.java`, `FleetDevices.java`, `FleetAccess.java`, `FleetDtos.java`, `FleetSchemaMappings.java`, `ShipModelBundleImporter.java`, `ShipManifestValidator.java`
- `CruiseApi.java`, `CruisePlanningService.java`, `CruiseDtos.java`, `CruiseSchemaMappings.java`
- `TripOperationsApi.java`, `TripOperationsService.java`
- `ReportingSettlementService.java`, `ReportingSettlementDtos.java`
- `RbacAdminApi.java`, `AccountService.java`
- Migrations: `V5–V10`, `V12`, `V19–V22`, `V25`

## 2. Confirmed Findings & Resolutions
1. **3D Model & Cabin Binding (`CLEAN03-01`):**
   - `ship_model` lacked detail (`GET /api/ship-models/{id}`) and retirement (`POST /api/ship-models/{id}/retire`) endpoints and `UPDATE` guard/grant.
   - Manifest `cabins[]` were stored only inside `ship_model_version.manifest` JSONB with no relational table or FK from `ship_cabin`.
   - **Fixed:** Added `ship_model_cabin` table (with upgrade backfill from existing manifests), `ship_cabin.model_cabin_code` composite FK `(model_version_id, deck_code, model_cabin_code)`, unique per-ship binding index, `GET /api/ship-models/{id}`, `POST /api/ship-models/{id}/retire`, and `GET /api/ships/{id}/model-binding`.
2. **Ship Instance, Capabilities & Decommission (`CLEAN03-02`):**
   - `fleet_capability` had no runtime grant/revoke API; runtime DB role must retain zero direct `INSERT`/`DELETE` privileges (`PostgresFleetTest` invariant).
   - `FleetShips.decommission()` did not block `DRAFT` cruises or scheduled maintenance blocks; `FleetShips.edit()` did not block reducing `operating_capacity` below committed `APPROVED`/`IN_PROGRESS` cruise `max_passengers`.
   - `FleetShips.history()` blocked assigned `SHIP_MANAGER`; `FleetShips.list()` / `FleetAccess.authorizeShip()` did not scope `STAFF_MANAGER` to ships of assigned cruises.
   - **Fixed:** Added `SECURITY DEFINER` `grant_fleet_capability`/`revoke_fleet_capability` functions + `POST/DELETE /api/fleet-capabilities/{userId}` (ADMIN-only, no self-grant, OPS-only target), strengthened `guard_ship_committed_dependencies()`, scoped `STAFF_MANAGER` to assigned cruise ships, enabled assigned `SHIP_MANAGER` to read own assignment history.
3. **Cabin Type & Physical Cabin RBAC/Lifecycle (`CLEAN03-03`):**
   - `createCabinType()` required `OPERATIONS_MANAGER`; `createShipCabin()` allowed `OPERATIONS_MANAGER` + `SHIP_MANAGER`; no `PATCH` endpoints for `cabin_type` or `ship_cabin`; no committed-cruise/booking protection on cabin mutations.
   - **Fixed:** Reconciled `cabin_type` create/update to `ADMIN` only; physical `ship_cabin` create/update to assigned `SHIP_MANAGER` only; added `guard_ship_cabin()` blocking committed cruise / active booking disruption; returned `affectedDraftCruiseIds` on draft-only impacts.
4. **Area Detail & Dependencies (`CLEAN03-04`):**
   - Missing `GET /api/ships/{id}/areas/{areaId}` detail with geometry/placement/POS counts; `AreaPatch` did not expose `exclusiveOccupancy`; missing committed-cruise window dependency guard.
   - **Fixed:** Added `GET /api/ships/{id}/areas/{areaId}`, `exclusiveOccupancy` support in `AreaPatch`, and `guard_area_committed_dependencies()`.
5. **Time-Based Maintenance & Dynamic Capacity (`CLEAN03-05`, `CLEAN03-06`):**
   - Only static status existed; no `[starts_at, ends_at)` availability blocks and no planning availability query API.
   - **Fixed:** Added `fleet_maintenance_block` (`SHIP`/`CABIN`/`AREA`) with same advisory lock ordering as V12 cruise schedule lock, `FleetCapacityAndMaintenanceService`, `GET /api/ships/availability`, `GET /api/ships/{id}/availability`, and integration into `CruisePlanningService.createCruise()` & `evaluateReadiness()`.
6. **POS Lifecycle & Dashboard Consistency (`CLEAN03-07`, `CLEAN03-09`):**
   - Moving POS did not prune stale `pos_device_offering_scope`; inactivating/retiring POS did not revoke active credentials or `offline_session`; `STAFF_MANAGER`/`ASM` could not read ship POS list; `ShipManagerDashboardView` lacked model version, operating capacity, binary asset flag, cabin breakdown, area/POS counts, maintenance counts, and resource blockers.
   - **Fixed:** Pruned stale scopes on `move()`, validated area placement on `setDeviceOfferingScope()`, revoked credentials & offline sessions on `INACTIVE`/`RETIRED`, expanded read scope, and enriched `ShipManagerShipItem` additively.

## 3. Root Legacy Fleet Audit
- `src/main/java/com/casms/ship/` contains 356 legacy Java files currently used by the legacy production runtime. Classified `HOLD` / `ARCHIVE_OUTSIDE_RUNTIME` pending full Clean Core production cutover; zero legacy code imported into `be01a/`.
