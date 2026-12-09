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

# 0. Kiểm tra cấu hình trước khi dừng container hiện tại.
docker compose config --quiet

if [[ "${CASMS_DB_PROVIDER:-}" == "prisma" || "${DB_URL:-}" == *".db.prisma.io:"* || "${DB_URL:-}" == *"//db.prisma.io:"* ]]; then
  if [[ -n "${CASMS_FLYWAY_LEGACY_UPGRADE_JDBC_URL:-}" ]]; then
    echo "Bỏ CASMS_FLYWAY_LEGACY_UPGRADE_JDBC_URL khi deploy Prisma để giữ nguyên lịch sử Flyway." >&2
    exit 1
  fi
  if [[ "${DB_URL:-}" != jdbc:postgresql://db.prisma.io:5432/?*\?* ]]; then
    echo "Prisma yêu cầu DB_URL JDBC dùng kết nối direct db.prisma.io:5432." >&2
    exit 1
  fi
  IFS='&' read -r -a jdbc_options <<< "${DB_URL#*\?}"
  ssl_count=0
  for option in "${jdbc_options[@]}"; do
    case "$option" in
      sslmode=require|sslmode=verify-ca|sslmode=verify-full) ssl_count=$((ssl_count + 1)) ;;
      sslmode=*) echo "Prisma yêu cầu SSL trong DB_URL." >&2; exit 1 ;;
    esac
  done
  if [[ "$ssl_count" -ne 1 ]]; then
    echo "Đặt đúng một tham số sslmode yêu cầu SSL trong DB_URL." >&2
    exit 1
  fi
  case "${CASMS_PROD_FLYWAY_LOCATIONS:-${CASMS_FLYWAY_LOCATIONS:-}}" in
    classpath:db/legacy-migration|classpath:db/migration) ;;
    *)
      echo "Chọn một migration track khớp với flyway_schema_history của database đích." >&2
      exit 1
      ;;
  esac
fi

# Lưu ý: Không chạy bất kỳ thao tác import/bootstrap database tự động nào khi deploy.
# database/production-bootstrap/ chỉ giữ lại như bản lưu trữ mã hóa lịch sử.
if [ "${CASMS_DB_BOOTSTRAP_ENABLED:-false}" = "true" ]; then
  echo "Cảnh báo: CASMS_DB_BOOTSTRAP_ENABLED=true bị bỏ qua. Production Prisma đã chứa dữ liệu V212 và chỉ chạy Flyway migration mới."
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

echo "=== Đã yêu cầu Docker khởi chạy backend. Kiểm tra log Flyway, Hibernate và API trước khi xác nhận deploy. ==="
