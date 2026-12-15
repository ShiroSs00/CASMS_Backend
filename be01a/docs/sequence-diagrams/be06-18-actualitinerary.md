# GET `/api/cruises/{id}/actual-itinerary`

List actual stop events for cruise

```mermaid
sequenceDiagram
    participant Client
    participant TripOperationsApi
    participant TripOperationsService
    participant DB as PostgreSQL
    Client->>TripOperationsApi: GET /api/cruises/{id}/actual-itinerary
    TripOperationsApi->>TripOperationsService: authorize + validate
    TripOperationsService->>DB: atomic query/write
    DB-->>TripOperationsService: result
    TripOperationsService-->>Client: typed DTO
```
