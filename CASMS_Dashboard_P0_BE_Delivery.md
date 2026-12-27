# CASMS · Báo Cáo Bàn Giao Backend P0 — Dashboard OceVie (9 Roles)

**Ngày:** 27/12/2026  
**Branch:** `feat/be-dashboard-p0-operations-finance` (từ `main` mốc `a0853a2f`)  
**Phạm vi:** Triển khai toàn bộ **3 hạng mục P0** trong `CASMS_Dashboard_BE_Handoff.md` theo hướng tương thích ngược 100%, **0 migration DB**, **0 thay đổi RBAC/lifecycle/giá/thanh toán**, và xác minh đầy đủ các mục cần chốt (Section 2 `setSaleControl`, Section 3 `ACTUAL_COMPLETION`, Section 4 nguồn dữ liệu còn thiếu).

---

## 1. Danh sách file thay đổi

| File | Mục đích |
|---|---|
| `be01a/src/main/java/com/casms/coreiam/ReportingSettlementDtos.java` | Bổ sung `FinanceReconciliationItem`, `FinanceReconciliationsPage`; mở rộng tương thích ngược `OperationsCruiseItem` & `OperationsDashboardView`. |
| `be01a/src/main/java/com/casms/coreiam/ReportingSettlementApi.java` | Bổ sung `GET /api/internal/finance/reconciliations` và cặp query param tùy chọn `windowFrom` + `windowToExclusive` trên `GET /api/dashboards/operations`. |
| `be01a/src/main/java/com/casms/coreiam/ReportingSettlementService.java` | Triển khai lọc giao nhau P0-1, truy vấn batch O(1) không N+1 & tính `saleState`/`sellable`/`transactionReady` cho P0-2, và truy vấn canonical dùng chung giữa `financeDashboard` & `financeReconciliations` cho P0-3. |
| `be01a/src/test/java/com/casms/coreiam/DashboardP0HandoffUnitTest.java` | Unit test JUnit 5 + Mockito kiểm chứng validation `400`, overlap SQL, O(1) query count (11 queries), enriched fields, RBAC `403`, và `ignoredFilters`. |
| `be01a/src/test/java/com/casms/coreiam/PostgresDashboardP0HandoffTest.java` | Integration test PostgreSQL 17 end-to-end kiểm chứng toàn bộ ca nghiệm thu P0-1, P0-2, P0-3 (OV-261 nhiều ngày, ranh giới 00:00, lọc tàu, đối soát phân trang `size=1` khớp tổng 100%). |

---

## 2. API Contract & Response JSON mẫu

### 2.1. P0-1 & P0-2 · `GET /api/dashboards/operations` (Mở rộng tương thích ngược)

**Quyền:** `OPERATIONS_MANAGER` (các role khác trả `403 Forbidden`).

**Query Parameters:**
- Cũ (giữ nguyên ý nghĩa đếm chuyến khởi hành trong kỳ): `from` (`LocalDate`), `to` (`LocalDate`), `status`, `saleControl`, `planningOwnerId`, `shipId`, `blockerCategory`.
- **Mới (lịch tàu giao nhau — P0-1):**
  - `windowFrom` (`Instant` ISO-8601 UTC, ví dụ `2026-12-26T17:00:00Z`)
  - `windowToExclusive` (`Instant` ISO-8601 UTC, ví dụ `2026-12-27T17:00:00Z`)
  - Điều kiện SQL: `c.departure_at < windowToExclusive AND c.return_at > windowFrom`
  - **Validation (`400 Bad Request`):** truyền thiếu 1 trong 2 đầu, `windowFrom >= windowToExclusive`, hoặc trộn `from`/`to` với `windowFrom`/`windowToExclusive`.

**Đo số truy vấn SQL (N+1 Elimination):**
- **Trước (main `a0853a2f`):** `1 + 8 × N` queries → **9 queries** (1 chuyến), **161 queries** (20 chuyến).
- **Sau (batch `ANY(?)`):** **11 queries cố định O(1)** dù trả **1 chuyến hay 20 chuyến** (hoặc **1 query** nếu danh sách rỗng).

