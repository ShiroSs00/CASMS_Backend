# Database hiện có và phương án quay lui

Trước khi triển khai, DBA sao lưu và diễn tập restore vào PostgreSQL cô lập. Kiểm tra schema history ở quyền chỉ đọc, xác định version, script, checksum và bản ghi lỗi. Giữ bản sao lưu trong kho được phê duyệt.

| Đích | Cấu hình |
| --- | --- |
| Database trống | SPRING_PROFILES_ACTIVE=prod và CASMS_PROD_FLYWAY_LOCATIONS=classpath:db/migration |
| Database production hiện có với lịch sử cũ | SPRING_PROFILES_ACTIVE=prod và CASMS_PROD_FLYWAY_LOCATIONS=classpath:db/legacy-migration,classpath:db/prod-migration |
| Database dev hiện có | Launcher start-be.bat dùng legacy-migration |

Cấu hình override là điều kiện triển khai tại chỗ cho production cũ. Giữ Flyway validate và baseline-on-migrate=false. Chạy validate trên bản sao trước khi triển khai. Với lịch sử lệch checksum hoặc version, dừng để DBA đối chiếu. Lần thay đổi này chưa kiểm tra môi trường production đang chạy phiên bản nào.

Hai bộ migration phiên bản thấp dùng cho hai dòng lịch sử riêng. Không chạy lẫn các location hoặc thay đổi lịch sử đã áp dụng. Đồng bộ migration thay đổi schema sau này trên hai dòng hoặc thiết kế một đợt hội tụ đã diễn tập. Bổ sung baseline dạng B cho database hiện có là một phương án tương lai, cần biết lịch sử production thực tế và điều kiện nâng cấp trước khi thiết kế.

Muốn chuyển dữ liệu cũ sang nền mới, tạo database đích tách biệt và lập kế hoạch copy dữ liệu có mapping, kiểm tra khóa ngoại, đếm và đối soát nghiệp vụ. Giữ database cũ và endpoint cũ sẵn sàng cho quay lui. Sau khi có ghi dữ liệu trên đích mới, cần đối soát các thay đổi phát sinh trước khi đổi kết nối ngược lại.

Nếu candidate có lỗi, giữ database cũ ở chuỗi legacy và quay lại artifact đã được phê duyệt. Với khởi tạo mới, restore hoặc tạo database thay thế từ bản sao đã kiểm chứng theo quy trình DBA.
