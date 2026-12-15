# GET /api/dashboards/cruise-manager

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/dashboards/cruise-manager
  ReportingSettlementApi->>ReportingSettlementService: cruiseManagerDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
