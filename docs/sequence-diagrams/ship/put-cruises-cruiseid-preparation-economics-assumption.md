# PUT /cruises/{cruiseId}/preparation/economics-assumption

```mermaid
sequenceDiagram
    title PUT /cruises/{cruiseId}/preparation/economics-assumption — CruisePreparationController.saveForecastAssumption
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruises/{cruiseId}/preparation/economics-assumption + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saveForecastAssumption(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparationService.saveForecastAssumption()

    Note over Controller,Service: Source branch: if !canEditOperatingBudget(cruise, actor, review)
    Note over Controller,Service: Source branch: if input.revision() != before.revision()
    Note over Controller,Service: Source branch: if map == null || map.isEmpty()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
