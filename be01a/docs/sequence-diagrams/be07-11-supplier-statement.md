# GET /api/internal/finance/suppliers/{supplierId}/statement

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/internal/finance/suppliers/{supplierId}/statement
  ReportingSettlementApi->>ReportingSettlementService: supplierStatement()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
