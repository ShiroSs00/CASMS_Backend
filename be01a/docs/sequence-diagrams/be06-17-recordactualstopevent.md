# POST `/api/cruises/{id}/stops/{stopId}/actual-events`

Record actual stop arrival/disembark/return/departure event

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant DB as PostgreSQL
    Client->>TripOperationsApi: POST /api/cruises/{id}/stops/{stopId}/actual-events
    TripOperationsApi->>TripOperationsService: authorize + validate
    TripOperationsService->>DB: atomic query/write
    DB-->>TripOperationsService: result
    TripOperationsService-->>Client: typed DTO
```
