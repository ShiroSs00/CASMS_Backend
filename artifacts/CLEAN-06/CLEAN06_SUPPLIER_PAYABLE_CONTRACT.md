# CLEAN-06 — Supplier Payable & Financial Statement Contract

## 1. Payable Breakdown Per Supplier
`GET /api/internal/reports/finance/supplier-payables` supports filters:
- `from`, `to` (inclusive `Asia/Ho_Chi_Minh` dates)
- `supplierKind` (`SERVICE_ACTIVITY` | `CREW`)
- `settlementStatus` (`DRAFT` | `FINALIZED` | `PAID`)
- `q` (case-insensitive supplier code/name search)

Each supplier row exposes:
- `accruedUsageVnd`: authoritative payable accrued from verified usage / crew charter obligations in cohort.
- `settledApprovedVnd`: `SUM(approved_amount_vnd)` of `FINALIZED` + `PAID` settlements in cohort.
- `paidAmountVnd`: `SUM(amount_vnd)` of `supplier_settlement_payment` rows for settlements in cohort.
- `outstandingPayableVnd`: `GREATEST(settledApprovedVnd - paidAmountVnd, 0)`.
- `unsettledAccruedVnd`: `GREATEST(accruedUsageVnd - settledApprovedVnd, 0)` (accrued obligations not yet finalized into a settlement).
- `discrepancyVnd`: `settledApprovedVnd - accruedUsageVnd` (net adjustment variance between accrued usage and finalized settlement approved totals).

## 2. Supplier Financial Statement Cohort Alignment (C06-F09)
`GET /api/internal/reports/suppliers/{supplierId}/financial-statement`:
- Resolves the cruise cohort once using `(from, to, dateBasis)` (`PLANNED_DEPARTURE` or `USAGE_OCCURRED`).
- Both usage/revenue lines AND the `settlements` list are strictly filtered to `cruise_id = ANY(cohortCruiseIds)` so statement totals and settlement lists always reconcile 1:1.
- RBAC:
  - `FINANCE_OFFICER`, `ADMIN`: any `supplierId`.
  - `SUPPLIER`: strictly own `supplierId` (cross-supplier request -> **HTTP `403 FORBIDDEN`**).
