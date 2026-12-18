# CASMS — Demo Reset Rollback & Recovery Report

## 1. Automatic Rollback on Reset Failure (Verified in `RESET-05-13`)
- `scripts/reset-demo-data.sh` registers an `EXIT` rollback trap (`cleanup_and_rollback`).
- Because the script restores `DATA-02 V43.2.1` into a **brand-new empty database** (`casms_be01a_demo_<timestamp>`) and **never** mutates or drops the previous active database (`CURRENT_DB`):
  - If backup, restore, pristine row count check, ACL parity check, negative DB guard, or post-boot Backend readiness fails at any point, the trap automatically:
    1. Restores the exact pre-reset `.env` (`env_pre_reset_<timestamp>.env`, pointing back to `CURRENT_DB`).
    2. Restarts `casms-backend` via `docker compose up -d --no-deps --no-build --force-recreate casms-backend`.
    3. Removes the maintenance marker (`maintenance.active`) and releases `casms-ops.lock`.
- **Rehearsal Evidence (`RESET-05-13`):** Injected a mid-restore failure using a corrupt dump (`corrupt.dump`). `reset-demo-data.sh` exited non-zero, automatically restored `.env` to `casms_be01a_demo_20261218_150101`, cleared `maintenance.active`, and brought `casms-backend` back to `HTTP 200` on `/api/public/cruises`.

## 2. Manual Post-Reset Rollback to Pre-Reset Database
Every successful reset writes `/var/backups/casms/cutover-checkpoint/last-demo-reset.env` recording `PREVIOUS_DB`, `ACTIVE_DB`, `PREV_ENV_BACKUP`, `BACKUP_FILE`, and `BACKUP_SHA256`.

To revert back to the pre-reset database (`PREVIOUS_DB` is retained untouched in PostgreSQL 17):
```bash
source /var/backups/casms/cutover-checkpoint/last-demo-reset.env
cp "$PREV_ENV_BACKUP" /home/ubuntu/casms/.env
chmod 600 /home/ubuntu/casms/.env
cd /home/ubuntu/casms && docker compose up -d --no-deps --no-build --force-recreate casms-backend
```

## 3. Offline Pre-Reset Backup Verification (`RESET-05-14`)
- Pre-reset backup `casms_be01a_demo_init_pre_reset_20261218_145936.dump` (verified via `sha256sum -c` and `pg_restore --list`) was restored into a fresh disposable database `casms_be01a_demo_bkpverify`.
- Confirmed the synthetic FE test mutation (`FE_TEST_CYCLE_MARKER_DEMO_RESET_01`) was 100% preserved (`count=1`).
