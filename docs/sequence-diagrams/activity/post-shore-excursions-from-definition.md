# POST /shore-excursions/from-definition

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService (@Transactional)
    participant Repository as ShoreExcursionRepository and related repositories
    participant DB as PostgreSQL

    Client->>Security: POST /shore-excursions/from-definition + bearer token
    alt EXCURSION_CREATE denied
        Security-->>Client: 403
    else Authorized
        Security->>Controller: validate ScheduleShoreExcursionRequest
        Controller->>Service: createFromDefinition(request)
        Service->>Repository: lock selectable definition by ID
        Repository->>DB: SELECT definition row
        DB-->>Repository: definition and references
        Repository-->>Service: definition
        alt Missing or ineligible definition
            Service-->>Client: 404 or business validation error
        else Eligible definition
            Service->>Service: copy name, supplier, destination and defaults into occurrence snapshot
            Service->>Repository: load stop, supplier, destination and validate existing operational rules
            Repository->>DB: SELECT references and operational constraints
            DB-->>Repository: referenced rows
            Repository-->>Service: references
            alt Invalid supplier, destination, time window, capacity or meeting point
                Service-->>Client: business validation error; transaction rolls back
            else Valid occurrence
                Service->>Repository: save occurrence with sourceDefinition link
                Repository->>DB: INSERT scheduled shore excursion
                DB-->>Repository: persisted occurrence
                Repository-->>Service: occurrence
                Service-->>Controller: ShoreExcursionResponse including definitionId
                Controller-->>Client: 201 Created
            end
        end
    end
```

The definition remains reusable. Later edits to the definition do not rewrite existing occurrence snapshots.

## Shore excursion catalog and scheduling

The controller enforces stop visibility before the transactional service. The repository takes a shared lock on the eligible definition and its joined references. Missing sources return 404 and ineligible sources return 422. The occurrence copies description, estimated duration and notes, and uses the actual call port. The supplied time window must cover the estimate. [Reviewed flow](../SHORE-EXCURSION-FLOWS.md).
