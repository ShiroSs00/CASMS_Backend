# GET /api/passenger/me/workspace

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/passenger/me/workspace
  ReportingSettlementApi->>ReportingSettlementService: passengerWorkspace()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
