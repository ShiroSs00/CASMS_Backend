# CASMS — DEPLOY-01C Regression & Build Report

- **Shell Syntax Validation:** `sh -n scripts/init-clean-core-db.sh` + `bash -n` on all 7 bash scripts → **PASS**.
- **Docker Compose Contract:** `docker compose --env-file .env.example config --quiet` → **PASS**.
- **Root Maven Executable JAR Build:** `mvn -B package -DskipTests` → **PASS** (`be01a/target/casms-be01a-0.0.1-SNAPSHOT.jar` only, zero legacy root `src/`).
- **Docker Multi-Stage Image Build:** Verified in `T14` / `T25` from `.git`-less CodeDeploy bundle (`module=be01a`, `B40` + `V43` verified inside JAR, zero legacy migrations).
- **Scope Integrity:** `git diff --name-only -- be01a/src` = **EMPTY (`0` business logic or migration changes, `0` V44, `0` FE/Mobile/POS changes)**.
- **Full Backend Regression, OpenAPI 313 Parity & Migration Checksums:** Verified by `BE01A Clean Core CI` on PR (Fresh `B40+V41..V43` + Upgrades `V40`/`V37`/`V36`/`V35`/`V34` + new deployment script & preflight CI step).
- **Existing LEGACY-RETIREMENT & DEMO-RESET-01 Regression:** Shared `casms-ops.lock`, `restore-clean-core-db.sh`, `verify-clean-core-db.sh`, `rollback-clean-core.sh`, and `reset-demo-data.sh` contracts preserved and verified (`T22`, `T23`, `T24`).
