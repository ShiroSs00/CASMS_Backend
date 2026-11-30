# POST /shore-excursions/definitions

`ACTIVITY_SERVICE_MANAGER` with `EXCURSION_CREATE` creates a reusable catalog definition. The request requires `excursionName` (legacy alias `name`), supplier and active destination IDs, positive estimated duration and required staff count. `defaultMeetingPoint` is optional guidance, not a scheduled pickup point. The supplier must exist; this endpoint does not verify or activate it. HTTP 201 returns the definition DTO.

```mermaid
sequenceDiagram
    actor Client
    participant Security as Spring Security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService
    participant Repo as JPA repositories
    participant DB as PostgreSQL
    Client->>Security: POST definition
    Security->>Controller: Authenticate and check role and authority
    Controller->>Service: Validated definition fields
    Note over Service,DB: Transactional create; no ship, cruise stop, schedule or operational meeting point is required.
    Service->>Repo: Load supplier and active destination
    Repo->>DB: Read existing master rows
    alt Missing supplier or destination is not active
        Service-->>Controller: 404 missing reference or business validation error
    else References valid
        Service->>Repo: Generate code and save DRAFT definition with destination FK
        Repo->>DB: INSERT ShoreExcursion
        Service-->>Controller: Saved ShoreExcursionDefinitionResponse
        Controller-->>Client: 201 ApiResponse
    end
```
