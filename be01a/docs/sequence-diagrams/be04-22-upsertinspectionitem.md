# PUT /api/cruises/{id}/inspection/items

- Role: SHIP_MANAGER / OPERATIONS_MANAGER
- Summary: Upsert T-3 ship inspection checklist item

```mermaid
sequenceDiagram
    participant Client
    participant CruiseApi
    participant CruisePlanningService
    participant PostgreSQL
    Client->>CruiseApi: PUT /api/cruises/{id}/inspection/items
    CruiseApi->>CruisePlanningService: upsertInspectionItem()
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
