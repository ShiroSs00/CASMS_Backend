# CASMS BE-FINAL-02 — Clean Core Deployment Package & Smoke Test Report

## 1. Packaged Artifacts (Legacy Root Untouched)
- `be01a/Dockerfile` (multi-stage `maven:3.9.9-eclipse-temurin-21` -> `eclipse-temurin:21-jre-jammy`, non-root `uid=10001(casms)`, copies ONLY `be01a/pom.xml` + `be01a/src/`, verifies `db/core-migration/V1__core_iam.sql` present and legacy `db/migration/` absent, writes `/app/BUILD_PROVENANCE.txt`)
- `be01a/.dockerignore`
- `be01a/.env.example`
- `be01a/docker-compose.yml` (isolated project `casms-clean-core`, internal PG17 `casms-clean-core-db`, host loopback `127.0.0.1:${CLEAN_CORE_HOST_PORT:-8081}:8080`, zero Docker socket mounts, `no-new-privileges:true`)
- `be01a/deploy/init-clean-core-db.sh`
- `be01a/deploy/verify-clean-core-db.sh`
- `be01a/deploy/deploy-clean-core.sh`
- `be01a/deploy/nginx-rate-limit.conf`
- `be01a/DEPLOYMENT_README.md`

## 2. Phase F Isolated Staging Smoke Test Evidence
- **Built Image**: `casms-clean-core-backend:be-final-02-smoke` (`manifest sha256:549da665d65217d591add3729913e03cada09c874cbb8a0027c1381312fceb5e`)
- **Runtime Identity**: `uid=10001(casms) gid=10001(casms)`, OpenJDK `21.0.13.1` LTS
- **Provenance File**: `module=be01a`, `migration_location=classpath:db/core-migration`
- **Database Verification**: PostgreSQL 17.12, `37` Flyway migrations applied, `96` base tables in `casms_core`
- **HTTP & CORS Checks**:
  - Container internal `http://127.0.0.1:8080/api/public/cruises`: `200 OK`
  - Docker host loopback `http://127.0.0.1:8081/api/public/cruises`: `200 OK`
  - CORS Preflight `https://adminocevie.vercel.app`: `200 OK` (`Access-Control-Allow-Origin: https://adminocevie.vercel.app`)
  - CORS Preflight `https://evil.attacker.example`: `403 Forbidden`
- **Restart Persistence**: `docker compose restart casms-clean-core-backend` -> `200 OK` with persistent configured Ed25519 key
- **Negative Boot Checks (All 6 Failed Closed with exit=1)**:
  1. `WRONG_DB_NAME` (`postgres`): rejected (`BE01A requires a dedicated casms_be01a_* PostgreSQL database name`)
  2. `MISSING_PROD_SIGNING_KEY` (`prod` profile): failed closed (`exit=1`)
  3. `MISMATCHED_KEYPAIR`: failed closed (`exit=1`)
  4. `INSECURE_PROD_JDBC` (missing `sslmode=verify-full` in `prod`): rejected (`require sslmode=verify-full or verify-ca`)
  5. `LEGACY_PUBLIC_TABLE` (`public.legacy_table` present): rejected (`BE01A refused pre-existing public or core objects`)
  6. `WRONG_ROLE_SEPARATION` (`runtime == ddl`): rejected (`BE01A requires distinct runtime and migration login roles`)
- **Cleanup**: Stack, volume, network, and smoke image removed cleanly after verification.
