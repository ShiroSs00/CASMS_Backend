# P03-06 — Service Packages & Financial Planning CRUD

## Implementation Summary
- **Service Package CRUD (`CruiseApi.java`, `CruisePlanningService.java`):**
  - `GET /api/cruises/{id}/packages`, `GET /api/cruises/{id}/packages/{packageId}`, `PATCH /api/cruises/{id}/packages/{packageId}`, `DELETE /api/cruises/{id}/packages/{packageId}`.
  - Updating `cruiseOfferingIds` atomically recalculates `unit_price_vnd`, `commission_unit_vnd`, and `supplier_payable_unit_vnd`.
  - **Automatic Package Repricing:** `PATCH /api/cruises/{id}/offerings/{offeringId}` automatically reprices all `service_package` rows referencing that `cruise_offering` when the commercial rate changes.
- **Manual vs Derived Operation Costs (`CruiseApi.java`, `CruisePlanningService.java`):**
  - `GET /api/cruises/{id}/costs`, `GET /api/cruises/{id}/costs/{costId}`, `PATCH /api/cruises/{id}/costs/{costId}`, `DELETE /api/cruises/{id}/costs/{costId}`.
  - Only `derived_source = 'MANUAL'` rows may be updated or deleted in `DRAFT`.
  - Derived rows (`TEAM:*`, `ITINERARY:*`) reject `PATCH` and `DELETE` with `409 Conflict`.
- **Snapshot Immutability:**
  - Approved cruises and confirmed booking/payment snapshots are never mutated by planning CRUD.
- **Verification:** Verified in `PostgresP03CruisePlanningCompletionTest` (package update `500,000 + 300,000 = 800,000 VND`, booking total `4,000,000 + 800,000 = 4,800,000 VND`, manual cost update `3,000,000 -> 3,500,000 -> 3,800,000 VND`, derived cost `PATCH`/`DELETE` -> `409`).
