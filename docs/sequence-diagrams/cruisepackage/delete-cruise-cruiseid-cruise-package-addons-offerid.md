# DELETE /cruise/{cruiseId}/cruise-package-addons/{offerId}

## Chuẩn bị và bàn giao ASM

Controller yêu cầu vai trò ASM và TOUR_PACKAGE_MANAGE. Trong giao dịch, khóa chuyến, kiểm tra quyền chuẩn bị, khóa cấu hình và so sánh expectedRevision. Xóa bằng JPA, flush và trả ApiResponse rỗng. Sai chuyến, sai revision hoặc đã bàn giao trả lỗi.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
