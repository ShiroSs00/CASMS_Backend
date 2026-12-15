# GET /api/dashboards/admin

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/dashboards/admin
  ReportingSettlementApi->>ReportingSettlementService: adminDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
