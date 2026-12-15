# POST /api/cruises/{id}/offerings

- Role: OPERATIONS_MANAGER
- Summary: Attach commercial or ship-included offering to cruise

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: POST /api/cruises/{id}/offerings
    CruiseApi->>CruisePlanningService: addOffering()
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
