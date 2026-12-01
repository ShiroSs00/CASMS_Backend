# Chuẩn hóa danh mục vận hành CASMS

**Ngày** 01/12/2026

**Trạng thái** 16 tiêu chí đã được chủ yêu cầu phê duyệt. Triển khai và nghiệm thu đang thực hiện.

**Nguồn** Prompt đính kèm ngày 01/12/2026, mục 1–9. Các bảng mã và thông số nằm trong [dữ liệu tham chiếu](reference.md).

## Phạm vi đã xác nhận

- DBA kiểm kê dữ liệu và quan hệ phụ thuộc, tạo backup trước khi ghi và cung cấp số liệu trước/sau. Nhà vận hành duyệt dữ liệu thương mại, hồ sơ đối tác và điều kiện kích hoạt. Backend xử lý nguyên nhân dữ liệu hoặc API. QA đối chiếu kết quả theo các vai trò hiện có.
- Production giữ dữ liệu nghiệp vụ hợp lệ và lịch sử giao dịch. Dữ liệu demo đã xác minh và không có phụ thuộc cần giữ có thể xóa. Các bản ghi có phụ thuộc giao dịch hoặc audit cần cách ly hoặc vô hiệu hóa bằng cơ chế hiện có. Tài khoản chức năng, snapshot đã bán và giao dịch POS được bảo toàn.
- Các giá, định mức, cấu hình POS và thông số vận hành trong prompt là đề xuất. 120 hồ sơ nhân sự mô phỏng thuộc môi trường đồ án. Dữ liệu công khai về nhà cung cấp được dùng để rà ứng viên. Trạng thái xác minh và kích hoạt dựa trên hồ sơ được duyệt.
- FE sử dụng API hiện hành. Khi dữ liệu hợp lệ vẫn bị ẩn, rà bộ lọc, phân trang, tìm kiếm, locale, DTO, phân quyền và phạm vi cảng, tàu, khu vực. Sửa BE khi xác định được lỗi, tuân thủ validation và authorization hiện có.

## Tiêu chí nghiệm thu và truy vết

