# POST /cruises/{cruiseId}/delays/preview

```mermaid
sequenceDiagram
    title POST /cruises/{cruiseId}/delays/preview — CruiseDelayController.preview
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseDelayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruises/{cruiseId}/delays/preview + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke preview(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.preview()

    Note over Controller,Service: Source branch: if !Objects.equals(cruise.getRevision(), request.expectedRevision())
    Note over Controller,Service: Source branch: if !TripDepartureWindow.includes(cruise.getSourceTrip(), newDeparture)
    Note over Controller,Service: Source branch: if !gate.isReady()
    Note over Controller,Service: Source branch: if blockers.isEmpty()
    Note over Controller,Service: Source branch: if cruise.getActualDepartureDatetime(
    Note over Controller,Service: Source branch: if cruise.getDeparturePort() == null) blockers.add("DEPARTURE_PORT_REQUIRED"
    Note over Controller,Service: Source branch: if cruise.getShip(
    Note over Controller,Service: Source branch: if cruise.getShip() == null) blockers.add("SHIP_NOT_ASSIGNED"
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.PUBLISHED) blockers.add("CRUISE_NOT_PUBLISHED"
    Note over Controller,Service: Source branch: if departure == null || !now.isBefore(departure)) blockers.add("DEPARTURE_TIME_REACHED"
    Note over Controller,Service: Source branch: if guidance.findByCruise_CruiseId(id).stream(
    Note over Controller,Service: Source branch: if issues.countByCruise_CruiseIdAndStatus(id, OperationalIssueStatus.OPEN
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseRepository.findById()
            Service->>Repository: ItineraryRepository.findByCruiseCruiseId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
