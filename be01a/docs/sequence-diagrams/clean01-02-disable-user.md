# POST /api/admin/users/{id}/disable

- Scope: `ADMIN` only
- Handler: `RbacAdminApi.disableUser`
- Purpose: Disable an account without hard-delete, enforcing last-active-ADMIN safety, active operational assignment blockers, and session/token revocation.

```mermaid
sequenceDiagram
    actor Admin as ADMIN
    participant API as RbacAdminApi
    participant Svc as AccountService
    participant DB as PostgreSQL (casms_core)

    Admin->>API: POST /api/admin/users/{id}/disable
    API->>Svc: disableUser(actor, id)
    Svc->>Svc: policy.requireAdministration(actor)
    Svc->>DB: UPDATE app_user SET auth_version = auth_version WHERE id = :id (acquires identity_write_lock)
    alt User not found
        Svc-->>Admin: 404 Not Found
    else Already DISABLED
        Svc->>DB: DELETE FROM user_invite WHERE user_id = :id
        Svc-->>Admin: 200 OK (idempotent AdminUserStatusView)
    else Last ACTIVE ADMIN
        Svc-->>Admin: 409 Conflict (LAST_ACTIVE_ADMIN)
    else Active ship or non-terminal cruise assignment
        Svc-->>Admin: 409 Conflict (OPERATIONAL_BLOCKER + blockers[])
    else Safe to disable
        Svc->>DB: DELETE user_invite; UPDATE offline_session REVOKED; UPDATE app_user SET status = DISABLED (V1 trigger bumps auth_version)
        DB-->>Svc: Committed
        Svc-->>Admin: 200 OK (AdminUserStatusView)
    end
```
