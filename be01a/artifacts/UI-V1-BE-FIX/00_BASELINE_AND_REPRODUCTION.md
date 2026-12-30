# BE-00 — Baseline & Reproduction Evidence (UI V1 BE First)

## 1. Repository Baseline
- **Backend Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`, schema `casms_core`)
- **Initial `origin/main` SHA:** `39b31238c9db419ee22a6275d82a7104a0156f3b` (PR #159 merged)
- **Working Branch:** `fix/ui-v1-be-business-hardening`
- **Latest Flyway Migration Before This PR:** `V49__shore_confirmation_partial_unique.sql` (`997331537`, 107 base tables, 197 ACL objects)
- **New Additive Migration:** `V50__direct_rate_activation_and_edit_guards.sql` (`477277486`, 107 base tables, 197 ACL objects)
- **Frontend Audit Reference SHA (Read-Only):** `7bc4c6918d9fdd5cd30dccd1d2e86e2212357850` (untouched)

## 2. Error Matrix & Reproduction Summary

| ID | Priority | Scope | Reproduced Root Cause | Status |
|---|---|---|---|---|
| **UI-06 / ADD-01..04 (BE-01)** | **P0** | Supplier payables, statement, analytics, zero-obligation | `computeSupplierDetailedDashboard` used raw `totalPayable - paidVnd` ignoring adjustments; `supplierPayables` netted/clamped `accrued - settledBase` at supplier level (not per `(supplier_id, cruise_id, settlement_type)` grain) with 5–6 N+1 queries/supplier; `loadSettlement` returned `paymentProgressStatus="UNPAID"` on zero-obligation `PAID` settlements (`approved=0, paid=0`). | **FIXED** |
| **UI-07 (BE-02)** | **P0** | Direct commercial rate CREATE/EDIT | `CommercialCatalog.proposeRate` inserted `PROPOSED` requiring Finance approval; `B40` `contract_offering_check2` & `guard_rate()` blocked direct `APPROVED` inserts and in-place edits; overlap checked `RETIRED` rows too. | **FIXED (V50 + Java)** |
| **UI-05 / ADD-05 (BE-03)** | **P1** | Crew team supplier & capability eligibility | `CommercialCatalog.proposeTeam` lacked Java prechecks for `ACTIVE` `CREW` supplier + matching capability (`SHIP_CREW`/`HOUSEKEEPING_CREW`), relying only on DB `guard_team()` 23514; supplier profile lacked `allowed_team_types` & `can_create_team`. | **FIXED** |
| **UI-08 / ADD-07 (BE-03)** | **P1** | Auto-code generation | `createProduct`, `createOffering`, `proposeTeam` required client-supplied technical `code` via `CatalogInput.code()`. | **FIXED** |
| **UI-02 / ADD-06 (BE-04)** | **P1** | Shore tour discovery `allowedActions` | `ItineraryService.listSupplierScopedCruises` advertised `CAN_CONFIRM` whenever `DRAFT && !ownOfferings.isEmpty()` without checking supplier active/capability, shore stop window, or covering `APPROVED` rate, and advertised `CAN_REVOKE` without checking `offering_window` dependency. | **FIXED** |
| **UI-01 / UI-03 / UI-04** | FE-side | Date basis & window semantics | Verified BE `from`/`to` VN inclusive-start / next-day-exclusive (`Asia/Ho_Chi_Minh`) and `windowFrom`/`windowToExclusive` on operations dashboard are already consistent. | **NO_BE_CHANGE** |
