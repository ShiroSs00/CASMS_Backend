# GET /api/cruises/{id}/assignments

```mermaid
sequenceDiagram
  Actor->>CruiseApi: GET /api/cruises/{id}/assignments
  CruiseApi->>CruisePlanningService: listAssignments(actor, id)
  CruisePlanningService->>PostgreSQL: SELECT * FROM cruise_manager WHERE cruise_id=?
  CruisePlanningService-->>Actor: 200 List<CruiseManagerView>
```
