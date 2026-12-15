# POST /api/cruises/{id}/economics

- Role: OPERATIONS_MANAGER / CRUISE_MANAGER
- Summary: Evaluate multi-cabin-type economics and break-even

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: POST /api/cruises/{id}/economics
    CruiseApi->>CruisePlanningService: economics()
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
