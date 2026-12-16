# CLEAN-06 — API Changelog (257 -> 263 Runtime HTTP Operations)

## 1. Added Endpoints (+6)
| # | Method | Path | Allowed Roles | Purpose |
|---|---|---|---|---|
| 1 | `GET` | `/api/cruises/{cruiseId}/costs/{costId}/history` | `FINANCE_OFFICER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `ADMIN` | Append-only audit history of a cruise actual cost record |
| 2 | `GET` | `/api/internal/finance/costs` | `FINANCE_OFFICER`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `ADMIN` | Cross-cruise actual cost verification queue with filters (`cruiseId`, `verificationStatus`, `costType`, `from`, `to`) |
| 3 | `GET` | `/api/internal/finance/cruises/{cruiseId}/settlement-readiness` | `FINANCE_OFFICER`, `OPERATIONS_MANAGER`, `ADMIN` | Explicit 5-gate settlement readiness diagnostic before generate/finalize |
| 4 | `GET` | `/api/internal/finance/bank-transactions` | `FINANCE_OFFICER`, `ADMIN` | Filterable verified bank receipts list (`bookingId`, `cruiseId`, `matched`, `from`, `to`, `q`) |
| 5 | `GET` | `/api/internal/finance/bank-transactions/{id}` | `FINANCE_OFFICER`, `ADMIN` | Single verified bank transaction detail with linked booking & reconciliation |
| 6 | `GET` | `/api/internal/finance/reconciliations/{id}` | `FINANCE_OFFICER`, `ADMIN` | Single payment reconciliation exception detail |

## 2. Enhanced Existing Endpoints (Backward-Compatible)
- `GET /api/internal/dashboards/finance`:
  - Added fields: `confirmedBookingValueVnd`, `matchedReceiptsVnd`, `unallocatedReceiptsVnd`, `overpaymentExcessVnd`, `underpaidAmountVnd`, `completeCruiseCount`, `incompleteCruiseCount`, `completedRealizedProfitSubtotalVnd`.
  - `realizedProfitVnd` is `null` when `incompleteCruiseCount > 0`.
  - Strict `dateBasis` allowlist (`PLANNED_DEPARTURE`, `BOOKING_CREATED`, `PAYMENT_RECEIVED`, `ACTUAL_COMPLETION`) and inclusive `to` date; `from > to` -> `400`.
- `GET /api/internal/reports/finance/supplier-payables`:
  - Added optional query filters: `supplierKind`, `settlementStatus`, `q`.
  - Added per-supplier fields: `unsettledAccruedVnd`, `discrepancyVnd`.
- `GET /api/internal/reports/suppliers/{supplierId}/financial-statement`:
  - Strict `dateBasis` allowlist (`PLANNED_DEPARTURE`, `USAGE_OCCURRED`).
  - `settlements` list aligned to exact `(from, to, dateBasis)` cruise cohort.
- `POST /api/internal/finance/settlements/{settlementId}/payments`:
  - Rejects future `paymentDate` (`400`); 4-field idempotency check on `clientPaymentId` (`409` on payload mismatch).
- `POST /api/internal/finance/settlements/{settlementId}/adjustments`:
  - Rejects adjustments on `FINALIZED` / `PAID` settlements (`409`).
- `POST /api/cruises/{cruiseId}/costs`:
  - Rejects submissions when `cruise.status` is not `IN_PROGRESS` or `COMPLETED` (`409`); requires matching `revision` when overwriting `SUBMITTED`.
