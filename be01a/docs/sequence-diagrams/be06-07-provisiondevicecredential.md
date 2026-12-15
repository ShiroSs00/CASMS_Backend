# POST /api/ships/{shipId}/pos-devices/{deviceId}/credentials

- Role: `SHIP_MANAGER (own ship) / OPERATIONS_MANAGER`
- Summary: Provision or rotate opaque POS device credential (returns secret once)

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/ships/{shipId}/pos-devices/{deviceId}/credentials
    TripOperationsApi->>TripOperationsService: provisionDeviceCredential()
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
