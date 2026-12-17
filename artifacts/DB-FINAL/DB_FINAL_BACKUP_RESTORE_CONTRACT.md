# DB-FINAL Canonical Backup & Restore Contract

- **Toolkit Location**: `be01a/database/` (`backup.sh`, `restore.sh`, `verify-backup.sh`, `backup.ps1`, `restore.ps1`, `backup-manifest.schema.json`, `archive-policy.md`, `README.md`).
- **Archive Format**: PostgreSQL custom format (`pg_dump -Fc`), timestamped `CASMS_CORE_YYYYMMDD_HHMMSS.dump` + `.manifest.json` + `.sha256`.
- **Included Scope**: Complete `casms_core` schema & data, `public.flyway_schema_history`, binary 3D assets, sequences, and grants.
- **Excluded Secrets**: Zero passwords, JWT secrets, SePay API keys, or Ed25519 private keys in archives or manifests. External keyring and cluster-global roles (`casms_be01a_ddl`, `casms_be01a_runtime`) are provisioned separately from approved secret storage.
- **Restore Safety Guards (Fail-Closed)**:
  1. Verifies SHA-256 checksum & manifest schema before touching PostgreSQL.
  2. Enforces target DB name regex `^casms_be01a_[a-z0-9_]{1,48}$`.
  3. Refuses restoring into the source database.
  4. Refuses restoring into any non-empty target database (`objects > 0`).
  5. Verifies PG17 major version and post-restore Flyway + Hibernate boot.
