# PUT /cruises/{cruiseId}/preparation/cost-lines

```mermaid
sequenceDiagram
    title PUT /cruises/{cruiseId}/preparation/cost-lines — CruisePreparationController.saveCostLine
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePreparationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruises/{cruiseId}/preparation/cost-lines + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saveCostLine(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: preparationService.saveCostLine()

    Note over Controller,Service: Source branch: if !"CRUISE_MANAGER".equals(current.ownerRole())
    Note over Controller,Service: Source branch: if !canEditOperatingBudget(cruise, actor, planReview(cruiseId))
    Note over Controller,Service: Source branch: if input.changeReason() == null || input.changeReason().isBlank()
    Note over Controller,Service: Source branch: if input.lineKey() == null
    Note over Controller,Service: Source branch: if input.revision() != 0) throw staleCostLine(
    Note over Controller,Service: Source branch: if input.revision() != current.revision() || !"DRAFT".equals(current.status())) throw staleCostLine(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
