# GET /cancellations/{id}

```mermaid
sequenceDiagram
    title GET /cancellations/{id} — CancellationController.detail
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CancellationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cancellations/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke detail(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.detail()

    Note over Controller,Service: Source branch: if !actor.hasAuthority("BOOKING_READ")) throw denied(
    Note over Controller,Service: Source branch: if !actor.hasRole(Role.BOOKING_AGENT)) throw denied(
    Note over Controller,Service: Source branch: if !actor.hasRole(Role.OPERATIONS_MANAGER) || cancellation.getIssueId() == null
    Note over Controller,Service: Source branch: if !isFinance(actor) && !isOwner(booking, actor) && !isAssignedOps(cancellation, actor)
    Note over Controller,Service: Source branch: if actor == null || actor.getUserId() == null || actor.hasRole(Role.POS)) throw denied(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CancellationCaseRepository.findById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
