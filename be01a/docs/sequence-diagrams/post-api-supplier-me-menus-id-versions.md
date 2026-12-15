# POST /api/supplier/me/menus/{id}/versions

```mermaid
sequenceDiagram
    actor Client
    participant Auth as CoreSecurity and JWT
    participant API as CatalogApi
    participant Svc as SupplierContent.version
    participant Store as CatalogStore and JdbcTemplate
    participant DB as PostgreSQL casms_core
    Client->>Auth: POST /api/supplier/me/menus/{id}/versions
    Auth->>DB: Load identity, role, version and supplier binding
    alt Missing or stale session
        Auth-->>Client: 401
    else Current principal
        Auth->>API: Invoke newVersion
        API->>Svc: Principal and validated request shape
        Note over Svc,DB: Transaction with IAM write lock and fresh principal
        Svc->>Store: Check role and current db supplier binding
        alt Forbidden role or unknown scoped object
            Store-->>Client: 403 or 404 through exception handling
        else Authorized
            Store->>DB: Copy latest draftable content into successor; prior publication remains unchanged
            alt Invalid request or lifecycle constraint
                DB-->>Client: 400 or 409 through service/error handling
            else Success
                DB-->>Store: Scoped result or committed state
                API-->>Client: 201
            end
        end
    end
```

Inactive products cannot be added or edited or used in new publication. A failed publication rolls back any retirement of the active menu. Previously published snapshots are unchanged.
