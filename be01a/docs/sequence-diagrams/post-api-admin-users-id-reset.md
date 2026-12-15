# POST /api/admin/users/{id}/reset

```mermaid
sequenceDiagram
    actor Client
    participant Security as CoreSecurity
    participant API as CoreApi
    participant Service as IAM service and policy
    participant Store as JDBC data access
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/admin/users/{id}/reset
    Security->>Store: Verify signed token and load current user/supplier scope
    Store->>DB: Read IAM state
    DB-->>Store: Current role, version, status and binding
    alt Missing, expired or stale token
        Security-->>Client: 401
    else Authenticated
        Security->>API: Pass current CorePrincipal
    end
    API->>Service: reset with validated path/body
    Note over Service,DB: AccountService.reset → IamPolicy → AccountDirectory. Rotate one-time invitation in one transaction.
    Service->>Store: Execute authorized persistence operation
    Store->>DB: Parameterized SQL
    DB-->>Store: Result or constraint violation
    Store-->>Service: Result
    Service-->>API: Outcome
    API-->>Client: 200 one-time invitation with no-store
```

401 anonymous; 403 role denied; 404 missing account.
