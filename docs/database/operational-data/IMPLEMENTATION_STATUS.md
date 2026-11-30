# CASMS database work checkpoint

Updated: 2026-11-30
Branch: `main`
Current commit and `origin/main`: `a45bde84` (same)

## Phase

Phase 1 audit is partially complete. Existing local migrations and data work were carried forward; architecture, persistent-storage, backup/restore, API and full regression acceptance are still open. No production deployment or push has been performed.

## Completed and evidenced

- Preserved all existing staged and unstaged changes. The staged operational-data set contains 23 files; three legacy migrations V154–V156 remain untracked.
- Dev PostgreSQL is PostgreSQL 16.15 at `localhost:5432/casms`. Latest `start-be.bat` startup selected profile `dev`, validated 148 legacy migrations, applied V157, initialized Hibernate, and started context `/api` on port 8080.
- Dev Swagger UI and OpenAPI returned HTTP 200 after restart. V4/V5 consolidated operational migrations and legacy V154–V156 exist as separate Flyway locations.
- Added forward-only V6/V157 migrations to activate eligible internal services and priced products on fresh consolidated installs and legacy upgrades. Service sale flags remain off; packages, activities, tours and policies retain their planned/review states. These migrations are authored but not yet applied to QA/dev.
- `MigrationChecksumLockTest`: 3 tests, 0 failures/errors/skips in this session. Latest package through `start-be.bat` succeeded with tests skipped; this is build evidence only.
- Prior local data validation reported 120 active synthetic Employee records and 120 ONBOARD_STAFF users, 75 services, 120 products, 40 POS items, 24 packages, 35 tours, and schedule templates. The local database is not stored in Git.
- Read-only Docker inspection confirmed the dev PostgreSQL data directory is on named volume `casms_backend_postgres_data`. The QA container uses an anonymous volume. The repo's `docker-compose.yml` contains only the backend service; PostgreSQL persistence is external to that compose file.
- QA PostgreSQL 16.16 (`casms_test`) started this turn at consolidated V1–V5; `start-be-qa.ps1` ran with profile `test`, validated five migrations, applied V6, validated Hibernate and started on port 18080. `validate_fresh_install.sql` passed afterward with expected catalog, HR staging, POS, schedule-template and tour-link checks.
- Added `start-be-qa.bat`/`start-be-qa.ps1` to isolate QA variables and refuse any target except `localhost:55433/casms_test`, port 18080; the preflight safely stops with a clear error because the QA password is not configured locally. Added explicit QA variable placeholders to `.env.example`.
- Completed a manual QA backup/restore drill inside `casms-v5-test`: PostgreSQL 16.16 custom archive (955,387 bytes), SHA-256 verified, restored into a newly created independent database, Flyway V1–V5 and all seven tested master-data counts matched; temporary restore database and archive were removed afterward. This was a real Docker `pg_dump`/`pg_restore` drill, not execution of the newly authored host scripts.
- `validate_fresh_install.sql` ran successfully against the isolated QA database (`psql` returned `DO` with `ON_ERROR_STOP=1`), verifying expected fresh-install counts and tour access links.
- Dev API smoke after restart: `/api/ports/active`, `/api/destinations/active`, and `/api/ports/timezones` returned HTTP 200. `/api/ports` correctly returned 403 without an authenticated principal; protected catalog/HR/POS routes remain untested without QA credentials/token.
- Follow-up live smoke in this session: listener PID 17716 is bound to `0.0.0.0:8080`, PID 13496 owns the PostgreSQL/QA port bindings; Swagger and OpenAPI returned HTTP 200, and the OpenAPI document contains `/pos/inventory`. `/api/ports/active` and `/api/destinations/active` returned 200; protected `/api/pos/inventory` and `/api/employees/roster` returned expected 403 without login. `start-be.bat --no-pause` safely refused to start a duplicate because port 8080 is already in use. Process command-line inspection and Docker engine access were denied by Windows permissions, so ownership/container details were not re-established in this session.
- Added `database/scripts/backup-db.ps1`, `database/scripts/restore-db.ps1`, and `database/README.md`. PowerShell parser validation passed for both scripts and the QA launcher. Host PostgreSQL client tools are not installed, so these scripts have not yet been integration-run. Added `.gitignore` rules so the required checkpoint and database docs can be tracked.
- Added HR-only read-only `GET /employees/roster`, returning paged synthetic staging rows without the unusable fake email and without creating/activating accounts. Updated API inventory, route diagram and HR end-to-end sequence. Focused tests passed: `EmployeeHttpContractTest` 16/16 and `EmployeeRosterServiceTest` 1/1 (17 total).
- Added POS_MANAGE-protected read-only `GET /pos/inventory` for inventory metadata only (no terminal creation, allocation, activation or credentials), with service/controller tests and sequence documentation. Focused POS tests passed: 4/4.
- The inventory query (including optional service-category join and pagination) returned 40 rows on both legacy dev and consolidated QA schemas. Latest dev JAR contains `/pos/inventory` in OpenAPI; Swagger returned 200 and the route returned 403 anonymously as required. Authorized behavior is covered by MockMvc contract test.
- Rebuilt and relaunched dev via `start-be.bat` after both API changes. Startup again selected `dev`, validated all 147 legacy migrations at V156, and initialized Hibernate on port 8080. The OpenAPI document contains `/employees/roster` and `/pos/inventory`; active ports and destinations endpoints returned 200, while both protected inventory routes correctly returned 403 without authentication.
- Updated the operational-data GitHub workflow to trigger on `main`, align the service database to PostgreSQL 16, run focused tests, and assert V4/V5 resources exist in the JAR. This workflow edit is static-only until a GitHub Actions run occurs.
- `.env.local` is local-only and was not included in the staged changes. No database dumps are tracked.

