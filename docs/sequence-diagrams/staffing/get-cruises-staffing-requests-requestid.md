# GET `/cruises/staffing-requests/{requestId}`

Đọc trạng thái, revision, định mức và tiến độ cho yêu cầu người gọi được phép xem.

```mermaid
sequenceDiagram
    actor Caller as Người dùng có quyền
    participant API as StaffingWorkflowController
    participant WF as StaffingWorkflowService
    participant DB as PostgreSQL
    Caller->>API: GET /cruises/staffing-requests/{requestId}
    API->>WF: detail với principal hiện hành
    WF->>DB: Đọc và kiểm tra phạm vi dữ liệu
    alt Thiếu quyền hoặc điều kiện xử lý
        WF-->>API: BusinessException
        API-->>Caller: Phản hồi lỗi
    else Đủ điều kiện
        DB-->>WF: Dữ liệu yêu cầu
        WF-->>API: Kết quả
        API-->>Caller: ApiResponse
    end
```

[Xem đầy đủ các bước bàn giao](../SHIP-STAFFING-HANDOFF.md).

Phần thay đổi đã rà soát về quyền theo tàu, thông báo và bước HR được mô tả trong [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

Snapshot trả hrBeforeShip. SENT_TO_HR của yêu cầu mới xảy ra trước khi Ship thực hiện bố trí.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md#yêu-cầu-v2-mới-theo-thứ-tự-hr-trước-ship).

## Phạm vi đọc hồ sơ

Với CRM, giữ định danh chuyến, trạng thái, revision và số định biên. Các trường area, needs, serviceNeeds và chi tiết reset được loại khỏi projection.
