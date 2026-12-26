# CASMS — FLEET-STANDARD-01.1 Final Hardening Report

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/`
- **PR:** #139 (`feat/fleet-standard-01`)
- **Base `origin/main`:** `590b8e4f07769dce1e07ef8f36422a30fbc92dfe`
- **HTTP Operations:** **321**
- **Verified Code HEAD:** `dbd60dc434af516a96cd10df9835f27599b23651`
- **CI Status:** **PASS** (`BE01A Clean Core CI` Run `51965244804` — Fresh 153/153, V40 Upgrade 153/153, V37 Upgrade 153/153, V36/V35/V34 Upgrade, Single-Backend & Deployment Preflight all GREEN)

## 1. Summary of Completed Hardening (FS-R01 – FS-R08)

- **FS-R01 (Migration Conflict):** Verified `origin/main` is `V45` and PR #138 is `OPEN`; documented zero-overlap `V46 -> V47` renumbering policy in `MIGRATION_CONFLICT_RESOLUTION.md`.
- **FS-R02 (DB Guard Hardening):** Revoked direct DML on `ship_model_binding` from `casms_be01a_runtime`, introduced non-superuser `SECURITY DEFINER` function `casms_core.execute_authorized_ship_model_cutover(...)` owned by `casms_be01a_ddl`, and hardened `guard_ship()`, `guard_ship_area()`, `guard_ship_cabin()` to require `current_user = 'casms_be01a_ddl'` AND GUC flag.
- **FS-R03 (Explicit Standard Eligibility):** Added `ship_model_version.standard_eligibility`, `POST /api/ship-models/{id}/versions/{versionId}/standard-eligibility`, and `guard_model_version()` narrow allowlist. Blocked `STANDARD_DRAFT` and `LEGACY_RESTRICTED` provisioning (`409 MODEL_NOT_STANDARD_ELIGIBLE`).
- **FS-R04 (Occupancy Consistency):** Enforced non-null occupancy on `APPROVED` profiles (DB CHECK + API `422`) matching `cabin_type.min_occupancy`/`max_occupancy`; eliminated all silent fallback to `2`.
- **FS-R05 (Per-Cabin Compatibility):** Replaced model-wide allowance table with `ship_model_cabin_profile_allowed_type(profile_id, cabin_type_id, ...)`; prevented `PENDING_APPROVAL` type leakage; enforced per-cabin-position isolation.
- **FS-R06 (Historical Immutability):** Blocked edits/reactivation of `HISTORICAL` generation cabins/areas via API (`409 HISTORICAL_CABIN_IMMUTABLE`) and DB trigger (`23514 HISTORICAL_GENERATION_IMMUTABLE`).
- **FS-R07 (Cutover Dependency Completeness):** Added blockers for active POS placements, active offering placements, open offline sessions/sync states, and open supplier settlements; included profile revision sum & dependency counts in `planHash`.

## 2. Explicit Non-Fabricated Pending Items (PO / Client Decisions)

- `CAPACITY_SOURCE_REQUIRED`: Official occupancy per cabin type (12 types) requires Product Owner sign-off before live cutover.
- `AREA_MAPPING_REQUIRED`: Legacy-to-standard area/POS/offering remapping plan required before live ship cutover.
- `LIVE_DB_ACCESS_REQUIRED`: Live AWS demo DB was intentionally NOT mutated.
- `CLIENT_TEST_PENDING`: Mobile WebP texture QA on real devices.

## 3. Release Verdict

- `FLEET_STANDARD_HARDENING_READY_FOR_MERGE`: **PASS** (verified by CI Run `51965244804` on `dbd60dc434af516a96cd10df9835f27599b23651`; PR #139 ready for review/merge; merge ordering with PR #138 documented in `MIGRATION_CONFLICT_RESOLUTION.md`)
