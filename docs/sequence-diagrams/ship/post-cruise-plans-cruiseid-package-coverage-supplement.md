# POST /cruise-plans/{cruiseId}/package-coverage/supplement

Bổ sung theo quyền lợi của gói đã gắn vào chuyến. Chia sẻ hàm ghi danh sách dịch vụ và revision với API bổ sung chương trình. Chèn có chống trùng qua khóa duy nhất và chỉ tăng revision nếu có dòng mới. Xem [luồng bổ sung chương trình từ gói](../ASM-PACKAGE-PROGRAM-FLOWS.md).

Coverage gom theo ID dịch vụ từ gói đã gắn. Một dịch vụ đã bố trí trên tàu, đã lập hoặc có ca phục vụ còn hiệu lực được tính đã lập. Nhánh ghi giữ khóa chuyến, kiểm tra revision và phạm vi từng dịch vụ, bỏ qua dịch vụ đã lập và trả lỗi từng dòng khi dịch vụ nằm ngoài gói.

## Độ phủ trước bàn giao ASM

Khi tính lại các mục cần bổ sung, Service bỏ qua dịch vụ đã có đề nghị PENDING đúng tàu thuộc loại không yêu cầu lịch. Các kiểm tra lịch riêng vẫn thực thi.

[Sơ đồ và quy tắc chung](../ASM-PREPARATION-EDITS.md).
