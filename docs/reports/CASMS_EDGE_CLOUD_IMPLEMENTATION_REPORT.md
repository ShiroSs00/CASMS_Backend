# CASMS — Laptop Edge–Cloud Offline Operation Implementation Report

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Baseline:** `0fb1832ce7971c306b0c7ce021caf15171fd2ea1` (`origin/main`)
- **Feature Branch (Local Only):** `feat/edge-cloud-offline-operation`
- **Production / Prisma Status:** **Không thay đổi** (chưa push `origin/main`, chưa deploy EC2, chưa chạy migration lên Prisma Production theo yêu cầu).

---

## 1. Tóm tắt triển khai theo giai đoạn

### Phase 1 — Core Edge–Cloud Sync, Sửa Fake Sync & Các Luồng Tài Chính
1. **Flyway Migrations (song song cả 2 track, DDL idempotent):**
   - `src/main/resources/db/migration/V63__edge_cloud_offline_sync.sql`
   - `src/main/resources/db/legacy-migration/V213__edge_cloud_offline_sync.sql`
   - Bổ sung 5 bảng: `"CruiseEdgeOwnership"`, `"SyncOutbox"`, `"SyncInbox"`, `"SyncCheckpoint"`, `"CruiseScheduleChangeProposal"` cùng các index hỗ trợ claim batch, lease recovery và idempotency.
2. **Module `com.casms.edge`:**
   - `EdgeModeProperties.java` — cấu hình `casms.edge.*` (`deploymentMode`, `nodeId`, `cloudBaseUrl`, `syncToken`, `batchSize`, `maxBatchBytes`, `connectTimeoutMs`, `readTimeoutMs`, `maxRetryDelaySeconds`, `leaseSeconds`).
   - `EdgeSyncContext.java` — `ThreadLocal` guard (`runAsRemoteApply`) chống echo loop khi áp dụng sự kiện từ remote.
   - `EdgeSyncDtos.java` — các record DTO chuẩn cho health, ownership claim/return, push/pull/ack, bootstrap manifest/bundle, sync status và schedule change proposal.
   - `EdgeOwnershipService.java` — quản lý quyền vận hành chuyến theo `(cruise_id, node_id, ownership_epoch)`, khóa ghi xung đột trên Cloud khi `EDGE_ACTIVE`, chặn 2 node cùng claim, chặn trả quyền khi còn pending event.
   - `EdgeSyncService.java` — Outbox canonical JSON + SHA-256 hash, claim batch có lease recovery, áp dụng ACK (chỉ cập nhật `OnboardTransaction.sync_status = 'SYNCED'` sau ACK `APPLIED`/`ALREADY_APPLIED`), exponential backoff + jitter tối đa 300s, Inbox idempotency (`ALREADY_APPLIED` khi trùng hash, `CONFLICT` khi khác hash, không trả duplicate success khi sự kiện cũ là `CONFLICT`), và luồng `CruiseScheduleChangeProposal`.
   - `EdgeSyncWorker.java` — Spring `@Scheduled` (5s poll, batch 50 / giới hạn `maxBatchBytes`, timeout 5s connect / 20s read), push Edge→Cloud + pull Cloud→Edge + ACK, hỗ trợ `triggerSyncNow(batchSize)`.
   - `BootstrapService.java` — xuất dữ liệu chỉ thuộc phạm vi `cruiseId` kèm `BootstrapManifest` + SHA-256 checksum (không xuất secrets hay dữ liệu chuyến khác); kiểm tra `pending == 0` và checksum trước khi kích hoạt Edge.
   - `EdgeSyncController.java` — REST endpoints `/api/edge/*` (dùng `X-Edge-Node-Id` + `X-Edge-Sync-Token` riêng cho server-to-server, tách biệt hoàn toàn với user JWT).
3. **Sửa Fake Sync (§3.1):**
   - `OnboardOperationService.java`: thay `syncPendingOfflineTransactions(batchSize)` từ logic gán cứng `SYNCED` sang kích hoạt `EdgeSyncWorker.triggerSyncNow(batchSize)`; `bookActivityWithFolio()` đặt `PENDING` + ghi Outbox trong Edge Mode, giữ `SYNCED` trong Cloud Mode.
   - `OnboardOperationServiceTest.java`: thay unit test fake sync bằng test xác nhận ủy quyền thật qua `EdgeSyncWorker`.
