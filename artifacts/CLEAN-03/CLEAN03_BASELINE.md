# CLEAN-03 Baseline

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base Branch:** `main`
- **Base SHA:** `9d2cbd76a571e6ad65e8d55d0496c5919b78871d` (PR #100 — RBAC-R2)
- **Feature Branch:** `clean/03-fleet-dynamic-capacity`
- **Module:** `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Pre-CLEAN-03 Baseline:**
  - Flyway migrations: `V1–V25` (25 applied; checksums untouched)
  - Base tables (`casms_core`): `83`
  - Runtime HTTP operations: `206`
  - Regression tests: `75/75 PASS`
  - Canonical `HumanRole`: `9`
- **Post-CLEAN-03 Verified State:**
  - Flyway migrations: `V1–V26` (`V26__clean03_fleet_3d_maintenance_and_capacity.sql`, checksum `-277000203`)
  - Base tables (`casms_core`): `85` (+`ship_model_cabin`, +`fleet_maintenance_block`)
  - Runtime HTTP operations: `219` (+13 CLEAN-03 operations; `219/219` OpenAPI & sequence parity)
  - Regression + Acceptance tests: `79/79 PASS` (Fresh `V1–V26` & Upgrade `V25 → V26`)
  - `FRONTEND_CHANGED=FALSE`, `MOBILE_CHANGED=FALSE`, `AWS_AUTO_DEPLOY_TRIGGERED=FALSE`, `PRODUCTION_DATABASE_MUTATED=FALSE`
