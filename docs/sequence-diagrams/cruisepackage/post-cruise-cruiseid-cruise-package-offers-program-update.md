# POST /cruise/{cruiseId}/cruise-package-offers/program-update

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/cruise-package-offers/program-update — DepartureCruisePackageController.programUpdate
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as DepartureCruisePackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/cruise-package-offers/program-update + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke programUpdate(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.programUpdate()

    Note over Controller,Service: Source branch: for var change : input.items()
    Note over Controller,Service: Source branch: for var item : current.items()
    Note over Controller,Service: Source branch: if !current.canUpdate()
    Note over Controller,Service: Source branch: if !currentPrincipal().hasAuthority("CRUISE_READ")
    Note over Controller,Service: Source branch: if !handoffs.mayConfigurePrograms(cruiseId, currentPrincipal())
    Note over Controller,Service: Source branch: if !handoffs.mayReadPrograms(cruiseId, currentPrincipal())
    Note over Controller,Service: Source branch: if !serviceIds.isEmpty()
    Note over Controller,Service: Source branch: if expected==null||actual!=expected
    Note over Controller,Service: Source branch: if extra != null) details.putAll(extra
    Note over Controller,Service: Source branch: if hasActor(Role.ACTIVITY_SERVICE_MANAGER, "TOUR_PACKAGE_MANAGE")
    Note over Controller,Service: Source branch: if item == null || !selected.add(resource) || !matchesTargets(item, change.targets())
    Note over Controller,Service: Source branch: if item.resourceType() == ResourceType.ACTIVITY
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePackageRepository.flush()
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
