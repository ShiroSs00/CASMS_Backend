# CLEAN-02.1 Final Report — Supplier & Commercial Residual Hardening

- **Baseline Main SHA:** `071e3dab423af35f05fa66836d29b5708e39b18b`
- **Branch:** `clean/02-1-supplier-residual-hardening`
- **Migration Count:** `24` (`V1–V23` untouched checksums; `V24__clean02_1_team_supersession_guard.sql` checksum `314243432`)
- **Base Table Count (`casms_core`):** `83`
- **Runtime API Count:** `205` (`205/205` OpenAPI & sequence diagram parity)
- **Fresh PG 17.12 Test Suite (`V1–V24`):** `72/72 PASS` (`CLEAN021_FRESH_TEST.log`)
- **Upgrade PG 17.12 Test Suite (`V23 071e3dab -> V24`):** `72/72 PASS` (`CLEAN021_UPGRADE_TEST.log`)
- **JAR Build (`mvn -B package -DskipTests`):** `PASS`

## Implemented Hardening (R01–R04)

### R01 — Live Supplier, Offering, Contract, Rate & Team Readiness
- Updated `CruisePlanningService.evaluateReadiness()` for unapproved cruises (`!approvedSnap`):
  - **Section 6 (`SUPPLIER_CONTRACT_AND_RATE`):** Joins `offering`, `contract_offering`, `supplier_contract`, and `supplier` live for all `COMMERCIAL` offerings (and checks `offering.status = 'ACTIVE'` for `SHIP_INCLUDED` offerings), emitting specific blockers (`SUPPLIER_INACTIVE`, `CONTRACT_NOT_ACTIVE`, `OFFERING_RETIRED`, `RATE_NOT_APPROVED`, `CONTRACT_DATE_OUT_OF_RANGE`, `RATE_DATE_OUT_OF_RANGE`).
  - **Section 7 (`RENTAL_TEAMS`):** Joins `cruise_team` to live `supplier_team`, `supplier_contract`, and `supplier` (never relying solely on cached `cruise_team` snapshot dates), emitting specific blockers (`TEAM_SUPPLIER_INACTIVE`, `TEAM_CONTRACT_NOT_ACTIVE`, `TEAM_NOT_APPROVED`, `TEAM_CONTRACT_EXPIRED`).
  - Preserves existing draft cruise configuration without silent deletion, and preserves immutable snapshots on `APPROVED`/`IN_PROGRESS`/`COMPLETED` cruises.
  - `submit()` and `approve()` re-evaluate readiness inside the transaction and reject invalid supply with HTTP `422 Unprocessable Entity`.

### R02 — Deferred Team Supersession SQL Guard (`V24`)
- Added `V24__clean02_1_team_supersession_guard.sql` with `DEFERRABLE INITIALLY DEFERRED` constraint trigger `team_committed_cruise_supersession_guard` on `casms_core.supplier_team`.
- Rejects direct SQL or manual retirement of a crew package referenced by an `APPROVED`/`IN_PROGRESS` cruise when a successor is only `PROPOSED` (or absent), requiring `succ.status = 'APPROVED'` at commit time.
- Preserves valid successor approval (`CommercialCatalog.teamTransition(approve)`), keeping existing `cruise_team` snapshots immutable.

### R03 — Planning Window Consistency & Handoff for CLEAN-04 / CLEAN-05
- Verified 100% alignment across `CommercialCatalog.planning_eligible`, `CruisePlanningService.assignTeam()`, `addOffering()`, `evaluateReadiness()`, `submit()`, and `approve()`:
  - **Crew Rental Packages (`SHIP_CREW`, `HOUSEKEEPING_CREW`):** Require active supplier, active contract, approved team, and full voyage coverage `[depDate, retDate]` (`Asia/Ho_Chi_Minh`).
  - **Commercial Offerings & Rates:** Currently require active supplier, active offering, active contract, approved rate, and full voyage coverage `[depDate, retDate]`.
- **Handoff to CLEAN-04 / CLEAN-05:** If future CLEAN-04/05 itinerary scheduling refines single-day shore activity rates to per-window dates instead of full-voyage span, update `addOffering()`, `evaluateReadiness()`, and `CommercialCatalog.rates(useFrom, useTo)` together so planning eligibility and readiness remain strictly identical.

### R04 — Concurrency, Lock Ordering & Final State Verification
- Added `identity_write_lock` acquisition after `lockCruiseAndShip(cruiseId)` in `CruisePlanningService.submit()`, `approve()`, `reject()`, `cancel()`, and `setSaleControl()`.
- Global lock order (`{cruise, ship} -> identity_write_lock`; catalog mutations acquire `identity_write_lock` and only read `cruise` without `FOR UPDATE`) eliminates circular wait / deadlocks.
- Verified in `PostgresClean021ResidualHardeningTest` (with full DB, readiness, and snapshot assertions):
  - Concurrent `terminate(contract)` vs `approve(cruise)` -> strictly one wins; `(APPROVED && TERMINATED)` invariant never violated.
  - Concurrent `retire(rate)` vs `approve(cruise)` -> strictly one wins; `(APPROVED && RETIRED)` invariant never violated.
  - Direct SQL retirement with `PROPOSED` successor -> rejected at commit (`23514`), `v1` stays `APPROVED`.
  - Valid `v2` supersession approval -> succeeds, `v1` retired, `cruise_team` snapshot untouched (`frozen = true`).
