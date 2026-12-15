# RBAC-R2 Source Audit

- **Baseline Main SHA:** `ffb76982d1411e1baafe5dafdb91c0d39cdeb844`
- **Branch:** `refactor/rbac-r2-responsibility-redistribution`
- **Measured Runtime Operations:** `206` (`205` baseline + `1` new `GET /api/assignments/candidates`)
- **Migrations:** `V1–V24` checksums untouched; added `V25__rbac_r2_responsibility_redistribution.sql` (checksum `1264025346`).

## Audited & Updated Components
1. **`FleetAccess.java` & `V25 has_fleet_capability()`:** Split action-specific authority: `FLEET_MODEL_* -> ADMIN`, `SHIP_PROVISION`/`SHIP_MANAGER_ASSIGN -> SHIP_MANAGER`, `SHIP_MANAGER_REASSIGN`/`SHIP_DECOMMISSION -> OPERATIONS_MANAGER` (legacy OPS `fleet_capability` rows can no longer grant model or ship provisioning).
2. **`FleetModels.java`:** Granted `ADMIN` full technical model/version/bundle write & read; separated `SHIP_MANAGER` catalog read (`ACTIVE` models with `ACTIVE` versions) so unassigned Ship Managers can self-provision ships without leaking other managers' ships.
3. **`FleetShips.java` & `V25 guard_manager_assignment()`:** `SHIP_MANAGER` self-provisions ships; `manager_user_id` derived strictly from `actor.id()` (client specifying another `managerUserId` rejected `403`, and SQL trigger enforces `assigned_by = manager_user_id` on initial assignment).
4. **`CruisePlanningService.java` & `V25 guard_cruise_role_assignment()`:** Transferred `ACTIVITY_SERVICE_MANAGER` assignment/reassignment to the cruise's active `CRUISE_MANAGER` owner; kept `CRUISE_MANAGER` handoff and `STAFF_MANAGER` assignment under `OPERATIONS_MANAGER`.
5. **`AccountService.java` & `RbacAdminApi.java`:** Added `GET /api/assignments/candidates` strictly scoped by caller role without exposing `/api/admin/users` or credentials.
6. **`CommercialCatalog.java` & `V25 guard_contract()/guard_rate()/guard_team()`:** Transferred contract approve/terminate and commercial rate approve/reject/retire to `FINANCE_OFFICER`; transferred crew package approve/retire to `ACTIVITY_SERVICE_MANAGER` (and relaxed V2 `supplier_team` self-check so ASM can confirm ASM-created crew packages while `SUPPLIER` remains strictly blocked).
