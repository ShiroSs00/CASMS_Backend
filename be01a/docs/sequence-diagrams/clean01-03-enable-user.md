# POST /api/admin/users/{id}/enable

- Scope: `ADMIN` only
- Handler: `RbacAdminApi.enableUser`
- Purpose: Re-enable a DISABLED account with valid credential and supplier binding without restoring prior JWTs or revoked operational assignments.

```mermaid
sequenceDiagram
    actor Admin as ADMIN
    participant API as RbacAdminApi
    participant Svc as AccountService
    participant DB as PostgreSQL (casms_core)

    Admin->>API: POST /api/admin/users/{id}/enable
    API->>Svc: enableUser(actor, id)
    Svc->>Svc: policy.requireAdministration(actor)
    Svc->>DB: UPDATE app_user SET auth_version = auth_version WHERE id = :id (acquires identity_write_lock)
    alt User not found
        Svc-->>Admin: 404 Not Found
    else Already ACTIVE
        Svc-->>Admin: 200 OK (idempotent AdminUserStatusView)
    else PENDING account
        Svc-->>Admin: 409 Conflict (ACCOUNT_PENDING_ACTIVATION)
    else Missing password_hash
        Svc-->>Admin: 409 Conflict (CREDENTIAL_REQUIRED)
    else SUPPLIER without ACTIVE supplier binding
        Svc-->>Admin: 409 Conflict (SUPPLIER_INACTIVE)
    else Valid DISABLED account
        Svc->>DB: UPDATE app_user SET status = ACTIVE (V1 trigger bumps auth_version; old JWTs stay invalid)
        DB-->>Svc: Committed
        Svc-->>Admin: 200 OK (AdminUserStatusView)
    end
```
