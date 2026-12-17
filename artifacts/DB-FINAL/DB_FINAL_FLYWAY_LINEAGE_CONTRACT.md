# DB-FINAL Flyway Dual-Lineage Contract (`V1–V40` & `B40`)

## 1. Lineage Policy
- **Flyway Version**: `10.10.0` (native `B<N>` SQL baseline support verified).
- **New Empty Databases**: Automatically apply `B40__casms_core_baseline.sql` (`type = SQL_BASELINE`, version `40`, checksum `-79344254`) in ~3.7s.
- **Existing Environments (`V34`/`V35`/`V36`/`V37`+)**: Retain full historical `V1–V40` lineage; Flyway ignores `B40` and applies only pending incremental `V<N>` scripts (`V38`, `V39`, `V40`).
- **Future Migrations (`V41+`)**: Apply identically on BOTH `B40` and `V1–V40` lineages.
- **Prohibited Operations**: Never edit `V1–V40` bytes/checksums; never enable `baseline-on-migrate=true`; never run `flyway clean` or `flyway repair`.

## 2. Strict Lineage-Aware Verification
- `IsolatedFlywayConfiguration.java`, `PostgresFleetTest.java`, and `PostgresIamTest.java` verify:
  1. `server_version_num >= 170000`
  2. `failedCount == 0`
  3. `latestVersion == 40`
  4. Either `SQL_BASELINE` at version `40` (`successCount >= 1`) OR full versioned `V1–V40` (`successCount == 40`)
  5. `flyway.validate()` passes and `flyway.migrate().migrationsExecuted == 0` on restart
  6. Runtime role cannot mutate `public.flyway_schema_history` or execute DDL in `casms_core`.
