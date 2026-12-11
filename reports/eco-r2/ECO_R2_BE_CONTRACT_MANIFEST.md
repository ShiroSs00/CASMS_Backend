# ECO-R2-BE-08 — Backend Contract Manifest (Frozen)

**Baseline:** `CASMS_Backend` `main` (`667abdd8`)
**Migration:** `V68__eco_r2_auto_forecast_modes.sql` (native) / `V218__eco_r2_auto_forecast_modes.sql` (legacy), checksum `775276719`.
**Compatibility:** 100% additive. All ECO-R1 endpoints, fields, and validations are preserved.

---

## 1. Per-Group Forecast Modes

Enum `ForecastMode`: `AUTO | MANUAL | LEGACY_UNSPECIFIED`.

Four independent groups:
1. **Room Mix** (`roomMixMode`): `CruiseEconomicsAssumption.room_mix_mode`
2. **Package Forecast** (`packageForecastMode`): `CruiseEconomicsAssumption.package_forecast_mode`
3. **Operating Budget** (`operatingBudgetMode` / `OperatingBudget.mode`): `Cruise.operating_budget_mode`
4. **Minimum Operational Passengers** (`minPassengersMode`): `CruiseEconomicsAssumption.min_passengers_mode`

Existing saved values are backfilled as `MANUAL`. New cruises default to `AUTO`.

---

## 2. Endpoints & DTOs

### 2.1 `GET /api/cruises/{cruiseId}/preparation/economics-assumption`
- **Auth:** `hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')`
- **Side effects:** Read-only (`@Transactional(readOnly = true)`), zero DB writes, zero audit events.
- **Additive response fields (beyond ECO-R1):**
  - `roomMixMode`, `packageForecastMode`, `minPassengersMode`: `"AUTO" | "MANUAL" | "LEGACY_UNSPECIFIED"`
  - `forecastPackageId`: `UUID | null`
  - `recommendedRoomsByType`: `Record<string, number> | null`
  - `effectiveRoomsByType`: `Record<string, number> | null`
  - `roomMixBasis`: `"INVENTORY_PROPORTIONAL_MIN_ROOMS" | "MANUAL_OVERRIDE" | "MISSING_EXPECTED_PASSENGERS" | "NO_AVAILABLE_CABINS" | "CAPACITY_INSUFFICIENT" | "NO_FEASIBLE_ALLOCATION"`
  - `recommendedPackageCount`: `number | null`
  - `recommendedPackageNetVnd`: `string | number | null`
  - `recommendedPackageId`: `UUID | null`
  - `effectivePackageCount`: `number | null`
  - `effectivePackageNetVnd`: `string | number | null`
  - `packageForecastBasis`: `"NO_ELIGIBLE_PACKAGE" | "SINGLE_CRUISE_BUNDLE_PER_CABIN" | "AWAITING_ROOM_MIX" | "MULTIPLE_BUNDLES_CONSERVATIVE_ZERO" | "MANUAL_OVERRIDE"`
  - `recommendedMinimumOperationalPassengers`: `number | null`
  - `effectiveMinimumOperationalPassengers`: `number | null`
  - `minPassengersBasis`: `"BREAK_EVEN_FINANCIAL" | "AWAITING_BREAK_EVEN" | "NO_FINITE_BREAK_EVEN" | "MANUAL_OVERRIDE"`
  - `canEdit`: `boolean`
  - `warnings`: `string[]` (e.g. `MANUAL_ROOM_MIX_INVALID`, `MANUAL_PACKAGE_FORECAST_INVALID`, `MIN_PASSENGERS_BELOW_BREAK_EVEN`)

### 2.2 `PUT /api/cruises/{cruiseId}/preparation/economics-assumption`
- **Auth:** `hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')` + assigned coordinator + DRAFT/WITHDRAWN/REVISION_REQUESTED plan status.
- **Additive request fields:** `roomMixMode?`, `packageForecastMode?`, `minPassengersMode?`, `forecastPackageId?`.
- **Concurrency:** `expectedRevision` must match `CruiseEconomicsAssumption.revision` (409 `STALE_REVISION` otherwise).

### 2.3 `POST /api/cruises/{cruiseId}/preparation/economics-assumption/{group}/reset`
- **Auth:** Same as `PUT /economics-assumption`.
- **Path param `{group}`:** `room-mix` | `package-forecast` | `minimum-passengers`.
- **Request body:** `{ "expectedRevision": 1 }`
- **Behavior:** Resets ONLY the targeted group to `AUTO`, clearing its manual fields while preserving all other groups, increments revision, writes `ECONOMICS_ASSUMPTION_RESET_AUTO` event, returns updated `ForecastAssumption`.
- **Errors:** 403 `PREPARATION_BUDGET_EDIT_FORBIDDEN`, 409 `STALE_REVISION`, 422 `FORECAST_GROUP_INVALID`.

