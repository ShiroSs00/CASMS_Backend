# CASMS — `BE-R2-RELEASE-02` Final Report

## 1. Completed in This Phase
- **RELEASE-02A (Baseline & Handoff Fixes):**
  - Confirmed `origin/main = 65bb09acee5ffa10c28796613a71eb6c0a2f04b8`, PR #130 (`c89f3900`, CI `51154956282` PASS), PR #133 (`65bb09ac`, CI `51161938261` PASS 142/142), V44 checksum `1129286435`, 315 HTTP ops, `sync-codecommit.yml` manual-only.
  - Corrected IAM-R01 HTTP method in handoffs to **`PUT /api/admin/users/{id}/role`** (`RbacAdminApi` `@PutMapping`).
  - Updated `BE-R2-FINAL-RELEASE/{ACCEPTANCE_MATRIX.csv,FINAL_REPORT.md}` (`BE_R2_MAIN_GO = PASS`) and corrected `V44_BACKUP_ROLLBACK_GATE.md` to remove the unverified Flyway `*:missing` assumption and use the `sudo bash <<'CASMS_BACKUP'` backup script.
- **RELEASE-02B (Fresh Read-Only Live AWS Verification):**
  - `Verify Clean Core Online` (`51168909185`) & `Diagnose AWS Deployment` (`51168917797`) both **PASS**.
  - Confirmed live EC2 `i-06e21e7a9772eabe5`: `Deployment=d-UGUW1VNYM` (`Succeeded`), `casms-backend` `1e37ae751988` (`source_digest=40889090...`), `casms_be01a_demo` PG 17.12, 102 tables, Flyway V43 (4/4), ACL `186/186`, `disk 6591MB free`, `memory 908MB total / 314MB avail`, live snapshot `users=4904, cruises=241, bookings=3029, inspections=241`.
- **RELEASE-02E (Artifacts):** Created all 9 artifacts under `be01a/artifacts/BE-R2-RELEASE-02/`.

## 2. Explicit Stop Gate & Minimal Required Actions
- **`DB_V44_BACKUP_PASS = ACCESS_REQUIRED`:** Existing GitHub OIDC/SSM roles do not permit `pg_dump`. AWS Owner must execute the scoped `CASMS_BACKUP` command (in `LIVE_BACKUP_EVIDENCE.md`) during a coordinated maintenance window and return `backup_path`, timestamp, `backup_bytes`, SHA-256, and TOC status.
- **`DB_V44_RESTORE_PASS` / `V44_MIGRATION_CLONE_PASS` / `APP_ROLLBACK_REHEARSAL_PASS = BLOCKED`:** Cannot be marked PASS without restoring the actual live backup onto a disposable PG17 host, migrating V43->V44, and empirically booting both the running pre-V44 image (`40889090...`) and a pinned `c89f3900` fallback image on the V44-migrated clone.
- **`BE_ONLINE_GO = PENDING`:** `Sync main to AWS CodeCommit` was NOT triggered.
