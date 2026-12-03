# PUT /cruises/{cruiseId}/regulations/private/{regulationId}

```mermaid
sequenceDiagram
    title PUT /cruises/{cruiseId}/regulations/private/{regulationId} — CruiseRegulationController.updatePrivate
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseRegulationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruises/{cruiseId}/regulations/private/{regulationId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updatePrivate(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: cruiseRegulationService.updatePrivate()

    Note over Controller,Service: Source branch: if !Objects.equals(regulation.getRevision(), expectedRevision)
    Note over Controller,Service: Source branch: if !cruiseId.equals(regulation.getOwningCruiseId())
    Note over Controller,Service: Source branch: if !privateScope(cruise, actor)
    Note over Controller,Service: Source branch: if auth == null || !(auth.getPrincipal() instanceof CasmsPrincipal actor)
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.DRAFT
    Note over Controller,Service: Source branch: if regulation.getStatus() != RegulationStatus.DRAFT
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
