# POST `/cruises/{cruiseId}/staffing-requests`

Quản lý lịch trình phụ trách gửi revision lịch trình và các định mức dịch vụ. Giao dịch khóa chuyến, kiểm tra điều kiện và lưu yêu cầu ở PENDING_SHIP_REVIEW cùng lịch sử.

```mermaid
sequenceDiagram
    actor Caller as Người dùng có quyền
    participant API as StaffingWorkflowController
    participant WF as StaffingWorkflowService
    participant DB as PostgreSQL
    Caller->>API: POST /cruises/{cruiseId}/staffing-requests
    API->>WF: submit với principal hiện hành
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

Giao việc ASM hoặc dùng lại phần chương trình đã hoàn tất. Yêu cầu chưa hoàn tất chương trình ở PENDING_ASM và xuất hiện cho quản lý tàu sau khi chương trình đạt.

[Xem luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

## Thành phần bắt buộc từ gói du thuyền

Khi đánh giá công việc ASM đã hoàn tất và còn hợp lệ, kiểm tra thêm thành phần bắt buộc của gói. Nếu ASM chưa đủ điều kiện, xử lý qua luồng PENDING_ASM hiện hành. [Luồng kiểm tra và bổ sung chương trình](../ASM-PACKAGE-PROGRAM-FLOWS.md#hoàn-tất-asm)

Coverage gom theo ID dịch vụ từ gói đã gắn. Một dịch vụ đã bố trí trên tàu, đã lập hoặc có ca phục vụ còn hiệu lực được tính đã lập. Nhánh ghi giữ khóa chuyến, kiểm tra revision và phạm vi từng dịch vụ, bỏ qua dịch vụ đã lập và trả lỗi từng dòng khi dịch vụ nằm ngoài gói.

Phần thay đổi đã rà soát về quyền theo tàu, thông báo và bước HR được mô tả trong [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

Yêu cầu V2 mới lưu hrBeforeShip=true. Sau khi ASM hoàn thành, HR nhận việc trước Ship.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md#yêu-cầu-v2-mới-theo-thứ-tự-hr-trước-ship).
