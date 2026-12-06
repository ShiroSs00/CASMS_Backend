# GET /ship-types/{typeId}/ships/provisioning/{requestKey}

```mermaid
sequenceDiagram
    title GET /ship-types/{typeId}/ships/provisioning/{requestKey} — ShipTypeController.provisioningResult
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipTypeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /ship-types/{typeId}/ships/provisioning/{requestKey} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke provisioningResult(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.provisioningResult()

    Note over Controller,Service: Source branch: if !typeId.equals(ship.getShipTypeId())
    Note over Controller,Service: Source branch: if authentication != null && authentication.getPrincipal(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: IdempotencyRecordRepository.findByActorIdAndOperationAndIdempotencyKey()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
