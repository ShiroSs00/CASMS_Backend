# POST /booking/{bookingId}/cancellations

```mermaid
sequenceDiagram
    title POST /booking/{bookingId}/cancellations — CancellationController.request
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CancellationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /booking/{bookingId}/cancellations + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke request(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.request()

    Note over Controller,Service: Source branch: if !actor.hasRole(Role.BOOKING_AGENT)) throw denied(
    Note over Controller,Service: Source branch: if !departureAt.isAfter(Instant.now())
    Note over Controller,Service: Source branch: if !isOwner(booking, actor) && !agent) throw denied(
    Note over Controller,Service: Source branch: if actor == null || actor.getUserId() == null || actor.hasRole(Role.POS)) throw denied(
    Note over Controller,Service: Source branch: if agent && !isOwner(booking, actor)) requireAssignment(booking, actor
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled || cases.existsByBookingIdAndStatusIn(bookingId, ACTIVE)
    Note over Controller,Service: Source branch: if departureAt == null
    Note over Controller,Service: Source branch: if existing.getScenario() != scenario || !existing.getReason().equals(normalizedReason
    Note over Controller,Service: Source branch: if issueId != null) requireIssueOnBooking(booking, issueId
    Note over Controller,Service: Source branch: if prior.isPresent()
    Note over Controller,Service: Source branch: if scenario == null || (!agent && scenario != Scenario.CUSTOMER
    Note over Controller,Service: Source branch: if text == null || text.isBlank() || text.strip().length() > max
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingRepository.findByIdForUpdate()
            Service->>Repository: CancellationCaseRepository.existsByBookingIdAndStatusIn()
            Service->>Repository: CancellationCaseRepository.findByBookingIdAndRequestedByAndIdempotencyKey()
            Service->>Repository: CancellationCaseRepository.saveAndFlush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
