# FLEET-STANDARD-02 — Clone Cutover Rehearsal Report (FS02-E)

## 1. Rehearsal Scope & Test Harness

Executed on real **PostgreSQL 17.12** via `PostgresFleetStandard02CutoverRehearsalTest` + `scripts/verify-clean-core-db.sh --mode=update --require-version=47 LOCAL` inside `BE01A Clean Core CI` (and verified locally against both unmodified 3D candidate ZIPs via `ShipModelCandidateZipImporterTest`):

| Step | FS02-E Requirement | Execution Result |
|---:|---|---|
| 1 | Apply Flyway to `V47` (`B40 + V41..V47`) | **PASS** (Fresh + Upgrade from V46 IAM-R02, V45, V40, V37, V36, V35, V34) |
| 2 | Verify `107` base tables & `197/197` exact ACL parity (`0` superuser `SECURITY DEFINER`) | **PASS** (`scripts/verify-clean-core-db.sh --require-version=47 LOCAL`) |
| 3 | Import `BHAYA_SOUL` (4/7/20) & `CAPELLA_CRUISE` (6/11/29 — strictly 29 cabins) | **PASS** |
| 4 | Create 12 canonical cabin types (Bhaya total = 40; Capella total = 63 with `CP_HFM` max 5 & `CP_SFM` max 4) | **PASS** |
| 5 | Upsert & approve all 49 cabin profiles (`20 + 29`) & verify all 18 areas (`7 + 11`) | **PASS** |
| 6 | Promote both models to `STANDARD_APPROVED` | **PASS** |
| 7 | Enable `strict_standard_provisioning = true` for `BHAYA_SOUL` & `CAPELLA_CRUISE` only | **PASS** |
| 8 | Dry-run multi-ship fleet & record real blockers (zero fake cruise deletion/mutation) | **PASS** (`COMMITTED_CRUISE_BLOCKER`, `DRAFT_REPLAN_REQUIRED`, `ACTIVE_POS_PLACEMENT_BLOCKER`, `OFFLINE_SYNC_OR_SESSION_BLOCKER`) |
| 9 | Execute controlled cutover on genuinely eligible ship | **PASS** (`200`, 20 cabins + 7 areas materialized, old binding `HISTORICAL`) |
| 10 | Provision new `BHAYA_SOUL` (cap 40) & `CAPELLA_CRUISE` (cap 63; cap 64 blocked `409`) | **PASS** (20/7 and 29/11 auto-materialized) |
| 11 | Reject mismatched cabin type assignment | **PASS** (`422 CABIN_TYPE_MODEL_MISMATCH`) |
| 12 | Reject legacy model provisioning under strict catalog lock | **PASS** (`409 STANDARD_CATALOG_MODEL_REQUIRED`) |
| 13 | Verify atomic rollback on blocked cutover & 100% historical parity | **PASS** (zero partial mutation; completed cruise + CLOSED sync preserved) |

## 2. CI Verification Status

- **Status:** **PASS** (`BE01A Clean Core CI` Run `51978836692`, Job `160710373004`, `16m33s`, verified HEAD `5fb8a51df029fb4fd5994a619b10cb5697bdd68a` on PR #140)
- **Full Regression Count:** **161/161 PASS** (Fresh V47, V40 Upgrade, V37 Upgrade) + Official PG17 `verify-clean-core-db.sh --require-version={45,46,47} LOCAL` (197/197 ACL parity on V47) + V46/V45/V36/V35/V34 upgrades + Single-Backend JAR + Deployment Scripts all GREEN.
