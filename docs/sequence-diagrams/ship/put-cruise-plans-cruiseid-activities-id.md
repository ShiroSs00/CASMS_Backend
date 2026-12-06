# PUT /cruise-plans/{cruiseId}/activities/{id}

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/activities/{id} — CruiseScopedProgramsController.update
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/activities/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke update(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: activities.activity()
        Controller->>Service: activities.updateActivity()

    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireActivity(id
    Note over Controller,Service: Source branch: if a.getRequiredStaffCount() == null || a.getRequiredStaffCount() < 1
    Note over Controller,Service: Source branch: if a.getStatus() != OnboardActivityStatus.PLANNED
    Note over Controller,Service: Source branch: if a.isCatalogEntry()
    Note over Controller,Service: Source branch: if currency == null) currency = activityCurrency(null, a.getCurrencyCode()
    Note over Controller,Service: Source branch: if input.getCapacity() != null && input.getCapacity() < allocated
    Note over Controller,Service: Source branch: if input.getMeetingPoint() != null
    Note over Controller,Service: Source branch: if input.getRequiredStaffCount() != null
    Note over Controller,Service: Source branch: if input.getRequiredStaffCount() < 1) throw new IllegalArgumentException("Số nhân viên phục vụ phải từ 1 trở lên."
    Note over Controller,Service: Source branch: if timeChanged) requireActivitySlot(a
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
