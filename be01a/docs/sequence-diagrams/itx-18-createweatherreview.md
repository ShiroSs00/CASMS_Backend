# POST `/api/cruises/{id}/weather-reviews`

Record human weather impact review decision

```mermaid
sequenceDiagram
    participant Client
    participant ItineraryApi
    participant ItineraryService
    participant Engine as ItineraryFeasibilityEngine
    participant DB as PostgreSQL
    Client->>ItineraryApi: POST /api/cruises/{id}/weather-reviews
    ItineraryApi->>ItineraryService: authorize + validate
    ItineraryService->>Engine: deterministic feasibility check
    ItineraryService->>DB: query / atomic commit
    DB-->>ItineraryService: canonical result
    ItineraryService-->>Client: typed DTO response
```
