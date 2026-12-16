# CLEAN-06 — Finance Dashboard Contract

## 1. Endpoint
`GET /api/internal/dashboards/finance?from=&to=&dateBasis=`

## 2. Cohort Completeness & Realized Profit Semantics (C06-F08)
To prevent misleading partial-cohort profit totals:
- `completeCruiseCount`: number of cruises in cohort that are `COMPLETED` with all 4 mandatory costs `VERIFIED`, `0` open reviews, and `0` open reconciliations.
- `incompleteCruiseCount`: number of cruises in cohort not yet financially complete.
- `completedRealizedProfitSubtotalVnd`: exact realized profit across the `completeCruiseCount` finished cruises (always populated when `completeCruiseCount > 0`, `0` when `0`).
- `realizedProfitVnd`:
  - Populated with exact cohort realized profit **ONLY** when `incompleteCruiseCount == 0` (entire cohort is financially closed).
  - Returns **`null`** when `incompleteCruiseCount > 0` so FE never mistakes a partial subtotal for full-cohort realized profit.

## 3. Cash vs Revenue Separation
- `verifiedReceiptsVnd`: real bank receipts from `verified_bank_transaction`.
- `confirmedBookingValueVnd`: total value of `CONFIRMED` bookings.
- `matchedReceiptsVnd` & `unallocatedReceiptsVnd`: explicit cash allocation breakdown.
- `overpaymentExcessVnd` & `underpaidAmountVnd`: canonical `OVERPAID` / `UNDERPAID` reconciliation variances.

## 4. RBAC
- Allowed: `FINANCE_OFFICER`, `ADMIN`.
- Denied (`403`): `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`, `SUPPLIER`, `PASSENGER`.
