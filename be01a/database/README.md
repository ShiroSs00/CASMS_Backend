# CASMS Clean Core (`be01a`) — Canonical Backup & Recovery Toolkit

## Files
- `backup.sh` / `backup.ps1`: Creates atomic `CASMS_CORE_YYYYMMDD_HHMMSS.dump` + `.sha256` + `.manifest.json`.
- `verify-backup.sh`: Validates `.sha256`, `.manifest.json`, and `pg_restore --list` readability.
- `restore.sh` / `restore.ps1`: Restores ONLY into a NEW empty disposable `casms_be01a_*` PostgreSQL 17 database; refuses source DB, non-empty DB, unsupported PG major, missing roles, or corrupted hash.
- `backup-manifest.schema.json`: JSON Schema for backup manifests.
- `archive-policy.md`: Storage, encryption, retention, and pre-migration backup policy.

## Separate Cluster-Global & Secret Provisioning
Before restoring into a fresh PostgreSQL 17 cluster:
1. Provision `casms_be01a_ddl` and `casms_be01a_runtime` (`NOSUPERUSER NOCREATEDB NOCREATEROLE`) via `be01a/deploy/init-clean-core-db.sh`.
2. Run `restore.sh` / `restore.ps1` into a new empty `casms_be01a_*` database.
3. Restore runtime secrets (`COREIAM_TOKEN_SECRET`, DB passwords, SePay/SMTP credentials) and the Ed25519 signing keyring (`COREIAM_OFFLINE_SNAPSHOT_SIGNING_*` & `TRUSTED_PUBLIC_KEYS`) from the approved external secret store.
4. Start the Clean Core Backend and verify Flyway validate + Hibernate validate + API health.
