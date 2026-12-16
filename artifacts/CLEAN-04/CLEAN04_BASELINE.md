# CASMS CLEAN-04 — Baseline & Scope Lock

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `256a230ae868dd1d86438cf1ba80a67532923623` (P03.1 merged PR #103)
- **Working Branch:** `clean/04-activity-service-residual`
- **Prior Baseline (P03.1):**
  - Migrations: `V1–V28` (`V28` checksum `30138144`, preserved unmodified)
  - Base tables: `86`
  - Runtime HTTP operations: `239`
  - Tests: `85/85` Fresh & Upgrade PASS
  - HumanRoles: `9`
- **CLEAN-04 Target Delta:**
  - Migration added: `V29__clean04_placement_lifecycle_and_shore_confirmation.sql`
  - Base tables: `87` (+1 `casms_core.shore_trip_confirmation`, plus `status` + `revision` on `casms_core.offering_placement`)
  - Runtime HTTP operations: `246` (+7 CLEAN-04 endpoints; `246/246` OpenAPI & sequence diagram parity)
  - Tests: `90/90` Fresh `V1–V29` & Upgrade `V28 → V29` PASS
- **Scope Lock:** Backend `be01a/` + CI + `artifacts/CLEAN-04/` ONLY; zero FE/Mobile/Production changes; `P04-DEP-01` remains `DEFERRED_TO_P04`; stops after CLEAN-04.
