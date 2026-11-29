# Khởi tạo database mới

1. Dùng PostgreSQL trống, với role migration được cấp quyền tạo object trong schema public và cài extension theo yêu cầu của V1.
2. Chạy ứng dụng với SPRING_PROFILES_ACTIVE=prod, DB_URL, DB_USERNAME, DB_PASSWORD và JWT_SECRET từ hệ thống quản lý secret. Đặt CASMS_PROD_FLYWAY_LOCATIONS=classpath:db/migration để chỉ dùng V1–V3. Bật tích hợp mail và thanh toán sau khi đã có cấu hình được duyệt.
3. Kiểm tra Flyway migrate và validate, Hibernate schema validation và trạng thái ứng dụng. Chạy file kiểm định dưới quyền chỉ đọc trước bootstrap.

~~~sh
psql -X -f docs/database/DATABASE_VALIDATION.sql
~~~

psql lấy kết nối từ môi trường hoặc cấu hình riêng. Khi dùng Docker Compose, đặt cả SPRING_PROFILES_ACTIVE và CASMS_PROD_FLYWAY_LOCATIONS trong môi trường triển khai. File nguồn không cần chạy thêm vì V3 đã chứa dữ liệu đã chuẩn hóa.

## Cấp tài khoản quản trị đầu tiên

DBA cấp một tài khoản quản trị đã được phê duyệt sau kiểm định. Tạo hash BCrypt bằng PasswordEncoder tương thích trong môi trường bảo mật. Dùng truy vấn chuẩn bị sau và bind hai tham số lần lượt là username và hash. Thực thi trong một transaction với role có quyền ghi hai bảng. Unique constraint bảo vệ username trùng và lỗi phải rollback toàn bộ giao dịch.

~~~sql
WITH added_user AS (
    INSERT INTO public."User" (user_id, username, password_hash, status, created_at, updated_at)
    VALUES (gen_random_uuid(), $1, $2, 'ACTIVE', now(), now())
    RETURNING user_id
)
INSERT INTO public."UserRole" (user_id, role)
SELECT user_id, 'ADMIN' FROM added_user;
~~~

Cấp thông tin đăng nhập qua kênh quản lý secret. Xác minh đăng nhập và quyền quản trị. Hồ sơ staging nhân viên cần qua quy trình duyệt và import HR riêng.