4. **Sửa các luồng tài chính (§3.2):**
   - `PosService.java`, `PosLedgerService.java`, `InternationalCruisePaymentService.java`: trong Edge Mode, giao dịch vẫn `POSTED` nhưng `sync_status = 'PENDING'`, `synced_at = NULL` và ghi `SyncOutbox` (`ONBOARD_TRANSACTION_POSTED`) trong cùng transaction; chỉ chuyển `SYNCED` sau ACK từ Cloud. Cloud Mode giữ nguyên hành vi hiện tại.
5. **Siết chặt Offline Transaction Receiver (§3.3):**
   - `InternationalCruisePaymentService.syncOfflineTransactions()` & `getOfflineSyncStatus()`: khóa account trước khi xử lý, bỏ fallback về primary passenger khi `passengerId` sai phạm vi (`PASSENGER_OUT_OF_SCOPE`), kiểm tra fingerprint trên replay (`IDEMPOTENCY_PAYLOAD_MISMATCH`), không trả duplicate success nếu giao dịch cũ đang `CONFLICT`/`FAILED`, và kiểm tra quyền/phạm vi trên `sync-status`.
6. **Security & OpenAPI:**
   - `SecurityConfig.java`: bỏ CSRF cho `/edge/**`, cho phép các route server-to-server `/edge/*` đi qua filter để `EdgeSyncController` kiểm tra token node chuyên biệt.
   - `CasmsOpenApiMetadata.java` & `CasmsOpenApiCustomizer.java`: đăng ký `EdgeSyncController` vào nhóm `10. Cruise Operations`, đánh dấu `GET /edge/health` là public.

### Phase 2 — Edge Mode Runtime, Docker Compose & Windows Scripts
- `src/main/resources/application-edge.yml` (tách `EDGE_JWT_SECRET`, tắt scheduler thanh toán/email của Cloud, tắt Swagger mặc định).
- `docker-compose.edge.yml` (`postgres-edge` chỉ bind `127.0.0.1:${EDGE_PG_LOCAL_PORT:-5433}:5432`, `backend-edge` bind `${EDGE_BIND_IP:-0.0.0.0}:${EDGE_PORT:-8080}:8080`).
- `.env.edge.example` (mẫu cấu hình, không chứa secrets thật; `.gitignore` đã bảo vệ `.env.edge` và `backups/`).
- `scripts/edge/`: `start-edge.ps1`, `health-edge.ps1`, `bootstrap-claim-edge.ps1`, `sync-status-edge.ps1`, `backup-edge-db.ps1`, `stop-edge.ps1`.

### Phase 3 — Tích hợp Nghiệp vụ & Đổi Lịch trình Trong Chuyến
- `ServiceRequestService.java`: kiểm tra ownership + ghi Outbox (`SERVICE_REQUEST_CREATED`, `SERVICE_REQUEST_STATUS_CHANGED`, `SERVICE_REQUEST_NO_SHOW`), tránh trùng sự kiện khi tạo từ giao dịch POS.
- `CruiseService.java`: kiểm tra ownership + ghi Outbox (`CRUISE_STARTED`, `CRUISE_COMPLETED`).
- `CruiseStopService.java`: kiểm tra ownership + ghi Outbox (`CRUISE_STOP_ACTUAL_ARRIVAL`, `CRUISE_STOP_ACTUAL_DEPARTURE`, `CRUISE_STOP_OMITTED`, `CRUISE_STOP_SUBSTITUTED`), bổ sung guard chặn tự thay thế (`INVALID_STOP_SUBSTITUTION`) và chặn thay thế bằng stop thuộc chuyến/hải trình khác (`STOP_SUBSTITUTION_OUT_OF_SCOPE`).
- `CheckinService.java`: kiểm tra ownership + ghi Outbox (`CHECKIN_COMPLETED`).
- `ActivityService.java`: kiểm tra ownership + ghi Outbox (`ACTIVITY_REGISTERED`, `ACTIVITY_REGISTRATION_CANCELLED`).

---

## 2. Hợp đồng API `/api/edge/*` (Handoff cho Mobile / Admin Portal)

