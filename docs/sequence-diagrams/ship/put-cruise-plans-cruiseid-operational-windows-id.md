# PUT /cruise-plans/{cruiseId}/operational-windows/{id}

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/operational-windows/{id} — CruiseScopedProgramsController.updateOperationalWindow
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/operational-windows/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateOperationalWindow(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationalWindows.update()

    Note over Controller,Service: Source branch: if cruise.getDepartureDatetime() != null && startsAt.isBefore(cruise.getDepartureDatetime()
    Note over Controller,Service: Source branch: if existing.getCruise() == null || !existing.getCruise().getCruiseId().equals(cruiseId)
    Note over Controller,Service: Source branch: if input.cruiseStopId() != null
    Note over Controller,Service: Source branch: if input.requiredStaffCount() != null && input.requiredStaffCount() < 1
    Note over Controller,Service: Source branch: if schedules.existsByOperationalWindowId(windowId
    Note over Controller,Service: Source branch: if service.getStatus() != ServiceStatus.ACTIVE
    Note over Controller,Service: Source branch: if startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)
    Note over Controller,Service: Source branch: if stop.getPlannedArrival() != null && startsAt.isBefore(stop.getPlannedArrival()
    Note over Controller,Service: Source branch: if stop.getStatus(
    Note over Controller,Service: Source branch: if stopCruise == null || !cruiseId.equals(stopCruise.getCruiseId())
    Note over Controller,Service: Source branch: if target.getCreatedAt() == null) target.setCreatedAt(now
    Note over Controller,Service: Source branch: if windows.existsOverlappingActiveWindow(cruiseId, service.getServiceId(), startsAt, endsAt, excludeId)
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: com.casms.servicepackage.repository.ServiceScheduleRepository.existsByOperationalWindowId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```

Khung đã có lượt sinh được bảo vệ bởi service. Dời chuyến khi còn lượt sinh trả FIXED_SLOT_SOURCE_WINDOW_LOCKED. Xem [luồng lượt đặt cố định](../FIXED-SERVICE-RESERVATION-SLOTS.md).

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).
