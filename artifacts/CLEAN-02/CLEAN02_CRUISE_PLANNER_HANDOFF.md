# CLEAN-02 Cruise Planner Handoff (Ready for CLEAN-03/04/05)

- **Runtime API Total:** `205` (`CLEAN02_OPENAPI.json`)
- **CRUISE_MANAGER Source Discovery Flow:**
  1. `GET /api/suppliers` -> list active suppliers (`id`, `code`, `name`, `kind`, `status`).
  2. `GET /api/suppliers/{id}` -> includes `capabilities[]` (no contact PII).
  3. `GET /api/suppliers/{id}/offerings` -> includes `id`, `code`, `name`, `kind`, `location_type`, `capacity`, `duration_minutes`, `requires_reservation`, `status`.
  4. `GET /api/suppliers/{id}/contracts?useFrom=YYYY-MM-DD&useTo=YYYY-MM-DD&planningEligibleOnly=true` -> planning-eligible contracts + `planning_blocker_reason`.
  5. `GET /api/suppliers/{id}/contracts/{contractId}/rates?useFrom=...&useTo=...&planningEligibleOnly=true` -> planning-eligible approved rates (`price_vnd`, `commission_rate`, `effective_from`, `effective_to`).
  6. `GET /api/suppliers/{id}/teams?useFrom=...&useTo=...&planningEligibleOnly=true` -> planning-eligible crew packages (`id`, `team_type`, `headcount`, `price_per_day_vnd`, `version`, `contract_id`).
- **Out of Scope (Deferred to CLEAN-05):** `PATCH` cruise edit / `DELETE` draft resource endpoints were intentionally NOT implemented in CLEAN-02.
