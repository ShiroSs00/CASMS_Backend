# PATCH /shore-excursions/definitions/{id}/destination

```mermaid
sequenceDiagram
    title PATCH /shore-excursions/definitions/{id}/destination — ShoreExcursionController.linkDefinitionDestination
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShoreExcursionController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PATCH /shore-excursions/definitions/{id}/destination + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke linkDefinitionDestination(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: shoreExcursionService.getDefinition()
        Controller->>Service: shoreExcursionService.linkDefinitionDestination()

    Note over Controller,Service: Source branch: if destination.getStatus() != DestinationStatus.ACTIVE
    Note over Controller,Service: Source branch: if excursion.getDestination() != null
    Note over Controller,Service: Source branch: if excursion.getDestination().getDestinationId().equals(destinationId)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShoreExcursionRepository.lockById()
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
