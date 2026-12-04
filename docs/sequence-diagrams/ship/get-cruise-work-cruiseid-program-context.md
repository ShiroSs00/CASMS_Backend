# GET `/cruise-work/{cruiseId}/program-context`

Người được giao ASM đọc ngữ cảnh chương trình. Chỉ được chỉnh khi nhiệm vụ ở IN_PROGRESS theo kiểm tra mayConfigurePrograms.

```mermaid
sequenceDiagram
    actor Caller as Người dùng có quyền
    participant API as CruiseWorkHandoffController
    participant Service as CruiseWorkHandoffService
    participant DB as PostgreSQL
    Caller->>API: GET /cruise-work/{cruiseId}/program-context
    API->>Service: programContext
    Service->>DB: Đọc công việc và kiểm tra phạm vi
    DB-->>Service: Công việc và trạng thái
    Service-->>API: Kết quả trong phạm vi người gọi
    API-->>Caller: ApiResponse
```

[Xem luồng bàn giao đầy đủ](../SHIP-STAFFING-HANDOFF.md).

## Thành phần bắt buộc từ gói du thuyền

Program context tính thêm vấn đề thành phần bắt buộc thuộc gói chưa được bố trí trên chuyến. Endpoint chỉ đọc. [Luồng kiểm tra và bổ sung chương trình](../ASM-PACKAGE-PROGRAM-FLOWS.md#hoàn-tất-asm)

Coverage gom theo ID dịch vụ từ gói đã gắn. Một dịch vụ đã bố trí trên tàu, đã lập hoặc có ca phục vụ còn hiệu lực được tính đã lập. Nhánh ghi giữ khóa chuyến, kiểm tra revision và phạm vi từng dịch vụ, bỏ qua dịch vụ đã lập và trả lỗi từng dòng khi dịch vụ nằm ngoài gói.

## Chuẩn bị và bàn giao ASM

Gói đã gỡ không nằm trong danh sách thành phần của gói cần hoàn tất; lịch và dịch vụ dự kiến vẫn thuộc chương trình riêng của chuyến.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).

Kiểm tra hoàn tất ASM đọc liên kết quyền lợi của từng gói còn gắn với chuyến. Nếu quyền lợi áp dụng chưa liên kết hợp lệ với hoạt động, tour hoặc dịch vụ của chính chuyến, `issues` có `PACKAGE_BENEFIT_UNBOUND`. Kiểm tra này không yêu cầu duyệt giá hoặc duyệt bố trí của Ship Manager.

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

Với hồ sơ V3, ASM thấy V3_PROGRAM_SUPPLY_REQUIRED nếu lịch dịch vụ, hoạt động hoặc tour chưa có snapshot nguồn cung còn khớp thời gian và hợp đồng. V3_PROGRAM_PRICE_REQUIRED báo thiếu giá hoặc tiền tệ. Khi hoàn thành bước ASM, hệ thống kiểm lại và trả 422 nếu còn lỗi.
