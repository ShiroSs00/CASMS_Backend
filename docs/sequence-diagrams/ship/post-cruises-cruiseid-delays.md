# POST /cruises/{cruiseId}/delays

```mermaid
sequenceDiagram
    title POST /cruises/{cruiseId}/delays — CruiseDelayController.confirm
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseDelayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruises/{cruiseId}/delays + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke confirm(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.confirm()

    Note over Controller,Service: Source branch: for CruiseStop call : calls
    Note over Controller,Service: Source branch: for var member : staff.findByCruise_CruiseId(cruise.getCruiseId())
    Note over Controller,Service: Source branch: if !"ACTIVE".equals(member.getStatus()) || !notified.add(member.getUser().getUserId())
    Note over Controller,Service: Source branch: if !Instant.now().isBefore(previousDeparture)
    Note over Controller,Service: Source branch: if !Objects.equals(cruise.getRevision(), request.expectedRevision())
    Note over Controller,Service: Source branch: if !Objects.equals(result.createdBy(), actorId
    Note over Controller,Service: Source branch: if !TripDepartureWindow.includes(cruise.getSourceTrip(), newDeparture)
    Note over Controller,Service: Source branch: if !gate.isReady()
    Note over Controller,Service: Source branch: if !preview.blockers().isEmpty()
    Note over Controller,Service: Source branch: if blockers.isEmpty()
    Note over Controller,Service: Source branch: if cruise.getActualDepartureDatetime(
    Note over Controller,Service: Source branch: if cruise.getDeparturePort() == null) blockers.add("DEPARTURE_PORT_REQUIRED"
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseAuditEventRepository.findByCruise_CruiseIdAndEventTypeAndEventIdentity()
            Service->>Repository: CruiseRepository.findByIdForUpdate()
            Service->>Repository: CruiseRepository.flush()
            Service->>Repository: ItineraryRepository.findByCruiseCruiseId()
            Service->>Repository: ShipRepository.findByIdForUpdate()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
