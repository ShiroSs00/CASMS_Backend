# POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision}

```mermaid
sequenceDiagram
    title POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision} — CruiseMainflowController.review
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-plans/{cruiseId}/{action:approve|reject|request-revision} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke review(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: notifications.notifyRole()
        Controller->>Service: notifications.notifyUserId()
        Controller->>Service: service.transition()
        Controller->>Service: service.usesAssignedPlanRecipients()

    Note over Controller,Service: Source branch: for var row : activities) collectProgramIssues(issues, row, "ACTIVITY"
    Note over Controller,Service: Source branch: for var row : excursions) collectProgramIssues(issues, row, "EXCURSION"
    Note over Controller,Service: Source branch: if !"APPROVE".equals(action
    Note over Controller,Service: Source branch: if !"APPROVE".equals(action)
    Note over Controller,Service: Source branch: if !"APPROVED".equals(policy.getStatus().name())
    Note over Controller,Service: Source branch: if !"APPROVED".equals(terms.status())
    Note over Controller,Service: Source branch: if !"SUBMITTED".equals(before) && !reopening) throw conflict(
    Note over Controller,Service: Source branch: if !"SUBMITTED".equals(before)) throw conflict(
    Note over Controller,Service: Source branch: if !(budget instanceof BigDecimal amount) || amount.signum(
    Note over Controller,Service: Source branch: if !Objects.equals(request.fingerprint(), evaluated.fingerprint())
    Note over Controller,Service: Source branch: if !Set.of("DOMESTIC", "INTERNATIONAL"
    Note over Controller,Service: Source branch: if !Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(before)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: UserRepository.findById()
            Service->>Repository: UserRepository.findByStatus()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
