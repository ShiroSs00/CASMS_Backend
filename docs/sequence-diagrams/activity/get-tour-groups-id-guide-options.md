# GET /tour-groups/{id}/guide-options

```mermaid
sequenceDiagram
    title GET /tour-groups/{id}/guide-options — TourGroupController.guideOptions
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as TourGroupController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /tour-groups/{id}/guide-options + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke guideOptions(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: tourGroupService.guideOptions()

    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireGroup(id
    Note over Controller,Service: Source branch: if conflict
    Note over Controller,Service: Source branch: if group.getPlannedDepartureTime() == null || group.getPlannedReturnTime() == null
    Note over Controller,Service: Source branch: if group.getShoreExcursion() == null || group.getShoreExcursion().getCruiseStop() == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
