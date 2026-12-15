# GET /api/dashboards/operations

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/dashboards/operations
  ReportingSettlementApi->>ReportingSettlementService: operationsDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
