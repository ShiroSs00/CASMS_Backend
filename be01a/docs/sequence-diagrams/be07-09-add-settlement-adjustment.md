# POST /api/internal/finance/settlements/{id}/adjustments

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/internal/finance/settlements/{id}/adjustments
  ReportingSettlementApi->>ReportingSettlementService: addSettlementAdjustment()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
