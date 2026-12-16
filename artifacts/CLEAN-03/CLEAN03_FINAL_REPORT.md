# CLEAN-03 Final Acceptance Report

## 1. Release Summary
- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base `main` SHA:** `9d2cbd76a571e6ad65e8d55d0496c5919b78871d` (PR #100)
- **Feature Branch:** `clean/03-fleet-dynamic-capacity`
- **Migration Added:** `V26__clean03_fleet_3d_maintenance_and_capacity.sql` (Flyway checksum `-277000203`; `V1–V25` untouched)
- **Schema:** `85` base tables in `casms_core` (+`ship_model_cabin`, +`fleet_maintenance_block`)
- **Runtime API:** `219` HTTP operations (`219/219` OpenAPI & sequence diagram parity)
- **JAR Build:** `be01a/target/casms-be01a-0.0.1-SNAPSHOT.jar` (`SHA256: 2D325F242E87ECDFC99CC695409DE32C15596534A464C8893A07004E27E91277`)

## 2. Verification Results (PostgreSQL 17.12 Disposable)
- **Fresh `V1–V26`:** `79/79 PASS` (0 failures, 0 errors, 0 skips) — see `CLEAN03_FRESH_TEST.log`
- **Upgrade `V25 (9d2cbd76) → V26`:** `79/79 PASS` (0 failures, 0 errors, 0 skips) — see `CLEAN03_UPGRADE_TEST.log`
- **Flyway & Hibernate Validate:** PASS (repeat migrate = 0; `has_table_privilege(runtime, 'fleet_capability', 'INSERT') = false`)

## 3. Acceptance Flags
- `CLEAN03_MODEL_ASSET_PASS`
- `CLEAN03_SHIP_LIFECYCLE_PASS`
- `CLEAN03_ASSIGNMENT_PASS`
- `CLEAN03_CABIN_PASS`
- `CLEAN03_AREA_PASS`
- `CLEAN03_MAINTENANCE_PASS`
- `CLEAN03_DYNAMIC_CAPACITY_PASS`
- `CLEAN03_POS_PASS`
- `CLEAN03_UI_API_COVERAGE_PASS`
- `CLEAN03_RBAC_PASS`
- `CLEAN03_REGRESSION_PASS`
- `CLEAN03_CORE_PASS`
- `FRONTEND_CHANGED=FALSE`
- `MOBILE_CHANGED=FALSE`
- `AWS_AUTO_DEPLOY_TRIGGERED=FALSE`
- `PRODUCTION_DATABASE_MUTATED=FALSE`

## 4. Production Blockers Preserved
- Legacy root backend remains on `HOLD` pending Clean Core cutover; `.github/workflows/sync-codecommit.yml` remains manual `workflow_dispatch` only; synthetic test fixtures do not represent live production maritime data.
