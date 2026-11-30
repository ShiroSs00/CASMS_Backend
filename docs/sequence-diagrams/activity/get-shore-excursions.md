# GET /shore-excursions

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService (read-only transaction)
    participant Repository as ShoreExcursionRepository
    participant DB as PostgreSQL

    Client->>Security: GET scheduled shore excursions with filters
    alt EXCURSION_READ denied
        Security-->>Client: 403
    else Authorized
        Security->>Controller: list(filters)
        Controller->>Service: list(filters)
        Service->>Repository: Load rows by stop, supplier, status or findAll
        Repository->>DB: SELECT matching ShoreExcursion rows
        DB-->>Repository: rows and references
        Repository-->>Service: candidate list
        Service->>Service: filter cruiseStop != null, assigned work scope and requested filters
        Service->>Service: map scheduled rows to ShoreExcursionResponse
        Service-->>Controller: occurrence responses
        Controller-->>Client: 200
    end
```

Catalog definitions are queried separately through `/shore-excursions/definitions`.
