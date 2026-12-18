# Schema Delta & Restore Comparison — SC01-F-R1 (`V43`)

## 1. Additive Migration (`V43__sc01f_r1_approved_snapshot_and_integrity.sql`)

- **Checksum**: `1025518274`
- **Base tables (`casms_core`)**: **102** (unchanged; 4 additive nullable columns on `casms_core.cruise_leg` + hardened trigger function `casms_core.guard_route_leg_version_integrity()`).
- **Prior migrations (`B40`, `V1..V42`)**: 100% byte-identical (`B40 = -79344254`, `V41 = 220170717`, `V42 = 1569692058`).
- **Triggers disabled**: **0** (zero trigger disabling, zero mutation of approved historical rows).

| Table | Column Added | SQL Type | Nullable | Default | Check Constraint |
|---|---|---|---|---|---|
| `casms_core.cruise_leg` | `buffer_classification_snapshot` | `varchar(24)` | `YES` | `NULL` | `IN ('MANDATORY', 'OPTIONAL')` |
| `casms_core.cruise_leg` | `optional_reserve_minutes_snapshot` | `integer` | `YES` | `NULL` | `>= 0` |
| `casms_core.cruise_leg` | `ship_cruising_speed_knots_snapshot` | `numeric(6,2)` | `YES` | `NULL` | `> 0` |
| `casms_core.cruise_leg` | `ship_cruising_speed_source_snapshot` | `varchar(200)` | `YES` | `NULL` | — |

## 2. Structural Catalog Equivalence (`B40+V41..V43` vs `V1..V43`)

| Metric | Fresh `B40+V41..V43` | Upgrade `V1..V43` | Result |
|---|---:|---:|---|
| Base tables (`casms_core`) | 102 | 102 | **MATCH** |
| Total catalog entries (tables + cols + indexes + triggers + constraints) | 3,050 | 3,050 | **MATCH** |
| Structural Catalog SHA-256 | `DBB3FCB652D21FD968A5D70F8A19B553BD9524B7D0AE918C2E913C9717FC7D04` | `DBB3FCB652D21FD968A5D70F8A19B553BD9524B7D0AE918C2E913C9717FC7D04` | **100% IDENTICAL** |

## 3. Populated `pg_dump -Fc` -> `pg_restore` Verification (Both Lineages)

| Lineage | Source DB | Restored DB | Tables | Total Rows | Exact Row-Count SHA-256 | Result |
|---|---|---|---:|---:|---|---|
| Fresh Baseline (`B40+V41..V43`) | `casms_be01a_r1_fresh` | `casms_be01a_r1_res_b40` | 102 | 8,151 | `84CE62F916CCE999F6F6E3B02E1592CF4EE0917834F77F841DE31CB0C92670F7` | **PASS (100% EXACT)** |
| Full Versioned (`V1..V43`) | `casms_be01a_r1_upg_v37` | `casms_be01a_r1_res_v43` | 102 | 895 | `53722DA8CD91EA7AF8EE4C41A7FC893636891A7A7E5ADEC8D2BC9B73F11BA1B4` | **PASS (100% EXACT)** |
