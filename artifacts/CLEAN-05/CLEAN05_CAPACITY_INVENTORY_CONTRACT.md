# CASMS CLEAN-05 — Capacity & Cabin Inventory Contract (CLEAN05-04)
- Effective max passengers is strictly bounded by `MIN(ship.operating_capacity, usable_cabin_capacity)`.
- `POST /api/cruises/{id}/cabins/reconcile` (`If-Match` mandatory, `DRAFT` only): synchronizes `cruise_cabin` with current `ACTIVE` non-maintenance `ship_cabin` rows for the cruise's `[departure_at, return_at)` window and returns `beforeCabinCount`, `afterCabinCount`, `addedCount`, `removedCount`, `usableCabinCapacity`, `effectiveMaxPassengers`.
- Approved cruise inventory and `HELD`/`CONFIRMED` bookings are never altered by fleet master changes or reconciliation.
