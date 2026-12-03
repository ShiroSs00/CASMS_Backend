# POST /cruise-plans/{cruiseId}/operational-windows

```mermaid
sequenceDiagram
    title POST /cruise-plans/{cruiseId}/operational-windows — CruiseScopedProgramsController.createOperationalWindow
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-plans/{cruiseId}/operational-windows + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createOperationalWindow(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationalWindows.create()

    Note over Controller,Service: Source branch: if cruise.getDepartureDatetime() != null && startsAt.isBefore(cruise.getDepartureDatetime()
    Note over Controller,Service: Source branch: if input.cruiseStopId() != null
    Note over Controller,Service: Source branch: if input.requiredStaffCount() != null && input.requiredStaffCount() < 1
    Note over Controller,Service: Source branch: if service.getStatus() != ServiceStatus.ACTIVE
    Note over Controller,Service: Source branch: if startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)
    Note over Controller,Service: Source branch: if stop.getPlannedArrival() != null && startsAt.isBefore(stop.getPlannedArrival()
    Note over Controller,Service: Source branch: if stop.getStatus(
    Note over Controller,Service: Source branch: if stopCruise == null || !cruiseId.equals(stopCruise.getCruiseId())
    Note over Controller,Service: Source branch: if target.getCreatedAt() == null) target.setCreatedAt(now
    Note over Controller,Service: Source branch: if windows.existsOverlappingActiveWindow(cruiseId, service.getServiceId(), startsAt, endsAt, excludeId)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).
