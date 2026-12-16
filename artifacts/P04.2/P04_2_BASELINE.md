# CASMS P04.2 — Verified Baseline & Release Metrics

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Base `main` SHA:** `5e849125a281b87d2e6e2ab014dae8d9e74885ff` (P04.1 PR #108)
- **Working Branch:** `feature/p04-2-passenger-workspace-ship-map`
- **Human Roles:** 9 canonical roles preserved (`ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER`)
- **Flyway Migrations:** `V1–V34` (`V1–V33` checksums 100% preserved)
  - `V32` (`p04 public benefit snapshots`): `1432703572` (`success=t`)
  - `V33` (`p04 1 passenger identity provisioning and recovery`): `-1599020085` (`success=t`)
  - `V34` (`p04 2 passenger workspace and identity hardening`): `-778497501` (`success=t`)
- **Base Tables (`casms_core`):** `92`
- **Runtime HTTP Operations:** `281` (`+5` from P04.1 `276`, `281/281` OpenAPI & sequence diagram parity verified)
- **Regression Verification (PostgreSQL 17.12 disposable):**
  - Fresh `V1–V34`: `106/106 PASS` (`artifacts/P04.2/P04_2_FRESH_TEST.log`)
  - Upgrade `V33 (5e849125) -> V34 HEAD`: `106/106 PASS` (`artifacts/P04.2/P04_2_UPGRADE_TEST.log`)
  - Executable JAR (`casms-be01a-0.0.1-SNAPSHOT.jar`): `BUILD SUCCESS`
- **AWS CodeCommit Sync (`sync-codecommit.yml`):** Untouched (`workflow_dispatch` manual-only, `0` auto triggers).