## Architectural decisions and risks

- Keep distinct Flyway locations for the consolidated fresh-install track (`db/migration`, V1–V5) and the legacy upgrade track (`db/legacy-migration`, through V156); never combine both locations because versions overlap.
- The local legacy DB uses the legacy history. Production profile currently defaults to the consolidated location; production history compatibility has not been verified.
- Critical migration-integrity blocker: V147 was edited after its original checksum, and `LegacyChecksumRealigner` writes accepted prior checksums into Flyway history. The local DB was migrated with the edited V147. The supplied acceptance rules prohibit silent checksum repair/direct checksum changes. Do not push or modify DB history until a safe, evidenced forward-compatibility path is established for both the original and edited V147 states.
- Exact history evidence: dev row V147 is checksum `660413207` (edited SQL); repository `HEAD` V147 is `972785381` (original SQL). Dev V154–V157 are successful. QA is the separate consolidated track V1–V6 and has no V147 row. No Flyway history rows were changed during this audit; startup found all accepted checksums already aligned.
- HR activation and internal catalog activation were executed on the local dev database using separate scripts. HR provisioning is not automatically performed by Flyway on fresh install; the script requires an existing active admin. Do not create shared/default credentials or claim fresh-install HR provisioning is complete.
- QA API smoke after V6: Swagger returned HTTP 200; `/api/ports/active` and `/api/destinations/active` returned 200; protected `/api/pos/inventory` and `/api/employees/roster` returned expected 403 without authentication. QA process was then stopped; dev BE remains on 8080.
- A fresh consolidated DB on PostgreSQL QA ran the packaged production-profile JAR twice. After each actual JVM stop, `validate_fresh_install.sql` passed against the same DB; temporary DB was deleted and no temporary DB/role remains. This proves migration/data survive backend process restarts in QA, not persistence on a production provider or actual platform redeploy.
- Dev count-only validation after V157: V157 success row 1; services 75, active 75, service rows violating disabled-sale guards 0; priced products active 120; staged roster 120; ready/unassigned POS 40. No personal records were queried.
- Activity/state audit on both dev and QA: source CSV rows reconcile to 36 onboard activities (20 enriched + 16 new) and 35 shore tours; all 36/35 schedule templates exist; 0 tours lack a port/destination-access link and 0 packages lack a component. Fresh-install validator passed on both DBs.
- Correct activation states on both DBs: all 75 imported services and 120 priced products are ACTIVE; all 36 onboard definitions and 35 shore definitions are PLANNED and selectable as schedule sources. `ActivityService.scheduleCatalog` and `ShoreExcursionRepository.findSelectableDefinitions` require PLANNED definitions; `OPEN` requires a real schedule/stop and validation, including verified supplier for shore operations. Setting the definitions directly OPEN would break valid selection/lifecycle rules.
- Packages (25) and policies (10) remain DRAFT because their supplied prices/terms are indicative. Dev has 4 existing VERIFIED suppliers; QA has 18 suppliers still INACTIVE/PENDING. No supplier verification was performed or simulated.
- No local Frontend repository was found, so its API base URL remains unverified.

