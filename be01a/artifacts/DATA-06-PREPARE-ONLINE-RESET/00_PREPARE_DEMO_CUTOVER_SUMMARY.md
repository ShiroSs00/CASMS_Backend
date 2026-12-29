# CASMS — DATA-06 Prepare Online Reset (`prepare-demo-cutover`)

- **Base `origin/main` SHA:** `848c14572899f841829b14ed82bcd99fea85fb0f` (includes PR #143–#149 untouched)
- **Branch:** `feat/data06-prepare-demo-cutover`
- **Scope:** Deployment / Ops scripts, GitHub Actions workflow, custom SSM document, and regression tests ONLY. Zero Backend business logic, FE, Flyway, or HF03 dump changes.

## 1. Summary of Changes
1. **`.github/workflows/provision-clean-core-demo.yml`:**
   - Added `prepare-demo-cutover` to `inputs.mode.options` (strictly `workflow_dispatch`, `refs/heads/main`, `environment: demo`, concurrency group `casms-demo-ops`).
   - Added `inputs.maintenance_ack` (`boolean`, default `false`).
   - Enforces BOTH `confirmation == "PREPARE_DEMO_CUTOVER"` AND `maintenance_ack == "true"` before calling `CASMS-ProvisionCleanCoreDemo` (never `AWS-RunShellScript`).
2. **`infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json`** (SHA-256 `780ee3b9eb56d12f9b6f508ef04e6f2b0b92a5d74f5f852032121162702eae5b`):
   - Added `"prepare-demo-cutover"` to `parameters.Mode.allowedValues`.
   - Routes `prepare-demo-cutover` strictly to `provision-clean-core.sh --mode=prepare-demo-cutover` with `CASMS_PRE_CUTOVER_BACKUP_DIR=/var/backups/casms/pre-cutover`, `CASMS_PROVISION_TARGET_ENV=demo`, `CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER`, and `CASMS_MAINTENANCE_ACKNOWLEDGED=YES`. Does NOT invoke `deploy.sh`, does NOT restart `casms-backend`, and does NOT touch PostgreSQL.
3. **`scripts/provision-clean-core.sh` (`--mode=prepare-demo-cutover`):**
   - Validates demo target, `PREPARE_DEMO_CUTOVER` confirmation, `CASMS_MAINTENANCE_ACKNOWLEDGED=YES`, strict datasource contract (`lib-ops-guard.sh`), demo DB regex, and non-prod profile.
   - **Verifies pre-cutover backup/restore proof PASS:** scans `${CASMS_PRE_CUTOVER_BACKUP_DIR}` (`/var/backups/casms/pre-cutover`) for a non-empty `*.dump` + matching `*.dump.sha256` whose SHA-256 matches; fails closed if absent.
   - Acquires `casms-ops.lock` and enforces `casms_assert_no_active_recovery_or_maintenance` (fail-closed guard).
   - Backs up `.env` (`0600`) to `${CHECKPOINT_DIR}/env-backups/env_before_prepare_demo_cutover_<ts>.env` without logging any secrets.
   - Atomically updates **ONLY** `COREIAM_SEPAY_ENABLED=false` and `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED` via strict Python parser (preserves all credentials and other keys byte-for-byte; aborts on duplicate keys).
   - Runs `validate_clean_core_env "$ENV_FILE" "YES"` (including `docker compose config --quiet`) post-edit; **auto-rolls back `.env` byte-for-byte** on any failure.
   - Writes `${CHECKPOINT_DIR}/last-prepare-demo-cutover.env` (`DATABASE_MODIFIED=false`, `BACKEND_RESTARTED=false`, rollback backup path & SHA-256).

## 2. Regression Verification (`scripts/test-reset-hardening.sh`)
- **40/40 PASS (`T01..T40`):**
  - `T34`: Rejects missing maintenance ack (`.env` untouched).
  - `T35`: Rejects missing verified pre-cutover backup proof (`.env` untouched).
  - `T36`: Blocked fail-closed when `recovery-failed-*.report` exists (`.env` untouched).
  - `T37`: Rejects production DB `casms_prod_main` (`.env` untouched).
  - `T38`: Happy path edits ONLY the 2 safety keys, preserves all credentials byte-for-byte, zero secrets in logs, zero DB/BE restarts, ledger written.
  - `T39`: Auto-rolls back `.env` byte-for-byte when post-edit validation (`docker compose config`) fails.
  - `T40`: Static contract verification of workflow & SSM document (`main`, `environment: demo`, `PREPARE_DEMO_CUTOVER`, `maintenance_ack`, zero `AWS-RunShellScript`).
