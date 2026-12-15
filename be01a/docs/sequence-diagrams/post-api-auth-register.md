# POST /api/auth/register

```mermaid
sequenceDiagram
    actor Client
    participant Security as CoreSecurity
    participant API as CoreApi
    participant Service as IAM service and policy
    participant Store as JDBC data access
    participant DB as PostgreSQL casms_core
    Client->>Security: POST /api/auth/register
    Security->>API: Permit public mapping
    API->>Service: register with validated path/body
    Note over Service,DB: AccountService.register → AccountDirectory → app_user. Require explicit PASSENGER and BCrypt password.
    Service->>Store: Execute authorized persistence operation
    Store->>DB: Parameterized SQL
    DB-->>Store: Result or constraint violation
    Store-->>Service: Result
    Service-->>API: Outcome
    API-->>Client: 201 ID
```

400 invalid role or body; 409 duplicate username.

Public registration accepts only explicit PASSENGER. The other five human roles and unknown device roles return 400 before user creation.
