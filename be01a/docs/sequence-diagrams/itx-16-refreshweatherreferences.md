# POST `/api/cruises/{id}/weather-references/refresh`

Refresh weather references from provider adapter

```mermaid
sequenceDiagram
    participant Client
    participant ItineraryApi
    participant ItineraryService
    participant Engine as ItineraryFeasibilityEngine
    participant DB as PostgreSQL
    Client->>ItineraryApi: POST /api/cruises/{id}/weather-references/refresh
    ItineraryApi->>ItineraryService: authorize + validate
    ItineraryService->>Engine: deterministic feasibility check
    ItineraryService->>DB: query / atomic commit
    DB-->>ItineraryService: canonical result
    ItineraryService-->>Client: typed DTO response
```
