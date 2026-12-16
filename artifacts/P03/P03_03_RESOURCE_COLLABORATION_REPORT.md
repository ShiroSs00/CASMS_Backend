# P03-03 — Resource Lookup & Cross-Role Reloadability

## Implementation Summary
- **Ports & Destinations RBAC (`FleetLocations.java`):**
  - Expanded read access on `GET /api/ports` and `GET /api/ports/{portId}/destinations` to include `CRUISE_MANAGER`, `SHIP_MANAGER`, and `STAFF_MANAGER` alongside `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, and `SUPPLIER`.
  - Write operations remain strictly restricted to `OPERATIONS_MANAGER`.
- **Full Backend Reloadability (Zero FE `localStorage` Dependency):**
  - Added complete read endpoints for all Cruise Planning Studio sub-resources:
    - `GET /api/cruises/{id}/offerings`, `GET /api/cruises/{id}/offerings/{offeringId}`
    - `GET /api/cruises/{id}/windows`, `GET /api/cruises/{id}/windows/{windowId}`
    - `GET /api/cruises/{id}/packages`, `GET /api/cruises/{id}/packages/{packageId}`
    - `GET /api/cruises/{id}/costs`, `GET /api/cruises/{id}/costs/{costId}`
    - `GET /api/cruises/{id}/review-history`
    - `GET /api/offerings/{offeringId}/shore-terms`
    - `GET /api/cruise-templates/{id}`, `/versions`, `/versions/{versionId}`
- **Verification:** `PostgresP03CruisePlanningCompletionTest` exercises cross-role reloadability across `CRUISE_MANAGER → ACTIVITY_SERVICE_MANAGER → CRUISE_MANAGER → OPERATIONS_MANAGER → PASSENGER` strictly via backend HTTP APIs.
