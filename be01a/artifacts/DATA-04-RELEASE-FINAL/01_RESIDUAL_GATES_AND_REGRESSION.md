# Residual Gates Implemented & Regression Evidence

## 1. Completed Residual Gates in `scripts/reset-demo-data.sh` & `scripts/lib-ops-guard.sh`
1. **Pre-Boot & Post-Boot Datasource Override & Duplicate Env Checks:**
   - Pre-boot: `casms_validate_env_datasource_strict` rejects duplicate critical keys, `COREIAM_JDBC_URL` mismatch, conflicting `SPRING_DATASOURCE_URL`, and conflicting `SPRING_DATASOURCE_USERNAME`.
   - Post-boot (inside `verify_backend_health_and_identity()`): inspects running container `Config.Env` for duplicate critical keys (`DUP_ENV`), conflicting `SPRING_DATASOURCE_URL` (`SPRING_DS_CONFLICT`), and conflicting `SPRING_DATASOURCE_USERNAME` (`SPRING_USER_CONFLICT`), AND re-validates `.env` on disk.
2. **Exact Public/Sellable UUID Set Parity Against Live DB & Current Clock:**
   - Queries `expected_db` live at `now()` for `db_pub_ids` (`status='APPROVED' AND departure_at > now()`) and `db_sell_ids` (`sale_control='OPEN' AND sale_open_at <= now() AND (sale_close_at IS NULL OR now() < sale_close_at)`), and asserts exact UUID set equality (`api_pub == db_pub` and `api_sell == db_sell`) plus `transactionReady === false`.
3. **Integrated Auth + RBAC + Finance + 3D Assets Smoke (Never Marks PASS Without Credentials):**
   - When `CASMS_REQUIRE_AUTH_SMOKE=true` or partial smoke credentials are set without all 3 roles (`OPS`/`FIN`/`PAX`), fails closed (`AUTH_RBAC_FINANCE_3D_SMOKE=FAIL_MISSING_CREDENTIALS`).
   - When all 3 role credentials are supplied: executes Auth (`/api/auth/me` 200), RBAC (`PASSENGER` -> `/api/admin/users` 403), Finance (`FINANCE_OFFICER` -> `/api/internal/finance/dashboard` 200 & `/api/internal/finance/reconciliations` 200), and 3D Assets (`OPS` -> `/api/ship-models` containing `BHAYA_SOUL` & `CAPELLA_CRUISE` + GLB asset HTTP 200) -> records `AUTH_RBAC_FINANCE_3D_SMOKE=PASS`.
   - When omitted in non-interactive runs: records `AUTH_RBAC_FINANCE_3D_SMOKE=NOT_RUN_MISSING_CREDENTIALS` in `last-demo-reset.env` (never `PASS`).
4. **Recovery Authorization & Verified Audit Log (`scripts/lib-ops-guard.sh`):**
   - `AUTHORIZED_RECOVERY` requires a single-line `CASMS_RECOVERY_REASON` of at least 8 characters, appends an `entry_id`-tagged record to `recovery-audit.log`, verifies the entry was persisted (`grep -q`), and never auto-deletes `recovery-failed-*.report`.
5. **Pipefail SIGPIPE Fix (`scripts/reset-demo-data.sh`):**
   - Captured `BUILD_PROVENANCE.txt` into `PROV_OUT` before `grep -q '^module=be01a$'` to eliminate `set -o pipefail` + `grep -q` SIGPIPE (exit 141) races.

## 2. Regression Suite Results (`scripts/test-reset-hardening.sh`)
- **30/30 PASS (`PASS=30, FAIL=0`):**
  - `T01..T24`: All prior F01/F02/F03 unit/mock guards, rollback, ledger, marker blocking, and `CASMS_RESET_SKIP_BACKEND_INSPECT` absence.
  - `T25`: Post-boot container `SPRING_DATASOURCE_URL` conflict -> rejected & rolled back (`PASS`).
  - `T26`: Post-boot container duplicate `COREIAM_DATABASE_NAME` -> rejected & rolled back (`PASS`).
  - `T27`: Public/sellable UUID set mismatch vs DB -> rejected & rolled back (`PASS`).
  - `T28`: `CASMS_REQUIRE_AUTH_SMOKE=true` with missing credentials -> fails closed (`PASS`).
  - `T29`: Full Auth + RBAC (403) + Finance (`dashboard` & `reconciliations`) + 3D GLB smoke with credentials -> `AUTH_RBAC_FINANCE_3D_SMOKE=PASS` (`PASS`); `T18` verifies `NOT_RUN_MISSING_CREDENTIALS` when omitted (`PASS`).
  - `T30`: Recovery authorization rejects short `<8`-char reason and preserves `recovery-failed-*.report` (`PASS`).
