# GET /cruise-plans/{cruiseId}/package-coverage

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/package-coverage — CruiseMainflowController.packageCoverage
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/package-coverage + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke packageCoverage(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: packageCoverage.coverage()

    Note over Controller,Service: Source branch: for ServiceAccumulator acc : byService.values()
    Note over Controller,Service: Source branch: if !"ACTIVE".equals(acc.serviceStatus)
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(exists)
    Note over Controller,Service: Source branch: if "INCLUDED".equals(inclusion) || "LIMITED_INCLUDED".equals(inclusion)
    Note over Controller,Service: Source branch: if acc.required
    Note over Controller,Service: Source branch: if plannedIds.contains(acc.serviceId)
    Note over Controller,Service: Source branch: if templateName != null && !templateName.isBlank()
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
