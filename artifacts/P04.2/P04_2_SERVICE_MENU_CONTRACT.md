# CASMS P04.2 — Service Menu Contract

- **Scope:** Returned inside `PersonalTripDetailView.menus` ONLY for offerings where the passenger holds an entitlement.
- **Provenance (`menuProvenance`):** Explicitly labeled `CURRENT_INFORMATIONAL` because `supplier_menu` is referenced via `cruise_offering.menu_id` and displays currently enabled menu items (`enabled = true`).
- **Sanitization:** Exposes ONLY `menuItemId`, `displayName`, `portionDescription`, `sortOrder`, `enabled`. Strictly omits `unit_cost_vnd`, supplier cost, margin, and internal notes.
