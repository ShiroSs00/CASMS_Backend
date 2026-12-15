# CLEAN-01 Source Audit — IAM, RBAC & Account Lifecycle

- **Baseline Main SHA:** `9fb8c064d5218866864bc0a1f463ede441ac238e`
- **Branch:** `clean/01-iam-rbac`
- **Backend Scope:** `be01a/` only (Zero FE/Mobile/Legacy/Workflow deployment changes)
- **Measured Runtime Operations:** `205` (`202` baseline + `3` new IAM Admin operations)

## Audited Files
- `AccountService.java`, `AccountDirectory.java`, `CoreApi.java`, `RbacAdminApi.java`
- `CoreSecurity.java`, `CoreTokens.java`, `HumanRole.java`, `IamPolicy.java`
- `UserMapping.java`, `UserInviteMapping.java`, `SupplierAccountMapping.java`
- `V1__core_iam.sql`, `V3__supplier_catalog_guards.sql`, `V5__fleet_models_and_assignment.sql`, `V10__be04_cabins_templates_cruises.sql`, `V19__rbac_r1_nine_roles_and_assignments.sql`, `V20__be06_trip_ops_qr_pos_usage_offline_actual_itinerary.sql`
- `PostgresIamTest.java`, `PostgresRbacRealignmentTest.java`, `PostgresFleetTest.java`

## Confirmed Findings & Resolutions
1. **CHK-P2-03 (`CLEAN01-GAP-01`, `CLEAN01-GAP-02`):** Admin account directory (`GET /api/admin/users`) and lifecycle toggles (`POST /api/admin/users/{id}/disable`, `POST /api/admin/users/{id}/enable`) were missing. Implemented in `RbacAdminApi` and `AccountService` with strict DTO isolation (no `password_hash`, `token_hash`, `auth_version`, or business data).
2. **Operational Continuity Gap (`CLEAN01-GAP-03`, `CLEAN01-GAP-07`):** `AccountService.changeRole()` previously auto-revoked `cruise_manager` assignments even on non-terminal cruises (`DRAFT`, `PENDING_APPROVAL`, `APPROVED`, `IN_PROGRESS`), risking orphaned active cruises. Replaced with `collectOperationalBlockers()` returning structured HTTP `409 Conflict` (`code: "OPERATIONAL_BLOCKER"`, `blockers[]`) plus PostgreSQL trigger enforcement in `V22`.
3. **Last Active ADMIN Safety (`CLEAN01-GAP-04`):** Neither `AccountService` nor SQL prevented disabling or demoting the last `ACTIVE` `ADMIN`. Added both Java guard (`409 LAST_ACTIVE_ADMIN`) and PostgreSQL `BEFORE UPDATE OR DELETE` trigger (`guard_app_user_lifecycle_safety`) serialized via `V1` `identity_write_lock`.
4. **Concurrency Gap on `cruise_manager` (`CLEAN01-GAP-05`):** Unlike `app_user` (`V1`) and `ship_manager_assignment` (`V5`), `casms_core.cruise_manager` lacked `serialize_identity_writes()`, allowing a race between `disable()` and `assignManager()`. Fixed in `V22` by attaching `serialize_cruise_manager_write`.
5. **Hard-Delete & Offline Session Revocation (`CLEAN01-GAP-06`, `CLEAN01-GAP-08`):** Added SQL guard forbidding `DELETE FROM casms_core.app_user` and revoked `ACTIVE` `casms_core.offline_session` rows on `disableUser()`.
6. **Session Invalidation Verification (`CLEAN01-GAP-09`):** Verified `V1` triggers (`bump_account_version`, `invalidate_binding_sessions`, `invalidate_supplier_sessions`) + `CoreTokens.authenticate()` + `AccountDirectory.permitsLogin()` correctly invalidate prior JWTs across all 6 required scenarios (disable, re-enable, role change, supplier rebind, password reset, supplier status change).
