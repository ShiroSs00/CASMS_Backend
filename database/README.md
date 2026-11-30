# CASMS database maintenance

## Persistence model

Git contains versioned schema and approved master-data migrations. Runtime data such as users, ships, voyages, bookings, payments, and audit history lives in PostgreSQL and is not synchronized by Git. Keep using the existing database when redeploying. A new server that needs runtime data must connect to the authorized existing database or restore a verified backup.

The repository's `docker-compose.yml` currently defines the Backend only; it does not define PostgreSQL storage. The local development PostgreSQL inspected on 2026-11-30 uses named volume `casms_backend_postgres_data`. Production persistence must be verified in the selected managed PostgreSQL service or deployment volume configuration before deployment.

## Migration tracks

- `src/main/resources/db/migration` is the consolidated fresh-install track (currently V1–V5).
- `src/main/resources/db/legacy-migration` is the legacy upgrade track (currently through V156 in this working tree).
- Never set both locations together: their versions overlap. Do not edit a migration that has been applied. Add a new versioned migration and test it against a clean database and an isolated copy of the supported legacy history.
- `start-be.bat` targets the existing local `casms` database and its legacy track. Production currently defaults to the consolidated location, so verify actual production Flyway history before deployment; do not infer it from local state.
- Current V147 checksum history has a documented blocker in [IMPLEMENTATION_STATUS.md](operational-data/IMPLEMENTATION_STATUS.md). Do not run `flyway repair`, clear Flyway history, or reset a database to work around it.

## Development and QA

- Development launcher: `start-be.bat`; fixed to profile `dev`, `localhost:5432/casms`, and Backend port 8080. It refuses a conflicting port or a different database.
- QA launcher: `start-be-qa.bat`; requires independent `CASMS_TEST_DB_URL`, `CASMS_TEST_DB_USERNAME`, and `CASMS_TEST_DB_PASSWORD` in local `.env.local`, and only accepts `localhost:55433/casms_test` and port 18080. It uses `db/migration`, disables Flyway clean, and does not reuse development credentials.
- Do not run `docker compose down -v` as an update or restart procedure.

## Backup

The PowerShell backup script writes outside the repository by default, to `%LOCALAPPDATA%\CASMS\backups`. It records the PostgreSQL server/client versions, Flyway history, archive size, SHA-256 manifest, checksum sidecar, and log. PostgreSQL client tools (`psql`, `pg_dump`) must be installed and available on `PATH`. Use a protected `.pgpass`/`PGPASSFILE` or the PostgreSQL password prompt; do not place passwords in command arguments or source files.

Example for QA:

```powershell
.\database\scripts\backup-db.ps1 -HostName localhost -Port 55433 -Database casms_test -Username casms
```

Store production backups only in approved access-controlled storage. Never commit database dumps, manifests containing sensitive infrastructure details, or credentials.

## Restore drill

Restore is intentionally limited to a new database whose name starts with `casms_restore_`. It refuses an existing database, verifies archive SHA-256 and PostgreSQL version compatibility, creates a new empty database, restores without owner/ACL changes, and validates Flyway history against the manifest. It never drops a failed or completed target automatically.

```powershell
.\database\scripts\restore-db.ps1 `
  -Archive "$env:LOCALAPPDATA\CASMS\backups\casms_test_<timestamp>.dump" `
  -TargetDatabase casms_restore_drill01 `
  -HostName localhost -Port 55433 -Username casms
```

Review the restored database and then remove only the explicitly named restore database using a DBA-approved procedure. Never point this command at production or an existing operational database.

## Updating master data

1. Treat reviewed SQL/CSV source data as the source of truth; do not invent supplier verification, commercial approvals, or runtime records.
2. Add master-data changes in a new versioned migration appropriate to the database's Flyway track. Keep inserts idempotent and avoid unconditional updates to user-managed values.
3. Do not import CSV manually during ordinary installation. Include all required migration files in Git and verify they are packaged in the JAR.
4. Run data-integrity queries, Flyway validation, Hibernate validation, and focused API/regression checks on isolated PostgreSQL databases.
5. Keep fresh-install and legacy-upgrade tracks separate until a tested consolidation process exists.

For this task's live status and unverified requirements, see [the implementation checkpoint](operational-data/IMPLEMENTATION_STATUS.md).
