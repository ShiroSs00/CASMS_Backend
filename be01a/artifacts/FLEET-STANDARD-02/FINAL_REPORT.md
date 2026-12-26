# CASMS — FLEET-STANDARD-02 Final Report

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/`
- **Merged `main` Baseline (Post-PR #138 V46 & PR #139 V47):** `b33480cf0d38db0940c7d13263208e24cee5fb92`
- **FS02 Rehearsal Branch / PR:** `feat/fleet-standard-02-cutover-rehearsal` (PR #140, verified code HEAD `5fb8a51df029fb4fd5994a619b10cb5697bdd68a`)
- **Schema:** Flyway `B40 + V41..V47` (`107` tables, `197/197` ACL objects, `0` superuser `SECURITY DEFINER`, `321` HTTP operations)
- **PR #140 CI Status:** **PASS** (`BE01A Clean Core CI` Run `51978836692`, `16m33s`, **161/161 PASS**, PG17 `verify-clean-core-db.sh` 197/197 ACL PASS)

## 1. Executive Summary

- **PR #139 Merged:** Verified CI Run `51976028327` GREEN (15m37s) and merged PR #139 (`V47`) into `main` at `b33480cf`.
- **FS02-A & FS02-B (Canonical Models & Occupancy Policy):** Prepared unmodified `BHAYA_SOUL` (4/7/20, total capacity **40**) and `CAPELLA_CRUISE` (6/11/29 — strictly 29 cabins, zero fabricated 30th cabin; total capacity **63** with `CP_HFM` max 5 & `CP_SFM` max 4) with all 5 official reference URLs and explicit discrepancy notes (Sky Family Suite 4 vs 5, Capella 29 vs 30, CASMS reference demo policy vs official maritime registry).
- **FS02-C (Live AWS Read-Only Audit & Backup Check):** Executed `Verify Clean Core Online` (Run `51976945603`, SSM `eae11190-3f49-40f6-bee4-5afa570019fa`). `PUBLIC_API_GO = PASS` (`https://fcraft.io.vn` healthy, zero 502/503). Discovered real live finding: EC2 `.env` has `COREIAM_SEPAY_ENABLED=true`, which caused `provision-clean-core.sh --mode=verify` to abort before `verify-clean-core-db.sh` — fixed cleanly in `scripts/provision-clean-core.sh` for read-only `verify`/`preflight` modes while preserving fail-closed on `init`/`resume`. Documented exact least-privilege `pg_dump -Fc` pre-V47 backup command for AWS Owner (`LIVE_BACKUP_PENDING_AWS_OPERATOR`).
- **FS02-D (8-Ship & 272-Object Mapping):** Generated exact object-level mappings from DATA-02 V43.2.1 (`EIGHT_SHIP_CUTOVER_MATRIX.csv` for `OCV-01..OCV-08` and `AREA_POS_OFFERING_MAPPING.csv` covering all **272 objects**: 64 `ship_area` + 32 active `pos_placement` + 176 active onboard `offering_placement`). Honestly classified all 8 ships (0/8 immediately eligible without clearing real cruise, POS/offering, and offline sync blockers; `OCV-04` and `OCV-05` are closest to eligible).
- **FS02-E (Full 13-Step PG17 Rehearsal):** Implemented & executed `PostgresFleetStandard02CutoverRehearsalTest` on real PostgreSQL 17 verifying Bhaya 40 / Capella 63, strict standard catalog lock, honest blockers, eligible cutover, 100% historical parity, new ship auto-materialization, invalid cabin type rejection, legacy model blocking, and atomic rollback.
- **FS02-F (Online Release Runbook):** Prepared `ONLINE_RELEASE_RUNBOOK.md` and preserved `CASMS_DATA02_V43_2_1_FINAL.dump` as active reset baseline until post-cutover `DATA-03 V47` acceptance.

## 2. Gate Verdict

- **Technical Rehearsal & Mapping Gate:** **PASS** (CI Run `51978836692`, 161/161 PASS, 272-object exact DATA-02 mapping complete).
- **`FLEET_DATA_CUTOVER_READY`:** `PENDING_PO_AND_LIVE_BACKUP` — intentionally stopped before any online deployment, cutover, demo reset, or DATA-03 transition pending:
  1. PO sign-off on Bhaya=40 / Capella=63 demo occupancy policy (`CABIN_TYPE_SOURCE_MATRIX.csv`) and 8-ship target capacities (`EIGHT_SHIP_CUTOVER_MATRIX.csv`).
  2. PO sign-off on `SHOP` / `BAR` / `STUDIO` / `SUN` area remappings (`AREA_POS_OFFERING_MAPPING.csv`).
  3. AWS Owner one-time live pre-V47 `pg_dump -Fc` backup + `READ_ONLY_FLEET_AUDIT.psql` (`LIVE_BACKUP_EVIDENCE.md`).
