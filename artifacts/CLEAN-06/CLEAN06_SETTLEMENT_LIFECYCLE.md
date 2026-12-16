# CLEAN-06 — Supplier Settlement Lifecycle & Readiness Contract

## 1. Settlement Readiness Preconditions (`evaluateSettlementReadiness`)
Exposed via `GET /api/internal/finance/cruises/{cruiseId}/settlement-readiness` and enforced identically in:
- `POST /api/internal/finance/cruises/{cruiseId}/settlements/generate`
- `POST /api/internal/finance/settlements/{settlementId}/finalize`

All 5 blockers must be empty (`ready = true`):
1. `CRUISE_NOT_COMPLETED`: `cruise.status` MUST be `COMPLETED`.
2. `OPEN_DISPUTED_REVIEWS`: count of `cruise_usage_review` / disputed attendance reviews not resolved MUST be `0`.
3. `OPEN_PAYMENT_RECONCILIATIONS`: count of `OPEN` `payment_reconciliation` rows for the cruise MUST be `0`.
4. `UNVERIFIED_COSTS`: all submitted `cruise_cost` rows for the cruise MUST have `verification_status = 'VERIFIED'`.
5. `MISSING_MANDATORY_COSTS`: all 4 mandatory cost types (`FUEL`, `PORT_FEE`, `INSURANCE`, `OTHER_OPERATIONAL`) MUST exist and be `VERIFIED`.

If any blocker is present -> **HTTP `409 CONFLICT`** with structured blocker list.

## 2. State Machine
- `DRAFT` -> adjustments permitted (`POST /api/internal/finance/settlements/{id}/adjustments`).
- `DRAFT` -> `FINALIZED` (`POST /api/internal/finance/settlements/{id}/finalize`):
  - Re-validates all 5 readiness preconditions.
  - Locks `gross_payable_vnd`, `adjustment_amount_vnd`, `approved_amount_vnd`.
  - **Zero-Obligation Rule**: If `approved_amount_vnd == 0`, transitions immediately to `PAID` with `paid_at = now()`.
- `FINALIZED` -> `PAID`:
  - Transitions automatically when cumulative `supplier_settlement_payment.amount_vnd == approved_amount_vnd`.
  - Adjustments on `FINALIZED` or `PAID` are **blocked** in both service layer (`409`) and V31 SQL trigger (`guard_supplier_settlement_immutability`).

## 3. Concurrency Guarantees
- `generateCruiseSettlements()` acquires `SELECT ... FOR UPDATE` on the `cruise` row and relies on unique `(cruise_id, supplier_id)` so concurrent generation calls never duplicate settlements.
- `recordSettlementPayment()` acquires `SELECT ... FOR UPDATE` on `supplier_settlement` AND V31 trigger `supplier_settlement_payment_bounds_guard` enforces `SUM(amount_vnd) + NEW.amount_vnd <= approved_amount_vnd` at the database level.
