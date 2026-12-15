# GET `/api/ports/{id}`

Get maritime port metadata and coordinates

```mermaid
sequenceDiagram
    participant Client
    participant ItineraryApi
    participant ItineraryService
    participant Engine as ItineraryFeasibilityEngine
    participant DB as PostgreSQL
    Client->>ItineraryApi: GET /api/ports/{id}
    ItineraryApi->>ItineraryService: authorize + validate
    ItineraryService->>Engine: deterministic feasibility check
    ItineraryService->>DB: query / atomic commit
    DB-->>ItineraryService: canonical result
    ItineraryService-->>Client: typed DTO response
```
