# Residual Fixes & Diff Summary (`F01`, `F02`, `F03`)

## F01 — Uniform Fail-Closed Guards Across All Mutating Scripts
1. **New Shared Guard Library — `scripts/lib-ops-guard.sh`:**
   - `casms_detect_python`: portable Python 3 resolution (`python3` / `python`).
   - `casms_assert_no_active_recovery_or_maintenance`: invoked **inside** `casms-ops.lock` by `deploy.sh`, `provision-clean-core.sh` (`init`, `resume`, `stage-candidate`), and `reset-demo-data.sh`. Blocks all mutating operations if `recovery-failed-*.report` or `maintenance.active` exists. Supports an explicit audited recovery path (`CASMS_RECOVERY_AUTH_MODE=AUTHORIZED_RECOVERY` + `CASMS_RECOVERY_REASON=...`) that logs to `recovery-audit.log` and **never** auto-deletes `recovery-failed-*.report`. Read-only operations (`preflight`, `verify`, `CASMS-VerifyCleanCoreOnline`, `CASMS-FleetReadOnlyAudit`) remain unaffected.
   - `casms_validate_env_datasource_strict`: shared Python `.env` parser rejecting duplicate critical keys, conflicting `SPRING_DATASOURCE_URL` / `SPRING_DATASOURCE_USERNAME` overrides, and non-local DB topology without ever logging secrets.
2. **Production Bypass Removed (`scripts/reset-demo-data.sh`):**
   - Deleted `CASMS_RESET_SKIP_BACKEND_INSPECT` completely — container JSON inspection and immutable image pinning are always mandatory.
3. **Two Real-World P0 Bugs Caught & Fixed During Real Docker Compose Drill (F03):**
   - **Bug A (`docker inspect` container vs image collision):** `docker-compose.yml` uses both `image: casms-backend:latest` and `container_name: casms-backend`. Changed `docker inspect "$BACKEND_CONTAINER"` to `docker inspect --type container "$BACKEND_CONTAINER"` so Docker never inspects the image by mistake.
   - **Bug B (Shell env overriding `--env-file` in Docker Compose v2):** `load_env_file_strict` exported `COREIAM_DATABASE_NAME` / `COREIAM_JDBC_URL` from the pre-reset `.env` into the shell environment, which overrode `--env-file` during `docker compose up`! Our own PC-03 `DB_MISMATCH` gate caught it live and rolled back cleanly (`ROLLBACK_RECOVERY=VERIFIED_PASS`). Fixed by invoking `env -u COREIAM_DATABASE_NAME -u COREIAM_JDBC_URL -u SPRING_DATASOURCE_URL docker compose ... up -d --no-deps --no-build --force-recreate` in both forward switch and rollback paths.
4. **Immutable Rollback & Atomic Ledger Order (`scripts/reset-demo-data.sh`):**
   - Captures `PREV_IMAGE_ID` (`sha256:...`), `PREV_IMAGE_TAG`, and pre-reset `compose_pre_reset_<ts>.yml`. Rollback re-tags `docker tag "$PREV_IMAGE_ID" "$PREV_IMAGE_TAG"` and uses the saved compose backup before recreating `casms-backend`.
   - Step 15 writes `last-demo-reset.env` atomically (`.tmp` -> `mv` -> `test -s`) **before** deleting `maintenance.active`; ledger failure stays fail-closed.
5. **CI Regression Expansion (`scripts/test-reset-hardening.sh`, `.github/workflows/be01a-clean-core-ci.yml`):**
   - Expanded from 18 to **24 deterministic unit/mock tests** (`T01..T24`), adding `deploy.sh` marker blocking (`T19`), `stage-candidate` blocking vs read-only `preflight` pass (`T20`), audited recovery without marker deletion (`T21`), ledger write fail-closed (`T22`), absence of `CASMS_RESET_SKIP_BACKEND_INSPECT` (`T23`), and `deploy.sh` conflicting `SPRING_DATASOURCE_URL` rejection (`T24`).
   - Added `scripts/lib-ops-guard.sh` to CI executable & `bash -n` syntax gate.

## F02 — Live API & OpenAPI Contract Reconciliation
- Reconciled all 3 `CHECK` rows from `API_PARITY_EXTENDED.csv` against a live V47 Docker `casms-backend` container (`04_API_CHECK_RECONCILIATION.csv`):
  - `API-PUB-01` -> **`F02-PUB-01` PASS** (`saleState={'OPEN': 8, 'NOT_YET_OPEN': 8}`, `sellable=8`, `transactionReady=0`, exact UUID set match against DB at UTC `2026-12-27T11:37:54Z`).
  - `API-SWEEP-039` -> **`F02-FLEET-01` PASS** (`GET /api/ships/availability` requires `departureAt` & `returnAt` `Instant` params: 400 without params, 200 with 8 ships when supplied).
  - `API-SWEEP-048` -> **`F02-SUP-01` PASS** (`GET /api/suppliers` denies `ADMIN` with 403 by domain RBAC, returns 200 with 26 suppliers for `ACTIVITY_SERVICE_MANAGER`).
  - `F02-PORT-01` **PASS**: `CD-BC` and `CD-HC` (`Hòn Cau`) verified `RETIRED` in DB (`ACTIVE=28, RETIRED=2`) with `0` `cruise_port` and `0` `destination` references.
  - `F02-GLB-BHAYA_SOUL` & `F02-GLB-CAPELLA_CRUISE` **PASS**, `F02-TENANT-01` **PASS**, `F02-FIN-01` **PASS**, `F02-AUTH-01` **PASS**, `F02-PROV-01` (`SePay`) honestly **`NOT_RUN`**.
- **OpenAPI Inventory Clarification:** `OPENAPI_COVERAGE_REAL.csv` (`321` operations on `a0853a2f`, `322` on current `main` `6f0f5199`) is a **route inventory** categorized into: live HTTP executed (parameterless safe GETs & F02 checks), expected RBAC/validation denials, CI integration test coverage, and non-mutated write endpoints (not mutated on pristine DB). It is NOT claimed as "321 live HTTP 200 PASS".
