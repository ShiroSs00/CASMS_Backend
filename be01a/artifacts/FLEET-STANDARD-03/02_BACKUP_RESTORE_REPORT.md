# 02 — Backup & Restore Verification Report (Phase 02 & Phase 03)

## 1. Custom `BACKUP_ONLY` SSM Document Created

- **Document:** `infra/aws-ssm/CASMS-BackupDemoDbOnly.json`
- **Workflow:** `.github/workflows/fleet-demo-backup-and-audit.yml` (`mode=backup-only`, `environment: demo`, `main` branch only)
- **IAM Policy Delta:** `infra/aws-ssm/iam-demo-ops-policy.json` (adds ONLY `CASMS-BackupDemoDbOnly` and `CASMS-FleetReadOnlyAudit` ARNs; zero `AWS-RunShellScript`)
- **Behavior (Hardened in PR #141):**
  1. Verifies the live running `casms-backend` container's active database name from `SPRING_DATASOURCE_URL` (and `/home/ubuntu/casms/.env` `COREIAM_DATABASE_NAME`) equals `casms_be01a_demo` and matches the demo regex — **never printing JDBC URLs or credentials**, failing closed on mismatch.
  2. Sets strict `root:ubuntu` `0750` ownership/permissions on `/var/backups/casms` and `/var/backups/casms/pre-cutover`; streams `pg_dump -Fc` to `/var/backups/casms/pre-cutover/casms_be01a_demo_<UTC_TS>.dump` as `root`, immediately removes the container pre-copy temp file, sets `chown root:ubuntu` + `chmod 0440` on both `.dump` and `.dump.sha256`, and verifies `sudo -u ubuntu sha256sum -c`.
  3. Streams the **exact persisted host dump file** (as `ubuntu`) into a fresh container verification file, asserts exact SHA-256 parity with the host `.dump`, validates `pg_restore --list` > 100 entries, and restores with `pg_restore --no-comments --exit-on-error` into a disposable database `casms_be01a_bkpver_<ts>`.
  4. Asserts restored `casms_core` table count equals `LIVE_TABLES` and restored max Flyway version equals `LIVE_FW`, then cleans up temp files and drops `VERIFY_DB` on `EXIT` trap.
  5. Uses `timeoutSeconds: 1800` (30 min) in SSM, `timeout-minutes: 40`, `--timeout-seconds 300`, and 200x10s polling in `.github/workflows/fleet-demo-backup-and-audit.yml`.
  6. Never uploads dump files or PII into Git or GitHub Actions logs.

## 2. Live Execution Status (Honest Reporting)

- **Live Pre-V47 Online Backup:** **`PENDING_SSM_DOC_REGISTRATION`** — requires AWS Owner to register `CASMS-BackupDemoDbOnly` & `CASMS-FleetReadOnlyAudit` and update `CASMS-GitHub-DemoOps-Role` inline policy (or run the documented `pg_dump -Fc` once on EC2).
- **Real PG17 V47 Clone Migration & ACL Parity:** **PASS** on PostgreSQL 17.12 in `BE01A Clean Core CI` (`107` tables, `8/8` checksums, `197/197` exact ACL parity, `0` superuser `SECURITY DEFINER`).
