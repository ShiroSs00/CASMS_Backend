# CLEAN-06 — Frontend Integration Handoff (`FINANCE_OFFICER` & `SUPPLIER` Workspaces)

## 1. OpenAPI & Operation Count
- Authoritative spec: `artifacts/CLEAN-06/CLEAN06_OPENAPI.json` (mirror of `be01a/docs/BE03_OPENAPI.json`).
- Total runtime HTTP operations: **`263`** (`+6` new Finance endpoints).

## 2. Screen-to-API Mapping for Finance Officer
1. **Finance Dashboard**:
   - `GET /api/internal/dashboards/finance?from=&to=&dateBasis=`
   - Render `realizedProfitVnd` as the full-cohort realized profit when `incompleteCruiseCount === 0`; when `incompleteCruiseCount > 0`, display an "Incomplete Cohort" badge and show `completedRealizedProfitSubtotalVnd` alongside `completeCruiseCount / (completeCruiseCount + incompleteCruiseCount)`.
   - Display Cash Receipts (`verifiedReceiptsVnd`, `matchedReceiptsVnd`, `unallocatedReceiptsVnd`) separately from `confirmedBookingValueVnd`.
2. **Bank Receipts & Payment Reconciliation**:
   - List receipts: `GET /api/internal/finance/bank-transactions`
   - Receipt detail: `GET /api/internal/finance/bank-transactions/{id}`
   - List exceptions: `GET /api/internal/reconciliations`
   - Exception detail: `GET /api/internal/finance/reconciliations/{id}`
   - Resolve exception: `POST /api/internal/reconciliations/{id}/resolve`
   - Canonical exception types: `OVERPAID`, `UNDERPAID`, `LATE_AFTER_EXPIRY`, `UNMATCHED_REFERENCE`, `DUPLICATE_PAYMENT`.
3. **Actual Cost Verification Queue**:
   - Queue: `GET /api/internal/finance/costs?verificationStatus=SUBMITTED`
   - Audit trail drawer: `GET /api/cruises/{cruiseId}/costs/{costId}/history`
   - Actions: `POST /api/cruises/{cruiseId}/costs/{costId}/verify` | `return` (note: Maker != Checker enforced by BE -> disable verify/return if current user is `submittedByAccountId`).
4. **Supplier Payables & Settlement Execution**:
   - Payables table: `GET /api/internal/reports/finance/supplier-payables?supplierKind=&settlementStatus=&q=`
   - Pre-flight readiness banner: `GET /api/internal/finance/cruises/{cruiseId}/settlement-readiness` (disable Generate/Finalize when `ready === false` and render `blockers[]`).
   - Generate / Adjust (`DRAFT` only) / Finalize / Record Payment (always send deterministic UUID `clientPaymentId` and `paymentDate <= today(Asia/Ho_Chi_Minh)`).

## 3. Breaking Change Check
- **Zero breaking changes** to existing FE paths or response keys.
- Note for date pickers: `from > to` now returns `400` and unsupported `dateBasis` returns `400`; `to` is now inclusive through `23:59:59+07:00`.
