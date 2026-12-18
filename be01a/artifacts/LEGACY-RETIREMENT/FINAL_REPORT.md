# CASMS — Legacy Retirement & LEG-R1 Final Deployment Hardening Report

## 1. Executive Summary
- **Repository:** `ShiroSs00/CASMS_Backend` (`refactor/retire-legacy-single-backend`, PR `#117`)
- **Pre-retirement Checkpoint Tag:** `pre-legacy-retirement-checkpoint` (`4fbeaf939e64c7925c4d7478e00f7bdb5cee5dd0`)
- **Single Official Runtime:** Clean Core `be01a/` (Java 21, Spring Boot 3.3.4, PostgreSQL 17, `102` tables, `313` HTTP operations, Flyway `B40 + V41..V43` untouched, zero `V44`, `0` edits to `be01a/src/`).
- **Guardrails Preserved:** Zero FE/Mobile/POS edits, zero legacy Backend endpoint aliases, zero AWS CodeCommit trigger, zero online deployment or online database mutation, `CREDENTIAL_LEAKS=0`.

## 2. LEG-R1 Deployment Hardening (R1–R7)
1. **R1 — First-Time Cutover vs Clean Core Update (`scripts/deploy.sh`):**
   - Explicitly distinguishes `initial_cutover` (replacing Legacy Backend across different Compose projects/container names/port 8080) from `clean_core_update` (subsequent Clean Core updates).
   - Inspects live `docker inspect` immutable `Image ID` (`sha256:...`), Compose project/service labels, host port bindings, and `/app/BUILD_PROVENANCE.txt` — never relies solely on `:latest` tag.
   - Preserves Legacy immutable image, Legacy Compose file, and Legacy `.env` (`chmod 600`) in checkpoint storage before removing the conflicting Legacy container.
   - Only updates `last-clean-core-image-id.txt` when the previous Clean Core container was `running` and has a distinct Image ID (prevents failed re-deploys from corrupting rollback pointers).
2. **R2 — Database Deployment Gate & Multi-Signal Readiness (`scripts/verify-clean-core-db.sh`, `scripts/deploy.sh`):**
   - Enforces PostgreSQL 17, strict DB regex (`^casms_be01a_[a-z0-9_]{1,48}$`), DB ownership (`casms_be01a_ddl`), `102` `casms_core` tables, `0` legacy `public.*` objects, Flyway `B40 + V41..V43` exact checksums (`4/4`), full table ownership & `casms_be01a_runtime` least-privilege ACL, and DDL/runtime role separation.
   - `--mode=initial` requires restored DATA-02 baseline (blocks empty DB); `--mode=update` preserves live operational data without locking row count to `170,571`.
   - Readiness gate checks container state, Hibernate/Flyway startup logs (`Started CoreIamApplication`, zero schema/Flyway errors), runtime provenance (`module=be01a`), `GET /api/public/cruises` (`HTTP 200`, non-empty on initial cutover), AND `GET /api/auth/me` (`HTTP 401`).
3. **R3 — Restore & DB Init Hardening (`scripts/restore-clean-core-db.sh`, `scripts/init-clean-core-db.sh`):**
   - `restore-clean-core-db.sh` verifies SHA-256 against tracked manifest `scripts/DATA02_V43_2_1_RELEASE_MANIFEST.sha256`, requires `CASMS_DB_RESTORE_CONFIRMED=YES` + `CASMS_DB_RESTORE_TARGET_DB` match, refuses non-empty/contaminated DBs, runs atomic `pg_restore --single-transaction --exit-on-error --no-owner`, guarantees `/tmp/casms_restore.*.dump` cleanup via `EXIT` trap on success or failure, reconciles ownership/ACL, and runs `verify-clean-core-db.sh --mode=initial`.
   - `init-clean-core-db.sh` uses strict DB regex and `psql -v` stdin variables (`set_config` + `format('%L')` + `:"db_name"`) so special-character passwords (`'`, `!`, `@`, `#`, `$`, etc.) work safely without SQL injection.
4. **R4 — Separated Rollback Procedures (`scripts/rollback-clean-core.sh`, `ROLLBACK_RUNBOOK.md`):**
   - `--mode=initial-cutover`: restores preserved Legacy image + Legacy Compose + Legacy `.env` (refuses to boot Legacy with Clean Core `.env`).
   - `--mode=app-update`: restores previous Clean Core immutable Image ID without touching the database.
   - `--mode=db-recovery`: fail-closed guard refusing automatic live DB overwrite without explicit confirmation.
