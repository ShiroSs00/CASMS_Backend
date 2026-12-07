# CASMS Backend Acceptance Matrix (V55–V56 / V205–V206)

## 1. Implementation Coverage Matrix

| Area | Requirement | Implementation Artifacts | Status |
|---|---|---|---|
| **0. Migrations & CI** | Consolidated V55/V56 & Legacy V205/V206 + Checksum lock (`V55/V205 = -1165599464`, `V56/V206 = 1493722643`) | `V55__production_catalog_workforce_supplier_menus.sql`, `V205__...sql`, `V56__v55_supply_placement_contract_goods_and_pos_reversal.sql`, `V206__...sql`, `src/test/resources/flyway/migration-checksums.properties`, `scripts/CASMS_Production_Readiness_Audit.sql` | Implemented & Verified |
| **A1–A6. CRM Dossier, Snapshot & Fingerprint** | Full CRM read (`readForReview`, `visibleSubmittedSnapshot`, `StaffingWorkflowService`, `CruiseStaffService`, `CruiseServiceLocationService`, `CruiseInsuranceService`) + `menuPricesV3`, `workforceTeamsV3`, `workforceRequirementV3` in snapshot & insurance fingerprint | `CruiseMainflowService.java`, `CruiseInsuranceService.java`, `StaffingWorkflowService.java`, `CruiseStaffService.java`, `CruiseServiceLocationService.java` | Implemented & Verified |
| **B. Exact Supply–Area–POS Binding** | Resolve menu placement strictly per `supply_assignment_id` (`CruiseSupplyAssignment.area_id`, `terminal_id`, `SupplierServiceStation`), supporting 2 suppliers of the same `Service` on 2 areas & 2 POS terminals | `StaffingWorkflowService.java`, `CruiseServiceSupply.java`, `CruiseMainflowService.java`, `CruiseSupplierMenuService.java` | Implemented & Verified |
| **C. Workforce Teams, Requirements & Pre-V55 Preservation** | Full-trip effective dates, roster/role/revision drift, `credential_requirements` type matching, concurrent `FOR UPDATE` offering quota lock, date-change revalidation, pre-V55 approved dossier preservation | `SupplierWorkforceTeamService.java`, `CruiseSupplierWorkforceService.java`, `CruiseMainflowService.java` | Implemented & Verified |
| **D. Unified Cost Aggregation** | Shared `aggregateCruiseCostsVnd()` engine for `supplyCosts()` and `economicsForecast()` so `sum(costGroups) == totalCostVnd == projectedCostVnd`; dedup by `supply_assignment_id` / canonical `ALL_IN` group; explicit `menu_goods_included_in_contract`; `INCOMPLETE` on missing quantity/cost; baseline insurance included | `CruisePreparationService.java` | Implemented & Verified |
| **E. POS Availability, Tax & Refund vs Return** | Unified `checkLiveMenuAvailability()` in `availableMenuItems()` & `sellProduct()`, `TaxRateCatalog` (`VAT_STANDARD` fallback, no silent `VAT_REDUCED_ELIGIBLE`, transaction-date expiry), `FOR UPDATE` stock lock, `POST /pos/sales/{saleId}/reverse` (`REFUND_ONLY` no restock vs `PHYSICAL_RETURN` restock), no fake `ServiceRequest` | `PosDtos.java`, `PosController.java`, `PosRepository.java`, `PosService.java` | Implemented & Verified |

## 2. Verification & QA Status (PostgreSQL 16.15)

