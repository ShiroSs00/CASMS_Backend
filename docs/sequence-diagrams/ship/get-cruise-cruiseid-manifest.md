# GET /cruise/{cruiseId}/manifest

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/manifest — CruiseController.getManifest
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/manifest + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getManifest(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.getManifest()
        Controller->>Service: staffService.listStaff()

    Note over Controller,Service: Source branch: if !AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId())
    Note over Controller,Service: Source branch: if !actor.hasRole(Role.ADMIN) && !actor.hasRole(Role.HR_MANAGER)
    Note over Controller,Service: Source branch: if actor == null || !actor.isEnabled() || !actor.hasAuthority(permission)
    Note over Controller,Service: Source branch: if actor.hasRole(Role.CRUISE_MANAGER)
    Note over Controller,Service: Source branch: if actor.hasRole(Role.OPERATIONS_MANAGER)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerRepository.countActivePassengersByCruiseId()
            Service->>Repository: BookingPassengerRepository.findActivePassengersByCruiseId()
            Service->>Repository: CabinAssignmentRepository.findActiveAssignmentsByCruiseId()
            Service->>Repository: CruiseCheckinRepository.findByCruiseId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
