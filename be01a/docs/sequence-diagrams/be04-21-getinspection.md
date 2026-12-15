# GET /api/cruises/{id}/inspection

- Role: OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER
- Summary: Get T-3 ship inspection scaffold

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: GET /api/cruises/{id}/inspection
    CruiseApi->>CruisePlanningService: getInspection()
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
