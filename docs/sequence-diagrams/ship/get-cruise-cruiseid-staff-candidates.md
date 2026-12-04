# GET /cruise/{cruiseId}/staff/candidates

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/staff/candidates — CruiseStaffWorkController.candidates
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseStaffWorkController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/staff/candidates + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke candidates(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.candidates()

    Note over Controller,Service: Source branch: if !plannedHrService) shipServices.requireServiceForRequest(cruiseId, resourceId
    Note over Controller,Service: Source branch: if kind == AssignmentKind.SERVICE
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
