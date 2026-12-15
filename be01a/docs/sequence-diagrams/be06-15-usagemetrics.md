# GET /api/cruises/{id}/usage-metrics

- Role: `OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER / SUPPLIER (own)`
- Summary: Retrieve eligible vs served passengers, utilization, product quantities and financial snapshot

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: GET /api/cruises/{id}/usage-metrics
    TripOperationsApi->>TripOperationsService: usageMetrics()
    alt Valid authorization & operational invariants
        TripOperationsService->>PostgreSQL: Query / persist BE06 tables
        PostgreSQL-->>TripOperationsService: Result
        TripOperationsService-->>TripOperationsApi: Typed DTO
        TripOperationsApi-->>Client: 2xx JSON
    else Violation (400/401/403/404/409/422)
        TripOperationsService-->>TripOperationsApi: Error
        TripOperationsApi-->>Client: Error JSON
    end
```
