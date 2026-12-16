# CLEAN-06 — P04 Handoff & Deferred Dependencies

## 1. Preserved P04 Deferred Item (`P04_DEP_01_DEFERRED`)
- **ID**: `P04-DEP-01`
- **Title**: Public Package Benefit Projection
- **Status**: `DEFERRED_TO_P04`
- **Rationale**: Public passenger-facing cruise catalog & package benefit projection belongs to P04 (Booking / Public Storefront), outside CLEAN-06 Finance & Settlement scope. Not modified in CLEAN-06.

## 2. Policy Decision Carried Forward (`C06-F12`)
- **ID**: `C06-F12`
- **Title**: Customer Overpayment / Late-Payment Outbound Refund & Recovery Disbursement
- **Status**: `DECISION_REQUIRED`
- **Current Behavior**: Finance records resolution via `POST /api/internal/reconciliations/{id}/resolve` with `resolutionNote` and full audit trail; no automated outbound bank transfer or SePay payout is executed.
- **Next Step**: Confirm with product owner whether an explicit customer refund disbursement ledger is required in a future phase.

## 3. Ready Baseline for Next Phase
- Branch merged to `main` with `V1–V31`, `87` base tables, `263` runtime HTTP operations, `100/100` Fresh & Upgrade regression tests, and `sync-codecommit.yml` locked to manual `workflow_dispatch`.
