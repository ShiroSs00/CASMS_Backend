# GET /api/internal/finance/settlements/{id}

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/internal/finance/settlements/{id}
  ReportingSettlementApi->>ReportingSettlementService: getSettlement()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
