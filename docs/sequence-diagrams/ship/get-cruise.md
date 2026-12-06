# GET /cruise

```mermaid
sequenceDiagram
    title GET /cruise — CruiseController.list
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke list(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.list()
        Controller->>Service: service.listAssignedPublished()
        Controller->>Service: service.listOpenForSale()
        Controller->>Service: service.listReceivedForOperations()
        Controller->>Service: service.listVisibleForStaff()

    Note over Controller,Service: Source branch: if !hasCruiseRead || saleState != null
    Note over Controller,Service: Source branch: if CruisePlanOperationsAccess.financeOnly(auth)
    Note over Controller,Service: Source branch: if ids.isEmpty()) return Page.empty(pageable
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
