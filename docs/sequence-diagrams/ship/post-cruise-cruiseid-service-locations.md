# POST /cruise/{cruiseId}/service-locations

Khóa chuyến, kiểm tra phạm vi ASM rồi xác minh dịch vụ và boong. Kiểm tra khóa duy nhất của đề nghị theo chuyến × dịch vụ. Đề nghị cũ bị trả lại hoặc thuộc tàu khác có thể được gửi lại; chỉnh sửa thông tin đề nghị dùng PUT.

[Sơ đồ giao dịch](../ASM-PREPARATION-EDITS.md).

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).
