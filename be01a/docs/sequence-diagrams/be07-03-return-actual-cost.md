# POST /api/cruises/{cruiseId}/costs/{costId}/return

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/cruises/{cruiseId}/costs/{costId}/return
  ReportingSettlementApi->>ReportingSettlementService: returnActualCost()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
