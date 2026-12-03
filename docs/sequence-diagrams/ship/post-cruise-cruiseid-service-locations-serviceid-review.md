# POST /cruise/{cruiseId}/service-locations/{serviceId}/review

## Chuẩn bị và bàn giao ASM

Controller yêu cầu CRUISE_READ và CRUISE_PREPARATION_READ. Service khóa chuyến và kiểm tra Ship Manager được phân công, ASM đã bàn giao, revision và điều kiện bố trí thực tế khi xác nhận. Trả View, hoặc 409 ASM_HANDOFF_REQUIRED nếu chưa bàn giao.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
