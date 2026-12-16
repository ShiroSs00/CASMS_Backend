# CLEAN-03 Dynamic Capacity Engine Contract (Handoff to CLEAN-04 & CLEAN-05)

## 1. Distinct Capacity Definitions
1. `modelDesignCapacity`: `ship_model_version.capacity` (immutable naval/model upper bound).
2. `shipOperatingCapacity`: `ship.operating_capacity` (`<= modelDesignCapacity`; cannot be reduced below any `APPROVED`/`IN_PROGRESS` cruise `max_passengers`).
3. `availableCabinCapacity`: `SUM(availableCabins(type) * cabin_type.max_occupancy)` over `[departureAt, returnAt)`, including only `ship_cabin.status = 'ACTIVE' AND cabin_type.status = 'ACTIVE'` cabins with NO overlapping `SCHEDULED` `CABIN` `fleet_maintenance_block`.
4. `feasibleGuestUpperBound`: `available ? MIN(shipOperatingCapacity, availableCabinCapacity) : 0`.
5. `areaSummary`: `totalAreas`, `activeAreas`, `maintenanceBlockedAreas`, `totalAreaOperatingCapacity` (sum of `ship_area.operating_capacity` for active, non-maintenance-blocked areas).
6. `cruise.max_passengers`: Frozen snapshot on `APPROVED`/`IN_PROGRESS`/`COMPLETED` cruises — NEVER silently reduced by subsequent fleet changes.
7. Remaining booking capacity: Computed in BE05/CLEAN-05 from frozen `cruise_cabin` inventory minus `HELD`/`CONFIRMED` `booking_room` allocations.

## 2. Unavailability Reasons
- `SHIP_NOT_ACTIVE:<status>`
- `COMMITTED_CRUISE_OVERLAP` (`PENDING_APPROVAL` / `APPROVED` / `IN_PROGRESS` cruise overlapping `[departureAt, returnAt)`)
- `SHIP_MAINTENANCE_OVERLAP` (`SCHEDULED` `SHIP` maintenance block overlapping `[departureAt, returnAt)`)
- `NO_AVAILABLE_CABINS` (`availableCabinCapacity == 0`)

## 3. Canonical Endpoints
- `GET /api/ships/availability?departureAt=<ISO>&returnAt=<ISO>` (`CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER` scoped to own ships)
- `GET /api/ships/{id}/availability?departureAt=<ISO>&returnAt=<ISO>` (same + `STAFF_MANAGER` for assigned cruise ship, `ASM`, `FINANCE_OFFICER`)

## 4. QA Verification Case (Passed in `PostgresClean03FleetDynamicCapacityTest`)
- Model = `100`, Ship operating = `80`, `16 Std x 2 (32) + 8 Dlx x 3 (24) + 4 Ste x 4 (16)` -> `availableCabinCapacity = 72`, `feasibleGuestUpperBound = 72`.
- 1 Suite set `INACTIVE` -> `68`.
- 1 Deluxe under overlapping `CABIN` maintenance -> `65` inside window, `68` outside window.
- Overlapping `SHIP` maintenance -> `available = false`, `feasibleGuestUpperBound = 0`, `SHIP_MAINTENANCE_OVERLAP`.
