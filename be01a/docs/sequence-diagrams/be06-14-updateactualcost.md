# PUT /api/cruises/{id}/costs/{costId}/actual

- Role: `OPERATIONS_MANAGER`
- Summary: Update operational actual_vnd without modifying approved estimated_vnd

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: PUT /api/cruises/{id}/costs/{costId}/actual
    TripOperationsApi->>TripOperationsService: updateActualCost()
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
