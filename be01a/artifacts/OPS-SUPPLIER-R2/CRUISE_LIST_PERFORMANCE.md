# Cruise List Performance Report (BE-O01)

## Problem Statement
Legacy `GET /api/cruises` (`CruisePlanningService.listCruises()`) loads all matching cruise IDs and invokes `detail(id)` per cruise. Each `detail(id)` executes ~10+ SQL queries (ship, stops, cabin prices, offerings, windows, packages, teams, costs, readiness). On the 241-cruise DATA-02 dataset, this generates ~2,400+ SQL queries per request.

## Additive Remediation (`GET /api/cruises/summary`)
- **Contract Preservation:** Legacy `GET /api/cruises` (`List<CruiseDetail>`) is kept 100% untouched for backward compatibility.
- **New Endpoint:** `GET /api/cruises/summary` returns `CruiseSummaryPage(items, total, page, size)`.
- **Query Complexity:** Strictly **2 constant SQL queries** per request regardless of page size (`COUNT(*)` + bounded `LIMIT/OFFSET` joined with `ship`), verified by `SqlCountingConfig` (`<= 6` total JDBC statements including JWT/session auth lookup).
- **Exact Role Scope Parity:** Uses the exact same role visibility predicates as `GET /api/cruises` (`OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`).
- **Filtering & Sorting:**
  - `q` (max 100 chars, Vietnamese accent-insensitive across `code`, `title`, `ship.name`, `%`/`_` escaped)
  - `status` (strict enum allowlist, invalid -> `400`)
  - `shipId`, `departureFrom`, `departureTo`
  - `sort` (`DEPARTURE_DESC` default, `DEPARTURE_ASC`, `ACTIONABLE`)
  - `page` (`>= 0`), `size` (`1..100`, > 100 -> `400`)

## Verification
- `PostgresOpsSupplierR2HardeningTest.beO01_cruiseSummaryParityPerformanceAndValidation`
