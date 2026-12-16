# CASMS BE-FINAL-02 — Database Bootstrap & Isolation Contract

## 1. Profile-Aware Isolation Rules (`IsolatedFlywayConfiguration.java`)
- **Default / Test Profiles**: Strictly requires loopback PostgreSQL 17 (`127.0.0.1` or `localhost`) and `^casms_be01a_[a-z0-9_]{1,48}$`.
- **Staging Profile (`SPRING_PROFILES_ACTIVE=staging`)**: Supports remote PostgreSQL 17 with `sslmode=verify-full|verify-ca`, or container-internal Docker network host (`casms-clean-core-db`) ONLY when `COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK=true`.
- **Production Profile (`SPRING_PROFILES_ACTIVE=prod`)**:
  - ALWAYS requires `sslmode=verify-full` or `sslmode=verify-ca` for any non-loopback host (`COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK` is ignored in `prod`).
  - Verifies live connection encryption via `pg_catalog.pg_stat_ssl.ssl = true` on both runtime and migration connections.

## 2. Mandatory Invariants (All Profiles)
- PostgreSQL major version MUST equal `17`.
- Database name MUST match `^casms_be01a_[a-z0-9_]{1,48}$` and match `coreiam.database-name`, `Connection.getCatalog()`, and `SELECT current_database()`.
- Runtime and migration JDBC URLs MUST resolve to the exact same `(host, port, database)` target while allowing legitimate JDBC query parameter normalization.
- Canonical role separation enforced:
  - Migration user: `casms_be01a_ddl` (non-superuser owner of `casms_be01a_*` & `casms_core`).
  - Runtime user: `casms_be01a_runtime` (non-superuser, NO `CREATE` on `casms_core`, NO `INSERT/UPDATE/DELETE` on `public.flyway_schema_history`).
- Legacy DB rejection: Refuses startup if ANY non-`flyway_schema_history` relation exists in `public`, if `casms_core` exists without `public.flyway_schema_history`, or if `flyway_schema_history` contains failed or legacy (`version > 100`) rows.
- Flyway locked to `clean-disabled=true`, `baseline-on-migrate=false`, `validate-on-migrate=true`, `locations=classpath:db/core-migration`.

## 3. Managed Provider Compatibility Status
- **Status**: `MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED`
- Live Prisma / AWS RDS role provisioning was not accessed in BE-FINAL-02 per strict scope lock. All `V1–V37` migrations require canonical `casms_be01a_*` database naming and `casms_be01a_ddl`/`casms_be01a_runtime` roles; provisioning must be validated on the chosen PostgreSQL 17 host before cutover.
