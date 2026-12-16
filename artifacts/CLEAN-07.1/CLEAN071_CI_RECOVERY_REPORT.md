# CLEAN-07.1 CI Infrastructure Recovery Report (R10)

## 1. Root Cause Analysis
- **Failed Post-Merge Runs on `c426f944`:**
  - `49895000092` (`BE01A Clean Core CI`): Failed in `Initialize containers` pulling `docker.io/library/postgres:17-alpine` -> `unexpected status from POST request to https://auth.docker.io/token: 429 Too Many Requests`.
  - `49895000196` (`Operational master data smoke test`): Failed in `Initialize containers` pulling `docker.io/library/postgres:16` -> `unexpected status from POST request to https://auth.docker.io/token: 429 Too Many Requests`.
- Neither run reached application checkout or test execution; PR #110 head (`cb741f3e`) and merge commit (`c426f944`) had identical Git tree SHAs and passed both PR CI workflows (`49893606359`, `49893606388`).

## 2. Permanent Approved Fix
- **`be01a-clean-core-ci.yml` (PostgreSQL 17):** Replaced Docker Hub `services.postgres` with official PostgreSQL Global Development Group (`apt.postgresql.org`) `postgresql-17` installation via Ubuntu's built-in `postgresql-common` PGDG script with bounded `-o Acquire::Retries=3`, explicit `SELECT version()` PG 17 assertion, updated step labels (removing stale `V1-V21` / `61-test` labels), full Fresh `V1–V36`, Upgrade `V35 (c426f944) -> HEAD`, Upgrade `V34 (72c20648) -> HEAD`, JAR build, and `actions/upload-artifact@v4` Surefire report upload.
- **`operational-master-data.yml` (PostgreSQL 16):** Replaced Docker Hub `services.postgres` with official Ubuntu APT `postgresql-16` installation (`-o Acquire::Retries=3`) and explicit `SELECT version()` PG 16 assertion, preserving all smoke tests and assertions unchanged.
- **`sync-codecommit.yml`:** Unchanged (manual `workflow_dispatch` only; zero automatic CodeCommit deployment triggers).
