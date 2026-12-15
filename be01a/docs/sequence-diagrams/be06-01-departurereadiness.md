# GET /api/cruises/{id}/departure-readiness

- Role: `OPERATIONS_MANAGER / SHIP_MANAGER / ACTIVITY_SERVICE_MANAGER`
- Summary: Evaluate departure readiness (T-3 inspection, teams, ASM, pending holds)

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: GET /api/cruises/{id}/departure-readiness
    TripOperationsApi->>TripOperationsService: departureReadiness()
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
