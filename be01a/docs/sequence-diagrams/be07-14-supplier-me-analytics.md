# GET /api/supplier/me/analytics

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/supplier/me/analytics
  ReportingSettlementApi->>ReportingSettlementService: ownSupplierAnalytics()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
