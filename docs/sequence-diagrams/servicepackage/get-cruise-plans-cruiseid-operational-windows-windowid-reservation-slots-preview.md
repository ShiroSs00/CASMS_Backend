# GET /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots/preview

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots/preview — FixedServiceSlotController.preview
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as FixedServiceSlotController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots/preview + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke preview(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: slots.preview()

    Note over Controller,Service: Source branch: for var time : times
    Note over Controller,Service: Source branch: if !"ACTIVE".equals(window.getStatus())
    Note over Controller,Service: Source branch: if !cruiseId.equals(window.getCruise().getCruiseId())
    Note over Controller,Service: Source branch: if !overlapping.isEmpty()
    Note over Controller,Service: Source branch: if !service.isRequiresSchedule() || service.getStatus(
    Note over Controller,Service: Source branch: if location != null && time.startsAt().isAfter(now)
    Note over Controller,Service: Source branch: if overlapping.size() != 1 || !Objects.equals(first.getOperationalWindowId(), window.getOperationalWindowId()
    Note over Controller,Service: Source branch: if overlapping.stream(
    Note over Controller,Service: Source branch: if regenerate
    Note over Controller,Service: Source branch: if regenerate && overlapping.stream(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseServiceOperationalWindowRepository.findById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
