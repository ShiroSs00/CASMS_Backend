# BE-FINAL-01 Admin / Internal FE Handoff (Contract Freeze)

- **Target Roles:** `ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`.
- **Auth:** `POST /api/auth/login` (JWT Bearer), `POST /api/auth/change-password`, `POST /api/auth/logout`.
- **Core Workspaces Covered (see `BE_FINAL_01_CLIENT_API_COVERAGE.csv`):**
  - IAM & Role Assignments (`/api/admin/users/*`, `/api/admin/roles/*`)
  - Ship Model 3D Import & Fleet Provisioning (`/api/ship-models/*`, `/api/ships/*`, `/api/cabin-types/*`)
  - Supplier Catalog, Contracts, Rates, Menus, Products, Teams (`/api/internal/suppliers/*`, `/api/suppliers/*`, `/api/supplier/me/*`)
  - Cruise Planning Studio & Itinerary Feasibility (`/api/cruises/*`, `/api/locations/*`)
  - Voyage Operations, Offline Sync Monitor, Review Queue & Closure (`/api/cruises/{id}/sync-status`, `/api/cruises/{id}/sync/confirm-zero-sources`, `/api/cruises/{id}/offline-reviews*`, `/api/cruises/{id}/sync/close`, `/api/cruises/{id}/sync/reopen`)
  - Finance Dashboard, Cost Verification, Bank Reconciliation & Supplier Settlements (`/api/internal/finance/*`, `/api/cruises/{id}/costs/*`)
- **Preconditions:** All `DRAFT` cruise planning mutations require `If-Match` / revision precondition header.
