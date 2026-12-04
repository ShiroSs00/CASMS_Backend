# POST `/cruises/staffing-requests/{requestId}/{action}`

Xác nhận hoặc trả lại theo trạng thái và vai trò. Khóa chuyến và yêu cầu, kiểm tra revision, cập nhật trạng thái và ghi audit trong cùng giao dịch. Xem sơ đồ tổng thể để biết từng nhánh và thời điểm gửi thông báo.

```mermaid
sequenceDiagram
    actor Caller as Người dùng có quyền
    participant API as StaffingWorkflowController
    participant WF as StaffingWorkflowService
    participant DB as PostgreSQL
    Caller->>API: POST /cruises/staffing-requests/{requestId}/{action}
    API->>WF: transition với principal hiện hành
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

Trong workflow V2, `HR_SUBMITTED` còn yêu cầu thành viên chuyến ACTIVE có `role_in_cruise=OPERATIONS_MANAGER`, tài khoản ACTIVE và system role tương ứng. Thiếu vai trò trả `STAFFING_OPERATIONS_MANAGER_REQUIRED`, giữ nguyên trạng thái và revision. `CAPTAIN` không đáp ứng điều kiện này.

### Bàn giao chương trình trước khi kiểm tra tàu

SHIP_CHECKED kiểm tra POS theo khu vực và liên kết cho các dịch vụ trên tàu đã lên chương trình. Nếu thiếu độ phủ, không chuyển trạng thái và không gửi thông báo. Nếu đủ, chuyển SENT_TO_HR và ghi thông báo cho quản lý chuyến trong cùng giao dịch.

[Xem luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

## Bàn giao trực tiếp theo vai trò

V2 ASM hoàn thành bàn giao qua cruise-work; Ship CHECKED chuyển SENT_TO_HR; HR_SUBMITTED chuyển thẳng CRM. V2 các thao tác PLANNER_CONFIRMED, SHIP_CONFIRMED, RETURNED, OPS_APPROVED và OPS_RETURN_CRM qua endpoint này trả STAFFING_REVIEW_IN_CRUISE_PLAN. CRM dùng nộp hồ sơ chuyến và OPS dùng xét duyệt hồ sơ chuyến. Luồng LEGACY vẫn sử dụng kiểm tra hiện có.

[Sơ đồ bàn giao](../SHIP-STAFFING-HANDOFF.md).

Phần thay đổi đã rà soát về quyền theo tàu, thông báo và bước HR được mô tả trong [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

HR_SUBMITTED kiểm roster đã chọn, nhu cầu dịch vụ và revision rồi gửi Ship đã được chỉ định. SHIP_CHECKED kiểm placement/POS và chuyển CRM. Các nhánh trong sơ đồ cũ áp dụng khi hrBeforeShip=false.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md#yêu-cầu-v2-mới-theo-thứ-tự-hr-trước-ship).

## Phạm vi đọc hồ sơ

Kết quả thao tác CRM trả Snapshot tổng quan, kể cả trả hồ sơ về Ship hoặc HR.
