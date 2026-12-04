# PUT /cruises/staffing-requests/{requestId}/ship-plan

```mermaid
sequenceDiagram
    title PUT /cruises/staffing-requests/{requestId}/ship-plan — StaffingWorkflowController.saveShipPlan
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as StaffingWorkflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruises/staffing-requests/{requestId}/ship-plan + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saveShipPlan(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: workflow.saveShipPlan()


        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

Phần thay đổi đã rà soát về quyền theo tàu, thông báo và bước HR được mô tả trong [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

Kiểm người quản lý tàu được phân công và revision khi ghi kế hoạch cho yêu cầu mới.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md#yêu-cầu-v2-mới-theo-thứ-tự-hr-trước-ship).
