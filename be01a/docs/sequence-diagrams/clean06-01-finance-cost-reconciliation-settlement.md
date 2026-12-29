# CLEAN-06 — Finance, Cost Verification, Bank Receipts & Supplier Settlement Flows

```mermaid
sequenceDiagram
    actor OPS as Operations Manager
    actor FIN as Finance Officer
    actor SUP as Supplier
    participant API as ReportingSettlementApi
    participant SVC as ReportingSettlementService
    participant DB as PostgreSQL (casms_core V31)

    Note over OPS,DB: 1. Actual Cost Verification Queue & Audit History (C06-F11)
    OPS->>API: POST /api/cruises/{cruiseId}/costs/{costId}/submit-actual (IN_PROGRESS/COMPLETED only)
    FIN->>API: GET /api/internal/finance/costs?verificationStatus=SUBMITTED
    FIN->>API: GET /api/cruises/{cruiseId}/costs/{costId}/history
    FIN->>API: POST /api/cruises/{cruiseId}/costs/{costId}/verify (Maker != Checker, V31 immutable once VERIFIED)

    Note over FIN,DB: 2. Bank Transactions, Reconciliations & Finance Dashboard (C06-F01..F03)
    FIN->>API: GET /api/internal/finance/bank-transactions?from=&to=&cruiseId=&q=
    FIN->>API: GET /api/internal/finance/bank-transactions/{id}
    FIN->>API: GET /api/internal/finance/reconciliations (canonical unallocated/overpayment/underpayment drill-down)
    FIN->>API: GET /api/internal/finance/reconciliations/{id}
    FIN->>API: POST /api/internal/finance/reconciliations/{id}/resolve (FINANCE_OFFICER closes OPEN -> RESOLVED with refund confirmation)
    FIN->>API: GET /api/internal/finance/dashboard?from=&to=&dateBasis=&cruiseId=&shipId=&status=
    API->>SVC: financeDashboard() (verified_bank_transaction + inclusive [from, to+1d) + completed subtotal)
    API-->>FIN: 200 OK (FinanceDashboardView)

    Note over FIN,DB: 3. Settlement Readiness, Generation, Adjustments, Finalization & Payments (C06-F04..F07)
    FIN->>API: GET /api/internal/finance/cruises/{cruiseId}/settlement-readiness
    FIN->>API: POST /api/internal/finance/cruises/{cruiseId}/settlements/generate
    FIN->>API: POST /api/internal/finance/settlements/{id}/adjustments (DRAFT/READY_FOR_REVIEW only)
    FIN->>API: POST /api/internal/finance/settlements/{id}/finalize (re-checks readiness; V31 freezes approved amount)
    FIN->>API: POST /api/internal/finance/settlements/{id}/payments (strict payload idempotency; V31 bounds guard)

    Note over SUP,DB: 4. Cohort-Consistent Supplier Statement & Filtered Payables (C06-F08..F10)
    SUP->>API: GET /api/internal/finance/suppliers/{id}/statement?from=&to=&dateBasis=
    FIN->>API: GET /api/internal/finance/supplier-payables?supplierKind=&settlementStatus=&q=
```
