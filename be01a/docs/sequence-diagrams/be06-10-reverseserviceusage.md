# POST /api/pos/service-usage/{usageId}/reverse

- Role: `POS_DEVICE / OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER`
- Summary: Idempotently reverse a service usage event without hard-deleting

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/pos/service-usage/{usageId}/reverse
    TripOperationsApi->>TripOperationsService: reverseServiceUsage()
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
