# POST /api/internal/finance/settlements/{id}/payments

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/internal/finance/settlements/{id}/payments
  ReportingSettlementApi->>ReportingSettlementService: recordSettlementPayment()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