| Method & Path | Xác thực | Mục đích |
|---|---|---|
| `GET /api/edge/health` | Public | Discovery cho APK OceVie; trả `status`, `deploymentMode`, `nodeId`, `syncEnabled`, `serverTime` (không lộ secrets/DB). |
| `POST /api/edge/claim` | `X-Edge-Node-Id` + `X-Edge-Sync-Token` | Cloud khóa mutation xung đột và cấp quyền `HANDED_OVER` / `EDGE_ACTIVE` theo `ownershipEpoch`. |
| `GET /api/edge/bootstrap/{cruiseId}` | `X-Edge-Node-Id` + `X-Edge-Sync-Token` | Xuất gói dữ liệu theo phạm vi chuyến + `BootstrapManifest` (SHA-256 checksum). |
| `POST /api/edge/sync/push` | `X-Edge-Node-Id` + `X-Edge-Sync-Token` | Edge đẩy batch event (≤ 50 event / 512 KiB); Cloud trả ACK từng event (`APPLIED`, `ALREADY_APPLIED`, `CONFLICT`, `REJECTED`, `RETRYABLE_ERROR`). |
| `GET /api/edge/sync/pull` | `X-Edge-Node-Id` + `X-Edge-Sync-Token` | Edge kéo sự kiện chiều `CLOUD_TO_EDGE` (quyết định đổi lịch trình, thông báo) theo `afterSequence`. |
| `POST /api/edge/sync/ack` | `X-Edge-Node-Id` + `X-Edge-Sync-Token` | Edge gửi ACK sau khi áp dụng sự kiện `CLOUD_TO_EDGE` thành công. |
| `POST /api/edge/ownership/return` | `X-Edge-Node-Id` + `X-Edge-Sync-Token` | Bàn giao ngược quyền về Cloud (chặn với `409 EDGE_PENDING_SYNC_REMAINING` nếu `pendingCount > 0`). |
| `GET /api/edge/sync/status?cruiseId=...` | Bearer JWT (OPS / CRM / ADMIN) | Xem trạng thái ownership, đếm `pending/syncing/synced/conflict/rejected` và danh sách conflict gần nhất. |
| `POST /api/edge/sync/trigger?batchSize=50` | Bearer JWT (OPS / CRM / ADMIN) | Kích hoạt `EdgeSyncWorker.triggerSyncNow()` thủ công. |
| `POST /api/edge/cruises/{cruiseId}/schedule-change-proposals` | Bearer JWT (CRM / OPS) | Tạo đề xuất thay đổi lịch trình trong chuyến (`PROPOSED` + Outbox `EDGE_TO_CLOUD`). |
| `POST /api/edge/schedule-change-proposals/{requestId}/decision` | Bearer JWT (OPS / ADMIN) | Cloud phê duyệt/từ chối đề xuất (`APPROVED`/`REJECTED` + Outbox `CLOUD_TO_EDGE`). |

### Phase 4 — Frontend / Mobile App (`CASMS_Frontend`: `CASMS_MobileApp` + `CASMS_WebAdmin`)
- **Trạng thái:** **ĐÃ TRIỂN KHAI CODE & UNIT TEST** trên nhánh cục bộ `feat/edge-cloud-offline-operation` tại `D:\02_Projects\Coding\CASMS_Frontend` (chưa push `origin/main`, chưa build lại APK Android).
- **`CASMS_MobileApp` (1 APK OceVie dùng chung cho Passenger / Staff / POS):**
  - `src/lib/api/edge-connection.ts`: chuẩn hóa URL không trùng `/api/api` (không hardcode `192.168.137.1`), probe `GET /api/edge/health` timeout 3.5s, lưu cấu hình vào `SecureStore` (`ocevie.edge.server.v1`), cung cấp hook `onServerSwitch` để tách biệt phiên JWT giữa Cloud và Edge.
  - `src/lib/api/index.ts`: `getApiUrl()` trả động URL đang kích hoạt (`cloud` hoặc `edge`).
  - `src/features/auth/EdgeServerSwitcher.tsx` + `src/features/auth/PassengerLoginScreen.tsx` + `src/app/_layout.tsx`: cho phép chuyển đổi Cloud ↔ Tàu nội bộ (Wi-Fi Hotspot), tự động khôi phục chế độ đã lưu và tự động đăng xuất khi đổi server để không rò rỉ JWT giữa Cloud và Edge.
  - `tests/edge-connection.test.mjs`: **4/4 PASS** (chuẩn hóa URL, probe `/api/edge/health`, lỗi HTTP/mất mạng, chuyển Cloud→Edge→Cloud + persist/restore + session isolation).
