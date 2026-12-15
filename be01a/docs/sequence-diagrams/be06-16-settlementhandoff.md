# GET /api/cruises/{id}/settlement-handoff

- Role: `OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER (assigned)`
- Summary: Retrieve BE07 settlement handoff with actual cost completeness check

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: GET /api/cruises/{id}/settlement-handoff
    TripOperationsApi->>TripOperationsService: settlementHandoff()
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
