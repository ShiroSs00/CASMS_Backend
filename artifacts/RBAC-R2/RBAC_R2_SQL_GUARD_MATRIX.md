# RBAC-R2 SQL Guard Matrix (`V25`)

| SQL Function / Constraint | Table(s) | Previous Authority (V1–V24) | RBAC-R2 Authority (V25) |
|---|---|---|---|
| `has_fleet_capability()` | `ship_model`, `ship_model_version`, `ship`, `ship_area`, `ship_manager_assignment` | All 6 actions -> `OPERATIONS_MANAGER` | `FLEET_MODEL_* -> ADMIN`; `SHIP_PROVISION`/`SHIP_MANAGER_ASSIGN -> SHIP_MANAGER`; `SHIP_MANAGER_REASSIGN`/`SHIP_DECOMMISSION -> OPERATIONS_MANAGER` |
| `guard_manager_assignment()` | `ship_manager_assignment` | OPS assigns any `SHIP_MANAGER` | Initial `INSERT`: `SHIP_MANAGER` self-only (`assigned_by = manager_user_id`); `REASSIGN`/`CLOSE`: `OPERATIONS_MANAGER` |
| `guard_contract()` | `supplier_contract` | ASM creates/submits; OPS approves/terminates | ASM creates/submits; `FINANCE_OFFICER` approves/terminates |
| `guard_rate()` | `contract_offering` | SUPPLIER proposes; ASM approves/rejects/retires | SUPPLIER proposes; `FINANCE_OFFICER` approves/rejects/retires |
| `guard_team()` + `supplier_team_approval_actor_check` | `supplier_team` | SUPPLIER/ASM proposes; OPS approves/retires | SUPPLIER/ASM proposes; `ACTIVITY_SERVICE_MANAGER` approves/retires (SUPPLIER strictly blocked) |
| `guard_cruise_role_assignment()` | `cruise_manager` | OPS assigns ASM & STAFF_MANAGER | Active `CRUISE_MANAGER` owner assigns/revokes ASM; OPS hands off `CRUISE_MANAGER` & assigns `STAFF_MANAGER` |
| Preserved Guards | `app_user`, `cruise_team`, `cruise_offering`, `supplier_team` | `V22` Admin/IAM safety, `V23` committed cruise blockers, `V24` deferred supersession | 100% preserved untouched |
