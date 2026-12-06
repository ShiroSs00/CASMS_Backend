# GET /cruise/{cruiseId}/preview-ship-change

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/preview-ship-change — CruiseController.previewShipChangeImpact
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/preview-ship-change + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke previewShipChangeImpact(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.previewShipChangeImpact()

    Note over Controller,Service: Source branch: for String b : safety.blockers()
    Note over Controller,Service: Source branch: if !ShipStatus.isOperational(newShip.getStatus())
    Note over Controller,Service: Source branch: if !blockers.contains(b)) blockers.add(b
    Note over Controller,Service: Source branch: if !capacitySufficient
    Note over Controller,Service: Source branch: if affectedActivities > 0
    Note over Controller,Service: Source branch: if currentShip != null && !currentShip.getShipId().equals(newShipId)
    Note over Controller,Service: Source branch: if decks == 0 || cabins == 0
    Note over Controller,Service: Source branch: if safety != null && !safety.canProceed()
    Note over Controller,Service: Source branch: if scheduleConflict
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerRepository.countActivePassengersByCruiseId()
            Service->>Repository: CabinRepository.countByShipShipId()
            Service->>Repository: CruiseRepository.existsOverlappingCruisesExcluding()
            Service->>Repository: DeckRepository.countByShipShipId()
            Service->>Repository: OnboardActivityRepository.countByCruise_CruiseIdAndDeckIsNotNull()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
