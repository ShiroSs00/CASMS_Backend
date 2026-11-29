# Lịch sử Flyway trước baseline

Nhánh main tại 7ff2b22b chứa 144 migration chung và một migration dành riêng cho production. Các tệp chung được chuyển nguyên nội dung vào [legacy-migration](../../src/main/resources/db/legacy-migration). [Production V38](../../src/main/resources/db/prod-migration/V38__lock_default_seeded_accounts.sql) giữ nguyên đường dẫn và nội dung. Hai thư mục vẫn được đóng gói trong JAR để Flyway xác thực lịch sử cũ trên môi trường đang vận hành.

Danh sách và checksum tham chiếu nằm trong [migration-checksums.properties](../../src/test/resources/flyway/migration-checksums.properties). [Quy trình nâng cấp và quay lui](../database/DATABASE_UPGRADE_AND_ROLLBACK.md) mô tả cách chọn đúng chuỗi migration cho từng database.
