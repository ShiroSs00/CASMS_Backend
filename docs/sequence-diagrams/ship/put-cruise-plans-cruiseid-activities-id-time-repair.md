# PUT /cruise-plans/{cruiseId}/activities/{id}/time-repair

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/activities/{id}/time-repair — CruiseScopedProgramsController.repairTime
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/activities/{id}/time-repair + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke repairTime(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: plans.recordOperationalEvent()

    Note over Controller,Service: Source branch: for String table : List.of("CruisePreparationSection", "CruiseStaff", "GuidanceSession")
    Note over Controller,Service: Source branch: if !context.canRepair()
    Note over Controller,Service: Source branch: if !input.endsAt().isAfter(input.startsAt()
    Note over Controller,Service: Source branch: if actor == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
