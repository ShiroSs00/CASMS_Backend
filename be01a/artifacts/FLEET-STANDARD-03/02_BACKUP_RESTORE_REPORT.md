# 02 — Backup & Restore Verification Report (Phase 02 & Phase 03)

## 1. Custom `BACKUP_ONLY` SSM Document Created

- **Document:** `infra/aws-ssm/CASMS-BackupDemoDbOnly.json`
- **Workflow:** `.github/workflows/fleet-demo-backup-and-audit.yml` (`mode=backup-only`, `environment: demo`, `main` branch only)
- **IAM Policy Delta:** `infra/aws-ssm/iam-demo-ops-policy.json` (adds ONLY `CASMS-BackupDemoDbOnly` and `CASMS-FleetReadOnlyAudit` ARNs; zero `AWS-RunShellScript`)
- **Behavior:**
  1. Executes timestamped `pg_dump -Fc` of `casms_be01a_demo` into `/var/backups/casms/pre-cutover/casms_be01a_demo_<UTC_TS>.dump` (`chmod 0440`).
  2. Writes `sha256sum` manifest (`.sha256`, `chmod 0440`).
  3. Validates `pg_restore --list` entry count > 100.
  4. Restores the dump into a disposable temporary database `casms_be01a_bkpver_<ts>` inside `casms-db`, verifies table count + Flyway max version, and drops the temporary DB on `EXIT` trap.
  5. Never uploads dump files or PII into Git or GitHub Actions logs.

## 2. Live Execution Status (Honest Reporting)

- **Live Pre-V47 Online Backup:** **`PENDING_SSM_DOC_REGISTRATION`** — requires AWS Owner to register `CASMS-BackupDemoDbOnly` & `CASMS-FleetReadOnlyAudit` and update `CASMS-GitHub-DemoOps-Role` inline policy (or run the documented `pg_dump -Fc` once on EC2).
- **Real PG17 V47 Clone Migration & ACL Parity:** **PASS** on PostgreSQL 17.12 in `BE01A Clean Core CI` (`107` tables, `8/8` checksums, `197/197` exact ACL parity, `0` superuser `SECURITY DEFINER`).
