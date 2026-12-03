# GET /cruise/service-locations/inbox

## Chuẩn bị và bàn giao ASM

Controller yêu cầu SHIP_MANAGER và CRUISE_PREPARATION_READ. Service truy vấn chuyến DRAFT mà người dùng được phân công, chỉ đếm đề nghị PENDING cùng tàu sau ASM COMPLETED. Trả danh sách InboxItem.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
