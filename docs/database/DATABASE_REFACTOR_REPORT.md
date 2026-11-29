# Tái cấu trúc Flyway và dữ liệu nền

Nhánh refactor/flyway-production-baseline dựa trên main 7ff2b22b. Trước thay đổi, chuỗi production gồm 145 migration đến V153, kể cả production V38. Database mới sử dụng ba migration, gồm schema cuối cùng, cấu hình hệ thống và dữ liệu nền. Các tệp legacy vẫn đóng gói riêng để phục vụ validate và nâng cấp database hiện có.

V1 bảo toàn schema ứng dụng. V2 nạp 11 role, 207 ánh xạ quyền và 5 quy tắc mã nghiệp vụ từ dữ liệu V153. Initializer hiện có vẫn đồng bộ quyền khi Spring khởi động. V3 nạp catalog chuẩn hóa. Bản mới bỏ khỏi luồng production khởi tạo dữ liệu tàu, cabin, boong, khách, tour và dịch vụ mẫu, tài khoản seed và tỷ giá lịch sử. DemoCatalogSeeder chỉ chạy ở profile demo.

## Bằng chứng kiểm thử

| Kiểm tra | Kết quả |
| --- | --- |
| PostgreSQL A, chuỗi cũ và production V38 | 145 migration, Flyway validate thành công tại V153 |
| PostgreSQL B, schema và dữ liệu mới | Flyway migrate và validate thành công với 3 migration |
| PostgreSQL mới từ bản V3 cuối | V1–V3 và DATABASE_VALIDATION.sql thành công |
| Khởi tạo bằng JAR production | JAR khởi động với profile prod và database trống, chỉ chạy V1–V3. Kiểm định dữ liệu sau khởi động thành công |
| So sánh schema | 176 bảng mỗi bên, 0 sai khác chưa giải thích |
| Ràng buộc, trùng mã, orphan, bảng giao dịch | 447 FK đã validate, 0 liên kết tour mồ côi, bảng ngoài danh sách seed đều trống |
| Tính lặp lại | Chạy V3 trong transaction rollback, 0/177 digest thay đổi |
| Hibernate on PostgreSQL và HTTP | Profile prod khởi động, login HTTP 200, catalog với ACTIVITY_SERVICE_MANAGER HTTP 200, trả 8 nhãn tiếng Anh |
| Maven compile, package và unit test tập trung | Build thành công trong thư mục output riêng, 33 đạt, 0 lỗi, 0 bỏ qua |
| Repository và Flyway legacy | 13 đạt, 0 lỗi, 1 bỏ qua. Ca clone database có dữ liệu thật yêu cầu source riêng |
| Kiểm tra tài liệu sequence toàn repo | 106 route và 113 diagram thiếu trong phần hiện trạng. Refactor này không sửa route hoặc contract |

Phạm vi kiểm thử là PostgreSQL cô lập. Việc áp dụng vào database đang vận hành và deploy production cần phê duyệt riêng. Phải chọn location legacy trước khi triển khai tại chỗ trên database cũ. Hồ sơ HR, cảng, nhà cung cấp và giá/định mức cần quy trình phê duyệt nghiệp vụ.

- [Đối chiếu schema](SCHEMA_COMPARISON_REPORT.md)
- [Kiểm đếm master data](MASTER_DATA_REPORT.md)
- [Nguồn dữ liệu](MASTER_DATA_SOURCES.md)
- [Khởi tạo database mới](DATABASE_IMPORT_GUIDE.md)
- [Nâng cấp và quay lui](DATABASE_UPGRADE_AND_ROLLBACK.md)
