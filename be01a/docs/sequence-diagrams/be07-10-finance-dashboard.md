# GET /api/internal/finance/dashboard

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/internal/finance/dashboard
  ReportingSettlementApi->>ReportingSettlementService: financeDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
