# 10 — Rollback Rehearsal Report (Phase 03 & Phase 05)

## 1. Cutover Transaction Rollback (Verified on Real PG17)

- Verified in `PostgresFleetStandard01Test`, `PostgresFleetStandard02CutoverRehearsalTest`, and `PostgresFleetStandard03EightShipRehearsalTest`:
  - Any blocked cutover (`COMMITTED_CRUISE_BLOCKER`, `DRAFT_REPLAN_REQUIRED`, `ACTIVE_POS_PLACEMENT_BLOCKER`, `ACTIVE_OFFERING_PLACEMENT_BLOCKER`, `OFFLINE_SYNC_OR_SESSION_BLOCKER`, `OPEN_SETTLEMENT_BLOCKER`, `CUTOVER_PLAN_HASH_MISMATCH`, `CUTOVER_UNAUTHORIZED_ACTOR`, `ACTOR_CONTEXT_MISMATCH`) rolls back atomically with **zero** partial mutations to `ship`, `ship_model_binding`, `ship_cabin`, or `ship_area`.

## 2. Schema & Application Rollback Compatibility (V47 Additive Safety)

- `V47__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` is **strictly additive**:
  - Preserves all B40 + V41..V46 tables, columns, checksums, and FKs.
  - Existing `ship`, `cruise`, `ship_cabin`, `ship_area` rows remain valid and readable.
- **Application Rollback:** `scripts/deploy.sh` automatically invokes `scripts/rollback-clean-core.sh --mode=app-update` on Compose startup, Hibernate validation, readiness, or post-boot `verify-clean-core-db.sh --require-version=47` failure without touching the database.
- **Full DB Recovery:** Pre-V47 timestamped `pg_dump -Fc` (`CASMS-BackupDemoDbOnly`) + SHA-256 manifest + verified `pg_restore` provides deterministic point-in-time recovery.
- **Live EC2 Rollback Execution:** `NOT_EXECUTED_ONLINE` (awaiting Phase 07 online deployment gate).
