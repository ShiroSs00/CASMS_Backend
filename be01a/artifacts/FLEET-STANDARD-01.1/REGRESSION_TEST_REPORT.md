# FLEET-STANDARD-01.1 — Regression Test Report

- **Branch / PR:** `feat/fleet-standard-01` (PR #139)
- **Verified Code HEAD:** `dbd60dc434af516a96cd10df9835f27599b23651`
- **Status:** **PASS** (`BE01A Clean Core CI` Run `51965244804`, 12m37s, 100% GREEN)

## 1. Local Real-ZIP Importer Verification (`ShipModelCandidateZipImporterTest`)

- Inputs directory: `scratch/fleet_standard_01_inputs` (not committed to Git)
- Candidate ZIPs verified:
  - `BHAYA_SOUL_CASMS_IMPORT_CANDIDATE.zip` (35.6 MiB, 4 decks / 7 areas / 20 cabins, 1,046 scene nodes, GLB SHA-256 `aa2c006b...`)
  - `CAPELLA_CRUISE_CASMS_IMPORT_CANDIDATE.zip` (5.4 MiB, 6 decks / 11 areas / 29 cabins, 538 scene nodes, GLB SHA-256 `6a042ceb...`)

## 2. Integration Tests Added / Expanded (`PostgresFleetStandard01Test`)

1. `fs01_fs02_fs03_endToEndStandardModelsCabinAutoMaterializationAndVersionedCutover`:
   - Real GLB 2.0 ZIP import for Bhaya (4/7/20) and Capella (6/11/29) + binary asset ETag verification.
   - `STANDARD_DRAFT` provisioning block (`409 MODEL_NOT_STANDARD_ELIGIBLE`).
   - `PENDING_APPROVAL` non-leakage in `GET /api/cabin-types?modelVersionId=` and promotion block (`409 CABIN_PROFILE_UNAPPROVED`).
   - Full approval of 49 profiles + `STANDARD_APPROVED` promotion + auto-materialization (20 cabins/7 areas, 29 cabins/11 areas) + capacity upper bound (`409 CAPACITY_EXCEEDS_STANDARD_MODEL`).
   - Manual cabin guards (`MODEL_CABIN_REQUIRED`, `CABIN_TYPE_MODEL_MISMATCH`, `MODEL_CABIN_ALREADY_BOUND`).
   - Versioned cutover dry-run/apply, `COMMITTED_CRUISE_BLOCKER`, zero double-counting in availability, historical voyage preservation, and legacy model retirement.
2. `fsR02_fsR04_fsR05_fsR06_fsR07_businessIntegrityAndDbGuardHardening`:
   - **FS-R02:** Runtime direct `INSERT`/`UPDATE` on `ship_model_binding` denied; runtime forged GUC (`SET LOCAL casms.authorized_ship_model_cutover = 'true'`) + `UPDATE ship.model_version_id` STILL blocked (`23514`); calling `execute_authorized_ship_model_cutover` as `SHIP_MANAGER` blocked (`42501 CUTOVER_UNAUTHORIZED_ACTOR`).
   - **FS-R03:** `LEGACY_RESTRICTED` blocks new ship provisioning (`409 MODEL_NOT_STANDARD_ELIGIBLE`).
   - **FS-R04:** `APPROVED` profile with `NULL` occupancy (`422 OCCUPANCY_REQUIRED_FOR_APPROVAL`) and mismatched occupancy (`422 OCCUPANCY_MISMATCH_WITH_CABIN_TYPE`) blocked.
   - **FS-R05:** Per-cabin-profile compatibility isolation (alternative type allowed on Cabin 1 is rejected `422 CABIN_TYPE_MODEL_MISMATCH` on Cabin 2).
   - **FS-R06:** Historical cabin edit/reactivation blocked via API (`409 HISTORICAL_CABIN_IMMUTABLE`) and direct SQL (`23514 HISTORICAL_GENERATION_IMMUTABLE`).
   - **FS-R07:** `ACTIVE_POS_PLACEMENT_BLOCKER`, `OFFLINE_SYNC_OR_SESSION_BLOCKER`, and stale `planHash` (`409 CUTOVER_PLAN_HASH_MISMATCH`) after profile revision bump verified end-to-end.

## 3. GitHub Actions CI Evidence (`BE01A Clean Core CI`)

- **Run ID:** `51965244804` (Job `160667378627`)
- **Verified HEAD:** `dbd60dc434af516a96cd10df9835f27599b23651`
- **Duration:** `12m37s`
- **Result:** **SUCCESS**
  - Fresh Baseline (`B40 + V41..V46`) Flyway, Hibernate validate, OpenAPI/Sequence parity (321 ops) & full regression: **153/153 PASS**
  - Upgrade V40 (`ddc5ab4c`) -> HEAD (`V46`) full regression: **153/153 PASS**
  - Upgrade V37 (`a6f32909`) -> HEAD (`V1..V46`) full regression: **153/153 PASS**
  - Upgrade V36 / V35 / V34 compatibility & provenance verification: **PASS**
  - Single-backend root build & legacy absence: **PASS**
  - Deployment scripts, Compose contract & provisioning preflight: **PASS**
