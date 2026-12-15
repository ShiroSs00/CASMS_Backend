# POST /api/cruises/{id}/passengers/{passengerId}/check-in

- Role: `SHIP_MANAGER / ACTIVITY_SERVICE_MANAGER / OPERATIONS_MANAGER`
- Summary: Check in confirmed paid passenger for cruise

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/cruises/{id}/passengers/{passengerId}/check-in
    TripOperationsApi->>TripOperationsService: checkIn()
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
