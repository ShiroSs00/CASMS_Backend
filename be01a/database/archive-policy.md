# CASMS Clean Core — Backup Retention, Storage & Archive Policy

1. **Single Primary Database Architecture**: Each environment maintains exactly ONE authoritative PostgreSQL 17 database (`casms_be01a_*`). Never provision a second active database solely as a backup mirror, and never use Edge DBs or POS operational snapshots as database backups.
2. **Canonical Format**: PostgreSQL `pg_dump --format=custom --compress=6 --blobs --no-owner` producing an atomic triplet:
   - `CASMS_CORE_YYYYMMDD_HHMMSS.dump`
   - `CASMS_CORE_YYYYMMDD_HHMMSS.sha256`
   - `CASMS_CORE_YYYYMMDD_HHMMSS.manifest.json` (validated against `backup-manifest.schema.json`)
3. **Storage & Security**:
   - Store archives OUTSIDE Git repositories on encrypted, access-controlled storage (`chmod 600` on POSIX).
   - Never embed passwords, JWT secrets, SePay API keys, or Ed25519 private keys in manifests or backups.
4. **Retention & Pre-Change Gates**:
   - Mandatory verified backup immediately BEFORE every Flyway migration upgrade or DATA-01/operational import.
   - Recommended retention: 14 daily backups, 8 weekly backups, 6 monthly backups (plus pre-release snapshots).
   - Provider-managed snapshots are NOT assumed enabled until verified with authorized provider access (`MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED`).
