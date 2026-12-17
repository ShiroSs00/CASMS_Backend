# DB-FINAL -> DATA-01 Dataset Generation Handoff

- **Status**: **`DB_FINAL_SCHEMA_FREEZE_READY`**, **`DB_FINAL_DATASET_GENERATION_READY`** (for local/disposable PG17 dataset generation; live provider configurations remain honestly marked pending).
- **Target Schema**: `B40__casms_core_baseline.sql` (checksum `-79344254`) or `V1–V40` (`070df046af211afb008159a3f002a06c31a02d5454aa328f1be2bcc94df2c6fc`).
- **Mandatory Rules for DATA-01**:
  1. Seed ONLY onto dedicated `casms_be01a_*` PG17 databases (never `postgres` or legacy production DB).
  2. Respect topological FK order in `DB_FINAL_DATA_IMPORT_DEPENDENCY_ORDER.md`.
  3. Populate `offering_placement.availability_mode` (`FIXED_DAILY_WINDOWS` / `UNRESTRICTED_DAILY` / `CRUISE_PROGRAM_DEFINED`) rather than leaving new seed records `UNCONFIGURED`.
  4. Populate `ship.cruising_speed_knots` + `cruising_speed_source` for realistic SC-BE07 route estimation demos.
  5. Keep synthetic weather fixtures explicitly labeled `TEST_FIXTURE` / `DEMO_FIXTURE` — never fabricate official NCHMF live feeds or bypass approval freeze triggers.
  6. Run `be01a/database/backup.*` immediately after DATA-01 verification to capture a signed, SHA-256 verified snapshot.