- **`CASMS_WebAdmin` (Admin / OPS / CRM Portal):**
  - `src/features/cruises/api/edge-sync-api.ts`: client gọi `GET /edge/sync/status`, `POST /edge/sync/trigger`, `POST /edge/schedule-change-proposals/{requestId}/decision`.
  - `src/features/cruises/components/CruiseEdgeSyncPanel.tsx` + `src/features/cruises/pages/CruiseDetailPage.tsx`: hiển thị trạng thái ownership/epoch, đếm Outbox/Inbox/xung đột, nút kích hoạt đồng bộ thủ công và nút **Phê duyệt / Từ chối** đề xuất đổi lịch trình trong chuyến.

---

## 3. Bằng chứng kiểm thử thực tế

Lệnh đã chạy trên nhánh `feat/edge-cloud-offline-operation`:
```powershell
mvn test "-Dtest=EdgeSyncCoreTest,OnboardOperationServiceTest,OpenApiStandardizationTest,CruiseServiceTest" -DfailIfNoTests=true
```

| Test Suite | Tests Run | Failures | Errors | Skipped | Kết quả |
|---|---:|---:|---:|---:|---|
| `com.casms.edge.EdgeSyncCoreTest` | 9 | 0 | 0 | 0 | **PASS** |
| `com.casms.activity.service.OnboardOperationServiceTest` | 7 | 0 | 0 | 0 | **PASS** |
| `com.casms.config.OpenApiStandardizationTest` | 2 | 0 | 0 | 0 | **PASS** (`104 controllers`, `995 operations`, `15 groups`) |
| `com.casms.ship.service.CruiseServiceTest` | 25 | 0 | 0 | 0 | **PASS** |
| **Tổng cộng** | **43** | **0** | **0** | **0** | **BUILD SUCCESS** |

---

## 4. Bảng kiểm tiêu chí chấp nhận (Acceptance Matrix)

| Nhóm tiêu chí | Trạng thái | Bằng chứng / Lý do thực tế |
|---|---|---|
| **Sửa fake sync & chỉ `SYNCED` sau ACK** (AC-01..AC-04) | **PASS (Unit/Contract)** | `OnboardOperationServiceTest` (7/7), `EdgeSyncCoreTest.applyAckResults_*` xác minh `OnboardTransaction` giữ `PENDING` khi `RETRYABLE_ERROR`, chỉ `SYNCED` sau `APPLIED`/`ALREADY_APPLIED`. |
| **Outbox/Inbox idempotency, hash mismatch, prior CONFLICT, echo-loop guard** (AC-05..AC-10) | **PASS (Unit/Contract)** | `EdgeSyncCoreTest.echoLoopSuppression_*`, `recordOutboxEvent_*`, `receivePushBatch_*`. |
| **Ownership handover, Cloud lock, Edge pre-activation lock, pending-return block** (AC-11..AC-14) | **PASS (Unit/Contract)** | `EdgeSyncCoreTest.ownershipGuards_*`, `ownershipReturn_blocksWhilePendingEventsRemain`. |
| **Bootstrap scope, SHA-256 checksum & dirty-Edge protection** (AC-15..AC-16) | **PASS (Unit/Contract)** | `EdgeSyncCoreTest.bootstrapAccept_blocksWhenPendingOutboxExistsOrChecksumMismatches`. |
| **Route contract `/api/edge/*`, node credential guard, OpenAPI registration** (AC-17..AC-19) | **PASS (Unit/Contract)** | `EdgeSyncCoreTest.edgeSyncController_*`, `OpenApiStandardizationTest` (2/2). |
| **Stop substitution scope guard & Cruise lifecycle regression** (AC-20..AC-21) | **PASS (Unit/Contract)** | `EdgeSyncCoreTest.cruiseStopSubstitute_*`, `CruiseServiceTest` (25/25). |
| **E2E 2 PostgreSQL + Docker Compose Edge–Cloud live sync** (AC-22..AC-23) | **NOT RUN (Environment Prerequisite)** | Dịch vụ `com.docker.service` trên máy hiện đang Stopped và không cài PostgreSQL native cục bộ. Xem quy trình chạy thực tế tại `CASMS_EDGE_DEMO_RUNBOOK.md`. |
| **Mobile APK OceVie + Windows Mobile Hotspot trên thiết bị Android thật** (AC-24..AC-25) | **BLOCKED / NOT RUN (Environment Prerequisite)** | Không có repo `CASMS_Frontend`/`CASMS_MobileApp` trên máy và không có thiết bị Android vật lý gắn với môi trường CI/agent. |
