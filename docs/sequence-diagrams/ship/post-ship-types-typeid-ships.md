# POST /ship-types/{typeId}/ships

```mermaid
sequenceDiagram
    title POST /ship-types/{typeId}/ships — ShipTypeController.createShip
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipTypeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /ship-types/{typeId}/ships + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createShip(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.createShip()

    Note over Controller,Service: Source branch: for JsonNode deck : manifest.path("decks")
    Note over Controller,Service: Source branch: if !hash.equals(record.getRequestHash())
    Note over Controller,Service: Source branch: if !type.isActive()
    Note over Controller,Service: Source branch: if authentication != null && authentication.getPrincipal(
    Note over Controller,Service: Source branch: if inserted == 0
    Note over Controller,Service: Source branch: if request.profile() != null && request.profile().classificationDate() != null
    Note over Controller,Service: Source branch: if shipId == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: IdempotencyRecordRepository.findByActorIdAndOperationAndIdempotencyKey()
            Service->>Repository: IdempotencyRecordRepository.reserveShipProvisioning()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
