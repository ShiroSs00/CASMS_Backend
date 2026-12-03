# POST /cruise/{cruiseId}/service-locations/batch

Kiểm tra quyền chuẩn bị ASM, khóa chuyến, kiểm tra revision nếu được gửi và xác minh toàn bộ lô trước khi ghi. Lặp dịch vụ trong lô hoặc có đề nghị đang áp dụng sẽ được báo lỗi theo dòng.

[Sơ đồ giao dịch](../ASM-PREPARATION-EDITS.md).

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).
