# POST /cruise-work/{cruiseId}/ASM/reopen

```mermaid
sequenceDiagram
    title POST /cruise-work/{cruiseId}/ASM/reopen — CruiseWorkHandoffController.reopenAsm
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseWorkHandoffController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-work/{cruiseId}/ASM/reopen + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke reopenAsm(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.reopenAsm()

    Note over Controller,Service: Source branch: if !"COMPLETED".equals(previous.status()) || previous.revision() != expectedRevision
    Note over Controller,Service: Source branch: if !canChange(id)) throw conflict("HANDOFF_TOUR_LOCKED", "Tour đã được gửi xét duyệt hoặc không còn chỉnh sửa được."
    Note over Controller,Service: Source branch: if !coordinator(id, actor)) throw denied(
    Note over Controller,Service: Source branch: if changed != 1) throw conflict("HANDOFF_ALREADY_SENT", "Yêu cầu đã được gửi. Xem tiến độ trên tour."
    Note over Controller,Service: Source branch: if panel.staffingRequestId() != null
    Note over Controller,Service: Source branch: if reason == null || reason.isBlank()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

CRM nhận trạng thái và revision của việc nhóm Ship. Dữ liệu yêu cầu, phản hồi và người nhận việc Ship được lược bỏ khỏi panel.
