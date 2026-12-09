# CASMS database maintenance

## Persistence model

Git contains versioned schema and approved master-data migrations. Runtime data such as users, ships, voyages, bookings, payments, and audit history lives in PostgreSQL and is not synchronized by Git. Keep using the existing database when redeploying. A new server that needs runtime data must connect to the authorized existing database or restore a verified backup.

The repository's `docker-compose.yml` currently defines the Backend only; it does not define PostgreSQL storage. The local development PostgreSQL inspected on 2026-11-30 uses named volume `casms_backend_postgres_data`. Production persistence must be verified in the selected managed PostgreSQL service or deployment volume configuration before deployment.

## Deploy Prisma Postgres Free

### Cấu hình và điều kiện deploy

Copy [`.env.production.example`](../.env.production.example) vào
`/home/ubuntu/casms/.env`. Giữ `CASMS_DB_PROVIDER=prisma`,
`SPRING_PROFILES_ACTIVE=prod` và `CASMS_DB_BOOTSTRAP_ENABLED=false`. Lấy host
direct `db.prisma.io:5432` từ Prisma Console. Đặt `DB_URL` theo mẫu JDBC, giữ
`sslmode=require&stringtype=unspecified`; URL cần nháy đơn vì Bash nạp `.env`.
Cung cấp `DB_USERNAME`, mật khẩu gốc trong `DB_PASSWORD` và `JWT_SECRET` qua
cấu hình bí mật của host. Giữ các biến nghiệp vụ hiện dùng. Workflow
`bootstrap-supabase.yml` đã bị gỡ khỏi `.github/workflows/` và `scripts/deploy.sh`
không còn nhánh tự động bootstrap Supabase (`database/production-bootstrap/` chỉ
giữ lại làm bản lưu trữ mã hóa lịch sử). Giữ GitHub repository variable
`CASMS_DB_PROVIDER=prisma`.

