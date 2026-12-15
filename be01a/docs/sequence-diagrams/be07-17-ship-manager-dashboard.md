# GET /api/dashboards/ship-manager

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/dashboards/ship-manager
  ReportingSettlementApi->>ReportingSettlementService: shipManagerDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
