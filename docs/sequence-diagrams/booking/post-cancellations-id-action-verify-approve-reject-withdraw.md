# POST /cancellations/{id}/{action:verify|approve|reject|withdraw}

```mermaid
sequenceDiagram
    title POST /cancellations/{id}/{action:verify|approve|reject|withdraw} — CancellationController.transition
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CancellationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cancellations/{id}/{action:verify|approve|reject|withdraw} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke transition(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.transition()

    Note over Controller,Service: Source branch: for Payment payment : eligiblePayments
    Note over Controller,Service: Source branch: if !ACTIVE.contains(cancellation.getStatus())) throw invalidState(
    Note over Controller,Service: Source branch: if !actor.hasRole(Role.BOOKING_AGENT) || !actor.hasAuthority("BOOKING_CANCEL")
    Note over Controller,Service: Source branch: if !actor.hasRole(Role.OPERATIONS_MANAGER) || cancellation.getIssueId() == null
    Note over Controller,Service: Source branch: if !actorId.equals(cancellation.getRequestedBy()) || !canWithdrawAsRequester(booking, actor)
    Note over Controller,Service: Source branch: if !canVerifyCase(cancellation)) throw invalidState(
    Note over Controller,Service: Source branch: if !isAssignedOps(cancellation, actor)) throw denied(
    Note over Controller,Service: Source branch: if !isFinance(actor) || actorId.equals(cancellation.getRequestedBy()
    Note over Controller,Service: Source branch: if "approve".equals(action)
    Note over Controller,Service: Source branch: if actor == null || actor.getUserId() == null || actor.hasRole(Role.POS)) throw denied(
    Note over Controller,Service: Source branch: if booking == null || booking.getCruise() == null || booking.getCruise().getCruiseId() == null
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingRepository.findByIdForUpdate()
            Service->>Repository: CancellationCaseRepository.findById()
            Service->>Repository: CancellationCaseRepository.lockById()
            Service->>Repository: CancellationCaseRepository.saveAndFlush()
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
