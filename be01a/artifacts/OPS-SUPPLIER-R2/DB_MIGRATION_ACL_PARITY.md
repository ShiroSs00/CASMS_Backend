# Database Migration & ACL Parity (BE-S00 / R2)

- **Flyway Lineage:** `B40 + V41 + V42 + V43 + V44` (V44 introduced in PR #130 `V44__iam_r01_passenger_role_immutability.sql`, checksum `1129286435`).
- **New Migrations in R2:** **NONE** (no `V45`). Vietnamese accent folding in `CatalogStore.pageOrdered()` and `CruisePlanningService.listCruiseSummaries()` uses pure SQL `translate(lower(col), ...)` with bound parameters, requiring zero PostgreSQL extensions (`unaccent` NOT required) and zero DDL/ACL changes.
- **Schema & Tables:** 102 base tables in `casms_core`.
- **ACL Parity:** 187/187 objects verified in PR #130 CI run `51119043546` (186 baseline + 1 V44 trigger function `casms_core.guard_passenger_role_immutable()`).
- **Upgrades Verified by CI:**
  - Fresh Baseline (`B40 + V41..V44`)
  - Upgrade `V40 -> V44`
  - Full Lineage Upgrade `V37 -> V44`
  - Targeted compatibility `V36`, `V35`, `V34`
- **Shared Database Safety:** Zero mutations, resets, or restores performed against `casms_be01a_demo`.
