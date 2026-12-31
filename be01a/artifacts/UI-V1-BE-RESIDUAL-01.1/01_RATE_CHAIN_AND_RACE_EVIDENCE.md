# 01 — Rate Supersession Chain, DB Guards & Concurrency Evidence (F01)

## 1. Root-Cause Fixes Applied
1. **Cross-Contract & Self-Reference Predecessor Guard (`V51` `guard_rate()`):**
   - `INSERT` with `predecessor_rate_id IS NOT NULL` now enforces `NEW.predecessor_rate_id <> NEW.id` AND `p.contract_id = NEW.contract_id AND p.supplier_id = NEW.supplier_id AND p.offering_id = NEW.offering_id`.
2. **Superseded Predecessor Immutability (`V51` `guard_rate()` + `CommercialCatalog.java`):**
   - Once `OLD.superseded_at IS NOT NULL`, `guard_rate()` rejects ANY mutation of `price_vnd`, `commission_rate`, `effective_from`, `effective_to`, `original_effective_to`, `superseded_at`, `superseded_by`, or provenance fields (`23514`), and excludes `OLD.superseded_at IS NOT NULL` from the `DIRECT` in-place edit branch.
   - `CommercialCatalog.editRate()` checks `record.get("superseded_at") != null` **before** `unreferencedDirect`, returning `409 RATE_EDIT_CONFLICT`.
   - `CommercialCatalog.listRates()` (both standard and planning queries) and `enrichRateView()` include `superseded_at IS NULL` in `can_edit_in_place` so wire snake_case metadata (`is_referenced`, `can_edit_in_place`, `can_supersede`, `edit_mode`) matches runtime enforcement across all list & mutation responses.
3. **Recursive Successor Chain Coverage Guard (`V51` `guard_rate_supersession_commit()`):**
   - Trigger `contract_offering_supersession_commit_guard` upgraded to `AFTER UPDATE OR DELETE ON casms_core.contract_offering DEFERRABLE INITIALLY DEFERRED FOR EACH ROW`.
   - Blocks hard `DELETE` of any superseded rate (`OLD.superseded_at IS NOT NULL`).
   - On `UPDATE` or `DELETE` of any rate with `OLD.predecessor_rate_id IS NOT NULL` whose predecessor is superseded, runs a `WITH RECURSIVE` contiguous same-contract `DIRECT`/`APPROVED` chain check to verify `[req_start..req_end]` remains continuously covered with zero gaps.
   - Supports valid multi-hop `A -> B -> C` tail supersession while rejecting any gap-creating shift (`D+5`), shrink (`E-5`), `RETIRED` transition, or `DELETE` on `B` or `C` at both HTTP (`409 RATE_EDIT_CONFLICT`) and direct SQL (`23514` rollback).
   - Preserves valid price/commission in-place edits on unreferenced `DIRECT` successors when `[req_start..req_end]` coverage is maintained.

## 2. DB Locking & Serialization Architecture
- `B40__casms_core_baseline.sql:7861`: `catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.contract_offering FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes()`.
- `B40__casms_core_baseline.sql:8547`: `serialize_cruise_offering_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_offering FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes()`.
- `B40__casms_core_baseline.sql:7763`: `booking_offering_snapshot_immutable BEFORE DELETE OR UPDATE ON casms_core.booking_offering_snapshot FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only()`.
- Service lock order in `CommercialCatalog.editRate()`: `store.lockOwn(actor)` → `lockOffering(offeringId, supplier)` → `SELECT ... FROM contract_offering WHERE id = ? FOR UPDATE`.

## 3. Verified Case Matrix (`PostgresUiV1BeResidual011AcceptanceTest` + `PostgresUiV1BeResidual20261231Test`)

| Case | Path | Expected | Actual | Status |
|---|---|---|---|---|
| Legacy full-window tail supersession `A -> B` at `D >= tomorrow` | HTTP `PATCH` | `200 SUCCESSOR_CREATED`, `A.effective_to = D-1`, `A.original_effective_to = E` | Exact match | **PASS** |
| Unreferenced `DIRECT` successor `B`: shift `effectiveFrom` to `D+5` | HTTP `PATCH` & Direct SQL | HTTP `409 RATE_EDIT_CONFLICT`; SQL `23514` rollback | Exact match | **PASS** |
| Unreferenced `DIRECT` successor `B`: shrink `effectiveTo` to `E-5` | HTTP `PATCH` & Direct SQL | HTTP `409 RATE_EDIT_CONFLICT`; SQL `23514` rollback | Exact match | **PASS** |
| Retire or hard-delete active successor `B` | HTTP Finance `POST /retire` & Direct SQL `UPDATE`/`DELETE` | HTTP `409 RATE_EDIT_CONFLICT`; SQL `23514` rollback | Exact match | **PASS** |
| Superseded predecessor `A`: list metadata & edit/delete attempts | HTTP `GET`/`PATCH` & Direct SQL | `can_edit_in_place=false`, `can_supersede=false`; HTTP `409`; SQL `23514` | Exact match | **PASS** |
| Cross-contract successor (`contract2Id` referencing `rateA` on `contract1Id`) | Direct SQL `INSERT` | `23514` rejected & rolled back | Exact match | **PASS** |
| Self-referencing predecessor (`predecessor_rate_id = id`) | Direct SQL `INSERT` | `23514` rejected | Exact match | **PASS** |
| Unreferenced successor `B` price-only edit keeping `[D..E]` | HTTP `PATCH` | `200 IN_PLACE`, `price_vnd` updated | Exact match | **PASS** |
| Referenced `B` (`D..D+2` cruise) tail-superseded to `C` (`D+10..E`) (`A->B->C`) | HTTP `PATCH` | `200 SUCCESSOR_CREATED`, continuous `A->B->C`, shrinking `C` fails `409` | Exact match | **PASS** |
| 2-connection concurrent overlap `POST /rates` vs `POST /rates` | 2 threads + `CountDownLatch` | Exactly `[201, 409]` | `[201, 409]` | **PASS** |
| 2-connection concurrent cutoff `PATCH` vs `PATCH` on same rate | 2 threads + `CountDownLatch` | Exactly `[200, 409]` | `[200, 409]` | **PASS** |
| 2-connection concurrent cutoff `PATCH` vs SQL `cruise_offering` ref overlapping cutoff | 2 threads + `CountDownLatch` | Serialized by `identity_write_lock`; never both commit invalidly | `cutOk && refOk == false` | **PASS** |
| Standalone SQL cutoff without successor | Direct SQL `UPDATE` | Deferred trigger `23514` rollback at `COMMIT` | Covered in `PostgresUiV1BeResidual20261231Test.r1` | **PASS** |
| Full future legacy replacement (`effective_from > today`, unreferenced) | HTTP `PATCH` | `200 SUCCESSOR_CREATED`, predecessor `RETIRED` | Covered in `PostgresUiV1BeResidual20261231Test.r1` | **PASS** |
