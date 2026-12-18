# Populated Restore & Upgrade Comparison — SC01-F-R1 (`V43`)

- **Engine**: PostgreSQL 17.12 (disposable container `casms-pg17-r1`, removed after verification)
- **Schema**: `casms_core` (**102 base tables**, **3,050 catalog objects**)

## 1. Populated `V42 (61a065a7) -> V43` Upgrade Preservation (`R1-AC27`)

- Seeded `casms_be01a_r1_upg_v42` using V42 (`61a065a7`) tests (`PostgresSc01FPlanningAndPortOpsTest`, `PostgresSc01AndDbFinalTest`) containing approved/in-progress cruises, bookings, confirmed payments, and OPTIONAL-buffer routes.
- Upgraded cleanly to `V43` (`checksum = 1025518274`) with **0** failed migrations, **0** trigger disables, and **0** altered historical IDs/timestamps/booking totals.
- Post-upgrade verification (`UPGRADE_TEST.log`): **21/21 PASS** (`PostgresFleetTest`, `PostgresSc01AndDbFinalTest`, `PostgresSc01FPlanningAndPortOpsTest`, `PostgresSc01FR1HardeningTest`).

## 2. Populated `pg_dump -Fc` -> `pg_restore` Drill (Both Lineages)

| Lineage | Source DB | Restored DB | Tables | Total Rows | Exact Row-Count SHA-256 (Before == After) | Result |
|---|---|---|---:|---:|---|---|
| Fresh Baseline (`B40+V41..V43`) | `casms_be01a_r1_fresh` | `casms_be01a_r1_res_b40` | 102 | 8,151 | `84CE62F916CCE999F6F6E3B02E1592CF4EE0917834F77F841DE31CB0C92670F7` | **PASS** |
| Full Versioned (`V1..V43`) | `casms_be01a_r1_upg_v37` | `casms_be01a_r1_res_v43` | 102 | 895 | `53722DA8CD91EA7AF8EE4C41A7FC893636891A7A7E5ADEC8D2BC9B73F11BA1B4` | **PASS** |

## 3. Structural Catalog Parity (`B40+V41..V43` vs `V1..V43`)

- **Objects compared**: `3,050` (tables, columns/types/nullability, indexes, triggers, PK/FK/UNIQUE/CHECK constraints)
- **Fresh SHA-256**: `DBB3FCB652D21FD968A5D70F8A19B553BD9524B7D0AE918C2E913C9717FC7D04`
- **Upgrade SHA-256**: `DBB3FCB652D21FD968A5D70F8A19B553BD9524B7D0AE918C2E913C9717FC7D04`
- **Result**: **100% BIT-FOR-BIT IDENTICAL**
