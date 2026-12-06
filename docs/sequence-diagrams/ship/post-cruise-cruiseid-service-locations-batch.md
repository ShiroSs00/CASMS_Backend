# POST /cruise/{cruiseId}/service-locations/batch

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/service-locations/batch — CruiseServiceLocationController.proposeBatch
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceLocationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/service-locations/batch + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke proposeBatch(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.proposeBatch()

    Note over Controller,Service: Source branch: for BatchItem item : items
    Note over Controller,Service: Source branch: if !(receipt.get("response_payload") instanceof String json) || json.isBlank()
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(serviceActive)
    Note over Controller,Service: Source branch: if !asm(actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !deckValid
    Note over Controller,Service: Source branch: if !handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !hash.equals(receipt.get("request_hash"))
    Note over Controller,Service: Source branch: if !rowErrors.isEmpty()
    Note over Controller,Service: Source branch: if !seenServices.add(svcId)
    Note over Controller,Service: Source branch: if Boolean.TRUE.equals(alreadySent)
    Note over Controller,Service: Source branch: if changed == 0
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.DRAFT || cruise.getShip() == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
