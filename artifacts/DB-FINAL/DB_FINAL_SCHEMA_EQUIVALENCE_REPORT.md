# DB-FINAL Schema Equivalence Report (`V1–V40` vs `B40`)

- **Reference Database (`VERSIONED`)**: `casms_be01a_dbfinal_reference` (fresh PG17.12, `V1–V40` applied sequentially)
- **Baseline Database (`BASELINE`)**: `casms_be01a_dbfinal_baseline` (fresh PG17.12, `B40__casms_core_baseline.sql` applied via Flyway)
- **Overall Result**: **`EQUIVALENT: TRUE`**
- **Overall Reference SHA-256**: `070df046af211afb008159a3f002a06c31a02d5454aa328f1be2bcc94df2c6fc`
- **Overall Baseline SHA-256**: `070df046af211afb008159a3f002a06c31a02d5454aa328f1be2bcc94df2c6fc`

| Dimension | Reference (`V1–V40`) Count | Baseline (`B40`) Count | SHA-256 Match |
|---|---:|---:|---|
| Base Tables | 98 | 98 | EXACT (`89aae219f452e790...`) |
| Columns | 1194 | 1194 | EXACT (`c8fc6922fba6dc13...`) |
| Constraints (PK/FK/UQ/CHK) | 948 | 948 | EXACT (`cb390d64c986650a...`) |
| Indexes | 286 | 286 | EXACT (`e6d65fa9c0d3ca00...`) |
| Triggers | 170 | 170 | EXACT (`b8b849ebf227e8fb...`) |
| Functions | 80 | 80 | EXACT (`4603ba033f2ab627...`) |
| Views | 0 | 0 | EXACT (`4f53cda18c2baa0c...`) |
| Sequences | 0 | 0 | EXACT (`4f53cda18c2baa0c...`) |
| Role Privileges / Grants | 991 | 991 | EXACT (`c86f88684d8dba03...`) |

**Normalization Note**: Only PG17 `pg_dump` equivalent cast spelling (`ARRAY[('X'::character varying)::text]` vs `ARRAY['X'::character varying]::text[]`) and internal OIDs are normalized. Mandatory seed row `casms_core.iam_serialization_state(id=1)` is present in both lineages. Both lineages pass `spring.jpa.hibernate.ddl-auto=validate` and full integration tests.
