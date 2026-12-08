# CASMS Production Database Bootstrap (Local -> Supabase)

Thư mục này chứa bản sao lưu nguyên trạng **đã mã hóa** của database local `casms` (Flyway track `classpath:db/legacy-migration`, version `V200`, 139 Users, 28 Ships, 2 Cruises, 65 Suppliers, 80 Services, 43 OnboardActivities, 37 ShoreExcursions, 37 Large Objects / 3D ship models) cùng script bootstrap một lần lên Supabase.

## Nguyên tắc bắt buộc

1. **Chỉ chạy bootstrap đúng 1 lần duy nhất** khi database Supabase đích còn trống (`public.flyway_schema_history` và `public."User"` chưa tồn tại).
2. **Không bao giờ ghi đè hoặc xóa dữ liệu production** ở các lần deploy sau:
   - Script kiểm tra bảng sentinel `public.casms_production_bootstrap_state` (`status = 'COMPLETED'`) và sự tồn tại của `flyway_schema_history` / `"User"`.
   - Nếu đã tồn tại, script tự động bỏ qua và thoát thành công (`exit 0`).
3. **Các lần deploy tiếp theo chỉ chạy Flyway migration mới** (`classpath:db/legacy-migration`, từ V201 → V209 và các version V210+ về sau). Dữ liệu phát sinh trên production được lưu trực tiếp tại Supabase, không đồng bộ ngược về GitHub.
4. **Không lưu khóa giải mã hoặc mật khẩu Supabase trong Git**:
   - `CASMS_DB_BOOTSTRAP_KEY` được lưu trong GitHub Secrets (`gh secret set CASMS_DB_BOOTSTRAP_KEY`) và/hoặc `.env` trên máy chủ EC2 deploy.

## Cấu hình trên EC2 Production (`/home/ubuntu/casms/.env`)

```env
# Kết nối Supabase (dùng Direct 5432 hoặc Session Pooler 5432, KHÔNG dùng Transaction Pooler 6543 cho Flyway/pg_restore)
DB_URL=jdbc:postgresql://<supabase-host>:5432/postgres?sslmode=require&stringtype=unspecified
DB_USERNAME=<supabase-user>
DB_PASSWORD=<supabase-password>

SPRING_PROFILES_ACTIVE=prod
CASMS_FLYWAY_LOCATIONS=classpath:db/legacy-migration
CASMS_PROD_FLYWAY_LOCATIONS=classpath:db/legacy-migration

JWT_SECRET=<production-jwt-secret-at-least-64-chars>

# Bật cho lần deploy bootstrap đầu tiên (an toàn nếu để nguyên nhờ sentinel guard; có thể chuyển false sau khi xong)
CASMS_DB_BOOTSTRAP_ENABLED=true
CASMS_DB_BOOTSTRAP_KEY=<gia-tri-trong-github-secret-CASMS_DB_BOOTSTRAP_KEY>
```

## Hai cách chạy bootstrap lần đầu

1. **Tự động qua pipeline GitHub `main` → AWS CodeCommit → EC2 (`scripts/deploy.sh`)**:
   - Cấu hình `/home/ubuntu/casms/.env` như trên.
   - Push lên `main` → CodeDeploy chạy `scripts/deploy.sh` → gọi `database/production-bootstrap/bootstrap-supabase.sh` (chỉ restore nếu DB đích trống) → khởi chạy Backend Docker → Flyway tự nâng cấp `V200 → V209`.
2. **Chạy thủ công một lần từ GitHub Actions** (`.github/workflows/bootstrap-supabase.yml`):
   - Thêm 4 GitHub Secrets: `SUPABASE_DB_URL`, `SUPABASE_DB_USERNAME`, `SUPABASE_DB_PASSWORD`, `CASMS_DB_BOOTSTRAP_KEY`.
   - Vào **GitHub → Actions → Bootstrap Supabase Database (One-Time) → Run workflow**.
