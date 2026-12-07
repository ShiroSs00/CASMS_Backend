# CASMS Backend — FE Handoff (V55 / V205: CRM Full Dossier, Workforce Teams, Supplier Menus & Multi-Item POS)

- **Branch**: `feat/v55-production-workforce-menus` (branched from `origin/main` `0b2117ce1490eff8002acc061e9b3c386382e452`)
- **Flyway Migrations**:
  - Consolidated: `src/main/resources/db/migration/V55__production_catalog_workforce_supplier_menus.sql`
  - Legacy: `src/main/resources/db/legacy-migration/V205__production_catalog_workforce_supplier_menus.sql`
  - Audit (read-only): `scripts/CASMS_Production_Readiness_Audit.sql`
- **API Base Prefix**: `/api` (via `server.servlet.context-path: /api`)
- **Authoritative Pricing Rule**: FE MUST NEVER compute authoritative prices, taxes, or totals. Always render values returned by BE (`menuPricesV3`, `/api/pos/menu-items`, `/api/cruise-plans/{cruiseId}/economics-forecast`).

---

## 1. CRM Full Dossier Read Access (Section A)

Assigned CRM coordinator (`Cruise.preparation_coordinator_id = currentUserId`) now reads the full draft & submitted cruise dossier (areas, decks, cabins, terminals, staff, assignments, insurance, service locations, workforce, menus, costs) with **strict read-only scope** (no OPS approval, no HR assignment, no Ship Manager placement edits, no Finance insurance writes). Unassigned CRM receives `403`.

