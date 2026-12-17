# DB-FINAL.2 Schema Equivalence & Populated Restore Comparison (V42)

- **PostgreSQL Engine**: PostgreSQL 17.12 (isolated disposable container `casms-pg17-sc01`)
- **Schema**: `casms_core` (**102 base tables**, 99 from V41 + 3 new V42 tables: `voyage_timing_incident`, `operational_stop_estimate`, `operational_activity_impact_warning`)

## 1. Structural Catalog Equivalence (`B40 + V41 + V42` vs `V1..V42`)

Compared all `casms_core` catalog objects (`BASE TABLE`, `COLUMN` name/type/nullability, `INDEX`, `TRIGGER`, `CONSTRAINT` PK/FK/UNIQUE/CHECK) between:
- Fresh Baseline Lineage: `casms_be01a_v42_fresh` (`B40__casms_core_baseline.sql` -> `V41` -> `V42`)
- Full Versioned Upgrade Lineage: `casms_be01a_v42_upgrade_v37` (`V1..V37` from `a6f32909` -> `V38..V42`)

| Metric | Fresh `B40+V41+V42` | Upgrade `V1..V42` | Result |
|---|---:|---:|---|
| Base tables (`casms_core`) | 102 | 102 | **MATCH** |
| Total catalog entries (tables + cols + indexes + triggers + constraints) | 3,043 | 3,043 | **MATCH** |
| Structural Catalog SHA-256 | `C9D27305BD51E2867F1BE53F4F7A2784DD42DAFEE70D6486ED5EC6BDB604D144` | `C9D27305BD51E2867F1BE53F4F7A2784DD42DAFEE70D6486ED5EC6BDB604D144` | **100% IDENTICAL** |

> Note: Raw `pg_dump --schema-only` text differs only in PostgreSQL's cosmetic `ARRAY[...]` extra parentheses on `CHECK` constraints generated when `B40` was exported vs `CREATE TABLE` DDL, plus PG 17.6+ per-dump `\restrict` tokens. Structural catalog parity is 100% bit-for-bit identical across all 3,043 objects.

## 2. Populated `pg_dump -Fc` -> `pg_restore` Verification (Both Lineages)

| Lineage | Source DB | Restored DB | Base Tables | Non-Zero Tables | Total Rows | Exact Row-Count SHA-256 (Before == After) | Result |
|---|---|---|---:|---:|---:|---|---|
| Fresh Baseline (`B40+V41+V42`) | `casms_be01a_v42_fresh` | `casms_be01a_v42_restore_b40` | 102 | 101 | 8,065 | `9ACC5596DF36DEE661473F9E7E481474021E00864FA1E795BFD69B849BEE8AAF` | **PASS (100% EXACT)** |
| Full Versioned (`V1..V42`) | `casms_be01a_v42_upgrade_v37` | `casms_be01a_v42_restore_v42` | 102 | 60 | 1,247 | `E7EA9203176CF8287775B6DD5C9FF3D96E54EAC0C7B61AE2E7E1B0E7690D858E` | **PASS (100% EXACT)** |

## 3. Immutable Migration Checksum Preservation

- `B40__casms_core_baseline.sql`: `-79344254` (preserved byte-identical)
- `V41__pre_data_sc01_hardening.sql`: `220170717` (preserved byte-identical)
- `V42__sc01f_planning_eta_and_port_operations.sql`: `1569692058` (new forward migration)
- `V1..V40` versioned lineage: 100% preserved byte-identical (`V37` = `1915952179`, `V38` = `1114963463`, `V39` = `-970262478`, `V40` = `1599030047`).
