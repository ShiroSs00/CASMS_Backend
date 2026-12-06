# POST /shore-excursions/from-definition

```mermaid
sequenceDiagram
    title POST /shore-excursions/from-definition — ShoreExcursionController.createFromDefinition
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShoreExcursionController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /shore-excursions/from-definition + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createFromDefinition(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: shoreExcursionService.createFromDefinition()

    Note over Controller,Service: Source branch: if definition.getDefinitionStatus(
    Note over Controller,Service: Source branch: if definition.getDestination() == null
    Note over Controller,Service: Source branch: if scheduled.maximumCapacity() == null
    Note over Controller,Service: Source branch: if scheduled.price() == null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShoreExcursionRepository.lockById()
            Service->>Repository: ShoreExcursionRepository.lockSelectableDefinition()
            Service->>Repository: ShoreExcursionRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