| Endpoint | Method | Roles / Permissions | Object Scope | Key Changes |
|---|---|---|---|---|
| `/api/cruise-plans/{cruiseId}` | `GET` | `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER` + `CRUISE_READ` | Assigned CRM coordinator or assigned OPS (`403` outside scope) | `submittedSnapshot` no longer strips `area_id`, `deck_id`, `cabin_id`, `terminal_id`, `staff_ids`, `assigned_user_ids` for assigned CRM. Snapshot now also includes `menuPricesV3` and `workforceTeamsV3`. |
| `/api/staffing-requests/{requestId}` | `GET` | `CRUISE_MANAGER` (V3), `SHIP_MANAGER`, `OPERATIONS_MANAGER`, `HR_MANAGER` | Assigned CRM coordinator for V3 | Full detailed V3 staffing snapshot before & after submit. |
| `/api/staffing-requests/{requestId}/review-details` | `GET` | Same as above | Assigned CRM coordinator for V3 | Full ship/cabins/areas/terminals/activities/roster details. |
| `/api/staffing-requests/{requestId}/resource-health` | `GET` | Same as above | Assigned CRM coordinator for V3 | Full shared physical resources and staff conflict diagnostics. |
| `/api/cruise/{cruiseId}/staff` | `GET` | `CRUISE_STAFF_READ` (`CRUISE_MANAGER` granted read-only) | Assigned CRM coordinator (`403` outside scope) | CRM granted `CRUISE_STAFF_READ` in `RolePermissionInitializer`; NO `CRUISE_STAFF_ASSIGN`/`REMOVE`. |
| `/api/cruise/{cruiseId}/service-locations` | `GET` | `CRUISE_READ` | Assigned CRM coordinator (read-only) | Returns `decks`, `requests`, `actualPlacements` with `canPropose=false`, `canReview=false`, `canAssign=false`. |
| `/api/cruise-plans/{cruiseId}/insurance` | `GET` | `FINANCE_OFFICER`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER` | Assigned Finance / CRM / OPS (`403` `INSURANCE_READ_SCOPE_FORBIDDEN`) | Read/write split. Returns full baseline (`supplierId`, `supplierName`, `riskLevel`, `assessmentNote`, `premiumPerPersonDayVnd`, `sumInsuredVnd`, `validFrom`, `validTo`, `policyReference`, `coverageTerms`, `exclusions`, `status`) + `optionalAddons[]`. Writes (`PUT /baseline`, `POST /optional-addons`) remain `FINANCE_OFFICER` only. |

---

## 2. Supplier Workforce Teams & Ship Workforce Requirements (Section C)

### 2.1 OPS Management APIs

| Endpoint | Method | Role / Authority | Description |
|---|---|---|---|
| `/api/suppliers/{supplierId}/workforce-teams` | `GET` | `OPERATIONS_MANAGER` + `SUPPLIER_READ` | List all teams (`ESTIMATE`, `DRAFT`, `ACTIVE`, `RETIRED`) with `actualRosterCount`, `roleCounts`, `members[]`. |
| `/api/suppliers/{supplierId}/workforce-teams/{teamId}` | `GET` | `OPERATIONS_MANAGER` + `SUPPLIER_READ` | Get single team profile & roster. |
| `/api/suppliers/{supplierId}/workforce-teams` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Create `DRAFT` team. Validates `sum(roleCounts) == plannedHeadcount`, `SHIP_CREW` has `CAPTAIN == 1`. |
| `/api/suppliers/{supplierId}/workforce-teams/{teamId}` | `PUT` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Update `DRAFT`/`ESTIMATE` team with `expectedRevision`. `ACTIVE`/`RETIRED` are immutable (`409 WORKFORCE_TEAM_IMMUTABLE`). |
| `/api/suppliers/{supplierId}/workforce-teams/{teamId}/members` | `PUT` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Replace roster (`memberIds[]`, `expectedRevision`). Every member must belong to `supplierId`. |
| `/api/suppliers/{supplierId}/workforce-teams/{teamId}/activate` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Activate team. Requires `ACTIVE`+`VERIFIED` supplier, `ACTIVE` contract offering, full `ACTIVE` roster matching `roleCounts`, valid maritime credentials & 1 `CAPTAIN` for `SHIP_CREW`. |
| `/api/suppliers/{supplierId}/workforce-teams/{teamId}/retire` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Retire team. |
| `/api/workforce-requirements` | `GET` | `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`, `FINANCE_OFFICER` | List ship/ship-type workforce requirements (`?shipId=&shipTypeId=&status=`). |
| `/api/workforce-requirements` | `POST` | `OPERATIONS_MANAGER` | Create `DRAFT` requirement. |
| `/api/workforce-requirements/{requirementId}` | `PUT` | `OPERATIONS_MANAGER` | Update `DRAFT` requirement with `expectedRevision`. |
| `/api/workforce-requirements/{requirementId}/approve` | `POST` | `OPERATIONS_MANAGER` | Approve requirement (sets `approvedBy`, `approvedAt`). Rejects direct `ESTIMATE` approval (`422 WORKFORCE_REQUIREMENT_ESTIMATE_NOT_APPROVABLE`). |
| `/api/workforce-requirements/{requirementId}/retire` | `POST` | `OPERATIONS_MANAGER` | Retire requirement. |

### 2.2 CRM Cruise Workforce Selection APIs

| Endpoint | Method | Role / Authority | Key DTO Extensions |
|---|---|---|---|
| `/api/cruise-plans/{cruiseId}/supplier-workforce/options` | `GET` | `CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT` | Additive fields: `teams[]` (`teamId`, `teamCode`, `teamName`, `teamType`, `revision`, `offeringId`, `pricingUnit`, `unitCostVnd`, `billableDays`, `billableQuantity`, `estimatedTotalCostVnd`, `plannedHeadcount`, `actualRosterCount`, `roleCounts`, `members[]`, `selectable`, `blockers[]`), `requirement`, `requirementBlockers[]`. |
| `/api/cruise-plans/{cruiseId}/supplier-workforce` | `GET` | `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `FINANCE_OFFICER` | `assignments[]` now include `teamId`, `teamCode`, `teamName`, `teamRevisionSnapshot`, `headcountSnapshot`, `billableDaysSnapshot`, `pricingUnit`, `quantity`, `unitCostVnd`, `totalCostVnd`, `currency`; plus `requirement` and `blockers[]`. |
| `/api/cruise-plans/{cruiseId}/supplier-workforce` | `POST` | `CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT` | Supports **Team selection** (`{ teamId, expectedTeamRevision }`) OR **Individual selection** (`{ offeringId, duty, memberIds }`). |
| `/api/cruise-plans/{cruiseId}/supplier-workforce/{assignmentId}` | `DELETE` | `CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT` | Cancel draft assignment and release roster windows. |

