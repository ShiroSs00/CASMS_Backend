# GET /api/internal/finance/settlements

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/internal/finance/settlements
  ReportingSettlementApi->>ReportingSettlementService: listSettlements()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
