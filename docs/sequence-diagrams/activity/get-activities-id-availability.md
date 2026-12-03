# GET /activities/{id}/availability

```mermaid
sequenceDiagram
    title GET /activities/{id}/availability — ActivityController.availability
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ActivityController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /activities/{id}/availability + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke availability(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.availabilityDetail()

    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireActivity(id
    Note over Controller,Service: Source branch: if a.getEndTime() == null || !a.getEndTime().isAfter(Instant.now())
    Note over Controller,Service: Source branch: if a.getStatus() != OnboardActivityStatus.OPEN
    Note over Controller,Service: Source branch: if a.getStatus() == OnboardActivityStatus.CANCELLED
    Note over Controller,Service: Source branch: if a.getStatus() == OnboardActivityStatus.COMPLETED
    Note over Controller,Service: Source branch: if a.isCatalogEntry()
    Note over Controller,Service: Source branch: if inPreparation
    Note over Controller,Service: Source branch: if physicalRemaining <= 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