### 2.3 Contractual Billing Units & Cost Aggregation
- `chargeableDays` = inclusive calendar days in `Asia/Ho_Chi_Minh` from `departure_datetime` to `return_datetime - 1µs` (minimum 1).
- `TEAM_TRIP` → `quantity = 1` (e.g., 60,000,000 VND for 12 crew = 60,000,000 VND total).
- `TEAM_DAY` → `quantity = chargeableDays`.
- `PERSON_TRIP` → `quantity = headcount`.
- `PERSON_DAY` → `quantity = headcount * chargeableDays`.
- `GET /api/cruise-plans/{cruiseId}/supply-costs` now includes additive `costGroups[]` (`VESSEL`, `FUEL_MOVEMENT`, `PORT_BERTH_AGENCY`, `SHIP_CREW`, `HOUSEKEEPING`, `COMPANY_STAFF`, `SERVICE`, `ACTIVITY`, `SHORE_TOUR`, `INSURANCE`, `MENU_GOODS`, `OTHER`).
- `GET /api/cruise-plans/{cruiseId}/economics-forecast` treats hired workforce teams as `FIXED`, deduplicates `ALL_IN` labor lines by `supply_assignment_id` and role codes, adds non-`ALL_IN` menu goods forecast COGS (`planned_quantity * unit_cost_snapshot_vnd`), and includes confirmed baseline insurance if not already entered manually.

---

## 3. Supplier Menus & Cruise Menu Pricing (Sections D1–D2)

### 3.1 Offering `fulfillmentMode`
- `POST /api/suppliers/{id}/contracts/{contractId}/offerings` accepts optional `fulfillmentMode`: `SERVICE_ONLY` (default), `MENU_ONLY`, `HYBRID`. Only allowed on service offerings (`serviceId != null`).

### 3.2 OPS Supplier Menu APIs

| Endpoint | Method | Role / Authority | Description |
|---|---|---|---|
| `/api/suppliers/{supplierId}/menus` | `GET` | `OPERATIONS_MANAGER` + `SUPPLIER_READ` | List menus (`?serviceId=&menuCode=&status=`) with `items[]`. |
| `/api/suppliers/{supplierId}/menus/{menuId}` | `GET` | `OPERATIONS_MANAGER` + `SUPPLIER_READ` | Menu detail with items. |
| `/api/suppliers/{supplierId}/menus` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Create `DRAFT` menu (auto-increments `version` per `(supplierId, menuCode)`). |
| `/api/suppliers/{supplierId}/menus/{menuId}` | `PUT` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Update `DRAFT`/`ESTIMATE` menu metadata with `expectedVersion`. |
| `/api/suppliers/{supplierId}/menus/{menuId}/items` | `PUT` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Replace all draft items (`expectedVersion`, `items[]`). Validates `Product`, `TaxRateCatalog`, `unique(menuId, itemCode)`. Never mutates `Product.unit_price`. |
| `/api/suppliers/{supplierId}/menus/{menuId}/new-version` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Clone `ACTIVE`/`RETIRED` menu + items into a new `DRAFT` version. |
| `/api/suppliers/{supplierId}/menus/{menuId}/activate` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Activate `DRAFT` menu. Rejects `ESTIMATE` (`422 SUPPLIER_MENU_ESTIMATE_NOT_ACTIVATABLE`), requires `ACTIVE`+`VERIFIED` supplier, `ACTIVE` `MENU_ONLY`/`HYBRID` offering, `ACTIVE` products, valid `taxCode`. |
| `/api/suppliers/{supplierId}/menus/{menuId}/retire` | `POST` | `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE` | Retire menu version. |

### 3.3 ASM / Cruise Menu Selection APIs

