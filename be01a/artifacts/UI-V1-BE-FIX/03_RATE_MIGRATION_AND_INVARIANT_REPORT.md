# BE-02 — Rate Migration (V50) & Invariant Verification Report

## 1. Migration Summary
- **File:** `be01a/src/main/resources/db/core-migration/V50__direct_rate_activation_and_edit_guards.sql`
- **Flyway Version:** `50` | **Exact CRC32 Checksum:** `477277486`
- **Base Table Count:** `107` (unchanged) | **ACL Parity:** `197/197` (`scripts/CLEAN_CORE_V50_ACL_BASELINE.tsv`, `0` superuser `SECURITY DEFINER`, owned by `casms_be01a_ddl`)
- **Historical Data Impact:** ZERO historical rows modified. Existing `contract_offering` rows inherit `activation_mode = 'LEGACY_APPROVAL'`, `direct_activated_by = NULL`, `direct_activated_at = NULL`, `predecessor_rate_id = NULL`. Zero repricing, zero snapshot mutation.

## 2. Schema & Trigger Guarantees
1. **Branched Provenance CHECK (`contract_offering_activation_provenance_check`):**
   - `LEGACY_APPROVAL`: `direct_activated_by IS NULL`, `approved_by <> proposed_by` when `APPROVED`/`RETIRED`.
   - `DIRECT`: `approved_by IS NULL AND approved_at IS NULL`, `status IN ('APPROVED','RETIRED')`, `direct_activated_by = proposed_by`, `direct_activated_at IS NOT NULL`.
2. **`guard_rate()` & `guard_rate_calendar()`:**
   - Rejects `DIRECT` insert on `DRAFT` or expired contracts, inactive supplier/offering, or wrong actor (`ERRCODE 23514`).
   - Enforces active-only overlap (`status = 'APPROVED'`, excluding `RETIRED` so historical retired rows remain immutable without blocking future non-overlapping rates).
   - Allows in-place `UPDATE` ONLY for unreferenced `DIRECT` `APPROVED` rates (`0` rows in `cruise_offering` and `booking_offering_snapshot`); once referenced, DB trigger rejects direct content mutation (`Referenced rate content is immutable; create a successor rate`).
   - Preserves `rate_committed_cruise_guard` (blocks retiring rates committed on `APPROVED`/`IN_PROGRESS` cruises).

## 3. Compatibility & Non-Destructive Rollback Notes
- **API Compatibility:** `POST /api/supplier/me/contracts/{contractId}/rates` keeps exact request shape and returns `201` with immediate `status="APPROVED"`, `activation_mode="DIRECT"`, `eligible=true`. Legacy `POST /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/approve` remains backward compatible (idempotent `200` on unexpired `DIRECT` rates without fabricating `approved_by`).
- **Rollback Plan (Preserve DB, No Dump Reset):** Because V50 is purely additive (`DEFAULT 'LEGACY_APPROVAL'`), application rollback to V49 does not require dropping columns or resetting the database; any `DIRECT` rows remain readable as `status = 'APPROVED'`.
