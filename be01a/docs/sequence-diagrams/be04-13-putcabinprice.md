# PUT /api/cruises/{id}/cabin-prices

- Role: OPERATIONS_MANAGER
- Summary: Upsert per-cabin-type price for cruise

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: PUT /api/cruises/{id}/cabin-prices
    CruiseApi->>CruisePlanningService: putCabinPrice()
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
