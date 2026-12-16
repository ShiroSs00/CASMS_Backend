# CLEAN-06 — Payment & Reconciliation Contract

## 1. Separation of Financial Truths
1. **Verified Receipts (`verifiedReceiptsVnd`)**:
   - Authoritative source: `SUM(amount_vnd)` from `casms_core.verified_bank_transaction` (real bank transfers verified via SePay webhook).
   - NEVER inferred from `booking_room + booking_package_snapshot` totals.
2. **Confirmed Booking Value (`confirmedBookingValueVnd`)**:
   - `SUM(total_amount_vnd)` of `CONFIRMED` bookings in the selected cruise cohort.
3. **Matched Receipts (`matchedReceiptsVnd`)**:
   - `SUM(amount_vnd)` of `verified_bank_transaction` rows linked to a `CONFIRMED` booking (`booking_id IS NOT NULL`).
4. **Unallocated Receipts (`unallocatedReceiptsVnd`)**:
   - `SUM(amount_vnd)` of `verified_bank_transaction` rows where `booking_id IS NULL`.

## 2. Canonical Reconciliation Exception Types (V13 Enum Alignment)
`casms_core.payment_reconciliation.reconciliation_type` CHECK constraint allows:
- `OVERPAID` (receipt amount > booking due amount)
- `UNDERPAID` (receipt amount < booking due amount)
- `LATE_AFTER_EXPIRY` (transfer arrived after hold expiry)
- `UNMATCHED_REFERENCE` (payment reference does not match any booking)
- `DUPLICATE_PAYMENT` (second payment against already paid booking)

CLEAN-06 fixes the previous query mismatch (`'OVERPAYMENT'`, `'LATE_PAYMENT'`) to canonical `'OVERPAID'` and `'LATE_AFTER_EXPIRY'`.

## 3. Exception Metrics
- `overpaymentExcessVnd`: `SUM(GREATEST(received_amount_vnd - expected_amount_vnd, 0))` for `OVERPAID` reconciliations.
- `underpaidAmountVnd`: `SUM(GREATEST(expected_amount_vnd - received_amount_vnd, 0))` for `UNDERPAID` reconciliations.
- `lateAfterExpiryCount` & `lateAfterExpiryVnd`: count and received sum of `LATE_AFTER_EXPIRY` reconciliations.
- `openReconciliationCount`: count of `OPEN` reconciliations (blocks cruise settlement generation and finalization).

## 4. Finance Workspace Inspection APIs (Added in CLEAN-06)
- `GET /api/internal/finance/bank-transactions` — paginated/filterable list (`bookingId`, `cruiseId`, `matched`, `from`, `to`, `q`).
- `GET /api/internal/finance/bank-transactions/{id}` — detail view with linked booking and reconciliation records.
- `GET /api/internal/finance/reconciliations/{id}` — single reconciliation detail with linked bank transaction and booking summary.
- Access: `FINANCE_OFFICER`, `ADMIN` (strict RBAC; `SUPPLIER` / `PASSENGER` / `CRUISE_MANAGER` -> `403`).

## 5. C06-F12 Policy Note (`DECISION_REQUIRED`)
- Outbound customer refund / bank-transfer recovery execution workflow for `OVERPAID` / `LATE_AFTER_EXPIRY` / `DUPLICATE_PAYMENT` is **NOT** implemented in CLEAN-06 (no outbound bank disbursement or SePay payout API).
- Finance resolves reconciliation records via `POST /api/internal/reconciliations/{id}/resolve` with explicit `resolutionNote` and audit trail.
- Product owner decision required if automated refund disbursement ledger is needed in a future phase.