| Yêu cầu | AC | Tác động BE và kịch bản QA |
| --- | --- | --- |
| FR-01 Làm sạch demo | AC-01. Với DB đích đã kiểm kê và backup, khi xử lý danh sách demo có chứng cứ nguồn tạo và quan hệ, mọi mục đã xác minh có kết quả xóa hoặc cách ly. Profile demo vẫn nạp được dữ liệu vào DB riêng. | DBA đối chiếu seed, UUID, mã và QA API. Đếm trước/sau. Kiểm tra bản ghi cách ly vắng mặt khỏi danh sách vận hành, bản ghi thật trùng từ khóa vẫn tồn tại. |
| FR-01 Bảo toàn dữ liệu | AC-02. Sau cleanup, giao dịch, snapshot đã bán, audit, tài khoản chức năng và quan hệ nghiệp vụ cần giữ còn nguyên. | So sánh số liệu và khóa theo phạm vi đã duyệt. Thử ca demo có booking, invoice hoặc payment. |
| FR-02 Cảng và địa điểm | AC-03. Đối chiếu đủ 6/6 cảng với mã hiện hữu, mã quốc gia, múi giờ và địa điểm. Cụm Phú Mỹ cần terminal cụ thể trước khi dùng vào lịch. | Kiểm tra trùng mã và thực thể, phạm vi địa điểm, nguồn công khai và khả năng khai thác được xác minh. |
| FR-03 Tour và supplier | AC-04. Đối chiếu đủ 35/35 tour, ghi trường còn thiếu và trạng thái. Tour đủ điều kiện có cảng, địa điểm, nhà cung cấp, thời lượng, VND, sức chứa, nhân sự, điểm tập trung hoặc quy tắc, nội dung và an toàn. Khi xếp lịch, kiểm tra điểm tập trung thực tế, lần ghé cảng, hạn trở lại tàu và giờ rời cảng trừ ít nhất 60 phút. | Kiểm tra danh mục độc lập với chuyến, lập lịch từ tour hợp lệ, từ chối supplier chưa duyệt và tour ngoài cửa sổ cảng. Hai tour tới cùng địa điểm có thể khác tuyến hoặc thời lượng. |
| FR-04 Dịch vụ | AC-05. Đối chiếu đủ 30/30 dịch vụ, với đơn vị, giá và cách sử dụng theo chính sách đã duyệt. | Thử dịch vụ bán riêng, quyền lợi đã bao gồm, dịch vụ miễn phí và an toàn bắt buộc. |
| FR-04 Hoạt động | AC-06. Đối chiếu đủ 20/20 hoạt động, gồm nội dung, thời lượng, sức chứa, nhân sự, khu vực và an toàn. | Kiểm tra danh mục và lập lịch độc lập. Hoạt động tham chiếu dài tối đa 60 phút vẫn chịu validation lập lịch hiện hành. |
| FR-05 Sản phẩm POS | AC-07. Đối chiếu đủ 30/30 sản phẩm với mã, đơn vị, giá VND và trạng thái được duyệt. | Kiểm tra danh sách theo quyền và xử lý sản phẩm thiếu kho hoặc giá. Tồn kho phát sinh theo nghiệp vụ nhập hàng. |
| FR-05 Thiết bị POS | AC-08. Đối chiếu 12/12 cấu hình mẫu với thiết bị tồn tại. Thiết bị chỉ được bật khi tàu, boong, khu vực, dịch vụ, quyền, tài khoản và credential theo nghiệp vụ hợp lệ. | Kiểm tra ca đủ điều kiện và sai tàu hoặc thiếu quyền. Dùng luồng BE hiện hành cho cập nhật trạng thái có hiệu ứng session hoặc audit. |
| FR-06 HR | AC-09. Kiểm kê bộ 120 hồ sơ nếu có, đối chiếu phòng ban, chức danh, kỹ năng, liên kết tài khoản và khả năng phân công trong môi trường đồ án. Production dùng hồ sơ nhân sự được phép sử dụng. | Kiểm tra roster, quyền HR, điều kiện phân công và mã nhân viên trùng. |
| FR-07 Gói dịch vụ | AC-10. Đối chiếu 4 gói chính và 8 gói bổ sung. Gói đủ điều kiện có mapping dịch vụ, quyền lợi, đơn vị, định mức, giá và phạm vi phù hợp. | Thử gói đủ và thiếu mapping, quyền lợi giới hạn theo người/ngày/chuyến và snapshot giao dịch đã bán. |
| FR-08 Song ngữ | AC-11. Dữ liệu thuộc phạm vi dịch hiển thị đúng vi/en qua cấu trúc hiện có. | Gọi danh sách, chi tiết và tra cứu theo hai locale. Kiểm tra thiếu bản dịch theo hợp đồng API hiện hành. |
| FR-08 Dữ liệu cho FE | AC-12. Với tài khoản đúng quyền và dữ liệu hợp lệ, API trả đúng danh sách, detail và dropdown. Dữ liệu sai phạm vi hoặc thiếu quyền bị lọc đúng quy tắc. | Kiểm thử tour theo cảng/địa điểm, POS theo tàu/khu vực, HR roster, dịch vụ, hoạt động, sản phẩm, package, cùng các luồng HR, Ship Manager, Itinerary Manager và OPS. |
| FR-09 Flyway | AC-13. Validate, migrate, khởi động BE và Hibernate schema validation thành công trên bản sao DB cũ và DB cài mới, mỗi DB dùng đúng migration path. | Ghi baseline, version, profile, migration location, kết quả test và đối chiếu lịch sử Flyway. |
| FR-09 Chạy lại | AC-14. Chạy lại quy trình triển khai giữ nguyên số lượng theo khóa nghiệp vụ, không trùng và không ghi đè dữ liệu vận hành cập nhật thủ công bằng mặc định chưa duyệt. | So sánh số bản ghi và giá trị đã chỉnh trên cả hai migration path. |
| FR-10 Bằng chứng | AC-15. Có kết quả SQL/API trước và sau theo bảng, gồm tổng, xóa, cách ly, bổ sung, cập nhật, đủ/chưa đủ điều kiện và lý do. | Gắn query, API, vai trò, thời điểm, số ca chạy và kết quả. Hạn chế bằng chứng vào dữ liệu tổng hợp và mã được phép. |
| FR-10 Git | AC-16. Migration và dữ liệu tham chiếu được commit sau kiểm thử trên nhánh xuất phát từ main mới nhất, kèm báo cáo và commit ID. | Kiểm tra commit, bảo toàn thay đổi local và giới hạn nội dung Git vào dữ liệu được phép công bố. |

## Đề xuất triển khai

1. Kiểm kê chỉ đọc, xác nhận mã hiện hữu và phân tích các bản ghi tham chiếu. Sử dụng [script kiểm kê hiện có](../../database/scripts/audit-production-demo.sql) làm điểm bắt đầu.
2. Lập danh sách sửa có nguồn và quyết định xử lý theo bản ghi. Ghi số liệu trước khi thay đổi và kiểm tra khả năng phục hồi từ backup.
3. Thử migration mới trên bản sao DB cũ và DB cài mới. Chạy lại quy trình để xác nhận tính lặp an toàn, sau đó đối chiếu API và lập báo cáo theo 16 AC.

## Điểm cần xác nhận

- DBA xác nhận database đích, quyền đọc, migration path và nơi lưu bản backup. Danh sách xóa hoặc cách ly phụ thuộc vào kết quả kiểm kê và các quan hệ thực tế.
- Chủ dữ liệu cung cấp hồ sơ đã duyệt cho các tham số thương mại, nhà cung cấp, năng lực cảng và thiết bị. Các bảng tham chiếu hỗ trợ kiểm kê và đối chiếu trước khi có quyết định.
- Tour Phú Quốc MD-EX-022 nằm ngoài bộ 35 tour. Để xử lý TR-1005, cần xác nhận riêng nhà cung cấp, điểm tập trung và thời lượng khả thi. Nguồn hiện có ghi 360 phút tham khảo, lịch đang xếp 65 phút.
