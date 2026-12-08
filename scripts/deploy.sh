#!/bin/bash
set -euo pipefail

echo "=== Bắt đầu quá trình tự động cập nhật Backend CASMS ==="

cd /home/ubuntu/casms

# Nạp cấu hình môi trường production (.env) nếu tồn tại (không in giá trị secret)
if [ -f .env ]; then
  set -a
  # shellcheck disable=SC1091
  source .env
  set +a
fi

# 0. Bootstrap database một lần duy nhất (nếu bật và database đích còn trống).
# Script có cơ chế kiểm tra sentinel + anti-overwrite nên các lần deploy sau luôn tự bỏ qua,
# chỉ chạy Flyway migration mới khi Backend khởi động.
if [ "${CASMS_DB_BOOTSTRAP_ENABLED:-false}" = "true" ] && [ -f database/production-bootstrap/bootstrap-supabase.sh ]; then
  echo "Kiểm tra điều kiện bootstrap database một lần..."
  bash database/production-bootstrap/bootstrap-supabase.sh
fi

# 1. Dọn dẹp build cache docker cũ để giải phóng dung lượng đĩa
echo "Dọn dẹp build cache cũ để đảm bảo đủ dung lượng..."
docker builder prune -f || true

# 2. Dừng container cũ nếu đang chạy (TUYỆT ĐỐI KHÔNG dùng -v)
echo "Dừng các container hiện tại..."
docker compose down || true

# 3. Build lại image mới từ code vừa nhận và khởi chạy
echo "Build lại Docker image và khởi chạy..."
docker compose up -d --build

# 4. Dọn dẹp image cũ không dùng để tiết kiệm dung lượng ổ cứng
echo "Dọn dẹp image cũ..."
docker image prune -f

echo "=== Triển khai hoàn tất thành công! ==="
