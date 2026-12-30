# BE-01..BE-04 — Backend Implementation Report (UI V1 BE First)

## 1. BE-01 — Canonical Supplier Payable & Obligation Engine (P0)
- **Files:** `be01a/src/main/java/com/casms/coreiam/ReportingSettlementDtos.java`, `ReportingSettlementService.java`
- **Fix:**
  - Added single pre-aggregated CTE engine `computeCanonicalObligationGrains(supplierId, fromTs, toTs, cruiseIds)` at exact grain `(supplier_id, cruise_id, settlement_type)` with `FULL OUTER JOIN` between confirmed commercial/crew base amounts and `supplier_settlement` + `supplier_settlement_payment` + sync/review/cost readiness blockers.
  - Eliminated N+1 queries in `supplierPayables` (single query across all suppliers) and eliminated cross-grain netting/clamping.
  - Replaced `BASE` with `approved_amount_vnd` on `FINALIZED`/`PAID` grains, separated `plannedCommittedVnd`, `inProgressVnd`, `pendingSettlementVnd`, `finalizedApprovedVnd`, `outstandingFinalizedVnd` (ONLY payable balance), `totalOpenObligationVnd`, `adjustmentVnd`, and `discrepancyVnd`.
  - Fixed `loadSettlement` zero-obligation bug: `status IN ('FINALIZED','PAID') && approved == 0` -> `paymentProgressStatus = "PAID"`, `obligationStatus = "ZERO_OBLIGATION"`, `canRecordPayment = false`; `DRAFT`/`READY_FOR_REVIEW` -> `paymentProgressStatus = "NOT_PAYABLE"`, `canRecordPayment = false`.
- **Status:** **IMPLEMENTED & VERIFIED**

## 2. BE-02 — Direct Commercial Rate CREATE/EDIT + Migration V50 (P0)
- **Files:** `V50__direct_rate_activation_and_edit_guards.sql`, `CatalogSchemaMappings.java`, `CatalogInput.java`, `CommercialCatalog.java`, `CatalogApi.java`, `BE03_OPENAPI.json`, `BE03_API_INVENTORY.md`, `patch-api-supplier-me-contracts-contractid-rates-rateid.md`, `scripts/verify-clean-core-db.sh`, `scripts/CLEAN_CORE_V50_ACL_BASELINE.tsv`, `.github/workflows/be01a-clean-core-ci.yml`
- **Fix:**
  - Added `activation_mode` (`LEGACY_APPROVAL` default, `DIRECT`), `direct_activated_by`, `direct_activated_at`, `predecessor_rate_id` to `casms_core.contract_offering`.
  - Replaced `contract_offering_check2` with `contract_offering_activation_provenance_check` enforcing strict separation between legacy maker-checker (`approved_by <> proposed_by`) and direct supplier activation (`approved_by IS NULL`, `direct_activated_by = proposed_by`).
  - Updated `guard_rate()` and `guard_rate_calendar()` to allow direct `APPROVED` inserts on `ACTIVE` contracts (rejecting `DRAFT` contracts), in-place edits ONLY on unreferenced `DIRECT` rates, and active-only overlap checking (`status = 'APPROVED'`, preserving `RETIRED` history immutable).
  - Updated `POST /api/supplier/me/contracts/{contractId}/rates` to create `DIRECT` `APPROVED` rates immediately (201) with zero Finance call; added `PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}` (`IN_PLACE` when unreferenced `DIRECT`, bounded future `SUCCESSOR_CREATED` when referenced/legacy, `409 RATE_EDIT_CONFLICT` with blockers on overlap).
  - Kept `POST /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/approve` backward-compatible (idempotent 200 for unexpired `DIRECT` rates without fabricating `approved_by`; normal maker-checker for legacy `PROPOSED` rates).
- **Status:** **IMPLEMENTED & VERIFIED**

## 3. BE-03 — Crew Team Capability Prechecks & Collision-Safe Auto-Code (P1)
- **Files:** `CatalogInput.java`, `SupplierContent.java`, `CommercialCatalog.java`, `SupplierCatalog.java`
- **Fix:**
  - Added `requireCrewTeamEligibility(supplierId, teamType)` under lock in `proposeTeam` and `teamTransition(approve=true)` returning `409 TEAM_SUPPLIER_INELIGIBLE` or `409 TEAM_CAPABILITY_REQUIRED` while preserving DB `guard_team()`.
  - Added server-derived `allowed_team_types` and `can_create_team` to `GET /api/supplier/me` and `GET /api/suppliers/{id}` (fail-closed empty/false unless `ACTIVE` `CREW` with matching capabilities).
  - Added `CatalogInput.resolveOrGenerateCode(input, prefix, existsCheck)` using `SecureRandom` uppercase Base32 (`PRD-`, `OFF-`, `ACT-`, `TEAM-`, max 14 chars <= 60) with tenant-scoped collision check under lock for `createProduct`, `createOffering`, and new `proposeTeam` (`previousTeamId == null`). Explicit valid codes remain backward compatible (`409` on duplicate); `PATCH` keeps `code` immutable.
- **Status:** **IMPLEMENTED & VERIFIED**

## 4. BE-04 — Shore Tour Discovery `allowedActions` & `actionBlockers` (P1)
- **Files:** `ItineraryDtos.java`, `ItineraryService.java`
- **Fix:**
  - Enriched `SupplierScopedCruiseDiscoveryItem` with `actionBlockers` (backward-compat constructor preserved).
  - Advertises `CAN_CONFIRM` ONLY when `DRAFT`, supplier `ACTIVE` with `SHORE_ACTIVITY` capability, matching stop has `shoreAccessApplicable && earliestDisembarkAt != null && allAboardDeadlineAt != null`, and an `APPROVED` rate on an `ACTIVE` contract covers the stop VN dates (handling end-exclusive midnight).
  - Advertises `CAN_REVOKE` ONLY when `DRAFT` and at least one `CONFIRMED` confirmation can be revoked without leaving an uncovered `offering_window`.
- **Status:** **IMPLEMENTED & VERIFIED**