5. **R5 — Real Disposable Script Verification (`LEG_R1_R5_VERIFICATION_MATRIX.csv`):**
   - **14/14 scenarios PASS** (`R5-01`..`R5-12C`) executed directly against the real scripts on disposable PostgreSQL 17 + Docker containers. Real bugs discovered and fixed during execution: `psql -c` variable expansion in `init-clean-core-db.sh`, unquoted `'` password parsing in `.env`, `pg_restore --role` vs `COMMENT ON EXTENSION pgcrypto`, cross-platform `curl` status check, and rollback pointer preservation on failed re-deploy.
6. **R6 — Refined Read-Only Client Compatibility Audit (`CLIENT_COMPATIBILITY_MATRIX.csv`):**
   - Original 73 routes refined: `33` `LEGACY_TEST_FIXTURE`, `1` `ACTIVE_TEST`, `8` Clean Core compatible `DYNAMIC_API_CLIENT_ROUTE`, `31` `VERIFIED_RUNTIME_COMPATIBILITY_BLOCKER`.
   - Additional active dynamic client routes discovered across `CASMS_WebAdmin`, `CASMS_WebBooking`, and `CASMS_MobileApp`: `220` (`16` compatible `DYNAMIC_API_CLIENT_ROUTE` + `204` `VERIFIED_RUNTIME_COMPATIBILITY_BLOCKER`).
   - Total verified runtime blockers across all 3 client apps: **`235`** (must be aligned in FE/Mobile prior to online cutover; zero legacy Backend aliases added).

## 3. LEG-R1 Final ACL Preservation & AWS CodeDeploy Checkpoint Hotfix
1. **Exact Database ACL & `SECURITY DEFINER` Ownership Preservation:**
   - Removed blanket `GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES` and `ALTER DEFAULT PRIVILEGES` from `scripts/restore-clean-core-db.sh`; added full `pg_proc` ownership transfer to `casms_be01a_ddl` while preserving exact dump ACLs.
   - Upgraded `scripts/verify-clean-core-db.sh` to enforce exact object-by-object parity against canonical Flyway `B40 + V41..V43` baseline (`scripts/CLEAN_CORE_V43_ACL_BASELINE.tsv`): **`186/186` objects MATCH** ([ACL_PARITY_MATRIX.csv](ACL_PARITY_MATRIX.csv) `106/106`, [FUNCTION_OWNERSHIP_MATRIX.csv](FUNCTION_OWNERSHIP_MATRIX.csv) `80/80`, `5/5` `SECURITY DEFINER` owned by `casms_be01a_ddl`, `0` superuser-owned, `0` unexpected `pg_default_acl`).
   - Verified **`6/6` DATA-02 FINAL negative DB guards + `3/3` ACL preservation & drift-detection guards (`9/9 PASS`)** on the officially restored database.
2. **First-time AWS CodeDeploy Cutover Checkpoint (`appspec.yml`, `scripts/preserve-legacy-checkpoint.sh`, `scripts/deploy.sh`):**
   - Added `BeforeInstall` hook (`scripts/preserve-legacy-checkpoint.sh`) to capture authentic Legacy `docker-compose.yml`, Legacy `.env`, `docker inspect`, and immutable Legacy Image ID outside `/home/ubuntu/casms` (`/var/backups/casms/cutover-checkpoint/legacy-cutover/`) BEFORE CodeDeploy overwrites `/home/ubuntu/casms`.
   - Hardened `scripts/deploy.sh` (`AfterInstall`) to reject Clean Core Compose/env as Legacy checkpoint and fail closed BEFORE stopping or removing the Legacy container if no valid pre-captured checkpoint exists.
   - Verified end-to-end on disposable Docker: bundle overwrite without `BeforeInstall` -> FAIL CLOSED (Legacy untouched); `BeforeInstall` -> bundle overwrite -> `AfterInstall` -> `rollback-clean-core.sh --mode=initial-cutover` -> authentic Legacy image/Compose/env restored (`0` Clean Core env vars).

## 4. Release Status
- **Status:** **`LEGACY_RETIREMENT_READY_FOR_MERGE`** (PR `#117`, CI GREEN; awaiting owner merge approval).
