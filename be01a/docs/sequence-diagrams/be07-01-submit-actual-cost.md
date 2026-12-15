# POST /api/cruises/{cruiseId}/costs/{costId}/submit-actual

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/cruises/{cruiseId}/costs/{costId}/submit-actual
  ReportingSettlementApi->>ReportingSettlementService: submitActualCost()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
