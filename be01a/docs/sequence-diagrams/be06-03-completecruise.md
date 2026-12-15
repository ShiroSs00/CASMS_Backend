# POST /api/cruises/{id}/complete

- Role: `OPERATIONS_MANAGER`
- Summary: Complete cruise (IN_PROGRESS -> COMPLETED, record actual_return_at)

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/cruises/{id}/complete
    TripOperationsApi->>TripOperationsService: completeCruise()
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
