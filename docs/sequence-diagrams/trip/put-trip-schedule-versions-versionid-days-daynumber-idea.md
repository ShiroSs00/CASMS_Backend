# PUT /trip-schedule-versions/{versionId}/days/{dayNumber}/idea

```mermaid
sequenceDiagram
    title PUT /trip-schedule-versions/{versionId}/days/{dayNumber}/idea — TripScheduleVersionController.saveIdea
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as TripScheduleVersionController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /trip-schedule-versions/{versionId}/days/{dayNumber}/idea + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saveIdea(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: versionService.saveIdea()

    Note over Controller,Service: Source branch: for TripPlanDay day : version.getDays()
    Note over Controller,Service: Source branch: for TripPlanEntry entry : version.getEntries()
    Note over Controller,Service: Source branch: for TripPlanStop stop : version.getStops()
    Note over Controller,Service: Source branch: for byte b : hash
    Note over Controller,Service: Source branch: if !Objects.equals(day.getDescription(), description.strip())
    Note over Controller,Service: Source branch: if day.getDeparturePort() != null || day.getPlannedDepartureTime() != null
    Note over Controller,Service: Source branch: if expectedRevision == null || !expectedRevision.equals(version.getRevision())
    Note over Controller,Service: Source branch: if geographyCatalog != null) geographyCatalog.selection().requireAvailable(version
    Note over Controller,Service: Source branch: if hex.length() == 1) hexString.append('0'
    Note over Controller,Service: Source branch: if version.getCreator() != null
    Note over Controller,Service: Source branch: if version.getPublishedBy() != null
    Note over Controller,Service: Source branch: if version.getStatus() != TripScheduleVersionStatus.DRAFT
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: TripScheduleVersionRepository.findById()
            Service->>Repository: TripScheduleVersionRepository.flush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
