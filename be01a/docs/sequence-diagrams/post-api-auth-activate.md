# POST /api/auth/activate

```mermaid
sequenceDiagram
    actor Client
    participant Security as CoreSecurity
    participant API as CoreApi
    participant Service as IAM service and policy
    participant Store as JDBC data access
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/auth/activate
    Security->>API: Permit public mapping
    API->>Service: activate with validated path/body
    Note over Service,DB: AccountService.activate → AccountDirectory → user_invite and app_user in one transaction. Consume invite, replace BCrypt hash, activate and revoke stale tokens.
    Service->>Store: Execute authorized persistence operation
    Store->>DB: Parameterized SQL
    DB-->>Store: Result or constraint violation
    Store-->>Service: Result
    Service-->>API: Outcome
    API-->>Client: 204
```

400 invalid or expired invite; 409 constraint conflict.
