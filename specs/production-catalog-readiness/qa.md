# Bằng chứng triển khai ngày 01/12/2026

## Kiểm kê và backup

Đối tượng kiểm kê là PostgreSQL 16.15 trong container local, database `casms`, Flyway legacy V160. PostgreSQL xác nhận transaction chỉ đọc. Database có 181 bảng public và 5.295 bản ghi tại thời điểm kiểm kê. Backup custom format có 151.517.783 byte, SHA-256 `cbe5ebcbb9ab7dc77afb6c5651e8e6280441957451fdc7d9774f9d124fbc16e2`. `pg_restore -l` đọc được archive và đã phục hồi archive vào database QA riêng.

| Phạm vi | Local trước | Kết quả đã kiểm tra |
| --- | ---: | --- |
| POS giả lập chưa cấp phát | 40 | Bản phục hồi QA còn 0 sau V161 và 0 khi chạy SQL lần hai |
| POS terminal | 0 | Cần hồ sơ thiết bị thật để cấu hình và kích hoạt |
| Danh mục tour / tour đã lên lịch | 44 / 0 | 44 tour khớp ít nhất một điều kiện thiếu dữ liệu của script kiểm kê |
| Nhà cung cấp | 22 | 18 chưa đạt đồng thời ACTIVE và VERIFIED |
| Cảng tham chiếu | 6 | 6 mã hiện hữu được tìm thấy, 0 mã bí danh trùng với mã đề xuất |
| Nhân viên / hồ sơ seed nhân sự | 120 / 120 | Cần đối chiếu nguồn và điều kiện HR theo từng hồ sơ |
| Dịch vụ / hoạt động / sản phẩm / gói | 103 / 46 / 121 / 37 | Kiểm kê tổng, lưu xác minh theo AC-05 đến AC-10 |
| Demo tàu, boong, cabin, dịch vụ, sản phẩm, gói, lịch dịch vụ | 1, 1, 4, 23, 1, 12, 3 | Cần rà bản ghi tham chiếu thực tế trước khi xử lý |

Trong 44 tour danh mục, 9 thiếu địa điểm, 9 thiếu thời lượng, 35 thiếu điểm tập trung hoặc dùng nội dung giữ chỗ, 44 thiếu mô tả và 35 có nhà cung cấp chưa đạt điều kiện. Không phát hiện thiếu cảng, giá, sức chứa dương hoặc liên kết cảng–địa điểm trong tập đã có đủ hai khóa.

## MD-EX-022 và TR-1005

Tour danh mục **Trải nghiệm biển đảo** có cảng VNPQC, địa điểm Hòn Mây Rút Trong, trạng thái definition ACTIVE và trạng thái PLANNED. Tour chưa có cruise stop thực tế. Bản ghi kiểm kê có thời lượng 360 phút, sức chứa 24, giá tham khảo 1.250.000 VND, mô tả và điểm tập trung trống. Nhà cung cấp đang INACTIVE/PENDING. Các phiên bản PUBLISHED của TR-1005 có bốn dòng mục lịch dùng tour này và có stop dự kiến. Dữ liệu thu được chưa chứng minh khả năng triển khai tour trong 65 phút hoặc điều kiện duyệt nhà cung cấp.

## Phạm vi triển khai

