# CASMS — FLEET-STANDARD-01 Database Migration & Rollback Plan

## 1. Additive Migration
- **File:** `be01a/src/main/resources/db/core-migration/V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql`
  *(Note: If PR #138 IAM-R02 merges first as V46, renumber this migration to V47 before merging to `main`.)*
- **Immutability Preserved:** `B40` and `V1..V45` are 100% untouched; zero byte/checksum changes; official `DATA-02 V43.2.1` dump untouched.
- **Objects Added:**
  - `casms_core.ship_model_cabin_profile` (FK to `ship_model_cabin`, unique `(model_version_id, model_cabin_code)` & `(model_version_id, display_room_label)`).
  - `casms_core.ship_model_cabin_type_allowance` (PK `(model_version_id, cabin_type_id)`).
  - `casms_core.ship_model_binding` (unique `(ship_id, model_version_id)`, partial unique index `uq_ship_model_binding_one_current` where `binding_state = 'CURRENT'`).
  - Backfill of existing `ship(id, model_version_id)` rows into `ship_model_binding` + `trg_ship_seed_initial_binding` trigger on `ship INSERT`.
  - Composite FKs `cruise_ship_id_model_version_id_fkey`, `ship_area_ship_id_model_version_id_fkey`, `ship_cabin_ship_id_model_version_id_fkey` re-pointed to `ship_model_binding(ship_id, model_version_id)`.
  - `ship_cabin` unique code constraint updated from `(ship_id, code)` to generation-scoped `(ship_id, model_version_id, code)`.
  - `guard_ship()`, `guard_ship_area()`, `guard_ship_cabin()` updated to allow ONLY explicit `SET LOCAL casms.authorized_ship_model_cutover = 'true'` transactions while blocking arbitrary direct SQL edits (`23514`).
  - Least-privilege grants to `casms_be01a_runtime`.

## 2. Rollback Strategy
- **Before any cutover is applied:** Rolling back the application binary to V45 is safe (Flyway 10 `ignoreMigrationPatterns = *:future`; all existing tables & columns intact; `ship_model_binding` mirrors `ship.model_version_id` 1:1).
- **After a ship cutover is applied:** Do NOT blindly downgrade binary or drop `ship_model_binding`. Use pre-cutover `pg_dump -Fc` backup if no new committed bookings exist, or preserve forward history and execute an authorized forward revision.
