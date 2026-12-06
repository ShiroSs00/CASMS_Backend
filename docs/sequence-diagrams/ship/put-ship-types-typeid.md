# PUT /ship-types/{typeId}

```mermaid
sequenceDiagram
    title PUT /ship-types/{typeId} — ShipTypeController.update
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipTypeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /ship-types/{typeId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke update(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.replaceModel()

    Note over Controller,Service: Source branch: if !Objects.equals(type.getAssetVersion(), version)
    Note over Controller,Service: Source branch: if !Objects.equals(type.getModelKey(), modelKey)
    Note over Controller,Service: Source branch: if bundle == null || bundle.isEmpty() || bundle.getSize() > 2L * 1024 * 1024 * 1024
    Note over Controller,Service: Source branch: if modelKey == null || modelKey.length() > 80 || !modelKey.matches("[a-z0-9-]+")
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResponseStatusException; HTTP mapping requires exception-handler review
    end
```
