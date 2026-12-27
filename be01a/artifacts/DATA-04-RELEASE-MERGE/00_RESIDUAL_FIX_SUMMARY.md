# CASMS — DATA-04 Release Merge Ready: Residual Fixes Summary

- **Baseline:** PR #143 (`feat/data04-v47-cutover-and-reset-baseline`), prior HEAD `a97ee60c1718aef977bdc81f6359b66032640643` (CI `52108436326` SUCCESS), synced with `origin/main` `6f0f51997116671e587c7aac09c7031b62362c8f` (PR #144 & #145 preserved untouched).
- **Database HF03:** Immutable (`107` tables, `196,105` pristine rows, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`). Zero Backend business logic or FE changes.

## 5 Residual Fixes Implemented
1. **No swallowed SQL errors on public/sellable UUID queries (`scripts/reset-demo-data.sh`):**
   - Removed `2>/dev/null || true` from `db_pub_uuids` and `db_sell_uuids` queries in `verify_backend_health_and_identity()`; now uses `psql -v ON_ERROR_STOP=1` and fails closed (`return 1`) on any SQL error.
2. **Exact UUID set comparison including empty sets (`scripts/reset-demo-data.sh`):**
   - Removed `if db_pub and ...` guard and non-empty assumption; ALWAYS enforces `api_pub == db_pub` and `api_sell == db_sell` unconditionally (including when `db_pub` or `db_sell` is empty).
3. **Shared pre-boot & post-boot datasource validator (`scripts/reset-demo-data.sh` + `scripts/lib-ops-guard.sh`):**
   - Replaced inline pre-boot JDBC validation in Step 1 with the shared `casms_validate_env_datasource_strict "$PYTHON_BIN" "$ENV_FILE" "$EXPECTED_DB_HOST" "$EXPECTED_DB_PORT"`, matching post-boot validation identically.
4. **Explicit `docker inspect --type container` in Audit & Backup SSM Documents:**
   - Updated `infra/aws-ssm/CASMS-FleetReadOnlyAudit.json` (SHA-256 `9331af73905653504bc15b4012956fbf9a58e58594e7aca24ae16bf73f8103c2`).
   - Updated `infra/aws-ssm/CASMS-BackupDemoDbOnly.json` (SHA-256 `de593e51449f0072e655d282a9ff06a71859e8c151f160ee1c87e69eec0f555e`).
5. **Mandatory Auth/RBAC/Finance/3D Verification Before Online Acceptance PASS (`scripts/reset-demo-data.sh`):**
   - Emits `ONLINE_ACCEPTANCE_STATUS=PASS` **only** when `AUTH_RBAC_FINANCE_3D_SMOKE=PASS`; otherwise records `ONLINE_ACCEPTANCE_STATUS=PENDING_AUTH_RBAC_FINANCE_3D_SMOKE` in `last-demo-reset.env` and stdout (never `PASS`).

## Regression Verification (`scripts/test-reset-hardening.sh`)
- Expanded to **33/33 PASS** (`T01..T33`):
  - `T31`: SQL error querying public/sellable UUIDs fails closed & rolls back cleanly.
  - `T32`: Empty DB public UUID set vs non-empty API response fails parity & rolls back cleanly.
  - `T33`: Verifies `docker inspect --type container` in both `CASMS-FleetReadOnlyAudit.json` & `CASMS-BackupDemoDbOnly.json`, plus `ONLINE_ACCEPTANCE_STATUS` gating in `T18` (`PENDING_AUTH_RBAC_FINANCE_3D_SMOKE`) and `T29` (`PASS`).
