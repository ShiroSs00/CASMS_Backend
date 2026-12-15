# POST /api/internal/ship-activities/{id}/activate

```mermaid
sequenceDiagram
    actor Client
    participant Auth as CoreSecurity and JWT
    participant API as CatalogApi
    participant Svc as SupplierContent.offeringTransition
    participant Store as CatalogStore and JdbcTemplate
    participant DB as PostgreSQL casms_core
    Client->>Auth: POST /api/internal/ship-activities/{id}/activate
    Auth->>DB: Load identity, role, version and supplier binding
    alt Missing or stale session
        Auth-->>Client: 401
    else Current principal
        Auth->>API: Invoke activateShipActivity
        API->>Svc: Principal and validated request shape
        Note over Svc,DB: Transaction with IAM write lock and fresh principal
        Svc->>Store: Check role and path and current role scope
        alt Forbidden role or unknown scoped object
            Store-->>Client: 403 or 404 through exception handling
        else Authorized
            Store->>DB: Validate request, revision and allowed lifecycle when applicable
            alt Invalid request or lifecycle constraint
                DB-->>Client: 400 or 409 through service/error handling
            else Success
                DB-->>Store: Scoped result or committed state
                API-->>Client: 200
            end
        end
    end
```

SHIP_INCLUDED is an onboard activity with no supplier. The tenant foreign keys prevent supplier rates and menus from referencing it.
