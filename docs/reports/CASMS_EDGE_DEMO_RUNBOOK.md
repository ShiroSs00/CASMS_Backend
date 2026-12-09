# CASMS — Laptop Edge–Cloud Offline Demo & Operation Runbook

> **Phạm vi:** Hướng dẫn vận hành CASMS Backend trên laptop ở chế độ **Edge Mode** (Docker + PostgreSQL Local + Windows Mobile Hotspot) dùng chung **1 APK OceVie** cho khách hàng, nhân viên và POS khi tàu mất Internet.
> **Lưu ý bảo mật:** Không hardcode IP `192.168.137.1`, không mở cổng PostgreSQL ra LAN/Hotspot, không commit `.env.edge` hay secrets vào Git.

---

## 1. Điều kiện tiên quyết (Prerequisites)

- **Laptop Windows 10/11** đã cài **Docker Desktop** (chạy Linux containers) và PowerShell 5.1+.
- **Cloud Backend** đã chạy migration `V63__edge_cloud_offline_sync.sql` (hoặc `V213__edge_cloud_offline_sync.sql` trên legacy track) và có biến môi trường `CASMS_EDGE_SYNC_TOKEN` trùng với laptop.
- **Điện thoại Android** cài sẵn 1 bản **APK OceVie** duy nhất (dùng chung cho Passenger, Staff và POS).

---

## 2. Cấu hình môi trường Edge (`.env.edge`)

Tạo file `.env.edge` tại thư mục gốc `CASMS_Backend` từ mẫu `.env.edge.example`:

```powershell
Copy-Item .env.edge.example .env.edge
```

Cập nhật các giá trị bắt buộc trong `.env.edge` (file `.env.edge` đã bị ignore bởi `.gitignore`):

| Biến | Mô tả | Ghi chú |
|---|---|---|
| `EDGE_NODE_ID` | Định danh duy nhất của laptop (vd: `edge-ship-zaandam-01`) | Không dùng trùng giữa 2 laptop |
| `EDGE_CLOUD_BASE_URL` | Base URL của Cloud Backend (vd: `https://fcraft.io.vn/api`) | Phải khớp `context-path=/api` |
| `EDGE_SYNC_TOKEN` | Secret server-to-server dùng cho header `X-Edge-Sync-Token` | Khớp với `CASMS_EDGE_SYNC_TOKEN` trên Cloud |
| `EDGE_JWT_SECRET` | Secret ký JWT riêng cho Edge Mode (≥ 32 ký tự) | **Không** dùng chung `JWT_SECRET` của Cloud |
| `EDGE_DB_PASSWORD` | Mật khẩu PostgreSQL local trong container | Chỉ lắng nghe trên `127.0.0.1:5433` |
| `EDGE_BIND_IP` | Mặc định `0.0.0.0` (hoặc IP hotspot thực tế nếu cần) | Không hardcode `192.168.137.1` |
| `EDGE_PORT` | Mặc định `8080` | Cổng HTTP cho APK trong mạng Hotspot |

---

## 3. Bật Windows Mobile Hotspot & Firewall

1. Mở **Windows Settings → Network & internet → Mobile hotspot** và bật **Share my Internet connection** (Wi-Fi).
2. Ghi lại SSID, mật khẩu Wi-Fi và IP gateway thực tế của card mạng Hotspot:
   ```powershell
   Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.InterfaceAlias -match 'Local Area Connection\*' } | Select-Object InterfaceAlias, IPAddress
   ```
3. Mở Firewall **chỉ cho cổng `8080/TCP`** (Backend API), **tuyệt đối không mở cổng `5433/TCP` (PostgreSQL)**:
   ```powershell
   New-NetFirewallRule -DisplayName "CASMS Edge Backend 8080" -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Private
   ```

---

## 4. Khởi động Edge Stack & Kiểm tra Health

Chạy script khởi động:

```powershell
.\scripts\edge\start-edge.ps1
```

Script sẽ khởi động 2 container từ `docker-compose.edge.yml`:
- `postgres-edge` (PostgreSQL 16, chỉ bind `127.0.0.1:5433`, lưu dữ liệu bền vững vào Docker volume `casms_edge_pgdata`).
- `backend-edge` (Spring Boot profile `edge`, tắt các scheduler không cần thiết của Cloud như SePay polling và email dispatcher).

Kiểm tra sức khỏe dịch vụ:

```powershell
.\scripts\edge\health-edge.ps1
```

Kết quả mong đợi từ `GET http://localhost:8080/api/edge/health`:
```json
{
  "status": "UP",
  "mode": "EDGE",
  "nodeId": "edge-ship-zaandam-01",
  "timestamp": "..."
}
```

---

## 5. Bàn giao quyền vận hành (Claim) & Bootstrap dữ liệu chuyến

Thực hiện **khi laptop vẫn còn Internet** trước giờ tàu rời cảng:

```powershell
.\scripts\edge\bootstrap-claim-edge.ps1 -CruiseId "<CRUISE_UUID>"
```