| Check | Status | Notes |
|---|---|---|
| `MigrationChecksumLockTest` (CI lock) | **PASS (3/3)** | Locks V1–V56 (consolidated) and V1–V206 (legacy) without mutating any previously applied migration |
| `V55FlywayMigrationQaTest` (Consolidated V54→V56, Fresh V56, Legacy V204→V206) | **PASS (1/1)** | All 3 paths migrated cleanly on real PostgreSQL 16.15; 18 workforce teams (0 `ACTIVE`), 3 requirements (0 `APPROVED`), 5 menus / 230 items (0 `ACTIVE`) |
| `CASMS_Production_Readiness_Audit.sql` on V56 & V206 | **PASS** | Exit 0 on both `qa_cons_upgrade` (V56) and `qa_legacy_upgrade` (V206); verified multi-vendor pricing, 12 isolated demo/internal suppliers, 0 auto-activated `ESTIMATE` records, 4 VN `TaxRateCatalog` policies |
| `V55WorkforceMenuPosUnitTest` | **PASS (6/6)** | Billing units (`TEAM_TRIP`/`TEAM_DAY`/`PERSON_TRIP`/`PERSON_DAY`), captain/role validation, `ESTIMATE` activation guards |
| `V55FullHttpE2ePostgresTest` (Full PostgreSQL 16.15 HTTP E2E) | **PASS (1/1)** | End-to-end QA-provenance setup → small team rejected (`CRUISE_WORKFORCE_CAPACITY_MISMATCH`) → `TEAM_TRIP` 60M/12 crew = 60M → 2 suppliers on `OP-SVC-007` with 2 menus on `OP-PROD-011` at POS A (55k) & POS B (70k) → Finance baseline insurance → CRM full read / cannot approve / unassigned CRM 403 → `sum(costGroups) == projectedCostVnd` (`COMPLETE`) → OPS snapshot → Booking & OnboardAccount → POS A & B sales (+10% VAT, no `ServiceRequest`, `OnboardTransaction` ledger = 412,500) → Cross-POS rejected (`POS_MENU_TERMINAL_MISMATCH`) → Concurrent 2-thread stock race (1×201, 1×409 `POS_STOCK_EXHAUSTED`) → `REFUND_ONLY` does NOT restock → Cancelled assignment rejected (`POS_ASSIGNMENT_CANCELLED`) → Pre-V55 approved cruise preserved |
| `V3EndToEndHttpPostgresIntegrationTest` + `V3FinalAcceptanceTest` (V3 Regression on V56) | **PASS (4/4)** | Full 986-line V3 HTTP lifecycle on PostgreSQL 16.15 (`casms_v3_e2e_qa` at V56) + V3 math acceptance unit suite passed with 0 regressions |

## 3. Production Data Blockers Requiring Real Business Evidence

Per `CASMS_BE_Implementation_Prompt.md`, **no `ESTIMATE` records were auto-activated** in SQL or Java:
1. **20 Supplier Candidates** (`ISEA`, `NMS`, `ASHICO`, `OCSS`, `HTA`, `HKCARE`, `SGT`, `VTR`, `DONG`, `STAR`, `HPT`, `VISHIPEL`, `DMT`, `SEN`, `LAV`, `TV`, `TVP`, `COOP`, `MMVN`, `BM`): seeded as `INACTIVE` / `PENDING`. OPS must verify legal entity, maritime/onboard qualification, signed contracts, and activate before operational use.
2. **18 Workforce Team Profiles** (`PRD26-*`): seeded as `ESTIMATE` with `offering_id = NULL` and zero fake roster members. OPS must link signed `ACTIVE` contract offerings, attach real verified `SupplierWorkforceMember` rosters with valid maritime credentials, and activate.
3. **3 Ship Workforce Requirements** (`PRD26-REQ-S/M/L`): seeded as `ESTIMATE` (budget assumptions only, not statutory safe manning). OPS must create and `APPROVE` ship-specific or ship-type requirements backed by Safe Manning Certificates.
4. **5 Supplier Menus / 230 Menu Items** (`PRD26-STAR-CAFE`, `PRD26-HPT-CAFE`, `PRD26-COOP-RETAIL`, `PRD26-MMVN-RETAIL`, `PRD26-LAV-PHOTO`): seeded as `ESTIMATE`. OPS must bind `ACTIVE` `MENU_ONLY`/`HYBRID` offerings, confirm real supplier cost/sale prices and `tax_code`, ensure linked `Product` records are `ACTIVE`, and activate.
5. **35 Shore Excursion Definitions**: seeded as `DRAFT` under `UNRESOLVED_SOURCE` placeholder. OPS must verify local tour operators, confirmed meeting points, capacity, and contracts.
