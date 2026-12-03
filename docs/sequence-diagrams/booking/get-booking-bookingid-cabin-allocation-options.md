# GET /booking/{bookingId}/cabin-allocation-options

```mermaid
sequenceDiagram
    title GET /booking/{bookingId}/cabin-allocation-options — BookingController.getCabinAllocationOptions
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /booking/{bookingId}/cabin-allocation-options + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getCabinAllocationOptions(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingCabinAllocationService.getOptions()

    Note over Controller,Service: Source branch: for BookingPassenger bp : allPassengers
    Note over Controller,Service: Source branch: for BookingPassenger member : members
    Note over Controller,Service: Source branch: for Cabin cabin : shipCabins
    Note over Controller,Service: Source branch: for UUID candidateId : allowedCabinIds
    Note over Controller,Service: Source branch: for var entry : byGroup.entrySet()
    Note over Controller,Service: Source branch: if !fullyConsistentAllocated && cabinTypeMismatch
    Note over Controller,Service: Source branch: if !fullyConsistentAllocated && missingPurchaseSelection
    Note over Controller,Service: Source branch: if !isCruiseOpenForInitialAllocation(cruiseStatus)
    Note over Controller,Service: Source branch: if active.isPresent() && active.get().getCabin() != null
    Note over Controller,Service: Source branch: if allowedCabinIds == null
    Note over Controller,Service: Source branch: if booking.getBookingStatus() != BookingStatus.Confirmed
    Note over Controller,Service: Source branch: if bp.getFareOfferId() == null || bp.getCabinSelectionMode() != CabinSelectionMode.CATEGORY_HOLD
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerRepository.findByBookingBookingId()
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise()
            Service->>Repository: CabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull()
            Service->>Repository: CabinRepository.findByShipShipIdOrderByDeckDeckNumberAscCabinNumberAsc()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
