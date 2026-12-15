# CLEAN-02 Crew Rental Package Contract

- **Tables:** `casms_core.supplier_team` (catalog) -> `casms_core.cruise_team` (immutable cruise snapshot).
- **Team Types:** `SHIP_CREW`, `HOUSEKEEPING_CREW` (strictly 2; no individual employee roster).
- **Dynamic Cost Formula (`CruisePlanningService.assignTeam`):**
  - `billableDays = max(1, DAYS.between(depDateVN, retDateVN) + 1)`
  - `totalCostVnd = Math.multiplyExact(dayRateVnd, billableDays)` (derived `MANAGEMENT` cost line `SHIP_CREW_RENTAL` / `HOUSEKEEPING_RENTAL`, `0` commission).
- **Version Immutability:** Approving successor version `v(n+1)` retires `v(n)` in `supplier_team` while `cruise_team` on existing cruises preserves `supplier_team_id = v(n)`, `headcount_info`, `day_rate_vnd`, `billable_days`, and `total_cost_vnd` unchanged.
