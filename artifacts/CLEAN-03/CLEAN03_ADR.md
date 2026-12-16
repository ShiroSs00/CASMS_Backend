# CLEAN-03 Architecture Decision Records (ADR)

## ADR-01: Global `cabin_type` Managed by `ADMIN`; Physical `ship_cabin` Owned by Assigned `SHIP_MANAGER`
- **Context:** `cabin_type` is referenced globally across `ship_cabin`, `cruise_cabin_price`, `cruise_cabin`, and `booking_room`. Pre-CLEAN-03, `createCabinType()` required `OPERATIONS_MANAGER` and `createShipCabin()` allowed both `OPERATIONS_MANAGER` and `SHIP_MANAGER`.
- **Decision:** `ADMIN` owns global `cabin_type` master classification (`POST /api/cabin-types`, `PATCH /api/cabin-types/{id}`). Assigned `SHIP_MANAGER` exclusively owns physical `ship_cabin` provisioning and lifecycle on their managed ship (`POST /api/ships/{shipId}/cabins`, `PATCH /api/ships/{shipId}/cabins/{cabinId}`). `OPERATIONS_MANAGER` retains read-only visibility.
- **Consequences:** Eliminates cross-ship global mutation risk by Ship Managers, removes operational cabin creation from OPS in line with RBAC-R2, and preserves room pricing ownership with `CRUISE_MANAGER` (`cruise_cabin_price`).

## ADR-02: Stable 3D Cabin Binding via `ship_model_cabin` + Composite FK
- **Context:** Manifest `cabins[]` were previously validated and stored only in `ship_model_version.manifest` JSONB, leaving no database-enforced binding from physical `ship_cabin` to 3D scene nodes.
- **Decision:** Introduce `casms_core.ship_model_cabin` (backfilled on V26 upgrade from existing manifests, immutable once version is `ACTIVE`) and nullable `ship_cabin.model_cabin_code` with composite FK `(model_version_id, deck_code, model_cabin_code)` and partial unique index `(ship_id, model_cabin_code)`.
- **Consequences:** Deterministic 1-to-1 binding between physical cabin and 3D scene node on exact deck and model version; never relies on display name or array index; backward-compatible for manifests without `cabins[]`.

## ADR-03: Runtime `fleet_capability` Governance via `SECURITY DEFINER` Functions
- **Context:** `casms_be01a_runtime` must NOT hold direct `INSERT`/`DELETE` table privileges on `casms_core.fleet_capability` (BE03 security invariant verified by `PostgresFleetTest`).
- **Decision:** Expose `POST /api/fleet-capabilities/{userId}` and `DELETE /api/fleet-capabilities/{userId}/{capability}` backed by `SECURITY DEFINER` PostgreSQL functions `grant_fleet_capability` and `revoke_fleet_capability` owned by `casms_be01a_ddl`, strictly enforcing `ADMIN` caller, `actor <> target`, active `OPERATIONS_MANAGER` target, and `capability IN ('SHIP_MANAGER_REASSIGN','SHIP_DECOMMISSION')`.
- **Consequences:** Runtime DB role keeps zero direct write privileges on `fleet_capability` while ADMIN can govern OPS capabilities cleanly through auditable APIs.

## ADR-04: Time-Based Availability via Minimal `fleet_maintenance_block` + Shared Lock Ordering
- **Context:** Static `MAINTENANCE` status cannot express future `[starts_at, ends_at)` unavailability windows without blocking unrelated dates.
- **Decision:** Add `casms_core.fleet_maintenance_block` (`scope_type IN ('SHIP','CABIN','AREA')`, half-open `[starts_at, ends_at)`). Both `guard_fleet_maintenance_block()` and `guard_cruise_schedule_and_freeze()` acquire `pg_advisory_xact_lock(hashtextextended('casms-cruise-ship-schedule:' || ship_id, 0))` under the established `{cruise, ship} -> identity_write_lock` ordering.
- **Consequences:** Zero deadlocks, race-safe serialization between maintenance scheduling and cruise approval, and canonical dynamic capacity calculations without building a full CMMS.