### 2.4 `GET /api/cruises/{cruiseId}/preparation/economics-forecast`
- **Auth:** `hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')`
- **Side effects:** Read-only.
- **Additive response fields (beyond ECO-R1):**
  - `costCategories`: `BusinessCostCategory[]` — 9 canonical business categories (`VESSEL`, `FUEL`, `PORT`, `WORKFORCE`, `SERVICE`, `ACTIVITY`, `INSURANCE`, `EQUIPMENT`, `OTHER`), strictly reconciling `sum(amountVnd) == projectedCostVnd`. Each item: `{ code, labelVi, amountVnd, fixedVnd, variableVnd, items, dataStatus, detailGroups }`.
  - `roomMixMode`, `packageForecastMode`, `operatingBudgetMode`, `minPassengersMode`
  - `recommendedRoomsByType`, `effectiveRoomsByType`
  - `recommendedPackageCount`, `effectivePackageCount`, `packageForecastBasis`
  - `recommendedOperatingBudgetVnd`, `effectiveOperatingBudgetVnd`, `budgetBasisStatus` (`COMPLETE_BASIS | PRELIMINARY | INCOMPLETE | INSUFFICIENT_DATA`), `budgetContingencyPct`
  - `recommendedMinimumOperationalPassengers`, `effectiveMinimumOperationalPassengers`, `minPassengersBasis`
  - `warnings`: `string[]` (`COST_EXCEEDS_OPERATING_BUDGET`, `BREAK_EVEN_EXCEEDS_CAPACITY`, `MIN_PASSENGERS_BELOW_BREAK_EVEN`, `PASSENGERS_BELOW_MIN_OPERATIONAL`, `MANUAL_ROOM_MIX_INVALID`)
  - `sourceComplete`: `boolean`

### 2.5 `GET /api/cruises/{cruiseId}/preparation/operating-budget`
- **Auth:** `hasAnyAuthority('CRUISE_PREPARATION_SUBMIT','CRUISE_PREPARATION_CONFIRM')`
- **Additive response fields (beyond ECO-R1):**
  - `mode`: `"AUTO" | "MANUAL" | "LEGACY_UNSPECIFIED"`
  - `recommendedAmountVnd`: `string | null`
  - `manualAmountVnd`: `string | null`
  - `effectiveAmountVnd`: `string | null` (mirrored to `amountVnd` for backward compatibility)
  - `projectedCostVnd`: `string | null`
  - `contingencyPct`: `number | string`
  - `basisStatus`: `"COMPLETE_BASIS" | "PRELIMINARY" | "INSUFFICIENT_DATA"`
  - `basisDescription`: `string | null`
  - `canResetToAuto`: `boolean`
  - `warnings`: `string[]`

### 2.6 `PUT /api/cruises/{cruiseId}/preparation/operating-budget`
- Sets `operating_budget_mode = 'MANUAL'` and saves `operating_budget_vnd`. Exact ECO-R1 validation (`[1-9][0-9]{0,17}` VND, `expectedRevision` 409 `STALE_REVISION`).

### 2.7 `POST /api/cruises/{cruiseId}/preparation/operating-budget/reset`
- **Auth:** `hasRole('CRUISE_MANAGER') and hasAuthority('CRUISE_PREPARATION_SUBMIT')` + coordinator + DRAFT/editable plan.
- **Request body:** `{ "expectedRevision": 4 }`
- **Behavior:** Resets `operating_budget_mode = 'AUTO'`, clears `operating_budget_vnd = null`, increments cruise revision, writes `BUDGET_RESET_AUTO` event, returns updated `OperatingBudget`.

### 2.8 `GET /api/cruises/{cruiseId}/preparation/supply-costs`
- **Additive response field:** `costCategories: BusinessCostCategory[]` (9 categories reconciling to `totalCostVnd`).

---

## 3. Workflow & Snapshot Integration
- `CruiseMainflowService.planBlockers()`: accepts valid positive automatic effective budget when `operating_budget_mode = 'AUTO'`; still raises `PREPARATION_BUDGET_REQUIRED` if no valid positive cost basis exists.
- `CruiseMainflowService.planSnapshot()`: includes `economicsSnapshotV3` for V3 cruises capturing effective values, modes, and forecast totals at submission/approval; never mutates existing approved/historical snapshots.
