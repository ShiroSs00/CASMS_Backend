# POST /api/bookings/{id}/passengers/{passengerId}/qr

- Role: `PASSENGER (own) / SHIP_MANAGER / ACTIVITY_SERVICE_MANAGER / OPERATIONS_MANAGER`
- Summary: Issue or rotate opaque passenger QR credential (returns secret once)

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/bookings/{id}/passengers/{passengerId}/qr
    TripOperationsApi->>TripOperationsService: issueQr()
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
