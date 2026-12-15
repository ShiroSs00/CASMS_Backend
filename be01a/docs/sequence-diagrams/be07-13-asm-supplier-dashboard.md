# GET /api/internal/suppliers/{supplierId}/dashboard

```mermaid
sequenceDiagram
  Actor->>ReportingSettlementApi: GET /api/internal/suppliers/{supplierId}/dashboard
  ReportingSettlementApi->>ReportingSettlementService: asmSupplierDashboard()
  ReportingSettlementService->>PostgreSQL: Canonical query/mutation
  ReportingSettlementService-->>Actor: Typed DTO
```
