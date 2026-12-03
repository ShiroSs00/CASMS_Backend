# DELETE /cruise/{cruiseId}/service-locations/{serviceId}

## Chuẩn bị và bàn giao ASM

Controller yêu cầu CRUISE_READ và TOUR_PACKAGE_MANAGE. Service khóa chuyến, kiểm tra quyền chuẩn bị ASM và đánh dấu WITHDRAWN và tăng revision của đề nghị theo serviceId, cruiseId, expectedRevision; trả ApiResponse rỗng. Xung đột hoặc đề nghị không còn trả SERVICE_LOCATION_CHANGED.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
