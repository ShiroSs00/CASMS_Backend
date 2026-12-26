# FLEET-STANDARD-01.1 — Source Audit & Hardening Findings

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/`
- **Branch / PR:** `feat/fleet-standard-01` (PR #139)
- **Baseline `origin/main`:** `590b8e4f07769dce1e07ef8f36422a30fbc92dfe` (Flyway `B40 + V41..V45`)
- **Open Sibling PR:** PR #138 (`fix/iam-r02-passenger-self-service-activation`, HEAD `3173607f`, Flyway `V46__iam_r02_passenger_activation_and_recovery_tokens.sql`)

## 1. Audited Files & Remediated Defects

| Requirement | Audited File(s) | Finding Before Hardening | Hardening Applied |
|---|---|---|---|
| **FS-R01** | `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql`, `origin/main`, PR #138 | Both PR #138 (IAM-R02) and PR #139 (FLEET-STANDARD-01) claimed Flyway `V46`. | Verified `origin/main` is still at `V45` and PR #138 is `OPEN`. Kept PR #139 on `V46` while unmerged (zero auto-merge of PR #138) and documented exact deterministic `V46 -> V47` renumbering + upgrade gate in `MIGRATION_CONFLICT_RESOLUTION.md`. |
| **FS-R02** | `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql`, `FleetShips.java` | (1) `casms_be01a_runtime` had direct `INSERT, UPDATE` on `ship_model_binding`. (2) `guard_ship()`, `guard_ship_area()`, `guard_ship_cabin()` trusted session GUC `casms.authorized_ship_model_cutover = 'true'`, which `casms_be01a_runtime` could forge via `SET LOCAL`. | Revoked direct `INSERT/UPDATE/DELETE` on `ship_model_binding` from `casms_be01a_runtime` (`SELECT`-only). Created `casms_core.execute_authorized_ship_model_cutover(...)` (`SECURITY DEFINER`, owned by non-superuser `casms_be01a_ddl`). Hardened `guard_ship()`, `guard_ship_area()`, `guard_ship_cabin()` to require **both** `current_user = 'casms_be01a_ddl'` AND GUC flag. |
| **FS-R03** | `V46`, `FleetSchemaMappings.java`, `FleetApi.java`, `FleetModels.java`, `FleetShips.java` | Standard model eligibility was inferred solely from `profileCount > 0`. A newly imported standard model with 0 profiles bypassed standardization, and legacy models could not be explicitly restricted from new provisioning. | Added `ship_model_version.standard_eligibility` (`STANDARD_DRAFT`, `STANDARD_APPROVED`, `LEGACY_RESTRICTED`, `LEGACY_ALLOWED` default for existing rows) + `POST /api/ship-models/{id}/versions/{versionId}/standard-eligibility` + updated `guard_model_version()` to allow governed transitions without touching structural columns. Blocked `STANDARD_DRAFT` and `LEGACY_RESTRICTED` with `409 MODEL_NOT_STANDARD_ELIGIBLE`. |
| **FS-R04** | `V46`, `FleetModels.java`, `FleetShips.java` | `approved_min_occupancy` / `approved_max_occupancy` could be `NULL` on `APPROVED` profiles and silently fell back to `cabin_type.max_occupancy` or `2`. | Added DB CHECK `ship_model_cabin_profile_approved_occ_check` requiring non-null min/max when `APPROVED`. Enforced exact parity with `cabin_type.min_occupancy`/`max_occupancy` in `FleetModels.upsertCabinProfiles()` (`422 OCCUPANCY_REQUIRED_FOR_APPROVAL`, `422 OCCUPANCY_MISMATCH_WITH_CABIN_TYPE`) and inside `execute_authorized_ship_model_cutover()`. Removed all silent fallback to `2`. |
| **FS-R05** | `V46`, `FleetSchemaMappings.java`, `FleetDtos.java`, `FleetModels.java`, `CruisePlanningService.java` | `ship_model_cabin_type_allowance` was model-wide (`model_version_id, cabin_type_id`), allowing any type approved on Cabin A to be assigned to Cabin B; `upsertCabinProfiles` also auto-populated allowance even for `PENDING_APPROVAL` profiles. | Replaced with `ship_model_cabin_profile_allowed_type(profile_id, cabin_type_id, approved, ...)`. Synced strictly per `profile_id` ONLY when `approval_status = 'APPROVED'`. Updated `GET /api/cabin-types?modelVersionId=` to include only `APPROVED` profiles and per-profile approved alternatives, and enforced per-cabin isolation in `validateStandardModelCabinAssignment()`. |
| **FS-R06** | `V46`, `CruisePlanningService.java` | `PATCH /api/ships/{id}/cabins/{cabinId}` and direct SQL `UPDATE` could attempt to edit or reactivate `HISTORICAL` generation cabins/areas after cutover. | Blocked editing/reactivating `HISTORICAL` cabins in `CruisePlanningService.updateShipCabin()` (`409 HISTORICAL_CABIN_IMMUTABLE`) and enforced DB trigger `HISTORICAL_GENERATION_IMMUTABLE` (`23514`) on `ship_cabin` and `ship_area`. |
| **FS-R07** | `V46`, `FleetShips.java` | Cutover dry-run/apply only checked cruises and maintenance blocks; `planHash` did not cover profile revisions or full dependency counts. | Expanded `evaluateCutover()` and `execute_authorized_ship_model_cutover()` to block on: `COMMITTED_CRUISE_BLOCKER`, `DRAFT_REPLAN_REQUIRED`, `ACTIVE_MAINTENANCE_BLOCKER`, `ACTIVE_POS_PLACEMENT_BLOCKER`, `ACTIVE_OFFERING_PLACEMENT_BLOCKER`, `OFFLINE_SYNC_OR_SESSION_BLOCKER`, `OPEN_SETTLEMENT_BLOCKER`, `MODEL_NOT_STANDARD_ELIGIBLE`. Included profile revision sum & dependency counts in `planHash`. |

## 2. Guardrails Preserved

- Zero changes to `B40` or `V1..V45` migrations.
- Zero changes to FE (`CASMS_WebAdmin`, `CASMS_WebBooking`), Mobile, or POS clients.
- Zero changes to AWS / EC2 / live shared database.
- Zero superuser `SECURITY DEFINER` functions (`casms_be01a_ddl` is non-superuser owner of `casms_core`).
