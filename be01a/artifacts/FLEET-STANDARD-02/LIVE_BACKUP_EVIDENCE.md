# FLEET-STANDARD-02 — Live Backup Capability & Evidence (FS02-C)

## 1. Existing AWS OIDC / SSM Access Audit (Verified Live)

- **Workflow Tested:** `Verify Clean Core Online` (`include_ssm_check=true`) — Run `51976945603`
- **AWS Region / Instance:** `ap-southeast-1` / `i-06e21e7a9772eabe5`
- **SSM Command ID:** `eae11190-3f49-40f6-bee4-5afa570019fa` (`CASMS-VerifyCleanCoreOnline`)
- **IAM Least-Privilege Boundaries Verified:**
  - `CASMS-GitHub-DemoOps-Role`: permitted ONLY `CASMS-ProvisionCleanCoreDemo` and `CASMS-VerifyCleanCoreOnline`.
  - `CASMS-GitHub-DemoReset-Role`: permitted ONLY `CASMS-ResetDemoData` (which executes `scripts/reset-demo-data.sh` with `CASMS_RESET_CONFIRMATION=RESET_DEMO_DATA` — full reset, NOT `BACKUP_ONLY`).
  - `AWS-RunShellScript` is intentionally **NOT** granted.

## 2. Minimal Required Action for Pre-Migration Live Backup on EC2

Because `CASMS-ResetDemoData` currently does not expose a `BACKUP_ONLY` parameter, capturing a live pre-V47 `pg_dump -Fc` snapshot from `casms_be01a_demo` without resetting the database requires **ONE** of:
1. **Option A (Recommended — Zero IAM Expansion):** AWS Owner runs the read-only backup & audit once on EC2 before deploying V47:
   ```bash
   sudo -u ubuntu docker exec casms-db pg_dump -U postgres -d casms_be01a_demo -Fc -f /tmp/casms_pre_v47_backup.dump
   sudo -u ubuntu docker cp casms-db:/tmp/casms_pre_v47_backup.dump /var/backups/casms/casms_pre_v47_backup.dump
   sudo -u ubuntu docker exec casms-db rm -f /tmp/casms_pre_v47_backup.dump
   sha256sum /var/backups/casms/casms_pre_v47_backup.dump | tee /var/backups/casms/casms_pre_v47_backup.dump.sha256
   chmod 0440 /var/backups/casms/casms_pre_v47_backup.dump*
   ```
2. **Option B:** Add a dedicated `CASMS-BackupDemoDbOnly` Custom SSM Document (no reset, `pg_dump -Fc` + `sha256sum` + `pg_restore --list` only) and add its ARN to `CASMS-GitHub-DemoOps-Role`.

## 3. Verified Official Baseline Dump (Pre-Cutover Reference)

- **File:** `CASMS_DATA02_V43_2_1_FINAL.dump`
- **Verified SHA-256:** `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d` (100% match against `scripts/DATA02_V43_2_1_RELEASE_MANIFEST.sha256`)
- **Live Pre-V47 Backup Status:** `LIVE_BACKUP_PENDING_AWS_OPERATOR` (not fabricated; live DB untouched).
