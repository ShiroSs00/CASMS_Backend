# DB-FINAL Backup & Restore Drill Report

Executed on PostgreSQL 17.12 (`casms-pg17-dbfinal`) using `be01a/database/backup.ps1` and `be01a/database/restore.ps1`. Raw log: `DB_FINAL_RESTORE_TEST.log`.

## 1. Drill A — Baseline Lineage (`B40`) with Synthetic Golden Voyage Data
- **Source DB**: `casms_be01a_dbfinal_baseline` -> **Restored DB**: `casms_be01a_drill_restored_base`
- **Archive Size**: `705,699 bytes` | **Backup Duration**: `1,102 ms` | **Restore Duration**: `2,514 ms`
- **SHA-256**: `851d7ec256f72beb570f03ef6d12a70e52031ca0b03eb6f3d9ce9918a6ad34d7`
- **Data & Financial Parity** (`bookings|passengers|entitlements|usage|settlements|payable_vnd|flyway_rows`):
  - Source: `2|3|6|3|2|8000000|1`
  - Restored: `2|3|6|3|2|8000000|1` (EXACT MATCH)
- **Post-Restore Application Boot**: Spring Boot + Flyway `B40` validate + Hibernate validate + `PostgresIamTest` **PASS**.

## 2. Drill B — Versioned Lineage (`V1–V40`)
- **Source DB**: `casms_be01a_dbfinal_sc01_verify` -> **Restored DB**: `casms_be01a_drill_restored_ver`
- **Archive Size**: `792,379 bytes` | **Backup Duration**: `1,020 ms` | **Restore Duration**: `2,651 ms`
- **SHA-256**: `a498cf80aba791185e8d5fa13d1534bb26cb47a045998c760cdb56b9b826bc45`
- **Flyway & Parity**: Source `0|0|0|0|0|0|40` == Restored `0|0|0|0|0|0|40` (EXACT MATCH).

## 3. Negative Restore Guards (4/4 Properly Refused)
1. `SOURCE_DB_REFUSED`: Refused restoring into `casms_be01a_dbfinal_baseline`.
2. `NONEMPTY_TARGET_REFUSED`: Refused restoring into `casms_be01a_drill_restored_base` (`objects=99`).
3. `INVALID_DB_NAME_REFUSED`: Refused restoring into `postgres` (regex `^casms_be01a_[a-z0-9_]{1,48}$`).
4. `TAMPERED_HASH_REFUSED`: Refused archive with mismatched SHA-256 before touching PostgreSQL.
