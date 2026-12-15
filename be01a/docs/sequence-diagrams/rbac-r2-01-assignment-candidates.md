# GET /api/assignments/candidates

- Scope: `CRUISE_MANAGER` (`role=ACTIVITY_SERVICE_MANAGER` only) and `OPERATIONS_MANAGER` (`role IN {CRUISE_MANAGER, SHIP_MANAGER, STAFF_MANAGER}`)
- Handler: `RbacAdminApi.assignmentCandidates`
- Purpose: Action-scoped directory of ACTIVE assignment candidates returning only `{id, username, role, eligible}` without exposing `/api/admin/users` or credentials.

```mermaid
sequenceDiagram
    actor Actor as CRUISE_MANAGER / OPERATIONS_MANAGER
    participant API as RbacAdminApi
    participant Svc as AccountService
    participant DB as PostgreSQL (casms_core)

    Actor->>API: GET /api/assignments/candidates?role=&q=&page=0&size=20
    API->>Svc: listAssignmentCandidates(actor, role, q, page, size)
    alt Unauthenticated
        Svc-->>Actor: 401 Unauthorized
    else Invalid page/size or missing role
        Svc-->>Actor: 400 Bad Request
    else Actor role not permitted for requested target role
        Svc-->>Actor: 403 Forbidden
    else Authorized scoped lookup
        Svc->>DB: SELECT id, username, role FROM app_user WHERE status = 'ACTIVE' AND role = :role
        DB-->>Svc: Active candidate rows
        Svc-->>Actor: 200 OK (AssignmentCandidatePage)
    end
```
