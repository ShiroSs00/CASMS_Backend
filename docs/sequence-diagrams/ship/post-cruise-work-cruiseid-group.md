# POST /cruise-work/{cruiseId}/{group}

## Operations preparation

See the [reviewed flow](../CRUISE-PREPARATION-REVIEW-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

### Bàn giao chương trình trước khi kiểm tra tàu

Đối với yêu cầu đã đi qua luồng staffing, việc ASM được tạo hoặc tái sử dụng từ bước khởi tạo. Không thể gửi yêu cầu SHIP độc lập để bỏ qua bước hoàn tất ASM.

[Xem luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

Việc nhóm ASM của yêu cầu mới được bàn giao tiếp cho HR khi hoàn tất.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

CRM nhận trạng thái và revision của việc nhóm Ship. Dữ liệu yêu cầu, phản hồi và người nhận việc Ship được lược bỏ khỏi panel.
