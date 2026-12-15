# POST /api/internal/finance/settlements/{id}/finalize

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/internal/finance/settlements/{id}/finalize
  ReportingSettlementApi->>ReportingSettlementService: finalizeSettlement()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
