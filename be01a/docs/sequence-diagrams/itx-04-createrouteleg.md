# POST `/api/route-legs`

Create directional versioned route leg with provenance

```mermaid
sequenceDiagram
    participant Client
    participant ItineraryApi
    participant ItineraryService
    participant Engine as ItineraryFeasibilityEngine
    participant DB as PostgreSQL
    Client->>ItineraryApi: POST /api/route-legs
    ItineraryApi->>ItineraryService: authorize + validate
    ItineraryService->>Engine: deterministic feasibility check
    ItineraryService->>DB: query / atomic commit
    DB-->>ItineraryService: canonical result
    ItineraryService-->>Client: typed DTO response
```
