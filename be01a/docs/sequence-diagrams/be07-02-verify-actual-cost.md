# POST /api/cruises/{cruiseId}/costs/{costId}/verify

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: POST /api/cruises/{cruiseId}/costs/{costId}/verify
  ReportingSettlementApi->>ReportingSettlementService: verifyActualCost()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
