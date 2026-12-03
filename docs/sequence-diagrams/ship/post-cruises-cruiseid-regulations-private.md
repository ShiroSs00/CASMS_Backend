# POST /cruises/{cruiseId}/regulations/private

```mermaid
sequenceDiagram
    title POST /cruises/{cruiseId}/regulations/private — CruiseRegulationController.createPrivate
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseRegulationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruises/{cruiseId}/regulations/private + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createPrivate(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: cruiseRegulationService.createPrivate()

    Note over Controller,Service: Source branch: if !privateScope(cruise, actor)
    Note over Controller,Service: Source branch: if auth == null || !(auth.getPrincipal() instanceof CasmsPrincipal actor)
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.DRAFT
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseRegulationRepository.saveAndFlush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
