# POST /cruise/{cruiseId}/apply-change

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/apply-change — CruiseController.applyChange
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/apply-change + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke applyChange(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.applyChange()

    Note over Controller,Service: Source branch: if !Objects.equals(cruise.getDepartureDatetime(), window.departure())
    Note over Controller,Service: Source branch: if !ShipStatus.isOperational(ship.getStatus())
    Note over Controller,Service: Source branch: if !impact.getGeneratedTasks().isEmpty()
    Note over Controller,Service: Source branch: if !impact.isCanProceed()
    Note over Controller,Service: Source branch: if activeBookings > 0
    Note over Controller,Service: Source branch: if cruise.getSourceTrip() != null
    Note over Controller,Service: Source branch: if decks == 0 || cabins == 0
    Note over Controller,Service: Source branch: if departure == null || arrival == null || !arrival.isAfter(departure)
    Note over Controller,Service: Source branch: if lockedShip != null && (scheduleChanged || request.getNewShipId() != null)
    Note over Controller,Service: Source branch: if newDepPort.getStatus() != PortStatus.ACTIVE
    Note over Controller,Service: Source branch: if newRetPort.getStatus() != PortStatus.ACTIVE
    Note over Controller,Service: Source branch: if overlaps
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingRepository.countByCruiseCruiseId()
            Service->>Repository: CruiseRepository.flush()
            Service->>Repository: CruiseRepository.save()
            Service->>Repository: ShipRepository.findByIdForUpdate()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
