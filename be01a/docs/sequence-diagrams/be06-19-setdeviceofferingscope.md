# PUT `/api/ships/{shipId}/pos-devices/{deviceId}/offering-scope`

Assign authorized offering scope to POS device

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant DB as PostgreSQL
    Client->>TripOperationsApi: GET /api/ships/{shipId}/pos-devices/{deviceId}/offering-scope
    Client->>TripOperationsApi: PUT /api/ships/{shipId}/pos-devices/{deviceId}/offering-scope
    TripOperationsApi->>TripOperationsService: authorize + validate
    TripOperationsService->>DB: atomic query/write
    DB-->>TripOperationsService: result
    TripOperationsService-->>Client: typed DTO
```
