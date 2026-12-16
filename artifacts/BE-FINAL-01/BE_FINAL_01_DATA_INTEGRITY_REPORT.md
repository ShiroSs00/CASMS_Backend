# BE-FINAL-01 Database Integrity Audit Report (Track I)

## Measured PostgreSQL 17.12 Schema Metrics (Fresh V1–V36)
- **Flyway Migrations Applied:** `36` (`V1–V36`, all `success = t`, zero checksum drift: `V34=-778497501`, `V35=813499695`, `V36=85799347`)
- **Base Tables (`casms_core`):** `96` (full inventory in `BE_FINAL_01_SCHEMA_INVENTORY.csv`)
- **Total Columns:** `1,126` (full matrix in `BE_FINAL_01_ENTITY_FIELD_MATRIX.csv`)
- **Foreign Key Constraints:** `309` (`595` column-level dependency edges in `BE_FINAL_01_TABLE_DEPENDENCY_MAP.csv`)
- **Non-NOT-NULL CHECK Constraints:** `391`
- **Active SQL Triggers:** `170` (full list in `BE_FINAL_01_SQL_GUARDS.csv`)
- **Hibernate ORM Validation (`ddl-auto: validate`):** `PASS`
- **Privilege Separation:** `casms_be01a_runtime` holds strictly least-privilege `SELECT/INSERT/UPDATE/DELETE` per table (`SELECT, INSERT` only on append-only tables like `offline_operational_snapshot`, `cruise_sync_audit_event`, `verified_bank_transaction`, `booking_offering_snapshot`), zero `CREATE`/`ALTER`/`DROP` schema privileges, zero write privilege on `public.flyway_schema_history`.
- **Table Usage Analysis:** `95/96` tables are directly referenced in `be01a/src/main/java/com/casms/coreiam/*.java`. The remaining `1` table (`catalog_event`) is actively populated by PostgreSQL audit triggers from `V2`/`V3` (`AUDIT_DATA`) and MUST NOT be dropped.
- **Upgrade Verification:** Both `V35 (c426f944) -> V36` (`110/110 PASS`) and `V34 (72c20648) -> V36` (`17/17 PASS`) verified on disposable PG 17.12 and in GitHub Actions PG 17 CI (`49908321677`).
