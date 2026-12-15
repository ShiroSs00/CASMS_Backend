# POST /api/offline/sync-batch

- Role: `ACTIVITY_SERVICE_MANAGER / SHIP_MANAGER / POS_DEVICE`
- Summary: Synchronize batch of offline events with per-event status and conflict detection

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant PostgreSQL
    Client->>TripOperationsApi: POST /api/offline/sync-batch
    TripOperationsApi->>TripOperationsService: syncOfflineBatch()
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
