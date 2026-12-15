# GET /api/internal/finance/supplier-payables

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/internal/finance/supplier-payables
  ReportingSettlementApi->>ReportingSettlementService: supplierPayables()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
