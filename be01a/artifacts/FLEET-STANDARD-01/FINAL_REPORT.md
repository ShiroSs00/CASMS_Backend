# CASMS — FLEET-STANDARD-01 Final Implementation Report

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `590b8e4f07769dce1e07ef8f36422a30fbc92dfe` (post-PR #137 / Flyway V45)
- **Branch:** `feat/fleet-standard-01`
- **Pull Request:** [#139](https://github.com/ShiroSs00/CASMS_Backend/pull/139) (**READY FOR REVIEW** — not auto-merged, not deployed)
- **Verified Code Commit SHA:** `a1452d32` (CI Run [`51957341324`](https://github.com/ShiroSs00/CASMS_Backend/actions/runs/51957341324), `13m34s`, Job `160642551467`, **SUCCESS**)
- **Migration:** `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` (additive-only; `B40` and `V1..V45` untouched; renumber cleanly to `V47` if PR #138 IAM-R02 merges as `V46` first).
- **OpenAPI & Inventory Parity:** **320 HTTP operations** (`BE03_OPENAPI.json`, `BE03_API_INVENTORY.md`, `fleet-standard-01.md`).

## 1. Empirical Verification Summary
- **Local Real Candidate ZIP Importer QA (`ShipModelCandidateZipImporterTest`, Java 21):** **2/2 PASS (`1.546s`)**:
  - `BHAYA_SOUL_CASMS_IMPORT_CANDIDATE.zip` (`35,647,329 B`, 4 decks / 7 areas / 20 cabins / 1,046 nodes, GLB SHA-256 `aa2c006b...`): **PASS**.
  - `CAPELLA_CRUISE_CASMS_IMPORT_CANDIDATE.zip` (`5,471,626 B`, 6 decks / 11 areas / 29 cabins / 538 nodes, GLB SHA-256 `6a042ceb...`): **PASS**.
- **GitHub Actions PG17 CI (Run `51957341324`, `13m34s`):**
  - Fresh Baseline (`B40 + V41..V46`) + Hibernate validate + OpenAPI/Sequence parity (320 ops): **152/152 PASS**.
  - Upgrade `V40 → V46`: **152/152 PASS**.
  - Upgrade `V37 → V46` (`V1..V46`): **152/152 PASS**.
  - Upgrade `V36 / V35 / V34 → V46` + Single-Backend root build + Deployment scripts contract: **PASS**.

## 2. Remaining Decisions / Pending Gates (Honest Disposition)
1. **PR #138 vs PR #139 Merge Order:** Both PRs currently add `V46` off `main 590b8e4f`; whichever merges second must renumber its migration to `V47` and update `PostgresFleetTest` latest version assertion to `47`.
2. **`CAPACITY_SOURCE_REQUIRED` & `AREA_MAPPING_REQUIRED`:** Product Owner must approve official min/max occupancy for the 12 cabin types (confirming whether Capella uses demo cap 58 vs certified higher suite occupancy) and semantic mapping of legacy areas/POS/offerings to the 18 new zones.
3. **`LIVE_DB_ACCESS_REQUIRED`:** Run `READ_ONLY_FLEET_AUDIT.psql` against live `casms_be01a_demo` via an approved narrowly-scoped read-only SSM document (plus `pg_dump -Fc` backup & clone restore parity) before executing per-ship cutover online.
4. **`CLIENT_TEST_PENDING` (`ASSET_MOBILE_DECODER_PASS`):** Verify `EXT_texture_webp` GLB rendering & peak memory on physical Android/iOS devices before setting `passenger_safe = true`.
