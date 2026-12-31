# 05 — CI Execution, Schema/ACL Verification & Release Gate (F05)

## 1. Local PG17 Disposable Verification Executed
1. **Acceptance & Regression Suite (Docker PostgreSQL 17.12, JDK 21):**
   - Command: `mvn -B -f be01a/pom.xml test -Dtest=PostgresUiV1BeResidual011AcceptanceTest,PostgresUiV1BeResidual20261231Test,PostgresUiV1BeBusinessHardeningTest,PostgresReportingSettlementTest,PostgresFleetTest`
   - Result: **25/25 PASS**, 0 failures, 0 errors (`TEST_RC=0`).
   - Added 4 comprehensive acceptance methods in `PostgresUiV1BeResidual011AcceptanceTest` covering F01 (13 assertions + 3 two-connection concurrency tests), F02 (COMMERCIAL + CREW_RENTAL partial + adjustment + zero), F03 (BookingClock D-1/D/D+1/D+5 + strict YYYY-MM-DD + SQL negatives), F04 (4-group auto-code matrix + TEAM successor omitted-code reuse).
2. **Real Single Runnable JAR + HF03 Pristine V47 → V52 Live Parity:**
   - `CASMS_DATA03_V47_HF03_FINAL.dump` SHA-256 verified: `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
   - Restored into disposable `casms_be01a_hf03_pristine` (`PG_RESTORE_PRISTINE_RC=0`), booted real JAR with `--spring.jpa.hibernate.ddl-auto=validate`, upgraded `V47 -> V52`.
   - Executed `scripts/verify-hf03-v52-parity.py`: **26/26 suppliers, 1,083/1,083 grains, 10/10 financial totals delta = `0`, 0 mismatches (`status: PASS`)**.

## 2. Schema, Flyway Checksums & ACL Gate
- **Tables:** `107` base tables in `casms_core`
- **Flyway Checksums:**
  - `B40..V50`: untouched (`V50 = 477277486`)
  - `V51__atomic_rate_supersession_and_history_guards.sql`: `689198119`
  - `V52__supplier_settlement_due_date.sql`: `739898129`
- **ACL Parity:** `198/198` objects (`CLEAN_CORE_V52_ACL_BASELINE.tsv`), `0` superuser `SECURITY DEFINER`, `0` trigger bypasses.
- **OpenAPI Parity:** `be01a/docs/BE03_OPENAPI.json` validated (`326` operations unchanged).

## 3. GitHub Actions CI & Release Decision
- **PR:** `#162` (`fix/ui-v1-be-residual-20261231`)
- **CI Workflow:** `BE01A Clean Core CI` (runs all 205 tests on official PG17, `verify-clean-core-db.sh --require-version=52`, Upgrade V34/V35/V36/V37/V40/V45/V46 -> V52, single-backend JAR build & deployment script checks).
- **Online / AWS / FE Actions Taken:** **NONE** (strictly zero production/online mutations, zero AWS/SSM/IAM edits, zero FE/Mobile/APK edits, zero auto-merge).
- **Final Release Gate:** Updated with final HEAD SHA & GREEN CI Run ID in PR #162 final handoff upon CI completion (`BE_RESIDUAL_FINAL_MERGE_READY`).
