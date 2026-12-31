# 01 — Atomic Commercial Rate Supersession & Invariants (R1 / V51)

## 1. Migration & DB Guards (`V51__atomic_rate_supersession_and_history_guards.sql`)
- **Flyway CRC32:** `-266935726` (zero changes to `V50` checksum `477277486`).
- **Additive Columns on `casms_core.contract_offering`:**
  - `original_effective_to date` (nullable; stores `OLD.effective_to` upon first atomic cutoff, immutable thereafter)
  - `superseded_at timestamptz` (nullable)
  - `superseded_by uuid REFERENCES casms_core.app_user(id)` (nullable)
  - Constraint `contract_offering_supersession_audit_check`: `((superseded_at IS NULL) = (superseded_by IS NULL)) AND (original_effective_to IS NULL OR original_effective_to > effective_to)`
- **Trigger & Deferred Commit Protection (Zero Bypass Flags):**
  - `casms_core.guard_rate()` (`BEFORE INSERT OR UPDATE`):
    - Rejects retroactive/same-day successor (`effective_from <= today` VN).
    - Allows atomic tail cutoff (`OLD.status = 'APPROVED'`, `NEW.status = 'APPROVED'`, `OLD.superseded_at IS NULL`, `NEW.superseded_at IS NOT NULL`) ONLY when `price_vnd`, `commission_rate`, `effective_from`, identity, and provenance are 100% immutable, `NEW.effective_to >= today`, `NEW.original_effective_to = OLD.effective_to`, and NO `cruise_offering`, `offering_window`, or `booking_offering_snapshot` extends past `NEW.effective_to` in `Asia/Ho_Chi_Minh`.
    - Allows narrow full replacement of an unreferenced future `LEGACY_APPROVAL` rate (`OLD.effective_from > today`, 0 refs) transitioning to `RETIRED` when paired with a covering `DIRECT` successor.
  - `casms_core.guard_rate_supersession_commit()` (`CREATE CONSTRAINT TRIGGER ... DEFERRABLE INITIALLY DEFERRED`):
    - Verified at `COMMIT` time: standalone SQL shortening without committing a contiguous `DIRECT` `APPROVED` successor (`effective_from = predecessor.effective_to + 1`, `effective_to >= original_effective_to`) fails with `ERRCODE 23514`.
  - Existing `guard_rate_calendar()` and `guard_committed_cruise_catalog_dependency()` remain intact and unbypassed.

## 2. Lock Ordering & API Contract (`CommercialCatalog.java`)
- **Lock Order:** `store.lockOwn(actor)` → `lockOffering(offeringId, supplier)` → `SELECT * FROM contract_offering WHERE id = ? FOR UPDATE` (re-reads row & checks revision after locks).
- **Read Metadata (snake_case on `GET /api/supplier/me/contracts/{cid}/rates`, `GET /api/suppliers/{sid}/contracts/{cid}/rates`, and mutation responses):**
  - `is_referenced` (`boolean`): `EXISTS` on `cruise_offering` or `booking_offering_snapshot` (single SQL projection, zero N+1).
  - `can_edit_in_place` (`boolean`): `true` only for `SUPPLIER` actor on unreferenced unexpired `DIRECT` `APPROVED` rate on active supplier/contract/offering (`false` for internal read-only roles).
  - `can_supersede` (`boolean`): `true` only for `SUPPLIER` actor on non-superseded unexpired `APPROVED` rate on active supplier/contract/offering (`false` for internal read-only roles).
- **Own Retire Endpoint Decision:** Not added as a separate route; supplier rate lifecycle is handled via atomic `PATCH` supersession (and internal Finance `POST /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/retire` remains intact).

## 3. Verified Test Matrix
| Case | Expected | Result |
|---|---|---|
| Full-span `LEGACY_APPROVAL` tail supersede (`D >= tomorrow VN`, no ref conflict) | `200 SUCCESSOR_CREATED`, old `effective_to = D-1`, `original_effective_to` preserved, old price immutable | **PASS** (`r1_atomicRateSupersessionMetadataAndSqlGuards`) |
| Same-day / retroactive supersede (`D <= today VN`) | `409 RATE_EDIT_CONFLICT` | **PASS** |
| Shorter tail leaving uncovered gap (`new.effectiveTo < old.effectiveTo`) | `409 RATE_EDIT_CONFLICT` | **PASS** |
| Conflicting cutoff crossing referenced cruise/booking (`D <= maxRefDate`) | `409 RATE_EDIT_CONFLICT` with cruise blockers & `minSafeEffectiveFrom` | **PASS** (`be02_directRateCreateEditSuccessorAndSqlGuards`) |
| Standalone SQL shortening without contiguous successor | `DataAccessException` at `COMMIT` (`23514`) | **PASS** |
| Own `SUPPLIER` vs internal `FINANCE_OFFICER` metadata parity | `can_edit_in_place` / `can_supersede` `false` for internal read-only | **PASS** |
