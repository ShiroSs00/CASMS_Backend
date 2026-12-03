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
    Note over Controller,Service: Source branch: if !"[]".equals(visits)) out.put("destinationVisits", json(visits)
    Note over Controller,Service: Source branch: if !approved(id, r)) b.add("PLAN_APPROVAL_REQUIRED"
    Note over Controller,Service: Source branch: if !operational.isReady()
    Note over Controller,Service: Source branch: if !planIssues.isEmpty()) actions.remove("APPROVE"
    Note over Controller,Service: Source branch: if "APPROVED".equals(status(r)) && (usesUnifiedPackages(id) || !b.isEmpty() || pricingReturned(id))
    Note over Controller,Service: Source branch: if "SUBMITTED".equals(status(r))
    Note over Controller,Service: Source branch: if Objects.equals(review.get("fingerprint"), hash(currentSnapshot))
    Note over Controller,Service: Source branch: if Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(status(r))
    Note over Controller,Service: Source branch: if Set.of("SUBMITTED", "APPROVED").contains(status(r)
    Note over Controller,Service: Source branch: if b.isEmpty()) actions.add("SET_READY"
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseServiceOperationalWindowRepository.findActiveByCruiseId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).
