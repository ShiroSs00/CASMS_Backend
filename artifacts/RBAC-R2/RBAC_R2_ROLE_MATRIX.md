# RBAC-R2 Canonical 9-Role Responsibility Matrix

| Role | Primary Domain Authority (RBAC-R2) | Explicit Prohibitions |
|---|---|---|
| `ADMIN` | IAM account lifecycle (`GET/POST/PUT /api/admin/users/*`), Technical Ship Model & Version Import (`POST /api/ship-models*`) | Cannot bypass business approval, provision/edit operational ships, approve cruises, contracts, rates, or settlements |
| `SHIP_MANAGER` | Read ACTIVE ship model catalog (`R2-F03`), Self-provision ships (`POST /api/ships` auto-assigns self), Manage assigned ships/areas/cabins/POS | Cannot edit/import technical models, assign another manager on ship create, or access other managers' ships |
| `CRUISE_MANAGER` | Create/plan own cruises (auto-assigned owner), Assign/reassign `ACTIVITY_SERVICE_MANAGER` on own cruises (`R2-F05`), Query ASM candidates (`GET /api/assignments/candidates?role=ACTIVITY_SERVICE_MANAGER`) | Cannot assign `STAFF_MANAGER`, approve own cruise, or touch other Cruise Managers' cruises |
| `ACTIVITY_SERVICE_MANAGER` | Supplier profile/capability management, Create & submit supplier contracts, Approve/retire crew packages (`SHIP_CREW`/`HOUSEKEEPING_CREW`), Manage ship-included activities & placements | Cannot approve/terminate contracts or approve/reject/retire commercial rates |
| `FINANCE_OFFICER` | Approve/terminate supplier contracts (`R2-F07`), Approve/reject/retire commercial rates (`R2-F08`), Cost verification, Supplier settlement, Financial reporting | Cannot create bookings, approve cruises, or mutate ship/model data |
| `OPERATIONS_MANAGER` | Cruise approval/rejection, Sale control, Cruise start/complete, Assign `STAFF_MANAGER`, Handoff `CRUISE_MANAGER`/`SHIP_MANAGER`, Ship decommission, Query CM/SM/STAFF candidates | No longer creates/imports models, provisions ships, assigns ASM, approves contracts/rates/crew packages |
| `STAFF_MANAGER` | Trip execution on assigned cruises (check-in, QR, attendance, offline sync, actual stop events) | Cannot access unassigned cruises or financial reconciliations |
| `SUPPLIER` | Own-tenant offerings, products, menus, commercial rate proposals, crew package proposals, own dashboard/analytics | Cannot self-approve contracts, rates, or crew packages; strict tenant isolation |
| `PASSENGER` | Public cruise catalog, quote, own bookings, payments, entitlements | Denied all internal admin, catalog, operational, and financial APIs |
