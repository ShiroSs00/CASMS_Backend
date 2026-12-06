# DELETE /itineraries/{itineraryId}/programs/{kind:activities|excursions}/{programId}

```mermaid
sequenceDiagram
    title DELETE /itineraries/{itineraryId}/programs/{kind:activities|excursions}/{programId} — ItineraryProgramController.remove
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ItineraryProgramController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: DELETE /itineraries/{itineraryId}/programs/{kind:activities|excursions}/{programId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke remove(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.remove()

    Note over Controller,Service: Source branch: if !"DRAFT".equals(Objects.toString(i.get("status")))
    Note over Controller,Service: Source branch: if !"PLANNED".equals(Objects.toString(row.get("status")))
    Note over Controller,Service: Source branch: if activity) jdbc.update("UPDATE \"OnboardActivity\" SET status='CANCELLED',updated_at=now() WHERE onboard_activity_id=?", id
    Note over Controller,Service: Source branch: if reserved != null && reserved > 0
    Note over Controller,Service: Source branch: if revision == null || !revision.equals(current)
    Note over Controller,Service: Source branch: if rows.isEmpty()) throw new ResourceNotFoundException("Program in itinerary", id
    Note over Controller,Service: Source branch: switch kind
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
