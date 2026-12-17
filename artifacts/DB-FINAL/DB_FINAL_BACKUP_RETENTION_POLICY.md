# DB-FINAL Backup Retention, Encryption & Archive Policy

- **Storage**: Protected encrypted object storage outside Git (`be01a/.gitignore` excludes `*.dump`, `*.manifest.json`, `*.sha256`).
- **Pre-Change Mandatory Backup**: Required before any migration (`V41+`), DATA-01/DATA-02 import, or environment cutover.
- **Retention Schedule**:
  - Daily automated backups: retain 14 days.
  - Weekly backups: retain 8 weeks.
  - Release / Pre-migration / Pre-cutover snapshots: retain 180 days minimum.
- **Verification**: Periodic automated restore drills into disposable `casms_be01a_drill_*` PG17 targets verifying SHA-256, row counts, monetary totals, and Spring Boot Hibernate/Flyway startup.
- **Managed Provider Note**: Provider-native PITR/automated backup is NOT claimed enabled until staging/production managed DB provisioning is verified (`MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED`).
