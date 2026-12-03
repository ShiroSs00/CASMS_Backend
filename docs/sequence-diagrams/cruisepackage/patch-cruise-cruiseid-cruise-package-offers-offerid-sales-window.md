# PATCH /cruise/{cruiseId}/cruise-package-offers/{offerId}/sales-window

## Chuẩn bị và bàn giao ASM

Controller yêu cầu ASM hoặc Cruise Manager theo quyền cấu hình tương ứng. Service khóa chuyến rồi khóa gói, kiểm tra quyền chuẩn bị nếu người dùng là ASM, kiểm tra revision và khoảng thời gian nhận đặt chỗ. Gói đang mở bán hoặc đã gỡ bị chặn. Khi hợp lệ, flush và trả OfferView.

[Sơ đồ luồng và các nhánh giao dịch](../ASM-PREPARATION-EDITS.md).
