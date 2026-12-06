# POST /ships/{shipId}/models/imports

```mermaid
sequenceDiagram
    title POST /ships/{shipId}/models/imports — ShipModelController.importByCode
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipModelController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /ships/{shipId}/models/imports + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke importByCode(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: importService.importByCode()

    Note over Controller,Service: Source branch: if bundle == null || bundle.isEmpty() || bundle.getSize() > 2L * 1024 * 1024 * 1024
    Note over Controller,Service: Source branch: if existing == null
    Note over Controller,Service: Source branch: if existing == null && !matches.isEmpty()
    Note over Controller,Service: Source branch: if existing == null) requireAuthority(authentication, "SHIP_MODEL_CREATE"
    Note over Controller,Service: Source branch: if existing.getStatus() == ShipModelStatus.READY
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResponseStatusException; HTTP mapping requires exception-handler review
    end
```
