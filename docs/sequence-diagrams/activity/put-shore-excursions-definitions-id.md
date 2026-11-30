# PUT /shore-excursions/definitions/{id}

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService (@Transactional)
    participant Repository as ShoreExcursionRepository and destination/supplier repositories
    participant DB as PostgreSQL

    Client->>Security: PUT definition fields
    alt Manager role or EXCURSION_UPDATE missing
        Security-->>Client: 403
    else Authorized
        Security->>Controller: validate request DTO
        Controller->>Service: updateDefinition(id, request)
        Service->>Repository: lockById(id)
        Repository->>DB: SELECT definition FOR UPDATE
        DB-->>Repository: definition row
        Repository-->>Service: definition
        alt ID is not a catalog definition
            Service-->>Controller: 404 or wrong-kind business error
        else Definition exists
            Service->>Repository: resolve active destination and existing supplier
            Repository->>DB: SELECT referenced master rows
            DB-->>Repository: destination and supplier
            Repository-->>Service: references
            alt Invalid fields or missing destination
                Service-->>Controller: validation error; transaction rolls back
            else Valid
                Service->>Repository: save changed definition defaults
                Note over Service,DB: Existing scheduled occurrences retain their copied snapshot values.
                Repository->>DB: UPDATE definition row
                DB-->>Repository: updated row
                Service-->>Controller: definition DTO
                Controller-->>Client: 200 ApiResponse
            end
        end
    end
```
