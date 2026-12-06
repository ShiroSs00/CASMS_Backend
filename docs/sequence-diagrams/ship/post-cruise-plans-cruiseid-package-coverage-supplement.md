# POST /cruise-plans/{cruiseId}/package-coverage/supplement

```mermaid
sequenceDiagram
    title POST /cruise-plans/{cruiseId}/package-coverage/supplement — CruiseMainflowController.supplementPackageCoverage
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-plans/{cruiseId}/package-coverage/supplement + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke supplementPackageCoverage(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: packageCoverage.supplement()

    Note over Controller,Service: Source branch: for CoverageItem item : current.requiredItems()
    Note over Controller,Service: Source branch: for ServiceAccumulator acc : byService.values()
    Note over Controller,Service: Source branch: for UUID serviceId : candidateIds
    Note over Controller,Service: Source branch: if !"ACTIVE".equals(acc.serviceStatus)
    Note over Controller,Service: Source branch: if !"ACTIVE".equals(status)
    Note over Controller,Service: Source branch: if !addedServiceIds.isEmpty()
    Note over Controller,Service: Source branch: if !candidateIds.isEmpty()
    Note over Controller,Service: Source branch: if !coveredIds.contains(serviceId)
    Note over Controller,Service: Source branch: if "INCLUDED".equals(inclusion) || "LIMITED_INCLUDED".equals(inclusion)
    Note over Controller,Service: Source branch: if "INVALID".equals(item.status())
    Note over Controller,Service: Source branch: if "MISSING".equals(item.status())
    Note over Controller,Service: Source branch: if "PLANNED".equals(item.status())) plannedIds.add(item.serviceId()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
