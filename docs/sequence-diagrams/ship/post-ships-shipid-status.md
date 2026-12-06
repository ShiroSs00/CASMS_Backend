# POST /ships/{shipId}/status

```mermaid
sequenceDiagram
    title POST /ships/{shipId}/status — ShipController.changeStatus
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /ships/{shipId}/status + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke changeStatus(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.changeStatus()

    Note over Controller,Service: Source branch: if !ShipStatus.isOperational(newStatus)
    Note over Controller,Service: Source branch: if currentCruise.isPresent()
    Note over Controller,Service: Source branch: if deckRepository.countByShipShipId(shipId) == 0 || cabinRepository.countByShipShipId(shipId) == 0
    Note over Controller,Service: Source branch: if newStatus == ShipStatus.DRAFT
    Note over Controller,Service: Source branch: if newStatus == ShipStatus.IN_SERVICE
    Note over Controller,Service: Source branch: if newStatus == ShipStatus.READY
    Note over Controller,Service: Source branch: if newStatus == ShipStatus.RETIRED && shipRepository.hasActiveOrScheduledCruise(shipId)
    Note over Controller,Service: Source branch: if newStatus == null
    Note over Controller,Service: Source branch: if ship.getShipType() != null
    Note over Controller,Service: Source branch: if ship.getStatus() == ShipStatus.DRAFT && newStatus != ShipStatus.READY
    Note over Controller,Service: Source branch: if ship.getStatus() == ShipStatus.IN_SERVICE && newStatus == ShipStatus.READY
    Note over Controller,Service: Source branch: if ship.getStatus() == ShipStatus.RETIRED
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CabinRepository.countByShipShipId()
            Service->>Repository: CruiseRepository.findCurrentActiveCruise()
            Service->>Repository: DeckRepository.countByShipShipId()
            Service->>Repository: ShipRepository.findByIdForUpdate()
            Service->>Repository: ShipRepository.hasActiveOrScheduledCruise()
            Service->>Repository: ShipRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
