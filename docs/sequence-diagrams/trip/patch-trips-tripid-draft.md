# PATCH /trips/{tripId}/draft

```mermaid
sequenceDiagram
    title PATCH /trips/{tripId}/draft — TripController.patchTripDraft
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as TripController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PATCH /trips/{tripId}/draft + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke patchTripDraft(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: tripService.patchTripDraft()

    Note over Controller,Service: Source branch: for TripPlanEntry entry : v.getEntries()
    Note over Controller,Service: Source branch: for TripPlanStop stop : v.getStops()
    Note over Controller,Service: Source branch: for TripScheduleVersion v : versions
    Note over Controller,Service: Source branch: if !"VN".equalsIgnoreCase(excCountry)
    Note over Controller,Service: Source branch: if !"VN".equalsIgnoreCase(portCountry)
    Note over Controller,Service: Source branch: if !Objects.equals(trip.getEarliestDeparture(), request.getEarliestDeparture()
    Note over Controller,Service: Source branch: if !invalidPortViolations.isEmpty()
    Note over Controller,Service: Source branch: if !isLocked && geographyCatalog != null
    Note over Controller,Service: Source branch: if !request.getDurationGroup().isValidDays(trip.getDurationDays())
    Note over Controller,Service: Source branch: if !upperAllowed.contains(portCountry)
    Note over Controller,Service: Source branch: if !versions.isEmpty()
    Note over Controller,Service: Source branch: if "DOMESTIC".equalsIgnoreCase(targetScope)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: TripRepository.flush()
            Service->>Repository: TripRepository.save()
            Service->>Repository: TripScheduleVersionRepository.existsByTrip_TripIdAndStatus()
            Service->>Repository: TripScheduleVersionRepository.findByTrip_TripIdOrderByVersionNumberAsc()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
