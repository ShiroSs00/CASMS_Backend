# GET /ships/{shipId}/operational-profile/history

```mermaid
sequenceDiagram
    title GET /ships/{shipId}/operational-profile/history — ShipOperationalRecordController.history
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipOperationalRecordController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /ships/{shipId}/operational-profile/history + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke history(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.history()

    Note over Controller,Service: Source branch: if actor == null || !ships.isManagedBy(shipId, actor)
    Note over Controller,Service: Source branch: if json == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
