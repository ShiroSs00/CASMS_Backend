# PUT /ship-types/{typeId}/model

```mermaid
sequenceDiagram
    title PUT /ship-types/{typeId}/model — ShipTypeController.updateStored
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipTypeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /ship-types/{typeId}/model + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateStored(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.replaceStoredModel()

    Note over Controller,Service: Source branch: if !Objects.equals(type.getAssetVersion(), version)
    Note over Controller,Service: Source branch: if !Objects.equals(type.getModelKey(), modelKey)
    Note over Controller,Service: Source branch: if !ShipDeckCount.isValid(decks) || decks < manifest.path("decks").size()
    Note over Controller,Service: Source branch: if !invalidFields.isEmpty()) throw invalid(String.join(", ", invalidFields)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
