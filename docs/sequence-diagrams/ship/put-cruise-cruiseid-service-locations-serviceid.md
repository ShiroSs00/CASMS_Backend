# PUT /cruise/{cruiseId}/service-locations/{serviceId}

## Chuẩn bị và bàn giao ASM

Controller yêu cầu CRUISE_READ và TOUR_PACKAGE_MANAGE. Service xác thực ASM và phạm vi chuyến sau khi khóa chuyến, kiểm tra boong cùng tàu và dịch vụ đang hoạt động. UPDATE theo serviceId, cruiseId và expectedRevision; ghi PENDING. Trả lại View của chuyến.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
