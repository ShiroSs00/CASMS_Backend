# POST /cruise/{cruiseId}/service-locations/{serviceId}/review

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/service-locations/{serviceId}/review — CruiseServiceLocationController.review
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceLocationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/service-locations/{serviceId}/review + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke review(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.review()

    Note over Controller,Service: Source branch: if !confirm && (note == null || note.isBlank())
    Note over Controller,Service: Source branch: if !handoffs.asmHandoffCompleted(cruiseId)
    Note over Controller,Service: Source branch: if !hasVerifiedPlacement
    Note over Controller,Service: Source branch: if !shipManager(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if changed == 0
    Note over Controller,Service: Source branch: if confirm
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.DRAFT || cruise.getShip() == null
    Note over Controller,Service: Source branch: if openStaffing != null && openStaffing.asmProgramWorkflow(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
