# GET `/api/route-legs`

List directional versioned route legs

```mermaid
sequenceDiagram
    participant Client
    participant ItineraryApi
    participant ItineraryService
    participant Engine as ItineraryFeasibilityEngine
    participant DB as PostgreSQL
    Client->>ItineraryApi: GET /api/route-legs
    ItineraryApi->>ItineraryService: authorize + validate
    ItineraryService->>Engine: deterministic feasibility check
    ItineraryService->>DB: query / atomic commit
    DB-->>ItineraryService: canonical result
    ItineraryService-->>Client: typed DTO response
```
