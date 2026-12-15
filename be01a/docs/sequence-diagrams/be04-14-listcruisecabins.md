# GET /api/cruises/{id}/cabins

- Role: OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER
- Summary: List cruise cabin inventory snapshots

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: GET /api/cruises/{id}/cabins
    CruiseApi->>CruisePlanningService: listCruiseCabins()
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
