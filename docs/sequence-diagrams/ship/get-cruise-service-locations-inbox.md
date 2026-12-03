# GET /cruise/service-locations/inbox

## Chuẩn bị và bàn giao ASM

Controller yêu cầu SHIP_MANAGER và CRUISE_PREPARATION_READ. Service truy vấn chuyến DRAFT mà người dùng được phân công, chỉ đếm đề nghị PENDING cùng tàu sau ASM COMPLETED. Trả danh sách InboxItem.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

Inbox đọc đề xuất PENDING trong chuyến DRAFT thuộc tàu của người gọi. Scope vẫn yêu cầu role và quyền đọc ở controller, cùng quan hệ tàu hiện hành trong query. Trước khi ASM hoàn tất, dữ liệu có canAssign=false và blocker ASM_COMPLETION_REQUIRED. Khi chưa có staffing, blocker là STAFFING_REQUEST_REQUIRED. assignmentRequestId có thể null. recipientId là người quản lý đang đọc trong phạm vi. GET không ghi staffing hoặc proposal.