Một replica dùng Hikari tối đa 4 kết nối direct cho runtime và Flyway. Prisma
có transaction pooler, nhưng chuyển runtime sang pooled cần kiểm thử thiết
lập JDBC theo session, giao dịch Large Object và khóa; cấu hình hiện chọn
direct cho cả hai. Role restore cần tạo đối tượng và extension trong `public`.
Role runtime/Flyway cần quyền sở hữu phù hợp vì startup có thể đổi constraint
và chạy migration. Xác minh quyền bảng, sequence và Large Object trên đích.
[Kết nối Prisma](https://www.prisma.io/docs/postgres/database/connecting-to-your-database)

**Trạng thái xác minh Prisma Postgres 17.2 (09-12-2026 — PASS).** Database
`CASMS-Production` trên Prisma Postgres 17.2 đã được restore đầy đủ từ local V212
trong một transaction (`439 MiB`, `219` bảng khớp MD5 `613d980eb79a99f33cfa29feeeb93f31`,
`54/54` Large Objects khớp MD5 `2d695f1329af798e3429108e2d7bb194`, `14` sequence).
Sau khi xác minh 7/7 đối tượng schema của `V168` và `V175` đều tồn tại, sao lưu
`flyway_schema_history` và chạy thử trên bản sao cô lập, 3 dòng lịch sử lệch cũ
(`V168`, `V168.1`, `V175`) đã được chuẩn hóa trong 1 transaction có kiểm tra
checksum và `ROW_COUNT = 1` (`203` dòng thành công đến `V212`). Khởi động backend
profile `prod` kết nối trực tiếp Prisma với `validate-on-migrate=true`,
`baseline-on-migrate=false` và `ddl-auto=validate` đều **PASS**. Giữ
`CASMS_FLYWAY_LEGACY_UPGRADE_JDBC_URL` trống; các lần deploy sau chỉ cập nhật
mã nguồn và chạy Flyway migration mới, tuyệt đối không import lại dữ liệu.

### Backup và restore đầy đủ

1. Dừng ghi trên nguồn khi chuyển đổi để đối chiếu cùng một snapshot. Dùng
   PostgreSQL client tương thích, ưu tiên major của server đích. Đặt
   `PGHOST`, `PGPORT`, `PGUSER`, `PGDATABASE` theo từng bước, dùng
   `PGPASSFILE` được bảo vệ và role nguồn có quyền đọc Large Objects.
2. Dump toàn bộ bằng `pg_dump --format=custom --large-objects --no-owner --no-privileges --file="$archive"`.
   Lưu archive và SHA-256 ở nơi riêng ngoài Git. Kiểm tra
   `pg_restore --list "$archive"` có dữ liệu bảng, sequence set, Large Objects
   và `flyway_schema_history`.
3. Chọn database Prisma mới, trống, được phê duyệt. Kiểm tra chưa có bảng ứng
   dụng và Large Objects. Dùng host direct và `PGSSLMODE=require`, rồi chạy
   `pg_restore --single-transaction --exit-on-error --no-owner --no-privileges --dbname="$PGDATABASE" "$archive"`.
   Đối tượng được tạo dưới quyền role đích. Kiểm tra grants riêng nếu có role
   bổ sung.
4. Đối chiếu schema, số dòng, trạng thái sequence, history version/script/checksum,
   số Large Objects, tổng byte và OID từ `ShipModelAssetBlob`. Nguồn có
   `btree_gist`, `pgcrypto`, `plpgsql`, đều có trong danh sách Prisma.
   Rà migration không thấy phụ thuộc Supabase Auth, Storage hoặc role riêng.
   Tải model qua API trên đích để kiểm chứng quyền đọc Large Object.
5. Sau khi Flyway validate qua trên bản sao, dùng luồng GitHub → CodeCommit →
   CodeDeploy hiện tại. Xác nhận log Flyway/Hibernate và thử login, tàu/model
   3D, lịch trình, package, booking, POS và báo cáo. Giữ nguồn cũ trong thời
   gian xác nhận. [Restore Prisma](https://www.prisma.io/docs/postgres/import-from-existing-database) · [Extensions](https://www.prisma.io/docs/postgres/database/postgres-extensions)

Diễn tập local PostgreSQL 16 đã restore archive 205.280.096 byte trong một
giao dịch. Bản restore chiếm 460.119.063 byte (~439 MiB). Đối chiếu khớp
801 đối tượng schema được kiểm kê, số dòng của 219 bảng, 204 mục Flyway,
14 sequence và 54 OID Large Object. Cả 54 tham chiếu
asset đều có OID, với tổng dung lượng logic khai báo 1.206.148.675 byte. Cần
chạy lại bước kiểm tra trên Prisma trước cutover.

### Ngân sách 30 ngày và lưu trữ 6 tháng

Prisma Free công bố 200.000 operations/tháng và 2 GB cho cả workspace. Bảng
tính số câu SQL do một replica gửi trong 30 ngày khi không có bản ghi đến hạn.
Prisma tính cả lệnh giao dịch. [Giới hạn Prisma Free](https://www.prisma.io/docs/full-stack-tutorial)

| Tác vụ | Mặc định | Cấu hình demo production |
| --- | ---: | ---: |
| Cảnh báo cập/rời cảng, một câu mỗi lượt | 43.200 | 21.600 |
| Hết hạn phân hạng tàu, ít nhất một câu mỗi lượt | 43.200 | 8.640 |
| Thanh toán mỗi giờ, khoảng bốn lượt quét kể cả recovery sau commit | 2.880 | 2.880 |
| Recovery giữ chỗ, một lượt quét mỗi lần | 8.640 | 4.320 |
| Đồng bộ tỷ giá | 60 lượt nếu bật, SQL tùy dữ liệu | Như mặc định |
| Email booking hoặc kích hoạt nhân viên | 518.400 lượt quét mỗi worker nếu bật ở 5 giây | Tắt, hoặc 8.640 mỗi worker ở 300 giây |
| Email phân công nhân viên | 86.400 lượt quét nếu bật ở 30 giây | Tắt, hoặc 8.640 ở 300 giây |
| SSE heartbeat, scheduler notification đã comment | 0 câu SQL định kỳ | 0 |

Tổng nền danh định giảm từ khoảng 97.920 xuống 37.440 câu SQL trước FX, giao
dịch, kiểm tra kết nối và retry. Tạm dành khoảng 100.000 operations/tháng cho
nền nếu cộng một lượt phụ tương đương và 25.000 cho giao dịch/retry. Số câu xử
lý dữ liệu thực tế, audit theo request, khởi động, API và email cần dự phòng riêng.
Xem Operations trong Prisma Console sau 24–72 giờ để hiệu chỉnh. Poll interval
dài hơn làm chậm thông báo/recovery tương ứng. Compose không có health probe
đọc Prisma định kỳ. Readiness hiện tại của CI dùng PostgreSQL cục bộ của CI.

Nguồn đo được **468.958.231 byte (~447 MiB)**, gồm khoảng **415 MiB** cho
`pg_largeobject` và index. Nguồn có 54 Large Objects, 14 sequence public và
2 chuyến. Nếu dùng lại model/asset version và dự phòng 10 MiB dữ liệu vận hành
mỗi chuyến, 60 chuyến tương đương khoảng **1,02 GiB** gồm nền hiện tại và 600 MiB
tăng thêm. Đây là dự báo. Để xác nhận, seed theo đợt trên bản sao, so
`pg_database_size` trước/sau và kiểm tra số model asset cùng tổng byte giữ
nguyên khi chỉ tạo chuyến. Bản restore có 3 cặp model/version và một mục có
SHA-256 lặp; giữ nguyên các asset lịch sử. Dùng lại model đã đăng ký và tách
tài nguyên tĩnh khỏi fixture theo chuyến. Tính cả database khác trong workspace
vào hạn mức.

## Migration tracks

- `src/main/resources/db/migration` is the consolidated fresh-install track (highest version V62 on this `main`).
- `src/main/resources/db/legacy-migration` is the legacy upgrade track (highest version V212 on this `main`). Check the source history before deciding whether this checkout can validate it.
- Never set both locations together: their versions overlap. Do not edit a migration that has been applied. Add a new versioned migration and test it against a clean database and an isolated copy of the supported legacy history.
- `start-be.bat` targets the existing local `casms` database and its legacy track. The production Compose template selects legacy by default; deploy to Prisma requires an explicit track. Verify the history of the database being restored.
- Current V147 checksum history has a documented blocker in [IMPLEMENTATION_STATUS.md](operational-data/IMPLEMENTATION_STATUS.md). Do not run `flyway repair`, clear Flyway history, or reset a database to work around it.

## Development and QA

- Development launcher: `start-be.bat`; fixed to profile `dev`, `localhost:5432/casms`, and Backend port 8080. It refuses a conflicting port or a different database.
- QA launcher: `start-be-qa.bat`; requires independent `CASMS_TEST_DB_URL`, `CASMS_TEST_DB_USERNAME`, and `CASMS_TEST_DB_PASSWORD` in local `.env.local`, and only accepts `localhost:55433/casms_test` and port 18080. It uses `db/migration`, disables Flyway clean, and does not reuse development credentials.
- Do not run `docker compose down -v` as an update or restart procedure.

## Backup

The PowerShell backup script writes outside the repository by default, to `%LOCALAPPDATA%\CASMS\backups`. It records the PostgreSQL server/client versions, Flyway history, archive size, SHA-256 manifest, checksum sidecar, and log. PostgreSQL client tools (`psql`, `pg_dump`) must be installed and available on `PATH`. Use a protected `.pgpass`/`PGPASSFILE` or the PostgreSQL password prompt; do not place passwords in command arguments or source files.

Example for QA:

```powershell
.\database\scripts\backup-db.ps1 -HostName localhost -Port 55433 -Database casms_test -Username casms
```

Store production backups only in approved access-controlled storage. Never commit database dumps, manifests containing sensitive infrastructure details, or credentials.

## Restore drill

Restore is intentionally limited to a new database whose name starts with `casms_restore_`. It refuses an existing database, verifies archive SHA-256 and PostgreSQL version compatibility, creates a new empty database, restores without owner/ACL changes, and validates Flyway history against the manifest. It never drops a failed or completed target automatically.

```powershell
.\database\scripts\restore-db.ps1 `
  -Archive "$env:LOCALAPPDATA\CASMS\backups\casms_test_<timestamp>.dump" `
  -TargetDatabase casms_restore_drill01 `
  -HostName localhost -Port 55433 -Username casms
```

Review the restored database and then remove only the explicitly named restore database using a DBA-approved procedure. Never point this command at production or an existing operational database.

## Updating master data

1. Treat reviewed SQL/CSV source data as the source of truth; do not invent supplier verification, commercial approvals, or runtime records.
2. Add master-data changes in a new versioned migration appropriate to the database's Flyway track. Keep inserts idempotent and avoid unconditional updates to user-managed values.
3. Do not import CSV manually during ordinary installation. Include all required migration files in Git and verify they are packaged in the JAR.
4. Run data-integrity queries, Flyway validation, Hibernate validation, and focused API/regression checks on isolated PostgreSQL databases.
5. Keep fresh-install and legacy-upgrade tracks separate until a tested consolidation process exists.

For this task's live status and unverified requirements, see [the implementation checkpoint](operational-data/IMPLEMENTATION_STATUS.md).

## Local fresh workspace checkpoint — 2026-11-30

The paired workspace now runs a **new** `127.0.0.1:5432/casms` database on the existing `casms-postgres` container and volume. It uses the eight tracked consolidated main migrations V1–V8. Existing databases and test containers were not reset or removed; runtime ships, voyages and bookings are not imported from another environment. Flyway migrate/validate, Hibernate validation and the read-only `docs/database/operational-data/validate_fresh_install.sql` check passed. This is local evidence, not deployed-database acceptance.

The fresh runtime follows `docs/database/DATABASE_IMPORT_GUIDE.md`; it does **not** use the legacy-only `start-be.bat`. Its guarded local launch command from the sibling Frontend checkout is `./.casms-review/run-local-main.ps1`; the SMTP capture helper is `.casms-review/local-main-mailbox.py`. Ignored Backend `.env.local` selects only the fresh migration files, localhost datasource and loopback-only SMTP. Although the fresh configuration uses the repository's `prod` Spring profile, the server binds only `127.0.0.1:8080`; it is not the deployed service. Both local web apps use that Backend through their ignored `.env.local` proxy settings. Local Swagger is explicitly enabled.

Only the first local Admin was bootstrapped using the documented transaction. Other staff accounts were created through the authorized Employee API and activated using real messages captured by the loopback SMTP helper. Their login and role checks passed; private credentials are outside Git under `%LOCALAPPDATA%/CASMS/local-main/accounts.private.json`. No passenger or POS-device lifecycle was replaced with an employee fixture.

The current legacy source contains two V154 scripts (`explicit_ship_model_public_disclosure` and `production_master_data`), and the migration checksum test also identifies missing lock entries. These remain a **legacy-track blocker**; the historical scripts were not renamed, edited or repaired to make startup pass. The local fresh runtime selects only tracked V1–V8 and does not scan that conflicting legacy location. No whole-suite or production-readiness claim follows from this local startup.
