# PUT /api/cruises/{id}/teams & PUT /api/cruises/{id}/teams/batch

- Role: OPERATIONS_MANAGER
- Summary: Assign approved rental team(s) to cruise (single or atomic batch)

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: PUT /api/cruises/{id}/teams
    CruiseApi->>CruisePlanningService: assignTeam()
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
