# PUT /itineraries/{itineraryId}/programs/excursions/{excursionId}/schedule

```mermaid
sequenceDiagram
    title PUT /itineraries/{itineraryId}/programs/excursions/{excursionId}/schedule — ItineraryProgramController.excursion
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ItineraryProgramController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /itineraries/{itineraryId}/programs/excursions/{excursionId}/schedule + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke excursion(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.scheduleExcursion()

    Note over Controller,Service: Source branch: if !"DRAFT".equals(Objects.toString(i.get("status")))
    Note over Controller,Service: Source branch: if !"PLANNED".equals(Objects.toString(row.get("status")))
    Note over Controller,Service: Source branch: if currency.isEmpty()
    Note over Controller,Service: Source branch: if excursion.get("minimum_participants") instanceof Number min && min.intValue() > input.capacity()
    Note over Controller,Service: Source branch: if input.location() == null || input.location().isBlank()
    Note over Controller,Service: Source branch: if reserved != null && capacity < reserved
    Note over Controller,Service: Source branch: if revision == null || !revision.equals(current)
    Note over Controller,Service: Source branch: if rows.isEmpty()) throw new ResourceNotFoundException("Excursion in itinerary", excursionId
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
