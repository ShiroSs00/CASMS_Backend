# GET /api/dashboards/staff-manager

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/dashboards/staff-manager
  ReportingSettlementApi->>ReportingSettlementService: staffManagerDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
