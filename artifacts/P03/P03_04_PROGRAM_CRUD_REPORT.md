# P03-04 — Program CRUD & Scheduling Invariants

## Implementation Summary
- **Offering & Window CRUD (`CruiseApi.java`, `CruisePlanningService.java`):**
  - `GET /api/cruises/{id}/offerings`, `GET /api/cruises/{id}/offerings/{offeringId}`, `PATCH /api/cruises/{id}/offerings/{offeringId}`, `DELETE /api/cruises/{id}/offerings/{offeringId}`
  - `GET /api/cruises/{id}/windows`, `GET /api/cruises/{id}/windows/{windowId}`, `PATCH /api/cruises/{id}/windows/{windowId}`, `DELETE /api/cruises/{id}/windows/{windowId}`
  - `GET /api/offerings/{offeringId}/shore-terms` (`ItineraryApi.java`, `ItineraryService.java`)
- **Scheduling & Integrity Fixes (`ItineraryService.java`):**
  - **Self-overlap fix:** `validateOfferingWindowRules(..., UUID excludeWindowId)` excludes the window being edited during `PATCH`.
  - **Exact sweep-line peak concurrent capacity:** `computePeakConcurrentCapacity(...)` computes true peak concurrent load on `[startsAt, endsAt)` for shared (`exclusive_occupancy = false`) ship areas instead of naive sum of all overlapping windows.
  - **Area maintenance block check:** Rejects windows overlapping `SCHEDULED` `AREA`-level `fleet_maintenance_block` with `AREA_MAINTENANCE_CONFLICT`.
  - **Mandatory `shore_offering_terms`:** `ONSHORE` offerings without `shore_offering_terms` emit `SHORE_TERMS_MISSING` blocker (cannot bypass shore feasibility).
  - **Destination preference:** Prefers `co.placement_id -> offering_placement.destination_id` before falling back to canonical shore placement.
  - **No silent cascade delete:** `DELETE /api/cruises/{id}/offerings/{offeringId}` returns `409 Conflict` if referenced by any `service_package` or `offering_window`.
  - **Snapshot protection:** Mutations blocked once cruise is `APPROVED` or later.
- **Verification:** All invariants verified in `PostgresP03CruisePlanningCompletionTest`.
