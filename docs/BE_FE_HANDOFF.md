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
| `/api/pos/sales/{saleId}/reverse` | `POST` | `POS_ACCESS` (`SERVICE_SALE`) + `X-POS-Session` | Reverse a `PRODUCT` POS sale with explicit `reversalKind`: `"REFUND_ONLY"` (default — refunds guest ledger without restoring stock) or `"PHYSICAL_RETURN"` (refunds and restores only `returnedQuantity` — defaults to full sale qty if omitted, must be `1..sale.quantity`), plus required non-blank `reason`. Posts `TransactionType.VOID` linked via `original_transaction_id`, preserves `Charge` rows, writes `audit_log` (`POS_PRODUCT_SALE_REVERSED`), blocks `CLOSED` accounts and duplicate reversals (`409`). |
| `/api/servicepackage/products/{id}/sales` | `POST` | Legacy (Retired) | Returns `410 GONE` directing callers to `POST /api/pos/sales` (`saleKind=PRODUCT`). |

### V56–V57 / V206–V207 Integration Updates for FE
- **Exact per-assignment Service/Menu Placement**: `ServicePlacementInput` accepts `supplyAssignmentId` — and **requires** `supplyAssignmentId` (`422 STAFFING_SUPPLY_ASSIGNMENT_REQUIRED`) whenever 2+ active `CruiseSupplyAssignment` rows share the same `Service` on a cruise. `CruiseSupplyAssignment.(area_id, terminal_id)` is authoritative for V3; `placeAreaPos(detach=true)` and `PosService.relocateTerminal()` clear stale `terminal_id` on affected assignments and bump staffing revision/fingerprint. Readiness and POS validate live physical `ShipModel(READY) -> ShipModelObject -> enabled PosTerminal(SERVICE_SALE)` links (`area_object_id` or enabled `PosTerminalArea`).
- **Fulfillment Mode Consistency (`SERVICE_ONLY`, `MENU_ONLY`, `HYBRID`)**: Validated per `supplyAssignmentId` / `offeringId` / `scheduleId`. Adding a `MENU_ONLY` schedule to a service bundle returns `422 SERVICE_MENU_ONLY_NOT_PACKAGABLE`; reserving a `ServiceRequest` on a `MENU_ONLY` schedule returns `409 SERVICE_MENU_ONLY_NO_SERVICE_REQUEST`. Another supplier providing `SERVICE_ONLY` or `HYBRID` on the same `Service` remains packagable and sellable.
- **Offering Flag & Unified Economics Forecast**: `POST /suppliers/{supplierId}/contracts/{contractId}/offerings` and offering read responses expose `menuGoodsIncludedInContract` (`boolean`, default `false`). `GET /cruises/{cruiseId}/preparation/economics-forecast` adds `projectedMenuRevenueVnd` (net of VAT, distinguishing `tax_included`), deduplicates costs strictly by `supply_assignment_id`, validates `plannedQuantity <= stockLimit` (else `INCOMPLETE`), and guarantees `sum(costGroups.amountVnd) == totalCostVnd == projectedCostVnd`.
- **POS Refund, Ledger, Invoice & Settlement Sync**: `POST /api/pos/sales/{saleId}/reverse` accepts optional `returnedQuantity` for `PHYSICAL_RETURN`, posts `VOID` linked to `original_transaction_id`, and keeps historical `Charge` rows intact. `InvoiceService.generateOnboardInvoice()` nets voided/refunded charges on `PreliminaryFolio`/`FinalStatement` (non-negative lines) and supports `AdjustmentStatement` (new version with signed negative reversal lines, never mutating prior issued invoices). `InternationalCruisePaymentService.initiateSettlement()` maps `VOID` transactions to `SettlementItem.itemType = "REVERSAL"` and reconciles `outstandingBalance` identically to invoice `snapshotNetAmountDue`.
- **Workforce Quota Locking & Structured Credentials**: `SupplierWorkforceMember.credential_type` (V57/V207) is matched directly against `ShipWorkforceRequirement.credential_requirements` (legacy `credential_reference` prefix fallback only when `credential_type` is null). Concurrent quota (`TEAM_*` = 1 team, `PERSON_*` = headcount) is separated from billable days/quantity and locked via `FOR UPDATE OF o` on `"SupplierContractOffering"` for both team and individual hires. Pre-V55 approved `PUBLISHED`/`IN_PROGRESS`/`COMPLETED` dossiers remain preserved; re-opened `DRAFT` dossiers enforce current V55 requirements.