**Response JSON mẫu (trạng thái bình thường + có chuyến mở bán nhưng chưa đặt được):**
```json
{
  "meta": {
    "dateBasis": "SCHEDULE_WINDOW_OVERLAP",
    "from": "2026-12-26T17:00:00Z",
    "to": "2026-12-27T17:00:00Z",
    "timezone": "Asia/Ho_Chi_Minh",
    "currency": "VND",
    "asOf": "2026-12-27T03:00:00Z",
    "dataCompleteness": "COMPLETE",
    "metricSemantics": "OVERLAPPING_SCHEDULE_WINDOW"
  },
  "approvalQueueCount": 0,
  "openSaleCount": 2,
  "inProgressCount": 0,
  "completedCount": 0,
  "totalOpenOfflineReviews": 0,
  "sellableTransactionReadyCount": 1,
  "openSaleNotTransactionReadyCount": 1,
  "cruises": [
    {
      "cruiseId": "11111111-1111-1111-1111-111111111111",
      "code": "OV-261",
      "status": "APPROVED",
      "saleControl": "OPEN",
      "departureAt": "2026-12-26T02:00:00Z",
      "inspectionStatus": "READY",
      "hasAsm": true,
      "hasStaffManager": true,
      "openOfflineReviews": 0,
      "title": "Ha Long 3D2N",
      "shipId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
      "shipCode": "OCV-01",
      "planningOwnerId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
      "returnAt": "2026-12-28T04:00:00Z",
      "blockerCount": 0,
      "blockerCategories": [],
      "latestReviewDecision": "APPROVED",
      "latestReviewAt": "2026-12-20T04:00:00Z",
      "shipName": "Hải Vân",
      "planningOwnerName": "cruise.north",
      "asmUserId": "cccccccc-cccc-cccc-cccc-cccccccccccc",
      "asmName": "service.north",
      "staffManagerUserId": "dddddddd-dddd-dddd-dddd-dddddddddddd",
      "staffManagerName": "staff.north",
      "saleOpenAt": "2026-12-01T00:00:00Z",
      "saleCloseAt": "2026-12-28T00:00:00Z",
      "saleState": "OPEN",
      "sellable": true,
      "transactionReady": true,
      "transactionNotReadyReason": null
    },
    {
      "cruiseId": "22222222-2222-2222-2222-222222222222",
      "code": "OV-281",
      "status": "APPROVED",
      "saleControl": "OPEN",
      "departureAt": "2026-12-27T02:00:00Z",
      "inspectionStatus": "IN_PROGRESS",
      "hasAsm": true,
      "hasStaffManager": false,
      "openOfflineReviews": 0,
      "title": "Lan Ha 2D1N",
      "shipId": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
      "shipCode": "OCV-01",
      "planningOwnerId": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
      "returnAt": "2026-12-28T04:00:00Z",
      "blockerCount": 1,
      "blockerCategories": ["INSPECTION"],
      "latestReviewDecision": "APPROVED",
      "latestReviewAt": "2026-12-21T04:00:00Z",
      "shipName": "Hải Vân",
      "planningOwnerName": "cruise.north",
      "asmUserId": "cccccccc-cccc-cccc-cccc-cccccccccccc",
      "asmName": "service.north",
      "staffManagerUserId": null,
      "staffManagerName": null,
      "saleOpenAt": "2026-12-01T00:00:00Z",
      "saleCloseAt": "2026-12-28T00:00:00Z",
      "saleState": "OPEN",
      "sellable": true,
      "transactionReady": false,
      "transactionNotReadyReason": "NO_FEASIBLE_SERVICE_PACKAGE"
    }
  ]
}
```

**Các giá trị `transactionNotReadyReason` chuẩn hóa:**
`CRUISE_NOT_APPROVED`, `SALE_NOT_YET_OPEN`, `SALE_SUSPENDED`, `SALE_CLOSED`, `APPROVAL_BLOCKERS_PRESENT`, `PAYMENT_INFRASTRUCTURE_UNAVAILABLE`, `NO_AVAILABLE_CABIN_OR_CAPACITY`, `NO_FEASIBLE_SERVICE_PACKAGE`, hoặc `null` khi `transactionReady = true`.

---

### 2.2. P0-3 · `GET /api/internal/finance/reconciliations` (Mới — dùng chung SQL canonical với `financeDashboard`)

**Quyền:** `FINANCE_OFFICER` (các role khác trả `403 Forbidden`).

