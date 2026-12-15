# GET /api/admin/users

- Scope: `ADMIN` only
- Handler: `RbacAdminApi.listUsers`
- Purpose: Paginated admin account directory with search, role/status filter, stable sort, supplier binding, and active assignment counts (zero credential/token leakage).

```mermaid
sequenceDiagram
    actor Admin as ADMIN
    participant API as RbacAdminApi
    participant Svc as AccountService
    participant DB as PostgreSQL (casms_core)

    Admin->>API: GET /api/admin/users?q=&role=&status=&page=0&size=20&sort=username,asc
    API->>Svc: listUsers(actor, q, role, status, page, size, sort)
    Svc->>Svc: policy.requireAdministration(actor)
    alt Unauthorized or Non-ADMIN
        Svc-->>Admin: 401 / 403
    else Invalid page, size, status, or sort
        Svc-->>Admin: 400 Bad Request
    else Authorized ADMIN
        Svc->>DB: SELECT count(*) + paginated app_user LEFT JOIN supplier_account/supplier + active assignment counts
        DB-->>Svc: total + AdminUserSummary rows
        Svc-->>Admin: 200 OK (AdminUserPage)
    end
```
