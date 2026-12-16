# CASMS CLEAN-04 — Final Acceptance Report

## 1. Metadata & Baseline
- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Base `main` SHA:** `256a230ae868dd1d86438cf1ba80a67532923623` (P03.1 PR #103)
- **Working Branch:** `clean/04-activity-service-residual`
- **Migration Lineage:** `V1–V29` (no edits to `V1–V28`; `V28` checksum `30138144`, `V27` checksum `1706821667`)
- **New Migration `V29`:** `V29__clean04_placement_lifecycle_and_shore_confirmation.sql` — Flyway checksum **`-911092722`**, `success = true`
- **Database Base Tables (`casms_core`):** **`87`** (`86` -> `87`, added `shore_trip_confirmation`)
- **Runtime HTTP Operations:** **`246`** (`239` -> `246`, `+7` operations, `246/246` OpenAPI & sequence-diagram parity)
- **HumanRoles:** **`9`** (`ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER`)
- **Production JAR SHA-256 (`casms-be01a-0.0.1-SNAPSHOT.jar`):** `705D269340AB088021E042005F92BD2F36CC59FC765040883A1BF05F403C8E02`

## 2. Verification Summary
| Gate | Result | Evidence |
|---|---|---|
| Fresh PostgreSQL 17 (`V1–V29`) + Hibernate `validate` | **90 / 90 PASS** (`0` failures, `0` errors, `0` skipped) | `artifacts/CLEAN-04/CLEAN04_FRESH_TEST.log` |
| Upgrade PostgreSQL 17 (`V28 @ 256a230a -> V29 @ HEAD`) | **90 / 90 PASS** (`0` failures, `0` errors, `0` skipped) | `artifacts/CLEAN-04/CLEAN04_UPGRADE_TEST.log` |
| New CLEAN-04 Integration Suite (`PostgresClean04ActivityServiceTest`) | **5 / 5 PASS** | Included in Fresh & Upgrade runs |
| OpenAPI Parity (`BE03_OPENAPI.json` & `CLEAN04_OPENAPI.json`) | **246 / 246 PASS** (`BE02_OPENAPI.json` `61/61` intact) | `PostgresFleetTest`, `PostgresCatalogTest` |
| Sequence Diagram Parity (`BE03_API_INVENTORY.md`) | **246 / 246 PASS** | `PostgresFleetTest` |
| Production JAR Build (`mvn -DskipTests package`) | **PASS** | SHA-256 `705D269340AB088021E042005F92BD2F36CC59FC765040883A1BF05F403C8E02` |
| Deployment Safety (`sync-codecommit.yml`) | **MANUAL ONLY** (`workflow_dispatch`, `0` automatic runs) | `.github/workflows/sync-codecommit.yml` unchanged |

## 3. Summary of Implemented Changes
1. **CLEAN04-00 (P03.1 Residual Closure — D01, D02, D03, D06):**
   - **D01:** Added `CruiseRevisionResponseAdvice.java` (`@RestControllerAdvice`) emitting `X-Cruise-Revision` and `ETag: "<rev>"` headers on every successful `POST`/`PUT`/`PATCH`/`DELETE` under `/api/cruises/{id}/...`.
   - **D02:** Corrected stale `/itinerary/commit` documentation references to `PUT /api/cruises/{id}/itinerary` in `artifacts/P03.1/P03_1_REVISION_CONTRACT.md`, `P03_1_API_CHANGELOG.md`, and `P03_1_FE_HANDOFF.md`.
   - **D03 & D06:** Verified true multi-threaded concurrent write contention (`CompletableFuture` + `CountDownLatch`) on `DRAFT` cruise planning mutations in `PostgresClean04ActivityServiceTest`, proving atomic `SELECT ... FOR UPDATE` serialization and `409 Conflict` rejection on stale `If-Match`.
2. **`SHIP_INCLUDED` Detail Endpoint (`GET /api/internal/ship-activities/{id}`):**
   - Added read-only detail endpoint in `FleetApi.java` delegating to `SupplierContent.readShipActivity()` (preserving `BE02_OPENAPI.json` `61`-op lock on `CatalogApi`).
3. **Offering Placement Lifecycle (`V29` + `FleetLocations.java` + `FleetApi.java`):**
   - Added `status` (`ACTIVE`/`RETIRED`) and `revision` columns, partial unique index `one_onboard_placement_per_area (ship_id, area_id) WHERE ship_id IS NOT NULL AND status = 'ACTIVE'`, `offering_placement_revision` trigger, and updated `guard_offering_placement()` allowing ASM lifecycle edits while keeping placement identity immutable.
   - Added 4 endpoints: `GET /api/ships/{id}/offering-placements/{placementId}` (with `affectedCruiseIds`, `affectedWindowCount`, `affectedPosCount`), `PATCH /api/ships/{id}/offering-placements/{placementId}`, `POST /api/ships/{id}/offering-placements/{placementId}/retire`, and `DELETE /api/ships/{id}/offering-placements/{placementId}` (blocked if referenced by any cruise/window/POS).
   - Updated `CruisePlanningService.updateOffering()` to reject `RETIRED` placements (`409`).
4. **Trip-Specific Shore Supplier Confirmation (`D04`, `V29` + `ItineraryService.java` + `ItineraryApi.java`):**
   - Created `casms_core.shore_trip_confirmation` with composite FK `(cruise_port_id, cruise_id) -> cruise_port(id, cruise_id)` and unique interval constraint.
   - Added `GET /api/cruises/{id}/shore-confirmations` and `POST /api/cruises/{id}/shore-confirmations`, integrated into `ItineraryService.validateOfferingWindowRules()`.
5. **Supplier & ASM Dashboards & Tenant Isolation:**
   - Verified `GET /api/supplier/me/analytics` and `GET /api/internal/suppliers/{supplierId}/dashboard` parity on `SupplierDetailedDashboard` (`commercialGrossVnd`, `utilizationPercent = null` on zero denominator) and strict tenant isolation (`403`/`404` across suppliers).
6. **Deferred Dependency:**
   - `P04-DEP-01` (`Public Package Benefit Projection`) remains explicitly **`DEFERRED_TO_P04`**.

## 4. CLEAN-04 Acceptance Flags
- `CLEAN04_P03_RESIDUAL_PASS`: **PASS**
- `CLEAN04_OFFERING_PASS`: **PASS**
- `CLEAN04_SHIP_INCLUDED_PASS`: **PASS**
- `CLEAN04_PLACEMENT_PASS`: **PASS**
- `CLEAN04_SUPPLIER_AVAILABILITY_PASS`: **PASS**
- `CLEAN04_SUPPLIER_DASHBOARD_PASS`: **PASS**
- `CLEAN04_ASM_DASHBOARD_PASS`: **PASS**
- `CLEAN04_RBAC_PASS`: **PASS**
- `CLEAN04_UI_API_COVERAGE_PASS`: **PASS**
- `CLEAN04_REGRESSION_PASS`: **PASS**
- `CLEAN04_CORE_PASS`: **PASS**
- `CLEAN04_MAIN_MERGED`: **PENDING_PR_MERGE** (updated upon PR merge)
- `P04_DEP_01_DEFERRED`: **DEFERRED_TO_P04**
