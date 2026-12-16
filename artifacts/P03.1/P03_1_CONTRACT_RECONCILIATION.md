# P03.1 — Contract Documentation Reconciliation (`R09` / `FE-F04`)

## 1. R09.1 — Phantom Endpoint Removed (`GET /api/cruises/{id}/windows/{windowId}`)
- **Audit Finding:** `artifacts/P03/P03_UI_API_COVERAGE.csv` and `artifacts/P03/P03_FE_HANDOFF.md` previously mentioned `GET /api/cruises/{id}/windows/{windowId}`, which does **not** exist in `CruiseApi.java` or `BE03_OPENAPI.json` (runtime returns `405 Method Not Allowed`, verified by `PostgresP031ResidualHardeningTest`).
- **Resolution:** Removed the phantom `GET` detail route from `P03_UI_API_COVERAGE.csv` and `P03_FE_HANDOFF.md`. Frontend reads windows via `GET /api/cruises/{id}/windows` and selects a window by `id` from the returned list. Runtime & OpenAPI stay strictly at **`239`** verified HTTP operations.

## 2. R09.2 — Commercial Planning Write Role & Assignment Scope Reconciliation
- **Source Truth (`CruisePlanningService.authorizeCruiseCommercialWrite`):**
  - Permitted roles: **`CRUISE_MANAGER`** (assigned as active `CRUISE_MANAGER` planning owner on that `cruiseId`) **AND** **`ACTIVITY_SERVICE_MANAGER`** (assigned as active `ACTIVITY_SERVICE_MANAGER` coordinator on that `cruiseId`).
  - Rejected (`403 Forbidden`): unassigned `CRUISE_MANAGER`, unassigned `ACTIVITY_SERVICE_MANAGER`, `OPERATIONS_MANAGER`, `FINANCE_OFFICER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `SUPPLIER`, `ADMIN`, `PASSENGER`.
  - Applies to: `POST/PATCH/DELETE /api/cruises/{id}/offerings(/{offeringId})`, `POST /api/cruises/{id}/offerings/{offeringId}/windows`, `PATCH/DELETE /api/cruises/{id}/windows/{windowId}`, `POST/PATCH/DELETE /api/cruises/{id}/packages(/{packageId})`.
  - Distinct from Supplier Master Catalog mutations (`/api/suppliers/**`, `/api/supplier/me/**`), which remain restricted to `ACTIVITY_SERVICE_MANAGER` / `FINANCE_OFFICER` / owning `SUPPLIER`.
- **Reconciliation:** Updated `artifacts/P03/P03_UI_API_COVERAGE.csv` and `artifacts/P03.1/P03_1_FE_HANDOFF.md` to document exact role + assignment scope.

## 3. R09.3–R09.5 — DTO & Parity Reconciliation
- `EligibleActivityItem` (`GET /api/cruises/{id}/stops/{stopId}/eligible-activities`) extended with additive fields: `placementId`, `candidateRateId`, `feasibleIntervalStart`, `feasibleIntervalEnd`.
- `BE03_OPENAPI.json` & `P03_1_OPENAPI.json` synchronized; `PostgresFleetTest` verifies 100% route-by-route runtime parity (`239/239` exact method + path match).
