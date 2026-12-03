# DELETE /cruise/{cruiseId}/service-locations/{serviceId}

## Chuẩn bị và bàn giao ASM

Controller yêu cầu CRUISE_READ và TOUR_PACKAGE_MANAGE. Service khóa chuyến, kiểm tra quyền chuẩn bị ASM và đánh dấu WITHDRAWN và tăng revision của đề nghị theo serviceId, cruiseId, expectedRevision; trả ApiResponse rỗng. Xung đột hoặc đề nghị không còn trả SERVICE_LOCATION_CHANGED.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).