Quy trình 5 bước tự động/có xác minh:
1. Gọi Cloud `POST /api/edge/claim` để khóa các mutation xung đột của chuyến trên Cloud (`HANDED_OVER`) và cấp `ownershipEpoch`.
2. Tải bundle chỉ chứa dữ liệu thuộc chuyến từ Cloud `GET /api/edge/bootstrap/{cruiseId}?nodeId=...` (không copy toàn bộ DB Cloud, không kèm secrets Cloud).
3. Kiểm tra SHA-256 `manifestChecksum` và từ chối ghi đè nếu Edge còn sự kiện chưa đồng bộ (`EDGE_HAS_PENDING_EVENTS`).
4. Kích hoạt ownership tại Edge và xác nhận với Cloud (`confirmReady=true` → `EDGE_ACTIVE`).

---

## 6. Kịch bản Demo Vận hành Offline (Mất Internet)

1. **Ngắt kết nối Internet** trên laptop (tắt Wi-Fi uplink hoặc rút dây mạng), vẫn giữ **Windows Mobile Hotspot** đang bật.
2. Kết nối điện thoại Android (cài APK OceVie) vào Wi-Fi Hotspot của laptop.
3. Cấu hình hoặc để APK tự phát hiện Local Backend (`http://<HOTSPOT_IP>:8080/api`) qua endpoint `GET /api/edge/health`.
4. Kiểm thử các nghiệp vụ trên **cùng 1 APK OceVie**:
   - **Đăng nhập local** bằng tài khoản hành khách / nhân viên / POS của chuyến (xác thực cục bộ bằng `EDGE_JWT_SECRET`, không gọi Cloud).
   - **Check-in & Service Request / Activity Registration**: ghi trực tiếp vào PostgreSQL local + tạo bản ghi `SyncOutbox` (`status=PENDING`) trong cùng transaction.
   - **Bán hàng POS / Giao dịch folio**: tạo `OnboardTransaction` với `status=POSTED`, `sync_status=PENDING`, `synced_at=NULL` + bản ghi `SyncOutbox` (`ONBOARD_TRANSACTION_POSTED`).
   - **Đề xuất đổi lịch trình trong chuyến** (`POST /api/edge/cruises/{cruiseId}/schedule-change-proposals`): lưu `PROPOSED` + Outbox `SCHEDULE_CHANGE_PROPOSED`.
5. Kiểm tra hàng đợi chờ đồng bộ trên laptop:
   ```powershell
   .\scripts\edge\sync-status-edge.ps1 -CruiseId "<CRUISE_UUID>"
   ```
   Xác nhận `pendingCount > 0` và `syncedCount` chưa tăng khi mất mạng.

---

## 7. Khôi phục Internet & Xác minh Đồng bộ 2 Chiều

1. **Kết nối lại Internet** trên laptop.
2. `EdgeSyncWorker` tự động chạy mỗi 5 giây (hoặc gọi thủ công `POST /api/edge/sync/trigger?batchSize=50`):
   - **Edge → Cloud (`POST /api/edge/sync/push`):** gửi batch tối đa 50 event / 512 KB.
   - Cloud ghi `SyncInbox` (idempotent theo `event_id` + `payload_hash`), commit nghiệp vụ và trả ACK từng sự kiện (`APPLIED` / `ALREADY_APPLIED` / `CONFLICT` / `RETRYABLE_ERROR`).
   - Edge **chỉ chuyển `OnboardTransaction.sync_status = 'SYNCED'` và gán `synced_at`** sau khi nhận ACK `APPLIED` hoặc `ALREADY_APPLIED`.
3. **Cloud → Edge (Quyết định đổi lịch trình):**
   - Trên Cloud, OPS/CRM phê duyệt hoặc từ chối đề xuất qua `POST /api/edge/schedule-change-proposals/{requestId}/decision`.
   - Cloud ghi Outbox chiều `CLOUD_TO_EDGE`.
   - `EdgeSyncWorker` kéo về qua `GET /api/edge/sync/pull`, áp dụng cục bộ trong `EdgeSyncContext.runAsRemoteApply(...)` (chống echo loop), gửi `POST /api/edge/sync/ack` và cập nhật trạng thái cho APK.
4. Chạy lại `.\scripts\edge\sync-status-edge.ps1 -CruiseId "<CRUISE_UUID>"` → xác nhận `pendingCount = 0`, `conflictCount = 0`.

---

## 8. Trả quyền vận hành, Sao lưu & Dừng hệ thống

1. **Trả quyền vận hành về Cloud** (chỉ thành công khi `pendingCount = 0`):
   ```powershell
   Invoke-RestMethod -Method Post -Uri "$env:EDGE_CLOUD_BASE_URL/edge/ownership/return" `
     -Headers @{ "X-Edge-Node-Id" = $env:EDGE_NODE_ID; "X-Edge-Sync-Token" = $env:EDGE_SYNC_TOKEN } `
     -ContentType "application/json" `
     -Body (@{ cruiseId = "<CRUISE_UUID>"; nodeId = $env:EDGE_NODE_ID; ownershipEpoch = 1; pendingCount = 0 } | ConvertTo-Json)
   ```
2. **Sao lưu PostgreSQL local** trước khi tắt máy:
   ```powershell
   .\scripts\edge\backup-edge-db.ps1
   ```
   File backup được lưu tại `backups/` (đã nằm trong `.gitignore`).
3. **Dừng container an toàn** (không xóa volume dữ liệu):
   ```powershell
   .\scripts\edge\stop-edge.ps1
   ```