- Baseline V11 và legacy V161 giới hạn theo 40 mã seed gốc, nguồn SYNTHETIC_INVENTORY, trạng thái READY_UNASSIGNED và terminal trống. Migration giữ bản ghi đã cấp phát, đã retire hoặc không khớp seed. Migration khóa bảng và kiểm tra khóa ngoại tham chiếu trước khi xóa.
- Bộ chọn nguồn tour lọc nhà cung cấp ACTIVE và VERIFIED. Luồng gửi trực tiếp lịch mẫu và validation khi materialize vẫn cần được đối chiếu riêng nếu muốn đồng nhất phản hồi trên mọi đường ghi.
- SQL đối chiếu trên local cho thấy 35 tour khớp điều kiện cũ của bộ chọn và 0 tour khớp sau khi thêm điều kiện nhà cung cấp. Cần dữ liệu nhà cung cấp đủ điều kiện để bộ chọn phục vụ được các tuyến này.
- Cập nhật checksum lock cho hai migration mới và sáu migration có trong nguồn chưa được đăng ký. Các checksum đã đăng ký khớp nguồn hiện tại.
- Lần test tập trung gồm 7 ca đạt, 22 ca PostgreSQL bị bỏ qua do chưa có môi trường riêng trong lần chạy này. Lần đầu đã phát hiện SQL cũ trong `target/classes`, sau khi chuyển các bản sao cũ ra khỏi classpath thì bộ checksum đạt 3/3.
- Flyway baseline trên DB mới đã áp dụng và validate 10 migration đến V11. Lần chạy lại thực thi 0 migration. SQL kiểm tra cài mới đạt. Flyway legacy trên bản phục hồi áp dụng một migration từ V160 đến V161, validate 152 migration và thực thi 0 migration khi chạy lại.
- GitHub main đã được xác minh ở `78dac6c3`. Nhánh triển khai `codex/production-catalog-readiness` dùng worktree riêng dựa trên commit đó. Worktree gốc còn các thay đổi local từ trước.
- Kiểm tra sequence docs trên worktree nhánh triển khai báo thiếu 111 route, 562 diagram, 0 lỗi cấu trúc Mermaid. Worktree gốc báo thiếu 109 route, 155 diagram, 0 lỗi cấu trúc Mermaid.
- Trên main mới nhất, phần khởi tạo `BookingLookupContractTest` còn dùng constructor hai tham số. Nhánh triển khai đồng bộ với constructor ba tham số. Bộ test trên nhánh đạt 8 ca, 0 lỗi, 0 bỏ qua, gồm booking lookup, POS và checksum.
- Ca API bộ chọn tour đạt 1/1 trên Spring Boot và PostgreSQL QA, thông qua MockMvc và JWT. Cùng điểm đến và cảng, HTTP 200 trả đúng một tour khi nhà cung cấp đủ điều kiện và trả danh sách rỗng sau khi chuyển nhà cung cấp sang PENDING trong transaction test. Ca này chạy trên worktree gốc. Không có thay đổi upstream ở các mã và migration liên quan tới ca API này.

## Điều kiện nghiệm thu còn mở

Production chưa được nhận diện từ cấu hình khả dụng. Các thao tác ghi và phục hồi ở trên thuộc database QA. Số lượng local trước/sau chưa phản ánh số liệu production. Các AC về xóa hoặc cách ly toàn bộ demo, duyệt trạng thái từng bản ghi, dữ liệu thương mại, API theo vai trò và triển khai/commit toàn bộ vẫn cần bằng chứng.

## Bổ sung hồ sơ Phú Quốc

Theo yêu cầu cập nhật, bộ chọn lịch mẫu tiếp tục hiển thị tour đang chờ xác minh nhà cung cấp. Các điều kiện của bước tạo chuyến thực tế vẫn áp dụng. Kết quả lọc 35 → 0 ở phần trên thuộc lần triển khai trước.

Baseline V12 và legacy V162 bổ sung mô tả điểm đến, tuyến WaterBus công bố và thông tin liên hệ doanh nghiệp vào các trường trống của MD-EX-022 và nhà cung cấp nguồn. Chạy thử trên local trong transaction rollback cập nhật đúng một dòng tour và một dòng nhà cung cấp. Trạng thái nhà cung cấp vẫn INACTIVE/PENDING, trường điểm tập trung còn trống. Tuyến WaterBus công bố xuất phát từ An Thới, khác vị trí cảng tàu khách của TR-1005. Thời gian, điểm đón và phương án trung chuyển của chuyến vẫn cần đối tác và bộ phận vận hành xác nhận. [Trang điểm đến và liên hệ](https://phuquoctrip.com/vi/hon-may-rut-trong) · [Tuyến WaterBus](https://phuquoctrip.com/en/blog/may-rut-trong-island-the-ultimate-tropical-paradise-in-phu-quoc.html).

Flyway áp dụng V12 trên database QA mới. Tám test tập trung và một test API PostgreSQL đạt. Trên PostgreSQL local đã backup, Flyway ghi nhận V162 thành công. Truy vấn xác nhận mô tả và liên hệ công khai đã có, đồng thời MD-EX-022 khớp điều kiện bộ chọn lịch mẫu.
