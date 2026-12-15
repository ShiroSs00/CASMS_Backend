# GET /api/auth/me

```mermaid
sequenceDiagram
    actor Client
    participant Security as CoreSecurity
    participant API as CoreApi
    participant Service as IAM service and policy
    participant Store as JDBC data access
    participant DB as PostgreSQL casms_core
    Client->>Security: GET /api/auth/me
    Security->>Store: Verify signed token and load current user/supplier scope
    Store->>DB: Read IAM state
    DB-->>Store: Current role, version, status and binding
    alt Missing, expired or stale token
        Security-->>Client: 401
    else Authenticated
        Security->>API: Pass current CorePrincipal
    end
    Note over API: Return current principal fields
    API-->>Client: 200 identity and nullable supplierId
```

401 invalid or stale token.
