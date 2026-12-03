# DELETE /cruise-plans/{cruiseId}/operational-windows/{id}

```mermaid
sequenceDiagram
    title DELETE /cruise-plans/{cruiseId}/operational-windows/{id} — CruiseScopedProgramsController.removeOperationalWindow
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: DELETE /cruise-plans/{cruiseId}/operational-windows/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke removeOperationalWindow(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationalWindows.remove()

    Note over Controller,Service: Source branch: if existing.getCruise() == null || !existing.getCruise().getCruiseId().equals(cruiseId)
    Note over Controller,Service: Source branch: if schedules.existsByOperationalWindowId(windowId)) throw fixedSlotsExist(
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseServiceOperationalWindowRepository.delete()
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
