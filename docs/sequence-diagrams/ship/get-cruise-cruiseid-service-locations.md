# GET /cruise/{cruiseId}/service-locations

## Chuẩn bị và bàn giao ASM

Controller yêu cầu CRUISE_READ. Service kiểm tra phạm vi ASM hoặc Ship Manager được phân công, đọc đề nghị và bố trí thực tế. Ship Manager chưa nhận bàn giao không nhận đề nghị nháp. proposedDeckId là boong đề nghị, riêng với actualPlacement.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

Inbox đọc đề xuất PENDING trong chuyến DRAFT thuộc tàu của người gọi. Scope vẫn yêu cầu role và quyền đọc ở controller, cùng quan hệ tàu hiện hành trong query. Trước khi ASM hoàn tất, dữ liệu có canAssign=false và blocker ASM_COMPLETION_REQUIRED. Khi chưa có staffing, blocker là STAFFING_REQUEST_REQUIRED. assignmentRequestId có thể null. recipientId là người quản lý đang đọc trong phạm vi. GET không ghi staffing hoặc proposal.

## Phạm vi đọc hồ sơ

CRM không đọc phương án boong và khu vực. OPS được phân công được đọc chi tiết ở giai đoạn xét duyệt.
