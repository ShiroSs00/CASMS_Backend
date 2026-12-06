# POST /booking/cabin-price-preview

```mermaid
sequenceDiagram
    title POST /booking/cabin-price-preview — BookingController.previewCabinPrices
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /booking/cabin-price-preview + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke previewCabinPrices(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.previewCabinPrices()

    Note over Controller,Service: Source branch: for var room : request.rooms()
    Note over Controller,Service: Source branch: if !mainflow.usesUnifiedPackages(cruiseId)
    Note over Controller,Service: Source branch: if !seen.add(room.cabinId())
    Note over Controller,Service: Source branch: if "CABIN_ONLY".equals(cruise.getSaleScope()) && mainflow.isApprovedCabinOnly(cruiseId)
    Note over Controller,Service: Source branch: if cabin == null || cabin.getStatus() != CabinStatus.AVAILABLE || cabin.getShip(
    Note over Controller,Service: Source branch: if cruise.getDepartureDatetime(
    Note over Controller,Service: Source branch: if cruise.getOpenedForSaleAt() == null || cruise.getStatus() != CruiseStatus.PUBLISHED
    Note over Controller,Service: Source branch: if cruise.getShip() == null
    Note over Controller,Service: Source branch: if cruise.getStoppedAt() != null
    Note over Controller,Service: Source branch: if itinerary.getStatus() != ItineraryStatus.OPEN_FOR_SALE
    Note over Controller,Service: Source branch: if itinerary.getStatus() == ItineraryStatus.SUSPENDED
    Note over Controller,Service: Source branch: if policyOpt.isEmpty()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise()
            Service->>Repository: CabinRepository.findAllById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
