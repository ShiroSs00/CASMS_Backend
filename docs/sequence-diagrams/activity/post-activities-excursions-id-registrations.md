# POST /activities/excursions/{id}/registrations

```mermaid
sequenceDiagram
    title POST /activities/excursions/{id}/registrations — ActivityController.registerExcursion
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ActivityController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /activities/excursions/{id}/registrations + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke registerExcursion(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: registrationRecovery.register()

    Note over Controller,Service: Source branch: if !hash.equals(previous.get().hash())
    Note over Controller,Service: Source branch: if normalized.isEmpty() || normalized.length() > 100
    Note over Controller,Service: Source branch: if previous.isPresent()
    Note over Controller,Service: Source branch: if suppliedKey == null) return create(actor, kind, passenger, resource, count
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
