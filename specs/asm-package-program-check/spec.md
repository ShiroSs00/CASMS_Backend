# Kiểm tra và bổ sung chương trình theo gói

Nguồn tiêu chí chấp nhận là yêu cầu chi tiết của Activity Manager trong task “Cải tiến luồng gói du thuyền và thiết lập chương trình”.

- Tạo hoặc thay phiên bản gói kiểm tra tour đã lên lịch ở đúng chuyến theo ID nguồn. Trả tên gói và tên tour thiếu. Không tự tạo hoặc loại tour.
- Màn hình kiểm tra lấy hợp hoạt động và dịch vụ bắt buộc của các gói đã áp dụng. Chỉ trả thành phần chưa có trên chuyến. Thành phần dùng chung xuất hiện một lần. Tour đã được xử lý ở bước gắn gói.
- Form bổ sung từ danh sách thiếu và tái sử dụng thông tin danh mục. Lịch và nhân sự chỉ yêu cầu theo loại hoạt động hoặc cấu hình dịch vụ.
- Lưu nhiều dòng trong một giao dịch. Kiểm tra quyền, trạng thái, phiên bản, đích, dữ liệu đầu vào và khả năng gửi lại. Giữ nguyên các thành phần đã thiết lập.
- Khi thành công, reload gói và chương trình theo chuyến. Kiểm tra lại không hiện dòng đã lưu. Không chuyển trạng thái ASM.
- Bước hoàn tất ASM hiện tại phải chặn khi thiếu thành phần bắt buộc. Giữ nguyên quy trình HR, xác nhận boong, POS và duyệt bán.
