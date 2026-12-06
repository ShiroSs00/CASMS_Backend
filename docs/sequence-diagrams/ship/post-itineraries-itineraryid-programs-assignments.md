# POST /itineraries/{itineraryId}/programs/assignments

```mermaid
sequenceDiagram
    title POST /itineraries/{itineraryId}/programs/assignments — ItineraryProgramController.assign
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ItineraryProgramController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /itineraries/{itineraryId}/programs/assignments + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke assign(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.assign()

    Note over Controller,Service: Source branch: for ShoreSelection selection : shores
    Note over Controller,Service: Source branch: for UUID sourceId : onboard
    Note over Controller,Service: Source branch: if !"DRAFT".equals(Objects.toString(i.get("status")))
    Note over Controller,Service: Source branch: if !selection.destinationId().equals(source.getDestination().getDestinationId())
    Note over Controller,Service: Source branch: if estimate != null && arrival != null && stop.get("planned_departure") != null
    Note over Controller,Service: Source branch: if revision == null || !revision.equals(current)
    Note over Controller,Service: Source branch: if sources.isEmpty()) throw new BusinessException("ACTIVITY_SOURCE_REQUIRED", "Select an active activity definition"
    Note over Controller,Service: Source branch: if stop.get("tender_transfer_minutes") instanceof Number transfer
    Note over Controller,Service: Source branch: if stops.isEmpty()) throw new BusinessException("PORT_CALL_SCOPE_MISMATCH", "Port call must belong to this itinerary"
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShoreExcursionRepository.lockSelectableDefinition()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
