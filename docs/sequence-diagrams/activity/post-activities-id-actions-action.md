# POST /activities/{id}/actions/{action}

```mermaid
sequenceDiagram
    title POST /activities/{id}/actions/{action} — ActivityController.lifecycle
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ActivityController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /activities/{id}/actions/{action} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke lifecycle(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.lifecycle()

    Note over Controller,Service: Source branch: for Registration reg : existing
    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireActivity(id
    Note over Controller,Service: Source branch: if a.getCruise() != null && a.getCruise().getStatus() == CruiseStatus.DRAFT
    Note over Controller,Service: Source branch: if a.getStartTime().isAfter(Instant.now())
    Note over Controller,Service: Source branch: if a.getStatus() != OnboardActivityStatus.IN_PROGRESS
    Note over Controller,Service: Source branch: if a.getStatus() != OnboardActivityStatus.OPEN && a.getStatus() != OnboardActivityStatus.FULL
    Note over Controller,Service: Source branch: if a.getStatus() != OnboardActivityStatus.PLANNED
    Note over Controller,Service: Source branch: if a.getStatus() == OnboardActivityStatus.COMPLETED || a.getStatus() == OnboardActivityStatus.CANCELLED
    Note over Controller,Service: Source branch: if a.isCatalogEntry()
    Note over Controller,Service: Source branch: if existing != null
    Note over Controller,Service: Source branch: if reg.getStatus(
    Note over Controller,Service: Source branch: switch action
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws UnsupportedOperationException; HTTP mapping requires exception-handler review
    end
```
