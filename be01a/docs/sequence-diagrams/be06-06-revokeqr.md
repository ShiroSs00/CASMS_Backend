# POST /api/bookings/{id}/passengers/{passengerId}/qr/revoke

- Role: `OPERATIONS_MANAGER / SHIP_MANAGER / ACTIVITY_SERVICE_MANAGER`
- Summary: Revoke active passenger QR credential

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/bookings/{id}/passengers/{passengerId}/qr/revoke
    TripOperationsApi->>TripOperationsService: revokeQr()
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
