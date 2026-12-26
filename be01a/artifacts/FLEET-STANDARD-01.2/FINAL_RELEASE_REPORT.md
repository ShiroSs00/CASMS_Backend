# CASMS — FLEET-STANDARD-01.2 Final Release Report

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/`
- **PR:** #139 (`feat/fleet-standard-01`)
- **Base `main` (Post-PR #138 Merge):** `0bd71d098c5a5b6c7a9d26a06467f108e114ff27` (Flyway `B40 + V41..V46` IAM-R02)
- **Target Schema:** Flyway `B40 + V41..V47` (`107` base tables, `197/197` ACL objects, `0` superuser `SECURITY DEFINER`, `321` HTTP operations)
- **Verified Code HEAD:** `144935c70a4c3418e9f91a06566b85542035f748`
- **CI Status:** **PASS** (`BE01A Clean Core CI` Run `51973642338`, `18m46s` — Fresh V47, Official PG17 `verify-clean-core-db.sh`, Upgrade V46 IAM-R02→V47, Upgrade V45→V47, Upgrade V40/V37/V36/V35/V34, Single-Backend JAR, and Deployment Scripts all GREEN)

## 1. Summary of Completed Release Hardening (FS-R11 – FS-R16)

- **Merge Sequencing:** Reviewed and merged PR #138 (IAM-R02, `V46`, CI `51950729328` PASS) into `main` (`0bd71d09`), synced PR #139 from `main`, and renumbered Fleet migration cleanly to `V47__fleet_standard_01_cabin_profiles_and_ship_bindings.sql`.
- **FS-R11 (Deployment & ACL Compatibility):** Upgraded `scripts/verify-clean-core-db.sh`, `scripts/deploy.sh`, `.github/workflows/verify-clean-core-online.yml`, `.github/workflows/be01a-clean-core-ci.yml`, and `infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json` to support V43 (102/186), V44 (102/187), V45 (102/187), V46 (103/189), and V47 (107/197) with exact checksums and object-by-object ACL manifests, executed directly on real PostgreSQL 17 in CI.
- **FS-R12 (Strict Standard Catalog Provisioning):** Added `fleet_standard_catalog_policy` and enforced strict catalog mode at both API (`FleetShips.provision`, `FleetModels.updateStandardEligibility`) and DB trigger (`guard_ship`, `set_model_version_standard_eligibility`) levels — blocking `LEGACY_ALLOWED` and arbitrary non-allowlisted models while preserving legacy ships and historical read access.
- **FS-R13 (Occupancy Consistency):** Enforced `PATCH /api/ships/{id}` `operatingCapacity` against model capacity and active cabin capacity, enforced alternative cabin type capacity bounds in `upsertCabinProfiles`, and prevented profile reductions from violating active bound ship capacity.
- **FS-R14 (Authorization & Atomic Cutover):** Revoked `PUBLIC` execute on all 4 V47 `SECURITY DEFINER` functions, revoked direct runtime `UPDATE` on `ship_model_version.standard_eligibility`, required authenticated `casms.actor_id` context verification inside all `SECURITY DEFINER` governance/cutover functions, and enforced deterministic lock ordering (`ship_model_version` -> `ship`).
- **FS-R15 (Real Cutover Preparation & Extended `planHash`):** Upgraded `planHash` to hash exact ordered IDs, revisions, and mappings of target profiles, active cabins/areas, and blockers. Prepared `CABIN_CAPACITY_SOURCE_MATRIX.csv` (explicitly flagging Family Suites `CP_HFM` & `CP_SFM` with `physical_bays=2`), `EIGHT_SHIP_CUTOVER_PLAN.csv`, and `AREA_POS_OFFERING_MAPPING.csv`.
- **FS-R16 (Reset Baseline Lifecycle):** Documented gated post-cutover transition from DATA-02 V43.2.1 to V47 standardized baseline in `RESET_BASELINE_TRANSITION.md`.

## 2. Explicit Pending Items (No Fabricated PASS)

- `LIVE_DATA_PARITY_PASS`: **NOT CLAIMED** (`LIVE_DB_ACCESS_REQUIRED` — live AWS demo DB was intentionally untouched).
- `CAPACITY_SOURCE_REQUIRED`: PO sign-off required for official `min_occupancy` / `max_occupancy` of all 12 cabin types (especially Family Suites `CP_HFM`, `CP_SFM`).
- `AREA_MAPPING_REQUIRED`: PO sign-off required for legacy-to-standard area/POS/offering remapping.
- `CLIENT_TEST_PENDING`: Real-device Mobile QA for WebP textures.

## 3. Verdict

- **`FLEET_STANDARD_RELEASE_READY_FOR_MERGE` = `PASS`** (PR #139 verified by CI Run `51973642338` on `144935c70a4c3418e9f91a06566b85542035f748`; not auto-merged; AWS deployment, live DB cutover, and demo reset intentionally not executed).
