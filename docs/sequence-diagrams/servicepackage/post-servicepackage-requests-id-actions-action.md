# POST /servicepackage/requests/{id}/actions/{action}

```mermaid
sequenceDiagram
    title POST /servicepackage/requests/{id}/actions/{action} — ServicepackageController.serviceRequestAction
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ServicepackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /servicepackage/requests/{id}/actions/{action} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke serviceRequestAction(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: serviceRequests.assignRequest()
        Controller->>Service: serviceRequests.transitionAssignedRequest()
        Controller->>Service: serviceRequests.transitionFromRequestApi()

    Note over Controller,Service: Source branch: if !"assign".equals(action) && !canExecute
    Note over Controller,Service: Source branch: if !List.of("accept", "reject", "start", "complete").contains(action)
    Note over Controller,Service: Source branch: if !p.isStaff() || (p.hasRole(Role.ONBOARD_STAFF) && !p.hasRole(Role.ADMIN) && !p.hasRole(Role.OPERATIONS_MANAGER))
    Note over Controller,Service: Source branch: if !requests.isAssignedWork(id, userId)
    Note over Controller,Service: Source branch: if "assign".equals(action)
    Note over Controller,Service: Source branch: if "assign".equals(action) && !canAssign
    Note over Controller,Service: Source branch: if assigneeId == null
    Note over Controller,Service: Source branch: if employee.getStatus(
    Note over Controller,Service: Source branch: if p.hasRole(Role.ONBOARD_STAFF) && !p.hasRole(Role.ADMIN) && !p.hasRole(Role.OPERATIONS_MANAGER)
    Note over Controller,Service: Source branch: if request.getStatus() != ServiceRequestStatus.REQUESTED && request.getStatus() != ServiceRequestStatus.ACCEPTED) invalid(
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ServiceRequestRepository.lockById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
