# CASMS — Hướng dẫn Thực hiện Reset Demo Data từ GitHub Actions (Runbook)

## 1. Điều kiện tiên quyết (Thực hiện một lần bởi Project Owner)
Hoàn tất cấu hình trong [RESET_WORKFLOW_CONFIGURATION.md](RESET_WORKFLOW_CONFIGURATION.md):
1. Đã tạo GitHub Environment `demo` (giới hạn branch `main`, bật `Required reviewers`).
2. Đã cấu hình secret `AWS_DEMO_RESET_ROLE_ARN` và các biến `AWS_REGION`, `DEMO_EC2_INSTANCE_ID`, `DEMO_BASELINE_DUMP_PATH` trong Environment `demo`.
3. Đã đặt file dump chuẩn `CASMS_DATA02_V43_2_1_FINAL.dump` (SHA-256: `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`) tại `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` trên EC2 demo (`chmod 0440`).

## 2. Các bước thực hiện Reset sau mỗi vòng test FE
1. Mở GitHub repository `ShiroSs00/CASMS_Backend` → tab **Actions**.
2. Chọn workflow **Reset Demo Data** (`.github/workflows/reset-demo-data.yml`).
3. Nhấn **Run workflow**:
   - **Use workflow from:** `Branch: main` (bắt buộc; nhánh khác sẽ bị chặn).
   - **confirmation:** nhập chính xác `RESET_DEMO_DATA`.
   - **reason:** ghi chú vòng test (ví dụ: `FE test cycle #4 complete`).
4. Nhấn **Run workflow** → phê duyệt yêu cầu Environment `demo` (nếu bật Required reviewers).
5. Theo dõi log trên GitHub Actions (khoảng 1–2 phút):
   - Workflow gọi AWS Systems Manager (`ssm:SendCommand`) chạy `/home/ubuntu/casms/scripts/reset-demo-data.sh` trên EC2 demo.
   - Script tự động:
     1. Khóa thao tác đồng thời (`casms-ops.lock`) để không xung đột với deploy hoặc reset khác.
     2. Kiểm tra môi trường `demo`, xác nhận `RESET_DEMO_DATA` và SHA-256 của baseline dump.
     3. Dừng ghi tạm thời, backup database hiện tại bằng `pg_dump -Fc` + kiểm tra SHA-256 & `pg_restore --list`.
     4. Tạo database mới sạch `casms_be01a_demo_<timestamp>` (giữ nguyên DB cũ để rollback).
     5. Restore `DATA-02 V43.2.1` bằng `scripts/restore-clean-core-db.sh` và kiểm chứng `102` bảng, `170.571` dòng pristine trước khi boot, Flyway `B40+V41..V43`, `186/186` ACL/ownership/`SECURITY DEFINER` parity và negative DB guards.
     6. Chuyển `.env` sang database mới (giữ nguyên JWT secret, Ed25519 keys, `COREIAM_SEPAY_ENABLED=false`, `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`).
     7. Khởi động lại `casms-backend`, kiểm tra `Started CoreIamApplication`, `/api/public/cruises` (`200`), `/api/auth/me` (`401`) và kết thúc bảo trì.

## 3. Lưu ý sau Reset
- **Pristine vs Runtime rows:** Trước khi boot Backend, DB đạt chính xác `170.571` dòng. Sau khi Backend khởi động, scheduler có thể tự động hết hạn các booking hold quá hạn theo thời gian thực — đây là hành vi hợp lệ.
- **Database cũ & Backup:** Database cũ và file backup `.dump` + `.sha256` tại `/var/backups/casms/cutover-checkpoint/demo-reset-backups/` được giữ lại hoàn toàn để rollback nếu cần.
