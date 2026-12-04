# POST /cruises/staffing-requests/{requestId}/{action}

```mermaid
sequenceDiagram
    title POST /cruises/staffing-requests/{requestId}/{action} — StaffingWorkflowController.review
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as StaffingWorkflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruises/staffing-requests/{requestId}/{action} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke review(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: workflow.transition()


        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

V3 đi qua Finance thay HR. CRM có thể gửi managers khi tạo. Ship được giao có thể trả Finance với revision và lý do.

### Xác nhận phương án tàu V3

```mermaid
sequenceDiagram
    actor Ship as Ship Manager được phân công
    participant S as Security và StaffingWorkflowController
    participant W as StaffingWorkflowService
    participant I as CruiseInsuranceService
    participant DB as PostgreSQL
    Ship->>S: POST /cruises/staffing-requests/{id}/ship-checked
    S->>W: transition cùng expectedRevision
    W->>DB: Khóa Cruise và StaffingRequest trong transaction
    W->>DB: Kiểm tra phân công Ship, trạng thái và revision
    W->>I: Kiểm tra bảo hiểm theo chương trình đang hiệu lực
    I->>DB: Đọc fingerprint và xác nhận BASELINE
    W->>DB: Kiểm tra bố trí tàu, khu vực, POS và dịch vụ
    alt Sai phân công hoặc dữ liệu không hợp lệ
        W-->>S: 403 hoặc 409 và rollback
    else Phương án hợp lệ
        W->>DB: Lưu SHIP_REVIEWED, fingerprint, quyết định và thông báo CRM
        W-->>S: Tóm tắt hồ sơ sau cập nhật
    end
    S-->>Ship: HTTP response
```
