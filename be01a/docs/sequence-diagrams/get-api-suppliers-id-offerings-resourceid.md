# GET /api/suppliers/{id}/offerings/{resourceId}

```mermaid
sequenceDiagram
    actor Client
    participant Auth as CoreSecurity and JWT
    participant API as CatalogApi
    participant Svc as SupplierContent.readInternal
    participant Store as CatalogStore and JdbcTemplate
    participant DB as PostgreSQL casms_core
    Client->>Auth: GET /api/suppliers/{id}/offerings/{resourceId}
    Auth->>DB: Load identity, role, version and supplier binding
    alt Missing or stale session
        Auth-->>Client: 401
    else Current principal
        Auth->>API: Invoke internalOffering
        API->>Svc: Principal and validated request shape
        Note over Svc,DB: Read-only scoped lookup
        Svc->>Store: Check role and path and current role scope
        alt Forbidden role or unknown scoped object
            Store-->>Client: 403 or 404 through exception handling
        else Authorized
            Store->>DB: Read permitted scoped result
            alt Invalid request or lifecycle constraint
                DB-->>Client: 400 or 409 through service/error handling
            else Success
                DB-->>Store: Scoped result or committed state
                API-->>Client: 200
            end
        end
    end
```

Internal detail is ASM only. OPS and SHIP_MANAGER receive planning projections on the corresponding list route. A guessed resource under the wrong parent returns 404.