**Query Parameters:**
- `metric` (mặc định `unallocatedReceiptsVnd`; hỗ trợ `unallocatedReceiptsVnd`, `overpaymentExcessVnd`, `underpaidAmountVnd`, `ALL`)
- `from` (`LocalDate`), `to` (`LocalDate`) — lọc theo `payment_reconciliation.created_at` (giờ VN `[from 00:00+07, to+1 00:00+07)`)
- `cruiseId` (`UUID`) — lọc theo `booking.cruise_id`
- `shipId`, `status`, `dateBasis` — nếu FE truyền sang sẽ được liệt kê minh bạch trong `ignoredFilters` (không âm thầm gán khoản vô chủ `booking_id IS NULL` cho tàu đang chọn, đảm bảo tổng mọi trang **luôn khớp 100%** với `financeDashboard.unallocatedReceiptsVnd`).
- `page` (mặc định `0`, `>= 0`), `size` (mặc định `20`, `1..100`).

**Response JSON mẫu (`size=1`, `totalContributionVnd = 2,500,000` gồm `UNMATCHED 2,000,000` + `OVERPAID 500,000`, loại `UNDERPAID`):**
```json
{
  "meta": {
    "dateBasis": "RECONCILIATION_CREATED_AT",
    "from": "2026-12-21",
    "to": "2026-12-26",
    "timezone": "Asia/Ho_Chi_Minh",
    "currency": "VND",
    "asOf": "2026-12-27T03:00:00Z",
    "dataCompleteness": "COMPLETE",
    "metricSemantics": "CANONICAL_RECONCILIATION_DRILLDOWN:unallocatedReceiptsVnd"
  },
  "metric": "unallocatedReceiptsVnd",
  "appliedScope": "SYSTEM_WIDE_BY_RECONCILIATION_CREATED_AT",
  "appliedFilters": ["from", "to"],
  "ignoredFilters": ["shipId", "status", "dateBasis"],
  "totalElements": 2,
  "totalContributionVnd": 2500000,
  "page": 0,
  "size": 1,
  "items": [
    {
      "reconciliationId": "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
      "providerEventId": "ffffffff-ffff-ffff-ffff-ffffffffffff",
      "providerEventExternalId": "SEPAY-1001",
      "createdAt": "2026-12-24T05:00:00Z",
      "exceptionType": "OVERPAID",
      "status": "OPEN",
      "receivedAmountVnd": 1500000,
      "expectedAmountVnd": 1000000,
      "contributionVnd": 500000,
      "refundRequired": true,
      "bookingId": null,
      "bookingCode": null,
      "cruiseId": null,
      "cruiseCode": null,
      "shipId": null,
      "shipName": null,
      "resolutionNote": null,
      "resolvedAt": null
    }
  ]
}
```

---

## 3. Xác nhận AS-IS & Các hạng mục chưa có nguồn dữ liệu (Cần hai bên chốt trước khi mở rộng)

| Hạng mục | Trạng thái | Chi tiết xác minh trên mã nguồn BE |
|---|---|---|
| **`setSaleControl` mở bán từ `SUSPENDED` / `CLOSED` / sau `saleCloseAt`** (Mục 2) | **Cần chốt nghiệp vụ (AS-IS)** | Tại `CruisePlanningService.setSaleControl`: chỉ kiểm tra `status == APPROVED`, `revision`, và `approvalReady` khi mở. Hiện tại: (1) `SUSPENDED → OPEN` trả `200`; (2) `CLOSED → OPEN` **vẫn trả `200`** (chưa chặn mở lại từ `CLOSED`); (3) mở bán khi đã qua `saleCloseAt` **vẫn cho đặt `sale_control = OPEN` (`200`)**, nhưng `saleState` sẽ tự tính ra `CLOSED` và `transactionReady = false` (`SALE_CLOSED`). Đã giữ nguyên vòng đời AS-IS trong batch này — nếu muốn chặn `CLOSED → OPEN` ở BE thì báo để chốt PR riêng. |
| **`ACTUAL_COMPLETION` dùng `cruise.updated_at`** (Mục 3) | **Cần chốt nghiệp vụ (AS-IS)** | Xác nhận `financeDashboard` với `dateBasis=ACTUAL_COMPLETION` đang lọc theo `c.updated_at` trên chuyến `COMPLETED`. Nếu bản ghi chuyến bị cập nhật sau khi hoàn tất (ví dụ cập nhật trường phụ), `updated_at` có thể dịch chuyển. Hiện chưa có cột `completed_at` riêng — cần chốt nếu muốn bổ sung migration `completed_at` ở đợt sau. |
| **Lượt khách trở lại tàu theo đoàn (vd: 16/18 → 18/18 Việt Hải)** (Mục 4) | **Chưa có nguồn** | `casms_core.actual_stop_event` chỉ lưu mốc thời gian chung của cả điểm dừng (`ACTUAL_ARRIVAL`, `ACTUAL_DISEMBARK`, `ACTUAL_RETURN_TO_SHIP`, `ACTUAL_DEPARTURE` theo `cruise_port_id`). **Chưa có bảng/API ghi nhận lượt xuống bờ / trở lại tàu theo từng hành khách hoặc từng đoàn.** Đề xuất FE hiện giờ hẹn về tàu (`allAboardDeadlineAt`) và giờ rời cảng, **ẩn bộ đếm khách trở lại theo đoàn**. |
| **Đối tác xác nhận đổi giờ đón ("Việt Hải Travel xác nhận lúc 09:25, đón lúc 09:40")** (Mục 4) | **Chưa có nguồn** | `VoyagePortOperationsService` chỉ sinh `ActivityImpactWarningView` (cảnh báo xung đột giờ tàu vs khung giờ hoạt động). **Chưa có bảng/API ghi nhận xác nhận đổi giờ đón từ đối tác.** Đề xuất FE chỉ hiển thị giờ kế hoạch/dự kiến/thực tế và cảnh báo `ActivityImpactWarningView` hiện có. |

