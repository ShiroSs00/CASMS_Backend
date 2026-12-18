# CASMS — LEGACY-RETIREMENT & SINGLE BACKEND DEPLOYMENT FINAL REPORT

## 1. Verdict: **PASS (Ready for PR Review & Merge — Awaiting Post-Push CI Green)**

Legacy root runtime (`V214`, `1,464` files in `src/`), legacy CI/import workflows, legacy startup/seed scripts, and duplicate `be01a/` packaging files have been retired. Clean Core (`be01a/`) is now the **sole official Backend runtime, build target, Docker image, and AWS deployment target**.

## 2. Key Outcomes (LEG-01 → LEG-08)
- **LEG-01 (Audit & Checkpoint):** Created Git checkpoint `pre-legacy-retirement-checkpoint` at `4fbeaf939e64c7925c4d7478e00f7bdb5cee5dd0`; confirmed `0` references from `be01a/` to legacy packages; produced `LEGACY_DISPOSITION_MATRIX.csv`.
- **LEG-02 (Remove Legacy Runtime):** Removed root `src/` (`1,464` files), `.github/workflows/operational-master-data.yml`, `.github/workflows/import-historical-operations.yml`, legacy root env/compose/batch scripts, legacy `scripts/`, and duplicate `be01a/` Docker/deploy files. Preserved all Clean Core code, tests, docs, and `B40 + V1..V43` migrations untouched (`0` V44 migrations).
- **LEG-03 / LEG-04 / LEG-06 (Single Build, AWS Alignment & Security):**
  - Root `pom.xml` aggregator pointing solely to `be01a`.
  - Single root `Dockerfile` (Java 21 non-root `casms:10001`, embeds `BUILD_PROVENANCE.txt`, verifies `B40` + `V43` present and zero legacy migrations).
  - Single root `docker-compose.yml` (`casms-backend` on `127.0.0.1:8080` + private `casms-db` PG17 with `casms_be01a_ddl` & `casms_be01a_runtime` non-superuser roles, no public PG port).
  - Single root `.env.example` synced 100% with Clean Core Java `@Value` bindings (`COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`, `COREIAM_SMTP_*`, `COREIAM_SEPAY_ENABLED=false`, `COREIAM_OFFLINE_SNAPSHOT_SIGNING_*`, `COREIAM_CORS_ALLOWED_ORIGINS`, `CASMS_WEATHER_*`).
  - Rewrote `scripts/deploy.sh` (validates config & pre-builds image BEFORE stopping running backend; retains `casms-backend:rollback`; never auto-seeds DB; never global-prunes before acceptance) and added explicit confirmed `scripts/restore-clean-core-db.sh`.
  - Preserved `.github/workflows/sync-codecommit.yml` as manual-only (`workflow_dispatch`).
- **LEG-05 / LEG-07 (Full Verification & Docker Rehearsal):**
  - Root `mvn clean package -DskipTests` -> **PASS** (`be01a/target/casms-be01a-0.0.1-SNAPSHOT.jar` only).
  - Root `docker compose build casms-backend` -> **PASS**.
  - Full Docker Compose Rehearsal with `CASMS_DATA02_V43_2_1_FINAL.dump` -> **`102/102`** tables (`170,571` static rows), `casms-backend:8080` healthy (`HTTP 200`, `9` public cruises), **`55/55`** logins, **`240/240`** readiness, **`8/8`** departure gate, **`46/46`** HTTP smoke, Finance Dashboard exact VND match, repeat `expire-holds` idempotent (`expiredCount=0`).
- **LEG-08 (Read-Only FE/Mobile/POS Compatibility Audit):**
  - Audited `CASMS_Frontend` read-only (`CLIENT_COMPATIBILITY_MATRIX.csv`, `73` routes): `CASMS_WebAdmin` (`6` compatible, `15` pending, `34` cutover blockers on legacy singular paths like `/api/cruise`, `/api/ship`, `/api/cabin`), `CASMS_WebBooking` (`1` compatible, `1` pending, `16` cutover blockers). Zero FE/Mobile/POS edits performed; zero legacy API shims added.

## 3. Deliverables (`be01a/artifacts/LEGACY-RETIREMENT/`, 11/11 files)
`FINAL_REPORT.md`, `LEGACY_DISPOSITION_MATRIX.csv`, `SINGLE_BACKEND_BUILD_REPORT.md`, `DEPLOYMENT_FILE_MATRIX.csv`, `DATABASE_RESTORE_REPORT.md`, `ENVIRONMENT_CONTRACT.csv`, `CLIENT_COMPATIBILITY_MATRIX.csv`, `LOCAL_DEPLOYMENT_REHEARSAL.md`, `REGRESSION_REPORT.md`, `ROLLBACK_RUNBOOK.md`, `ACCEPTANCE_MATRIX.csv`.
