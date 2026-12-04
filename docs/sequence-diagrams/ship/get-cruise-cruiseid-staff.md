# GET /cruise/{cruiseId}/staff

`CruiseStaffResponse.fullName` comes from the Employee profile; username remains available for compatibility. See [staffing handoff](../SHIP-STAFFING-HANDOFF.md).

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/staff — CruiseController.listStaff
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/staff + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke listStaff(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: staffService.listStaff()

    Note over Controller,Service: Source branch: if !cruiseRepository.existsById(cruiseId)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseRepository.existsById()
            Service->>Repository: CruiseStaffRepository.findByCruise_CruiseId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```

## HR assignment lifecycle

Returns assignment history with assigned and ended actor, time and removal reason. HR-only callers cannot see assignments of Admin accounts. See [assignment lifecycle](../ITINERARY-PROGRAM-FLOWS.md#một-chuyến-đang-hiệu-lực-cho-mỗi-nhân-viên).

## Phạm vi đọc hồ sơ

CRM nhận 403 khi đọc roster. OPS bị giới hạn theo phân công và giai đoạn xét duyệt ở workflow mới.
