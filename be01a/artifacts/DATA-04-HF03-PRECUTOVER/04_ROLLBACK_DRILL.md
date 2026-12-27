# DATA-04 HF03 Pre-Cutover — Rollback & Safety Controls

- **Blue-Green Zero-Overwrite:** `scripts/reset-demo-data.sh` restores into a new empty `casms_be01a_data03_demo_<ts>` DB, retaining `casms_be01a_demo` untouched for instant rollback.
- **Automatic Rollback:** `cleanup_and_rollback` restores `env_pre_reset_<ts>.env`, restarts `casms-backend` on the previous immutable image/DB, clears maintenance only upon recovery, and releases shared `casms-ops.lock`.
- **Contract Coverage:** Verified in `BE01A Clean Core CI` via `scripts/test-deploy-01c-regression.sh --fast` + `scripts/test-fleet-backup-audit.sh` (12/12 cases: dynamic demo DB detection, prod/host/conflict rejection, stopped backend fail-closed, corrupted dump, failed `CREATE DATABASE` without `DROP`, `flock` & shared `casms-ops.lock`, low disk, timeout/polling).
