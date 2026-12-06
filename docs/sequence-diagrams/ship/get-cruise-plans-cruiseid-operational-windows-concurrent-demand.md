# GET /cruise-plans/{cruiseId}/operational-windows/concurrent-demand

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/operational-windows/concurrent-demand — CruiseScopedProgramsController.operationalWindowDemand
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/operational-windows/concurrent-demand + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke operationalWindowDemand(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationalWindows.listByCruise()
        Controller->>Service: plans.get()

    Note over Controller,Service: Source branch: for var row : activities) collectProgramIssues(issues, row, "ACTIVITY"
    Note over Controller,Service: Source branch: for var row : excursions) collectProgramIssues(issues, row, "EXCURSION"
    Note over Controller,Service: Source branch: if !"APPROVED".equals(terms.status())
    Note over Controller,Service: Source branch: if !(budget instanceof BigDecimal amount) || amount.signum(
    Note over Controller,Service: Source branch: if !Set.of("DOMESTIC", "INTERNATIONAL"
    Note over Controller,Service: Source branch: if !Set.of("SUBMITTED", "APPROVED").contains(status(review))
    Note over Controller,Service: Source branch: if !approved(id, r)) b.add("PLAN_APPROVAL_REQUIRED"
    Note over Controller,Service: Source branch: if !operational.isReady()
    Note over Controller,Service: Source branch: if !packageSelections.getObject().selections(id).isEmpty()
    Note over Controller,Service: Source branch: if !planIssues.isEmpty()) actions.remove("APPROVE"
    Note over Controller,Service: Source branch: if !submitted.has("regulations")) object.remove("regulations"
    Note over Controller,Service: Source branch: if !usesV3Staffing(id) || !"VND".equals(c.get("sale_currency"))
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseServiceOperationalWindowRepository.findActiveByCruiseId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
