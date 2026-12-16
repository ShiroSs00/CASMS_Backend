# P04 — Public Package Benefit Projection Contract (`P04-DEP-01`)

## 1. Snapshot Integrity (V32)
- Migration `V32__p04_public_benefit_snapshots.sql` adds 4 frozen customer-facing snapshot columns on `casms_core.cruise_offering`:
  - `benefit_category_snapshot` (`ONBOARD_SERVICE` | `ONBOARD_ACTIVITY` | `SHORE_ACTIVITY` | `SHIP_INCLUDED`)
  - `description_snapshot`
  - `location_summary_snapshot`
  - `usage_conditions_snapshot`
- `CruisePlanningService.approve()` snapshots all 4 columns atomically right before setting `frozen = true`.
- `GET /api/public/cruises/{id}` reads strictly from `casms_core.cruise_offering`, `service_package_offering`, and `offering_window` — **ZERO** live joins to mutable master `offering`, `supplier`, `contract_offering`, or `offering_placement`.
- Post-approval master catalog changes NEVER alter an approved cruise's published benefits.

## 2. Benefit Grouping & Commercial Isolation
- Commercial package benefits are projected under `packages[].benefits[]` (`ONBOARD_SERVICE`, `ONBOARD_ACTIVITY`, `SHORE_ACTIVITY`), each with `scheduledWindows[]` (read-only program times).
- Cruise-level complimentary offerings are projected separately under `shipIncludedBenefits[]` (`SHIP_INCLUDED`) and are NEVER duplicated into commercial package charges.
- No standalone tour checkout and no customer timeslot reservation (`CF-13` remains `UNDECIDED`).

## 3. Strict Non-Disclosure
Public DTOs (`PublicPackage`, `PublicBenefitItem`, `PublicCruiseDetail`) use typed allowlists and NEVER expose:
- `commissionRate`, `commissionUnitVnd`, `supplierPayableUnitVnd`
- `supplierId`, `contractId`, `rateId`, `menuId`
- internal cost lines, approval notes, or staff/passenger PII.