## Changed files carried forward

- Config/launcher: `.env.example`, `application.yml`, `application-test.yml`, `application-prod.yml`, `start-be.bat`.
- Flyway/checksum work: `LegacyChecksumRealigner.java`, V147 legacy SQL, checksum lock test properties, consolidated V4–V6 and legacy V154–V157.
- Existing staged data: operational CSV/SQL/README and CI workflow, plus `docker-compose.yml`.
- This checkpoint.

## Validation and blockers

- `git diff --check` and `git diff --cached --check`: PASS after current changes (Git only reports normal LF-to-CRLF working-copy warnings for two files).
- `python scripts/sequence_docs.py --check`: FAIL at repository baseline with 106 missing routes and 265 missing diagram files (0 stale routes, 0 Mermaid structure errors). The new `/employees/roster` route and its diagram are not reported missing. The unrelated inventory backlog remains open.
- Repeated the sequence check after POS API documentation: same baseline totals (106 missing routes, 265 missing diagrams, 0 stale routes, 0 Mermaid structural errors); neither `/employees/roster` nor `/pos/inventory` is reported missing. `git diff --check` and `git diff --cached --check`: PASS.
- Independently recomputed SQL migration checksums using the repo's CRC32-per-line algorithm: 155 migration files, 155 lock entries, 0 missing/stale/changed checksums. This verifies manifest parity, not Flyway execution.
- Focused Maven regression `EmployeeHttpContractTest,EmployeeRosterServiceTest,PosInventoryHttpContractTest,PosInventoryServiceTest`: 21 tests, 0 failures/errors/skips. The test classes are HTTP/unit tests and did not connect to PostgreSQL.
- Dev launch via `start-be.bat`: PASS; Flyway validated 148 legacy migrations and applied V157; Hibernate validate PASS; port 8080 and Swagger/API smoke PASS.
- Packaged production-profile fresh install: PASS on isolated PostgreSQL QA, migrations V1–V6 and `validate_fresh_install.sql`; two full JVM stop/start cycles retained all validated data.
- QA launcher: PASS, profile `test`, port 18080; Flyway validated V1–V5 and applied V6; Hibernate validate and count/link validator PASS.
- Dev Swagger/OpenAPI: PASS, HTTP 200.
- QA runtime: PASS after obtaining the QA PostgreSQL role/password transiently from its container environment; no credential was written to `.env.local` or printed. QA service was stopped after smoke tests.
- Existing dev DB backup exists under ignored `target/start-be-config-backup/`; the new reusable host backup script has not been run because `pg_dump`/`pg_restore` are unavailable on PATH. The manual QA restore drill above passed.
- Fresh Git clone on another machine, production history/provider verification, actual deployment/rollback, authenticated HR/POS workflows, full itinerary flow and full `mvn clean test`: NOT RUN / NOT PASS.
- Git index is not writable in the current environment. Existing staged changes are preserved; no commit or push attempted.

## Next steps

1. Resolve the V147 checksum conflict without Flyway repair, direct history rewrites or resetting dev; production history is still unknown.
2. Resolve demo HR assignability: the clean-install roster is visible but cannot be assigned until matching workforce accounts exist; do not create production login accounts from synthetic identities without an approved, scoped design.
3. Verify the production database provider, existing migration history, backup retention and deployment target before deploy.
3. Make fresh-install migration provision the approved master data without creating functional default accounts; determine a compliant HR roster/API design that does not make synthetic accounts login-capable.
4. Add source-of-truth/manifest and deterministic data-integrity checks only where they remove actual duplicate sources.
5. Verify persistent PostgreSQL volume/deployment configuration, and add backup/restore scripts plus a restore drill on an independent QA DB.
6. Run targeted API/regression checks, then full regression only after targeted checks pass.
7. Audit all staged and unstaged files/secrets; commit/push `main` only after every required acceptance item passes and Git index access is available.
