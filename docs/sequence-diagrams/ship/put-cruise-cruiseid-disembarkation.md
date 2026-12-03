# PUT /cruise/{cruiseId}/disembarkation

```mermaid
sequenceDiagram
    title PUT /cruise/{cruiseId}/disembarkation — DisembarkationController.save
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as DisembarkationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise/{cruiseId}/disembarkation + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke save(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.save()

    Note over Controller,Service: Source branch: if !Objects.equals(stop.getPlannedArrival(), input.expectedArrival()
    Note over Controller,Service: Source branch: if !activeTours.isEmpty()) ActivityTimingPolicy.requireShoreExcursionBeforeDisembarkation(arrival, starts
    Note over Controller,Service: Source branch: if !editable(cruise) || last == null || !last.getCruiseStopId().equals(input.stopId())
    Note over Controller,Service: Source branch: if overlaps
    Note over Controller,Service: Source branch: if starts == null || arrival == null || end == null || input.durationMinutes() == null || input.durationMinutes(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseRepository.findByIdForUpdate()
            Service->>Repository: CruiseStopRepository.findByIdForUpdate()
            Service->>Repository: ShoreExcursionRepository.findByCruiseStop_CruiseStopId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
