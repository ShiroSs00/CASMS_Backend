# POST /api/auth/login

```mermaid
sequenceDiagram
    actor Client
    participant Security as CoreSecurity
    participant API as CoreApi
    participant Service as IAM service and policy
    participant Store as JDBC data access
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/auth/login
    Security->>API: Permit public mapping
    API->>Service: login with validated path/body
    Note over Service,DB: AccountService.login → AccountDirectory → app_user, supplier_account, supplier. BCrypt and active scope check, issue signed token.
    Service->>Store: Execute authorized persistence operation
    Store->>DB: Parameterized SQL
    DB-->>Store: Result or constraint violation
    Store-->>Service: Result
    Service-->>API: Outcome
    API-->>Client: 200 access token with no-store
```

400 invalid body; 401 invalid credentials or inactive scope.