| Endpoint | Method | Role / Authority | Description |
|---|---|---|---|
| `/api/cruise-plans/{cruiseId}/service-supply/{scheduleId}/menu-options` | `GET` | `ACTIVITY_SERVICE_MANAGER`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `FINANCE_OFFICER` | Lists `ACTIVE` menus for the assigned `(supplierId, offeringId, serviceId)` + current selections. |
| `/api/cruise-plans/{cruiseId}/service-supply/{scheduleId}/menu` | `PUT` | `ACTIVITY_SERVICE_MANAGER` | Save menu selection (`assignmentId`, `menuId`, `expectedMenuVersion`, `expectedAssignmentRevision`, `items[{menuItemId, proposedSaleAmountVnd, proposedSaleReason, plannedQuantity, stockLimit}]`). Requires `proposedSaleReason` when price differs from `referenceSalePriceVnd`. |
| `/api/cruise-plans/{cruiseId}/service-supply/menus` | `GET` | `ACTIVITY_SERVICE_MANAGER`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `FINANCE_OFFICER` | List all active menu selections across the cruise with placement (`areaId`, `terminalId`). |

---

## 4. POS Multi-Item PRODUCT Sales (Section D3)

| Endpoint | Method | Role / Authority | Description |
|---|---|---|---|
| `/api/pos/menu-items` | `GET` | `POS_ACCESS` + `X-POS-Session` | Lists OPS-approved menu items placed on the current POS terminal & area for the active cruise. Returns `selectionId`, `productId`, `displayName`, `portionDescription`, `approvedUnitPrice`, `taxCode`, `taxIncluded`, `stockLimit`, `soldQuantity`, `remainingStock`, `available`, `approvalRevision`. **Never exposes `unitCostVnd`.** |
| `/api/pos/sales` | `POST` | `POS_ACCESS` + `X-POS-Session` | Supports `saleKind: "SERVICE"` (default, `quantity=1`, requires `serviceId`, blocks `MENU_ONLY` services) OR `saleKind: "PRODUCT"` (requires `menuItemSelectionId`, `quantity >= 1`, `serviceId=null`, `scheduleId=null`, optional `reviewedUnitPrice`, `expectedApprovalRevision`). Creates NO `ServiceRequest`. |
| `/api/pos/sales/reviewed` | `POST` | `POS_ACCESS` + `X-POS-Session` | Same as `/pos/sales`, requiring reviewed unit price confirmation (409 `POS_PRICE_CHANGED` on mismatch). |
| `/api/pos/sales/{saleId}/reverse` | `POST` | `POS_ACCESS` (`SERVICE_SALE`) + `X-POS-Session` | Reverse a `PRODUCT` POS sale with explicit `reversalKind`: `"REFUND_ONLY"` (default — refunds guest ledger without restoring stock for consumed goods) or `"PHYSICAL_RETURN"` (refunds and restores remaining stock), plus `reason`. |
| `/api/servicepackage/products/{id}/sales` | `POST` | Legacy (Retired) | Returns `410 GONE` directing callers to `POST /api/pos/sales` (`saleKind=PRODUCT`). |

### V56 / V206 Integration Updates for FE
- **Exact per-assignment Service/Menu Placement**: `ServicePlacementInput` now accepts optional `supplyAssignmentId` so Ship Manager can bind two distinct suppliers of the same `Service` on the same cruise to two different areas & POS terminals (`CruiseSupplyAssignment.area_id`, `terminal_id`). `LONG_TERM` offerings automatically inherit their `SupplierServiceStation` per assignment.
- **Unified Cost Groups & Economics Forecast**: `GET /cruises/{cruiseId}/preparation/supply-costs` and `GET /cruises/{cruiseId}/preparation/economics-forecast` share one aggregation engine (`costGroups[]` with `group`, `amountVnd`, `items`, `fixedVnd`, `variableVnd`; `sum(costGroups.amountVnd) == totalCostVnd == projectedCostVnd`). `SupplierContractOffering.menuGoodsIncludedInContract` (`boolean`, default `false`) explicitly controls whether menu COGS is covered by an `ALL_IN` contract. Missing planned quantity or unit cost marks the forecast `INCOMPLETE`.
- **Standardized Product Tax**: Unclassified products never default to `VAT_REDUCED_ELIGIBLE` (8%); they require an explicit active `taxCode` or fall back to `VAT_STANDARD` (10%) at the transaction date (`Asia/Ho_Chi_Minh`), failing with `422 TAX_CATALOG_POLICY_MISSING` if missing or expired.
- **Workforce Requirement Snapshot & Pre-V55 Compatibility**: `CruisePlanReview.snapshot` now records `workforceRequirementV3` (even for individual hires) and validates full-trip effective dates, `credential_requirements` types, roster/revision drift, and concurrent offering quota. Pre-V55 approved cruise dossiers remain valid without retroactive invalidation.

