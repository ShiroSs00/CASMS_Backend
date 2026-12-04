# GET `/cruises/staffing-requests/{requestId}/review-details`

Trong phạm vi yêu cầu, đọc tàu và cabin, liên kết POS theo khu vực, các khu vực và hoạt động thiếu bố trí, danh sách phân công theo từng nhân viên. Roster trả `fullName` từ Employee cùng `userId` cho tham chiếu phân công.

```mermaid
sequenceDiagram
    actor Caller as Người dùng có quyền
    participant API as StaffingWorkflowController
    participant WF as StaffingWorkflowService
    participant DB as PostgreSQL
    Caller->>API: GET /cruises/staffing-requests/{requestId}/review-details
    API->>WF: reviewDetails với principal hiện hành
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

### Bàn giao chương trình trước khi kiểm tra tàu

Chi tiết phục vụ bố trí: dịch vụ trên tàu của chuyến, khu vực phục vụ, máy POS phù hợp và độ phủ từng dịch vụ. Chương trình tại cảng không được dùng làm đầu vào gắn POS.

[Xem luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

## Chuẩn bị và bàn giao ASM

Thông tin bố trí nhân sự loại đề nghị đã rút khỏi dữ liệu boong đề nghị.

[Sơ đồ và điều kiện](../ASM-PREPARATION-EDITS.md).

Phần thay đổi đã rà soát về quyền theo tàu, thông báo và bước HR được mô tả trong [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

Yêu cầu mới đọc nhu cầu dịch vụ từ chương trình trước khi có placement. Ship xử lý theo phân công chuyến.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md#yêu-cầu-v2-mới-theo-thứ-tự-hr-trước-ship).

## Phạm vi đọc hồ sơ

CRM nhận 403. Giữ dữ liệu vị trí, ca, nhân sự và POS cho đúng người xử lý. OPS được phân công đọc khi hồ sơ tới bước xét duyệt.
