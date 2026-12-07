# CASMS Backend Acceptance Matrix (V55 / V205)

## 1. Implementation Coverage Matrix

| Area | Requirement | Implementation Artifacts | Status |
|---|---|---|---|
| **0. Migration** | Consolidated V55 & Legacy V205 verbatim from `CASMS_Production_Master_Data_V55.sql` + Audit script | `src/main/resources/db/migration/V55__production_catalog_workforce_supplier_menus.sql`, `src/main/resources/db/legacy-migration/V205__production_catalog_workforce_supplier_menus.sql`, `scripts/CASMS_Production_Readiness_Audit.sql` (SHA-256 identical) | Implemented |
| **A1. CRM Dossier** | `CruiseMainflowService.visibleSubmittedSnapshot()` & object scope | `CruiseMainflowService.java` (`readForReview`, `visibleSubmittedSnapshot`) | Implemented |
| **A2. V3 Staffing Read** | `StaffingWorkflowService.mayReadDetailed()` for `detail`, `review-details`, `resource-health` | `StaffingWorkflowService.java`, `AssignedCruiseManagers.java` | Implemented |
| **A3. Staff & Locations** | `CRUISE_STAFF_READ` for CRM (no assign/remove), scoped `listStaff` & `service-locations` | `RolePermissionInitializer.java`, `CruiseStaffService.java`, `CruiseServiceLocationService.java` | Implemented |
| **A4. Insurance Read/Write** | Split read (`FINANCE`, `CRM`, `OPS`) vs write (`FINANCE`), full baseline + optional addons DTO | `CruiseInsuranceController.java`, `CruiseInsuranceService.java` | Implemented |
| **A5–A6. Snapshot & Fingerprint** | Include `menuPricesV3` & `workforceTeamsV3` in plan snapshot & insurance fingerprint | `CruiseMainflowService.java`, `CruiseInsuranceService.java` | Implemented |
| **C. Workforce Teams & Req** | OPS CRUD + activate for `SupplierWorkforceTeam` & `ShipWorkforceRequirement` | `SupplierWorkforceTeamService.java`, `SupplierWorkforceTeamController.java` | Implemented |
| **C. Cruise Team Selection** | `options()`, `selectTeam()`, `readinessBlockers()`, billing units (`TEAM_TRIP`, `TEAM_DAY`, `PERSON_TRIP`, `PERSON_DAY`) | `CruiseSupplierWorkforceService.java`, `CruiseSupplierWorkforceController.java` | Implemented |
| **C. Cost Aggregation** | Grouped VND costs, `ALL_IN` dedup, non-`ALL_IN` menu forecast COGS, baseline insurance | `CruisePreparationService.java` (`supplyCosts`, `economicsForecast`) | Implemented |
| **D1. Supplier Menus** | `fulfillment_mode` on offering, versioned `SupplierMenu` & `SupplierMenuItem`, multi-vendor pricing on shared `Product` | `SupplierService.java`, `SupplierController.java`, `SupplierMenuService.java`, `SupplierMenuController.java` | Implemented |
| **D2. Cruise Menus & Pricing** | ASM `menu-options` & `PUT /menu`, `menuPricesV3` snapshot, `ApprovedProgramPriceService.findApprovedMenuPrice()` | `CruiseSupplierMenuService.java`, `CruiseServiceSupplyController.java`, `CruiseServiceSupply.java`, `CruiseMainflowService.java`, `ApprovedProgramPriceService.java` | Implemented |
| **D3. POS PRODUCT Sales** | `GET /api/pos/menu-items`, `POST /api/pos/sales` & `/reviewed` (`saleKind=PRODUCT`), stock lock, `TaxRateCatalog`, no fake `ServiceRequest`, `MENU_ONLY` guard, legacy `/products/{id}/sales` -> `410 GONE` | `PosDtos.java`, `PosController.java`, `PosRepository.java`, `PosService.java`, `ServicepackageController.java` | Implemented |

