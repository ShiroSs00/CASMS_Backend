# POST /ship-types/from-stored

```mermaid
sequenceDiagram
    title POST /ship-types/from-stored — ShipTypeController.createStored
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipTypeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /ship-types/from-stored + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createStored(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.createFromStored()

    Note over Controller,Service: Source branch: if !ShipDeckCount.isValid(decks) || decks < manifest.path("decks").size()
    Note over Controller,Service: Source branch: if !existing.isEmpty()
    Note over Controller,Service: Source branch: if !invalidFields.isEmpty()) throw invalid(String.join(", ", invalidFields)
    Note over Controller,Service: Source branch: if existing.size() == 1 && modelKey.equals(type.getModelKey()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShipTypeRepository.findByCodeOrModelKey()
            Service->>Repository: ShipTypeRepository.saveAndFlush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
