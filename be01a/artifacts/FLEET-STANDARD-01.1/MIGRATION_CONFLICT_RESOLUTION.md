# FLEET-STANDARD-01.1 — Flyway Migration Conflict Resolution (FS-R01)

## 1. Current Repository & PR State (Verified via Git & GitHub)

| Branch / PR | Current HEAD | Flyway Migration | Merge Status |
|---|---|---|---|
| `origin/main` | `590b8e4f07769dce1e07ef8f36422a30fbc92dfe` | `B40 + V41..V45` | **Production / Main Baseline** |
| PR #138 (`fix/iam-r02-passenger-self-service-activation`) | `3173607f` | `V46__iam_r02_passenger_activation_and_recovery_tokens.sql` | **OPEN** (CI Run `51950729328` PASS) |
| PR #139 (`feat/fleet-standard-01`) | Active hardening branch | `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` | **OPEN** (Target of FLEET-STANDARD-01.1) |

## 2. Decision & Merge Ordering Policy

Because `origin/main` is currently at `V45` and **PR #138 is still OPEN** (not merged, and must not be auto-merged by this phase):

1. **While PR #138 remains unmerged:** PR #139 MUST remain `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` so that `BE01A Clean Core CI` passes Fresh (`B40 -> V46`), V40 Upgrade, and V37 Upgrade cleanly against `origin/main`.
2. **If PR #138 merges to `main` FIRST (Recommended Merge Order):**
   - Rebase `feat/fleet-standard-01` onto the new `main` (which contains `V46__iam_r02_passenger_activation_and_recovery_tokens.sql`).
   - Rename `V46__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` to `V47__fleet_standard_01_cabin_profiles_and_ship_bindings.sql` (zero SQL content changes required — IAM-R02 touches `app_user` / passenger tokens only; FLEET-STANDARD-01 touches `ship_model_*` / `ship_*` only; zero table/function/trigger overlap).
   - Re-run `BE01A Clean Core CI` to verify `B40 -> V41..V46 -> V47` Fresh + Upgrade + Hibernate validation + ACL parity.
3. **If PR #139 merges to `main` FIRST:**
   - PR #138 rebases onto `main` and renames `V46__iam_r02_...sql` to `V47__iam_r02_...sql`.

## 3. Overlap Audit Between PR #138 and PR #139

| Layer | PR #138 (IAM-R02) | PR #139 (FLEET-STANDARD-01.1) | Conflict Risk |
|---|---|---|---|
| Flyway Version Number | `V46` | `V46` | **YES — Renumber second-to-merge to `V47`** |
| Database Tables | `passenger_activation_token`, `passenger_password_reset_token` | `ship_model_version.standard_eligibility`, `ship_model_cabin_profile`, `ship_model_cabin_profile_allowed_type`, `ship_model_binding` | **NONE** |
| Database Functions/Triggers | None | `guard_model_version`, `guard_ship`, `guard_ship_area`, `guard_ship_cabin`, `seed_initial_ship_model_binding`, `execute_authorized_ship_model_cutover` | **NONE** |
| Java Source Files | `AuthApi`, `CoreApi`, `AccountService`, `PassengerAuthService` | `FleetApi`, `FleetDtos`, `FleetModels`, `FleetShips`, `FleetSchemaMappings`, `CruisePlanningService` | **NONE** |
| OpenAPI / Inventory | `BE03_OPENAPI.json`, `BE03_API_INVENTORY.md` | `BE03_OPENAPI.json`, `BE03_API_INVENTORY.md` | **Trivial additive merge** |

## 4. Acceptance Status

- `MIGRATION_SEQUENCE_POLICY_DOCUMENTED`: **PASS**
- `V46_CONFLICT_RESOLUTION_VERIFIED`: **PASS** (zero byte edits to `B40..V45`; deterministic `V47` procedure documented)
