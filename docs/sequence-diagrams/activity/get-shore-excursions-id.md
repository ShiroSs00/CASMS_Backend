# GET /shore-excursions/{id}

```mermaid
sequenceDiagram
    title GET /shore-excursions/{id} — ShoreExcursionController.detail
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShoreExcursionController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /shore-excursions/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke detail(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: shoreExcursionService.detail()

    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireExcursion(id
    Note over Controller,Service: Source branch: if row.getCruiseStop() == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws EntityNotFoundException; HTTP mapping requires exception-handler review
    end
```
