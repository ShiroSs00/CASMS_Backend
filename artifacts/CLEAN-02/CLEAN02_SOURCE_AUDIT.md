# CLEAN-02 Source Audit — Supplier & Commercial Catalog

- **Baseline Main SHA:** `531f3c5f9064f153e3273f1af4fe6cd04343c867`
- **Branch:** `clean/02-supplier-commercial-catalog`
- **Runtime API Count:** `205` (zero duplicate endpoints; extended existing catalog GET queries with planning-window params)
- **Migrations Audited:** `V1`, `V2`, `V3`, `V4`, `V10–V12`, `V15–V18`, `V19`, `V21`, `V22` (all checksums preserved untouched); added `V23__clean02_catalog_dependency_and_concurrency.sql`.

## Key Findings & Fixes
1. **Date-Aware Eligibility (`CLEAN02-GAP-01`):** Extended `CommercialCatalog.contracts()`, `rates()`, and `teams()` with optional `useFrom`, `useTo`, and `planningEligibleOnly` query params returning `planning_eligible` and `planning_blocker_reason` alongside current-day `eligible`.
2. **CLEAN-01 IAM Integration (`CLEAN02-GAP-02`):** Hardened `SupplierCatalog.transition(deactivate)` to revoke `user_invite` tokens, revoke `ACTIVE` `offline_session` rows, and disable both `ACTIVE` and `PENDING` supplier users atomically within the same transaction (full rollback when `guard_supplier_change` blocks deactivation; reactivation never auto-enables users or restores old JWTs).
3. **Committed Cruise Dependency Protection (`CLEAN02-GAP-03`):** Added structured `409 OPERATIONAL_BLOCKER` checks in Java + SQL guard triggers in `V23` preventing manual contract termination or rate/offering/team retirement when referenced by `APPROVED` or `IN_PROGRESS` cruises, while preserving team version supersession (`previous_team_id`) and historical `COMPLETED`/`CANCELLED` cruises.
4. **Cruise Planner Read Projections (`CLEAN02-GAP-04`):** Added `capabilities` to `SupplierCatalog.read()` for `CRUISE_MANAGER`/`OPERATIONS_MANAGER`/`FINANCE_OFFICER` (zero contact PII) and `capacity`, `duration_minutes`, `requires_reservation` to `SupplierContent.list(OFFERING)`.
5. **Concurrency Serialization (`CLEAN02-GAP-05`):** Attached `serialize_identity_writes()` to `cruise_team` and `cruise_offering` in `V23` so concurrent contract termination and cruise attachment serialize deterministically.