### V58–V59 / V208–V209 Planning-Ready Master Data & Read/Write Contract (Draft Planning vs Live Operations)
- **Migrations**:
  - V58/V208: `V58__production_planning_ready.sql` / `V208__production_planning_ready.sql` (checksum `-2146767636`).
  - V59/V209: `V59__complete_planning_supply_coverage.sql` / `V209__complete_planning_supply_coverage.sql` (checksum `-920482047`) — adds 53 `PLAN59_OFFER` domestic planning offerings from `CatalogSupply` + gap-only `EconomicsReferenceRate` budget bases (0 missing budget bases across all 75 services & 36 activities; all 64 V58 `PLAN_OFFER` preserved).
- **4 Distinct FE Lifecycle States**:
  1. **Selectable for Planning**: `planningReady=true, operationalReady=false, dataOrigin="ESTIMATE"` (requires `includePlanning=true` on `DRAFT` cruises).
  2. **Selected into Draft Cruise**: saved in `CruiseSupplyAssignment` (`status="DRAFT"`) via `allowPlanningEstimate: true` (supply, menu, or workforce team). Does NOT reserve real crew quota or create `CruiseSupplierWorkforceMember` rows.
  3. **Budget / Forecast Complete**: `GET /api/cruises/{cruiseId}/preparation/supply-costs` & `economics-forecast` aggregate V58/V59 planning offerings, planning teams, planning menus, and `EconomicsReferenceRate` fallbacks (`sum(costGroups) == totalCostVnd == projectedCostVnd`, `projectedMenuRevenueVnd > 0`) without requiring signed contracts.
  4. **Operational-Ready (`operationalReady=true`)**: requires signed `ACTIVE` contract + `VERIFIED` supplier + `ACTIVE` menu/team + real `ACTIVE` roster/credentials + `APPROVED` Safe Manning requirement. Only operational-ready cruises pass `/submit`, `/approve`, `/open-sale`, `/cruise/{id}/start`, live POS, and settlement.
- **API Contract Changes for FE**:

