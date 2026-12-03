# GET /cruise-plans/{cruiseId}/package-coverage

Đối chiếu dịch vụ của các gói đã gắn và chưa ngừng sử dụng với chương trình của chuyến. Dịch vụ từ API bổ sung chương trình được đăng ký vào cùng danh sách dịch vụ dự kiến. Xem [luồng bổ sung chương trình từ gói](../ASM-PACKAGE-PROGRAM-FLOWS.md).

Coverage gom theo ID dịch vụ từ gói đã gắn. Một dịch vụ đã bố trí trên tàu, đã lập hoặc có ca phục vụ còn hiệu lực được tính đã lập. Nhánh ghi giữ khóa chuyến, kiểm tra revision và phạm vi từng dịch vụ, bỏ qua dịch vụ đã lập và trả lỗi từng dòng khi dịch vụ nằm ngoài gói.

## Độ phủ trước bàn giao ASM

Độ phủ tính đề nghị boong PENDING của chuyến đang dùng tàu tương ứng cho dịch vụ đang hoạt động và không yêu cầu lịch.

[Sơ đồ và quy tắc chung](../ASM-PREPARATION-EDITS.md).
