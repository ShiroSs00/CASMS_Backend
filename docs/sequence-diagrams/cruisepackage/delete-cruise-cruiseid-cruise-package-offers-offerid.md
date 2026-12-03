# DELETE /cruise/{cruiseId}/cruise-package-offers/{offerId}

## Chuẩn bị và bàn giao ASM

Controller yêu cầu vai trò ASM và TOUR_PACKAGE_MANAGE. Khóa chuyến rồi khóa gói; kiểm tra expectedRevision, dữ liệu đặt chỗ và lựa chọn trong hồ sơ chuyến. Khi hợp lệ, ghi RETIRED và tắt hai cờ bán. Trả ApiResponse rỗng. Giữ giá và quyền lợi.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
