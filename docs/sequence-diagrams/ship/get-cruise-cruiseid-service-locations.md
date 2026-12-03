# GET /cruise/{cruiseId}/service-locations

## Chuẩn bị và bàn giao ASM

Controller yêu cầu CRUISE_READ. Service kiểm tra phạm vi ASM hoặc Ship Manager được phân công, đọc đề nghị và bố trí thực tế. Ship Manager chưa nhận bàn giao không nhận đề nghị nháp. proposedDeckId là boong đề nghị, riêng với actualPlacement.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
