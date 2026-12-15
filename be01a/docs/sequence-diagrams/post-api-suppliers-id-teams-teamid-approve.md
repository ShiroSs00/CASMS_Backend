# POST /api/suppliers/{id}/teams/{teamId}/approve

```mermaid
sequenceDiagram
    actor Client
    participant Auth as CoreSecurity and JWT
    participant API as CatalogApi
    participant Svc as CommercialCatalog.teamTransition
    participant Store as CatalogStore and JdbcTemplate
    participant DB as PostgreSQL casms_core
    Client->>Auth: POST /api/suppliers/{id}/teams/{teamId}/approve
    Auth->>DB: Load identity, role, version and supplier binding
    alt Missing or stale session
        Auth-->>Client: 401
    else Current principal
        Auth->>API: Invoke approveTeam
        API->>Svc: Principal and validated request shape
        Note over Svc,DB: Transaction with IAM write lock and fresh principal
        Svc->>Store: Check role and path and current role scope
        alt Forbidden role or unknown scoped object
            Store-->>Client: 403 or 404 through exception handling
        else Authorized
            Store->>DB: OPS verifies approved contract and independent proposed daily rate
            alt Invalid request or lifecycle constraint
                DB-->>Client: 400 or 409 through service/error handling
            else Success
                DB-->>Store: Scoped result or committed state
                API-->>Client: 200
            end
        end
    end
```

The successor references the previous team. OPS approval applies in the successor contract interval and never overwrites historical daily prices. Mutations serialize on the IAM write lock.
