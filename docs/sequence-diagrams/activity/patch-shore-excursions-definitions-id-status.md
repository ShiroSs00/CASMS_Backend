# PATCH /shore-excursions/definitions/{id}/status

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService (@Transactional)
    participant Repository as ShoreExcursionRepository
    participant DB as PostgreSQL

    Client->>Security: PATCH definition status
    alt Manager role or EXCURSION_UPDATE missing
        Security-->>Client: 403
    else Authorized
        Security->>Controller: validate non-null status enum
        Controller->>Service: changeDefinitionStatus(id, status)
        Service->>Repository: lockById(id)
        Repository->>DB: SELECT row FOR UPDATE
        DB-->>Repository: definition row
        Repository-->>Service: definition
        alt Missing or scheduled occurrence ID
            Service-->>Controller: 404 / wrong-kind business error
        else Catalog definition
            Service->>Repository: save definition lifecycle status
            Repository->>DB: UPDATE definition_status
            DB-->>Repository: updated row
            Repository-->>Service: updated definition
            Service-->>Controller: definition DTO
            Controller-->>Client: 200 ApiResponse
        end
    end
```

The transition does not verify a supplier or alter prior scheduled occurrences. Only `ACTIVE` definitions pass the later schedule-from-definition check.
