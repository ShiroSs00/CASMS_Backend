# Cruise Summary Contract Matrix (`GET /api/cruises/summary`)

## B1 — Ship Name Search Alignment
- **Previous Gap:** `CruisePlanningService.listCruiseSummaries()` count query omitted `JOIN casms_core.ship s`, and `q` only matched `c.title` and `c.code`.
- **Final Fix:** Both count and page queries share exact `FROM casms_core.cruise c JOIN casms_core.ship s ON s.id = c.ship_id`, and `q` matches `c.title`, `c.code`, OR `s.name` via `CatalogStore.accentFoldSqlExpr()` with bound normalized `NFC` parameters (`%`/`_` escaped, `q <= 100`).
- **Role Scope Order:** Role visibility predicates (`SHIP_MANAGER` `manages_ship`, `CRUISE_MANAGER`/`ASM`/`STAFF_MANAGER` `cruise_manager`) are applied BEFORE `q`/`status`/`saleState` filters in both count and page queries.

## B2 — Canonical Internal `saleState` Projection & Server-Side Filter
- **Canonical Source Audited:** `CruisePlanningService.evaluateReadiness()` (lines 2706–2717):
  - `status != APPROVED` -> `CANCELLED ? CLOSED : NOT_YET_OPEN`
  - `saleControl == SUSPENDED` -> `SUSPENDED`
  - `saleControl == CLOSED || now > saleClose` -> `CLOSED`
  - `saleControl == NOT_OPEN || now < saleOpen` -> `NOT_YET_OPEN`
  - Otherwise -> `OPEN`
- **Bounded SQL Projection:** Exact same `CASE` expression evaluated in PostgreSQL using `Timestamp.from(clock.now())` (zero readiness aggregation, zero N+1, zero V45 migration).
- **DTO & Query Filter:**
  - `CruiseSummaryItem` includes `saleState: "NOT_YET_OPEN" | "OPEN" | "SUSPENDED" | "CLOSED"`.
  - Query param `saleState` accepts `NOT_YET_OPEN`, `OPEN`, `SUSPENDED`, `CLOSED`; public-only `SOLD_OUT` and unknown values return `400 Bad Request`.
- **Parity Verified:** Bit-for-bit equality against `GET /api/cruises/{id}` (`CruiseDetail.saleState`) across all 6 tested state combinations in `beR2Final_cruiseSummaryShipNameSearchAndCanonicalSaleStateParity`.

## Measured Query Complexity (Fixture vs Estimate)
- **Measured on PG17 Fixture (6 matching cruises):** `size=1` and `size=20` executed the **exact same JDBC statement count** (`sqlSize20 == sqlSize1 <= 6`, consisting of auth/session lookup + 2 constant data queries: `COUNT(*)` + `LIMIT/OFFSET`).
- **Production Estimate (241 cruises):** Legacy `GET /api/cruises` calls `detail(id)` per row (~2,400+ queries estimated); `GET /api/cruises/summary` executes 2 constant data queries regardless of fleet size.
- **Legacy Compatibility:** `GET /api/cruises` (`List<CruiseDetail>`) remains 100% untouched.
