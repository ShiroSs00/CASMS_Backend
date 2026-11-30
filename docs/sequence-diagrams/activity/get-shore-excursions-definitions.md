# GET /shore-excursions/definitions

```mermaid
sequenceDiagram
    actor Client
    participant Security as JWT and method security
    participant Controller as ShoreExcursionController
    participant Service as ShoreExcursionService (read-only transaction)
    participant Repository as ShoreExcursionRepository
    participant DB as PostgreSQL

    Client->>Security: GET definitions with filters and page/size
    alt EXCURSION_READ denied
        Security-->>Client: 403
    else Authorized
        Security->>Controller: validate keyword, page and size
        Controller->>Service: listDefinitions(filters, pageable)
        Service->>Repository: findDefinitions(filters, pageable)
        Repository->>DB: Bound paged query over rows with cruise_stop_id IS NULL
        Note over Repository,DB: Optional port filter resolves destination through PortDestinationAccess; count query mirrors filters.
        DB-->>Repository: Catalog page and total count
        Repository-->>Service: Page<ShoreExcursion>
        Service->>Service: map definitions to catalog DTOs
        Service-->>Controller: Page<ShoreExcursionDefinitionResponse>
        Controller-->>Client: 200 ApiResponse with Page data
    end
```

This endpoint lists reusable definitions only; scheduled occurrences are excluded.
