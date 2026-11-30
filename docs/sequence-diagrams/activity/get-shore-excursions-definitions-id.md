# GET /shore-excursions/definitions/{id}

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService (read-only transaction)
    participant Repository as ShoreExcursionRepository
    participant DB as PostgreSQL

    Client->>Security: GET definition by ID
    alt EXCURSION_READ denied
        Security-->>Client: 403
    else Authorized
        Security->>Controller: getDefinition(id)
        Controller->>Service: getDefinition(id)
        Service->>Repository: findDefinitionById(id)
        Repository->>DB: SELECT row with destination and supplier
        DB-->>Repository: definition row or empty
        Repository-->>Service: Optional definition
        alt Missing or ID is a scheduled occurrence
            Service-->>Controller: 404 definition not found
        else Catalog definition
            Service->>Service: map row to ShoreExcursionDefinitionResponse
            Service-->>Controller: definition DTO
            Controller-->>Client: 200 ApiResponse
        end
    end
```