### Key Error Codes for FE Handling
- `403`: `INSURANCE_READ_SCOPE_FORBIDDEN`, `CRUISE_WORKFORCE_SCOPE_FORBIDDEN`, `CRUISE_MENU_SCOPE_FORBIDDEN`, `STAFFING_READ_FORBIDDEN`
- `409`: `WORKFORCE_TEAM_REVISION_STALE`, `WORKFORCE_OFFERING_QUOTA_EXCEEDED`, `CRUISE_WORKFORCE_OVERLAP`, `CRUISE_WORKFORCE_CAPTAIN_COUNT`, `SUPPLIER_MENU_IMMUTABLE`, `MENU_ASSIGNMENT_REVISION_STALE`, `MENU_VERSION_STALE`, `MENU_PRICE_NOT_APPROVED`, `POS_MENU_TERMINAL_MISMATCH`, `POS_ASSIGNMENT_CANCELLED`, `POS_MENU_CONTRACT_INVALID`, `POS_PRICE_CHANGED`, `POS_STOCK_EXHAUSTED`, `POS_SALE_ALREADY_REVERSED`, `POS_IDEMPOTENCY_CONFLICT`, `SERVICE_MENU_ONLY_USE_PRODUCT_SALE`
- `422`: `WORKFORCE_REQUIREMENT_MISSING`, `WORKFORCE_REQUIREMENT_AMBIGUOUS`, `WORKFORCE_REQUIREMENT_ESTIMATE_NOT_APPROVABLE`, `WORKFORCE_CREDENTIAL_TYPE_MISMATCH`, `WORKFORCE_TEAM_NOT_ACTIVE`, `SUPPLIER_MENU_ESTIMATE_NOT_ACTIVATABLE`, `MENU_ITEM_PRICE_REASON_REQUIRED`, `POS_PRODUCT_INACTIVE`, `POS_REVERSE_PRODUCT_ONLY`, `TAX_CATALOG_POLICY_MISSING`

---

## 5. End-to-End Sequence Diagram (V3 + Teams + Supplier Menus + POS)

```mermaid
sequenceDiagram
    participant OPS as Operations Manager
    participant CRM as CRM Coordinator
    participant ASM as Activity/Service Mgr
    participant FIN as Finance Officer
    participant SM as Ship Manager
    participant POS as POS Staff

    OPS->>OPS: Configure Supplier Contract, Offering (MENU_ONLY/HYBRID), Roster
    OPS->>OPS: Create & Activate SupplierWorkforceTeam (real offering + full roster)
    OPS->>OPS: Create & Approve ShipWorkforceRequirement (ship/shipType + evidence)
    OPS->>OPS: Create, Populate & Activate SupplierMenu (v1, ACTIVE products, valid taxCode)
    CRM->>CRM: GET /supplier-workforce/options -> POST /supplier-workforce (teamId + expectedTeamRevision)
    ASM->>ASM: Select service offering -> GET /menu-options -> PUT /service-supply/{scheduleId}/menu
    FIN->>FIN: Confirm baseline insurance -> PUT /insurance/baseline (reads menu/workforce fingerprint)
    SM->>SM: Place services on ship areas & POS terminals
    CRM->>CRM: Read full dossier (GET /cruise-plans/{id}, /review-details, /staff, /service-locations, /insurance, /menus)
    CRM->>OPS: POST /cruise-plans/{id}/submit (snapshots menuPricesV3 + workforceTeamsV3)
    OPS->>OPS: POST /cruise-plans/{id}/approve -> open sale
    POS->>POS: GET /api/pos/menu-items (terminal/area scoped, no cost)
    POS->>POS: POST /api/pos/sales (saleKind=PRODUCT, menuItemSelectionId, qty=3) -> Charge + OnboardTransaction (no ServiceRequest)
```
