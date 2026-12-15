# GET /api/public/cruises

- Role: PUBLIC (anonymous + authenticated)
- Summary: Public cruise catalogue summary (anonymous)

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: GET /api/public/cruises
    CruiseApi->>CruisePlanningService: publicCruises()
    alt Valid authorization & domain invariants
        CruisePlanningService->>PostgreSQL: Query / persist BE04 tables
        PostgreSQL-->>CruisePlanningService: Result
        CruisePlanningService-->>CruiseApi: DTO response
        CruiseApi-->>Client: 2xx JSON
    else Violation (401/403/404/409/400)
        CruisePlanningService-->>CruiseApi: ApiError
        CruiseApi-->>Client: Error JSON
    end
```
