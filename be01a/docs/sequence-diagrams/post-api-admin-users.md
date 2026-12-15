# POST /api/admin/users

```mermaid
sequenceDiagram
    actor Client
    participant Security as CoreSecurity
    participant API as CoreApi
    participant Service as IAM service and policy
    participant Store as JDBC data access
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/admin/users
    Security->>Store: Verify signed token and load current user/supplier scope
    Store->>DB: Read IAM state
    DB-->>Store: Current role, version, status and binding
    alt Missing, expired or stale token
        Security-->>Client: 401
    else Authenticated
        Security->>API: Pass current CorePrincipal
    end
    API->>Service: invite with validated path/body
    Note over Service,DB: AccountService.invite → IamPolicy → AccountDirectory. Insert pending user, applicable supplier binding and digest-only invite in one transaction.
    Service->>Store: Execute authorized persistence operation
    Store->>DB: Parameterized SQL
    DB-->>Store: Result or constraint violation
    Store-->>Service: Result
    Service-->>API: Outcome
    API-->>Client: 201 one-time invitation with no-store
```

400 invalid binding shape; 401 anonymous; 403 role denied; 404 supplier missing/inactive; 409 duplicate username.

