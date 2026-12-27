# DATA-04C — Rollback Verification & Safety Architecture

## 1. Zero-Overwrite Blue-Green Cutover & Rollback Guarantee

- **Live Pre-Cutover DB Preserved:** `casms_be01a_demo` (DATA-02 + live test data) is NEVER overwritten in place and NEVER dropped during DATA-03 candidate restore or cutover.
- **Candidate DB Isolation:** DATA-03 HF02 is restored exclusively into a brand-new empty database (`casms_be01a_data03_demo_<ts>`), validated by `verify-clean-core-db.sh --mode=initial --require-version=47` (`107` tables, `196,107` pristine rows, `197/197` ACL, `8/8` Flyway checksums) and 6 negative DB guards BEFORE `.env` is switched.
- **Automatic Rollback on Boot/Readiness Failure:**
  - `scripts/reset-demo-data.sh` & `scripts/deploy.sh` retain `PREV_ENV_BACKUP` (`env_pre_reset_<ts>.env`, `chmod 600`) and previous immutable Docker image ID.
  - On ANY failure during restore, verification, container startup, Hibernate validation, or readiness checks, `cleanup_and_rollback` automatically restores `.env` pointing back to `casms_be01a_demo`, recreates `casms-backend`, clears maintenance flag, and releases `casms-ops.lock`.
- **Rehearsal Verification:** Covered in `BE01A Clean Core CI` (`scripts/test-deploy-01c-regression.sh` + `scripts/test-fleet-backup-audit.sh` 12/12 cases + local PG17 restore drill on `casms_be01a_data03_restore_drill`).
- **Online Cutover Hold:** Live JDBC URL and traffic remain untouched on `casms_be01a_demo` pending AWS Owner pre-backup + dump staging and Product Owner cutover approval.
