# POST /api/internal/finance/cruises/{cruiseId}/settlements/generate

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/internal/finance/cruises/{cruiseId}/settlements/generate
  ReportingSettlementApi->>ReportingSettlementService: generateSettlements()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
