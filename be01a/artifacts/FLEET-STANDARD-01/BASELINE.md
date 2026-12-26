# CASMS — FLEET-STANDARD-01 Baseline Freeze

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `590b8e4f07769dce1e07ef8f36422a30fbc92dfe` (post-PR #137 / Flyway V45)
- **Implementation Branch:** `feat/fleet-standard-01`
- **Additive Migration Added:** `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` (note: if PR #138 IAM-R02 merges as V46 first, renumber cleanly to V47 before merge; `B40` and `V1..V45` are 100% untouched).
- **Inputs Verified:** `CASMS_FLEET_STANDARD_01_INPUTS.zip` — `SHA256SUMS.txt` verified **12/12 PASS**.
  - `BHAYA_SOUL_CASMS_IMPORT_CANDIDATE.zip`: `35,647,329 B` (`34.0 MiB`), GLB SHA-256 `aa2c006beea821c9a660ef24d4154fc732ea5335f7101776e896917759fc2d3d`.
  - `CAPELLA_CRUISE_CASMS_IMPORT_CANDIDATE.zip`: `5,471,626 B` (`5.2 MiB`), GLB SHA-256 `6a042ceb9139cee441ef0493eb78af8995d90d8d36aeefe63c2334292e8fc852`.
- **Live AWS DB Access Status:** `LIVE_DB_ACCESS_REQUIRED` — existing read-only SSM workflows (`CASMS-VerifyCleanCoreOnline`, `Diagnose AWS Deployment`) do not expose arbitrary SQL execution (`READ_ONLY_FLEET_AUDIT.psql`). Per guardrail, no `AWS-RunShellScript` or IAM escalation was attempted, and no shared demo DB mutations were executed. Static `DATA-02 V43.2.1` manifest counts are recorded separately and never claimed as live DB state.
- **Scope Guardrails Preserved:** Zero FE/Mobile/POS changes, zero live DB writes/resets, zero binary ZIPs committed to Git.