---

## 4. Tóm tắt trạng thái dữ liệu cho 9 vai trò (Mục 5)

1. **`OPERATIONS_MANAGER`:** **Đã bổ sung (P0-1 & P0-2)** tại `GET /api/dashboards/operations` (`windowFrom`/`windowToExclusive` + enriched fields, O(1) queries).
2. **`CRUISE_MANAGER`:** **Đã có và dùng tại** `GET /api/dashboards/cruise-manager`. *(Lưu ý: tỷ lệ `2/3 hạng đã có giá` cần đọc chi tiết chuyến hoặc chốt bổ sung tử/mẫu ở batch P1).*
3. **`ACTIVITY_SERVICE_MANAGER`:** **Đã có và dùng tại** `/api/cruises/summary`, `/api/cruises/{id}/operational-timeline`, `/api/cruises/{id}/usage-metrics`, `/api/internal/suppliers/{supplierId}/dashboard`.
4. **`SHIP_MANAGER`:** **Đã có và dùng tại** `GET /api/dashboards/ship-manager`, `/api/ships/{id}/maintenance-blocks`, `/api/cruises/{id}/inspection`. (`posDeviceCount` chỉ đếm `ACTIVE`, có sẵn `inactivePosCount` & `retiredPosCount` để tính mẫu số).
5. **`STAFF_MANAGER`:** **Đã có và dùng tại** `GET /api/dashboards/staff-manager`, `/api/cruises/{id}/offline-reviews`. *(Riêng đếm khách trở lại tàu theo đoàn: **Chưa có nguồn** — xem Mục 3).*
6. **`FINANCE_OFFICER`:** **Đã bổ sung (P0-3)** tại `GET /api/internal/finance/reconciliations`, kết hợp `/api/internal/finance/dashboard`, `/api/internal/finance/costs`, `/api/internal/finance/supplier-payables`.
7. **`SUPPLIER`:** **Đã có và dùng tại** `GET /api/supplier/me/analytics`, `/api/supplier/me/contracts`. *(Đổi giờ đón của đối tác: **Chưa có nguồn** — xem Mục 3).*
8. **`ADMIN`:** **Đã có và dùng tại** `GET /api/dashboards/admin`, `/api/admin/users`.
9. **`PASSENGER`:** **Đã có và dùng tại** `GET /api/passenger/me/home`, `/api/passenger/me/workspace`, `/api/passenger/me/trips/{bookingId}`, `/api/passenger/me/trips/{bookingId}/ship-map`.

---

## 5. Lưu ý cho FE khi tích hợp

- Thêm route mới **`GET /api/internal/finance/reconciliations`** vào allowlist `clean-core-client.ts` của `CASMS_WebAdmin`.
- Cập nhật `trip-operations-api.ts` truyền cặp `windowFrom` + `windowToExclusive` (UTC ISO-8601) cho lịch vận hành theo ngày VN, không truyền trộn với `from`/`to`.