## 2. Verification & QA Status

| Check | Status | Notes |
|---|---|---|
| Maven compilation (`mvn clean test-compile`, 907 main + 207 test files) | **PASS** | Compiled cleanly with Java 21 / Maven 3.9.16 |
| Unit tests (`V55WorkforceMenuPosUnitTest` + `RolePermissionInitializerTest` + `PosRequestValidationTest`) | **PASS (20/20)** | Covers billing units (`TEAM_TRIP`/`TEAM_DAY`/`PERSON_TRIP`/`PERSON_DAY`), team/captain/role validation, `ESTIMATE` activation guards, CRM `CRUISE_STAFF_READ` without assign/remove, POS `PRODUCT` DTO & request validation |
| PostgreSQL 16.15 QA Flyway (`V55FlywayMigrationQaTest`: V54→V55 upgrade, Fresh V55, Legacy V204→V205) | **PASS** | All 3 paths migrated cleanly: 75 services, 36 activities, 120 products, 35 shore tours, 20 supplier candidates, 18 workforce teams (0 `ACTIVE`), 3 requirements (0 `APPROVED`), 5 supplier menus / 230 items (0 `ACTIVE`), 0 port-destination blockers |
| `CASMS_Production_Readiness_Audit.sql` & V55 Idempotency (2nd run in `--single-transaction`) | **PASS** | Post-V55 audit exit 0, Post-V205 audit exit 0, UTF-8 2nd-run idempotency exit 0; multi-vendor pricing verified (`OP-PROD-011` min 55,000 / max 70,000 across 2 providers) |
| Spring Boot + Hibernate `ddl-auto=validate` + MockMvc on PostgreSQL 16.15 (`V55PostgresE2eTest`) | **PASS** | Verified schema validation (98 JPA repositories), `ESTIMATE` activation guards (422), multi-vendor `OP-PROD-011`, CRM `CRUISE_STAFF_READ` without assign/remove, and legacy `/servicepackage/products/{id}/sales` blocked |

## 3. Production Data Blockers Requiring Real Business Evidence

Per `CASMS_BE_Implementation_Prompt.md`, **no `ESTIMATE` records were auto-activated** in SQL or Java:
1. **20 Supplier Candidates** (`ISEA`, `NMS`, `ASHICO`, `OCSS`, `HTA`, `HKCARE`, `SGT`, `VTR`, `DONG`, `STAR`, `HPT`, `VISHIPEL`, `DMT`, `SEN`, `LAV`, `TV`, `TVP`, `COOP`, `MMVN`, `BM`): seeded as `INACTIVE` / `PENDING`. OPS must verify legal entity, maritime/onboard qualification, signed contracts, and activate before operational use.
2. **18 Workforce Team Profiles** (`PRD26-*`): seeded as `ESTIMATE` with `offering_id = NULL` and zero fake roster members. OPS must link signed `ACTIVE` contract offerings, attach real verified `SupplierWorkforceMember` rosters with valid maritime credentials, and activate.
3. **3 Ship Workforce Requirements** (`PRD26-REQ-S/M/L`): seeded as `ESTIMATE` (budget assumptions only, not statutory safe manning). OPS must create and `APPROVE` ship-specific or ship-type requirements backed by Safe Manning Certificates.
4. **5 Supplier Menus / 230 Menu Items** (`PRD26-STAR-CAFE`, `PRD26-HPT-CAFE`, `PRD26-COOP-RETAIL`, `PRD26-MMVN-RETAIL`, `PRD26-LAV-PHOTO`): seeded as `ESTIMATE`. OPS must bind `ACTIVE` `MENU_ONLY`/`HYBRID` offerings, confirm real supplier cost/sale prices and `tax_code`, ensure linked `Product` records are `ACTIVE`, and activate.
5. **35 Shore Excursion Definitions**: seeded as `DRAFT` under `UNRESOLVED_SOURCE` placeholder. OPS must verify local tour operators, confirmed meeting points, capacity, and contracts.