| Endpoint | Method | Roles / Permissions | Request / Query | Response Additions | Allowed Status & Key Errors | FE Action |
|---|---|---|---|---|---|---|
| `/api/suppliers/{id}/workforce` & `/{memberId}` | `GET`/`POST`/`PUT` | `OPERATIONS_MANAGER` + `SUPPLIER_READ`/`UPDATE` | `credentialType` (optional, canonical uppercase max 80; legacy PUT omits to preserve) | `credentialType` | `422 SUPPLIER_MEMBER_CREDENTIAL_INVALID`, `422 SUPPLIER_CONTRACT_NOT_READY` | Manage structured crew certificates |
| `/api/shore-excursions/definitions` & `/{id}` | `GET` | Internal (`EXCURSION_READ` & `!PASSENGER`) | `?portId=&destinationId=&status=` | `returnBufferMinutes`, `planningReady`, `operationalReady`, `dataOrigin`, `operationalBlockers[]` | `403` for `PASSENGER` | Browse 35 port tours in draft itinerary |
| `/api/suppliers/{supplierId}/menus` & `/{menuId}` | `GET` | `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `FINANCE_OFFICER` | `?serviceId=&status=` | `planningReady`, `operationalReady`, `dataOrigin`, `operationalBlockers[]` | `403` for `PASSENGER` | Inspect supplier-specific menus (5 menus / 230 items) |
| `/api/suppliers/{supplierId}/workforce-teams` & `/{teamId}` | `GET` | Same internal planning roles | — | `planningSlots[]` (`actualPerson=false`), `actualRosterCount` (0 for `ESTIMATE`), `planningReady`, `operationalReady`, `dataOrigin` | `403` for `PASSENGER` | Inspect 18 planning teams & 330 planned role slots |
| `/api/cruise-plans/{cruiseId}/service-supply/{scheduleId}/options` & `/programs/{kind}/{id}/options` | `GET` | `ACTIVITY_SERVICE_MANAGER` (accepted handoff) | `?includePlanning=true` (default `false`) | Exposes `PLAN_OFFER` (V58) & `PLAN59_OFFER` (V59, domestic) with `planningReady`, `operationalReady`, `dataOrigin`, `operationalBlockers[]` | `DRAFT` cruise only for planning | Pick operational or planning offering |
| `/api/cruise-plans/{cruiseId}/service-supply/{scheduleId}` & `/programs/{kind}/{id}` | `POST` / `DELETE` | `ACTIVITY_SERVICE_MANAGER` | `{ offeringId, quantity, allowPlanningEstimate: true }` | `DRAFT` `CruiseSupplyAssignment`; `DELETE` cancels stale `CruiseSupplierMenuItem` and clears `ServiceSchedule.supplier_id` | `DRAFT` only; `422 CRUISE_SUPPLY_OFFERING_INVALID` if `allowPlanningEstimate=false` on estimate | Attach/switch supply offering on draft schedule |
| `/api/cruise-plans/{cruiseId}/service-supply/{scheduleId}/menu-options` & `/menu` | `GET` / `PUT` | `ACTIVITY_SERVICE_MANAGER` (read: internal roles) | `?includePlanning=true`; PUT accepts `allowPlanningEstimate: true` | `data.menus[]` with `planningReady`, `operationalReady`, `dataOrigin` | `DRAFT` only; `409 MENU_ASSIGNMENT_REVISION_STALE` | Select planning menu & planned qty/prices |
| `/api/cruise-plans/{cruiseId}/supplier-workforce/options` | `GET` | `CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT` | `?includePlanning=true` (default `false`) | `teams[]` with `planningReady`, `operationalReady`, `selectable`, `dataOrigin`, `planningBlockers[]`, `operationalBlockers[]`; `requirement` (`APPROVED` or `PLAN_REQUIREMENT` S/M/L fallback, never masking `WORKFORCE_REQUIREMENT_AMBIGUOUS`) | `DRAFT` only for planning | Pick eligible crew & housekeeping teams |
| `/api/cruise-plans/{cruiseId}/supplier-workforce` | `POST` / `DELETE` | `CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT` | `{ teamId, expectedTeamRevision, allowPlanningEstimate: true }` | `DRAFT` `CruiseSupplyAssignment` snapshot (`memberIds=[]`, 0 `CruiseSupplierWorkforceMember`, 0 real quota consumed) | `DRAFT` only; `422 WORKFORCE_TEAM_NOT_ACTIVE` (when flag false), `422 CRUISE_WORKFORCE_CAPACITY_MISMATCH`, `409 WORKFORCE_TEAM_ALREADY_SELECTED` | Attach/swap planning crew & housekeeping teams |
| `/api/cruises/{cruiseId}/preparation/supply-costs` & `/economics-forecast` | `GET` | Assigned CRM / OPS / Finance / SM | — | Aggregates supply assignments + `MENU_GOODS` + `EconomicsReferenceRate` fallback (unassigned draft services/activities, skipping free `internal_guidance_source`); `sum(costGroups) == totalCostVnd == projectedCostVnd` | Read-only; never creates committed/actual/paid rows | Render authoritative budget & break-even forecast |

### Key Error Codes for FE Handling
- `403`: `INSURANCE_READ_SCOPE_FORBIDDEN`, `INSURANCE_FINANCE_SCOPE_FORBIDDEN`, `CRUISE_WORKFORCE_SCOPE_FORBIDDEN`, `CRUISE_MENU_SCOPE_FORBIDDEN`, `STAFFING_READ_FORBIDDEN`
- `409`: `WORKFORCE_TEAM_REVISION_STALE`, `WORKFORCE_OFFERING_QUOTA_EXCEEDED`, `CRUISE_WORKFORCE_OVERLAP`, `CRUISE_WORKFORCE_CAPTAIN_COUNT`, `SUPPLIER_MENU_IMMUTABLE`, `MENU_ASSIGNMENT_REVISION_STALE`, `MENU_VERSION_STALE`, `MENU_PRICE_NOT_APPROVED`, `POS_MENU_TERMINAL_MISMATCH`, `POS_ASSIGNMENT_CANCELLED`, `POS_MENU_CONTRACT_INVALID`, `POS_PRICE_CHANGED`, `POS_STOCK_EXHAUSTED`, `POS_SALE_ALREADY_REVERSED`, `POS_ACCOUNT_CLOSED`, `POS_IDEMPOTENCY_CONFLICT`, `SERVICE_MENU_ONLY_USE_PRODUCT_SALE`, `SERVICE_MENU_ONLY_NO_SERVICE_REQUEST`, `OPTIONAL_INSURANCE_NOT_ACTIVE`, `OPTIONAL_INSURANCE_ALREADY_RETIRED`, `STALE_REVISION`
- `422`: `STAFFING_SUPPLY_ASSIGNMENT_REQUIRED`, `SERVICE_MENU_ONLY_NOT_PACKAGABLE`, `WORKFORCE_REQUIREMENT_MISSING`, `WORKFORCE_REQUIREMENT_AMBIGUOUS`, `WORKFORCE_REQUIREMENT_ESTIMATE_NOT_APPROVABLE`, `WORKFORCE_CREDENTIAL_TYPE_MISMATCH`, `WORKFORCE_TEAM_NOT_ACTIVE`, `SUPPLIER_MENU_ESTIMATE_NOT_ACTIVATABLE`, `MENU_ITEM_PRICE_REASON_REQUIRED`, `POS_PRODUCT_INACTIVE`, `POS_REVERSE_PRODUCT_ONLY`, `POS_RETURN_QTY_INVALID`, `TAX_CATALOG_POLICY_MISSING`, `V3_INTERNAL_GUIDANCE_STAFF_REQUIRED`, `V3_INTERNAL_GUIDANCE_CONFLICT`, `INSURANCE_COVERAGE_INVALID`, `OPTIONAL_INSURANCE_INVALID`, `OPTIONAL_INSURANCE_NOT_AVAILABLE`

---

### Final Handoff & Logic Fixes (BE-R01 .. BE-R10)

| ID | Area / Endpoint | FE Contract Change & Behavior |
|---|---|---|
| **BE-R01** | Finance Insurance Supplier Read (`GET /api/suppliers/classifications`, `GET /api/suppliers`, `GET /api/suppliers/{id}`) | `FINANCE_OFFICER` granted `SUPPLIER_READ` with strict Finance-only scoping: sees only `ACTIVE` + `VERIFIED` external `INSURANCE` suppliers (`capability=INSURANCE`). Non-insurance filter, non-insurance detail, contracts, and all write endpoints return `403`. |
| **BE-R02** | ASM Assigned-Cruise Staff & Eligibility (`GET /api/cruise/{cruiseId}/staff`) | `ACTIVITY_SERVICE_MANAGER` granted `CRUISE_STAFF_READ` scoped to assigned cruises (`CruiseWorkHandoff` `work_group='ASM'`; unassigned cruise returns `403`; `/staff/work-plan` remains `403`). Each staff item includes `eligibleForInternalGuidance` (`boolean`) and `internalGuidanceBlocker` (`ROLE_NOT_ELIGIBLE_FOR_GUIDANCE`, `STAFF_INACTIVE`, `EXTERNAL_STAFF_NOT_ELIGIBLE`). Eligible roles: `ONBOARD_STAFF`, `ACTIVITY_SERVICE_MANAGER`, `TOUR_GUIDE`, `PORT_COORDINATOR`. |
| **BE-R03** | Public Service Bundle Voucher Security (`GET /api/cruise/{cruiseId}/service-packages/available`) | Returns `PublicBundleView`: **never exposes `voucherCode`**. Adds `requiresVoucherCode` (`boolean`). When `requiresVoucherCode=true`, returns `discountAmount=0` and `netPrice=grossPrice`. Returns `[]` unless cruise is open for sale. Management `GET /api/cruise-plans/{cruiseId}/service-packages` continues to return `voucherCode`. |
| **BE-R04** | Internal Guidance Readback & Atomic Switching (`GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}`, `POST .../programs/ACTIVITY/{activityId}`, `PUT .../internal-guidance`) | New readback endpoint returns `internalGuidanceAllowed`, `internalGuidanceSource`, `responsibleUserId`, `responsibleUserName`, `eligible`, `ineligibleReason`, plus current external `assignmentId` / `offeringId` / `supplierId`. Selecting an external offering atomically clears `internal_guidance_source=false`, `responsible_user_id=NULL`, and restores catalog price when switched from 0-price internal guidance. |
| **BE-R05 & BE-R06** | Optional Insurance Validation & Lifecycle (`GET /api/cruise-plans/{cruiseId}/insurance/optional-addons`, `POST .../optional-addons`, `PUT .../optional-addons/{selectionId}`, `POST .../optional-addons/{selectionId}/retire`, `GET /api/cruise/{cruiseId}/insurance/optional-addons`) | Creation & update enforce the same eligibility & full-cruise coverage window rules as baseline (`422 INSURANCE_COVERAGE_INVALID`) and lock `"Cruise"` (`FOR UPDATE`) before `max(revision)+1`. `PUT` supersedes old revision and creates a new `CONFIRMED` revision; `POST .../retire` marks `SUPERSEDED` (preserving historical quotes/coverages). Management `GET` returns all revisions (`CONFIRMED` + `SUPERSEDED`); public `GET` returns only `CONFIRMED` addons with valid coverage on open-for-sale cruises (`[]` on `DRAFT`). |
| **BE-R07** | Optional Insurance Day Calculation (`BookingService`) | `resolveOptionalInsurancePremium()` uses inclusive calendar days in `Asia/Ho_Chi_Minh` (`CruiseSupplierWorkforceService.computeChargeableDays`) and enforces open-for-sale + `CONFIRMED` + full-window coverage (`422 OPTIONAL_INSURANCE_NOT_AVAILABLE`). |
| **BE-R08 & BE-R09** | Workforce Eligibility Sync & Draft Date Recalculation (`GET /api/cruise-plans/{cruiseId}/supplier-workforce/options`, `PUT /api/cruise/{cruiseId}`) | `DRAFT` contracts now also validate `CONTRACT_DATES_OUT_OF_RANGE` & `OFFERING_SHIP_MISMATCH` in `GET /options` (matching `POST`). Editing dates on a `DRAFT` cruise automatically recalculates `DRAFT` workforce `CruiseSupplyAssignment` snapshots (`starts_at`, `ends_at`, `workforce_billable_days_snapshot`, and `quantity` for `TEAM_DAY`/`PERSON_DAY`). |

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
