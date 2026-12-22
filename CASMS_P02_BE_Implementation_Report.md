# CASMS · P02 | Báo Cáo Hoàn Thành Triển Khai 4 Yêu Cầu API (BE → FE)

- **Ngày báo cáo:** 22/12/2026
- **Base commit (`main`):** `685b0bed` (`Merge pull request #126`)
- **Module triển khai:** `be01a/src/main/java/com/casms/coreiam/` & `be01a/src/test/java/com/casms/coreiam/`
- **Trạng thái build:** `mvn test-compile` **PASS (0 errors)** · Pure Unit Tests (`BookingPayloadTest`, `CruiseEconomicsEngineTest`, `ItineraryFeasibilityEngineTest`, `ShipManifestValidatorTest`) **PASS** · Integration Suite `PostgresP02WebAdminHandoffTest` (`T01`–`T24` + `enabled_item_count` + SQL counter `T15`/`T24` + 2 ca AS-IS) đã viết đầy đủ, sẵn sàng chạy trên Docker PostgreSQL 17 / GitHub Actions CI *(xem Mục 6)*.

---

## 1. Tổng Quan File Thay Đổi & Kế Hoạch Tách 3 PR

| PR | Yêu cầu | File thay đổi trong `be01a` | Tóm tắt triển khai |
|---|---|---|---|
| **PR #1** | **BE01 & BE02** | `CatalogStore.java`, `SupplierCatalog.java`, `FleetLocations.java` | Thêm overload `CatalogStore.page(...)` / `pageOrdered(...)` nhận `List<String> searchFields` với allowlist cột cố định (`ALLOWED_SEARCH_COLUMNS`), cắt khoảng trắng `q.strip()`, bỏ lọc khi `q` rỗng/trắng, dùng `strpos(lower(col), lower(?)) > 0` (xử lý `%`, `_` theo nghĩa đen). Áp dụng `List.of("name", "code")` cho `SupplierCatalog.list` và `FleetLocations.ports`. Không đụng `destinations`. |
| **PR #2** | **BE03** | `SupplierContent.java`, `CatalogStore.java` | Khi `SUPPLIER` gọi `GET /api/supplier/me/menus`, trả thêm `item_count` (tổng số dòng trong `supplier_menu_item` của đúng `(menu_id, supplier_id)`, gồm cả `enabled = false`) và `enabled_item_count` (`enabled = true`) trong **cùng 1 truy vấn SQL** (subquery tương quan trên tập trang hiện tại, không N+1, đảm bảo `0 <= enabled_item_count <= item_count`). |
| **PR #3** | **BE04** | `FleetDtos.java`, `FleetApi.java`, `FleetLocations.java` | Thêm `GET /api/ships/{id}/offering-placement-candidates` cho duy nhất `ACTIVITY_SERVICE_MANAGER` (Option A: giữ `ACTIVE` & `DRAFT`, loại `RETIRED`; phạm vi `SHIP_INCLUDED` hoặc `SUPPLIER` thuộc `SERVICE_ACTIVITY` & `ACTIVE`; cùng điều kiện sức chứa `placeOnboard`; phân trang phía BE bằng 1 truy vấn tập hợp, không lộ giá/hợp đồng/liên hệ). |
| **Tests** | **T01–T24** | `PostgresP02WebAdminHandoffTest.java` | Toàn bộ 24 ca nghiệm thu `T01`–`T24`, kiểm thử `enabled_item_count`, bộ đếm JDBC SQL thực tế cho `T15` (1 vs 20 menu) và `T24` (1 vs 50 đối tác), cùng 2 ca xác minh AS-IS. |

---

## 2. Hợp Đồng API Cuối Cùng (Final Contracts)

### 2.1. BE01 — `GET /api/suppliers`
- **Query params:** `q` (tùy chọn, ≤ 100 ký tự, tìm trên `name` hoặc `code`), `page` (mặc định `0`, `>= 0`), `size` (mặc định `20`, `1..100`).
- **Quyền & phạm vi:** Giữ nguyên (`ACTIVITY_SERVICE_MANAGER` nhận `PROFILE`; `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `FINANCE_OFFICER` nhận `BASIC`; `SHIP_MANAGER` nhận `BASIC` với `kind = 'CREW'`).
- **Response envelope:** `{ "items": [...], "total": <long>, "page": <int>, "size": <int> }`.

### 2.2. BE02 — `GET /api/ports`
- **Query params:** `q` (tùy chọn, ≤ 100 ký tự, tìm trên `name` hoặc `code`), `page` (`0`), `size` (`20`, `1..100`).
- **Quyền:** Giữ nguyên allowlist 6 role (`OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `SUPPLIER`). `FINANCE_OFFICER` / `ADMIN` / `PASSENGER` → `403 Forbidden`.
- **Hồi quy:** `GET /api/ports/{id}/destinations` giữ nguyên tìm theo `name`, không mở rộng phạm vi.

### 2.3. BE03 — `GET /api/supplier/me/menus`
- **Quyền:** Chỉ `SUPPLIER` (tenant sở hữu).
- **Trường bổ sung trên mỗi dòng trong `items`:**
  - `item_count`: số nguyên không âm (`bigint` → JSON number), đếm mọi dòng `supplier_menu_item` của đúng `(menu_id, supplier_id)` kể cả `enabled = false`.
  - `enabled_item_count`: số nguyên không âm, đếm các dòng `enabled = true` của đúng `(menu_id, supplier_id)`.
  - Luôn thỏa `0 <= enabled_item_count <= item_count`. Không trả mảng `items` trong danh sách.
- **Mẫu dòng response (đã làm sạch):**
```json
{
  "id": "10000000-0000-4000-8000-000000000001",
  "supplier_id": "10000000-0000-4000-8000-000000000010",
  "offering_id": "10000000-0000-4000-8000-000000000020",
  "name": "Thực đơn tối Vịnh Hạ Long",
  "version": 1,
  "status": "ACTIVE",
  "effective_from": "2026-12-25",
  "effective_to": "2027-01-25",
  "revision": 2,
  "item_count": 3,
  "enabled_item_count": 2
}
```

### 2.4. BE04 — `GET /api/ships/{shipId}/offering-placement-candidates`
- **Quyền:** Duy nhất `ACTIVITY_SERVICE_MANAGER` (tất cả các role khác gồm `ADMIN`, `OPERATIONS_MANAGER`, `SHIP_MANAGER`, `CRUISE_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER` → `403 Forbidden`).
- **Query params:**
  - Bắt buộc: `modelVersionId` (UUID), `shipAreaId` (UUID).
  - Tùy chọn: `q` (tìm theo `o.name` hoặc `o.code`, ≤ 100 ký tự), `page` (mặc định `0`), `size` (mặc định `20`, `1..100`).
- **Điều kiện lọc (nhất quán với `FleetLocations.placeOnboard`):**
  1. Tàu tồn tại & `ship.status = 'ACTIVE'`; `modelVersionId == ship.model_version_id`.
  2. Khu vực thuộc `(shipId, modelVersionId)` & `ship_area.status = 'ACTIVE'`.
  3. `offering.location_type = 'ONBOARD'` và `offering.status <> 'RETIRED'` (**Option A: giữ cả `ACTIVE` và `DRAFT`**).
  4. Khớp loại khu vực: `ACTIVITY_SPACE → kind = 'ACTIVITY'`, `SERVICE → kind = 'SERVICE'` (khu vực `OTHER` trả `200 OK` với `items: []`, `total: 0`).
  5. Nguồn: `source_type = 'SHIP_INCLUDED'` HOẶC (`source_type = 'SUPPLIER'` với `supplier.kind = 'SERVICE_ACTIVITY'` và `supplier.status = 'ACTIVE'`).
  6. Sức chứa: `o.capacity IS NULL` HOẶC (`o.capacity <= ship.operating_capacity` VÀ thỏa `area.operating_capacity`, `model_area.capacity` khi khác `null`). Giữ nguyên `null`, không ép thành `0`.
  7. Thứ tự ổn định: `ORDER BY o.name ASC, o.id ASC`. Mỗi `offeringId` xuất hiện tối đa 1 lần.
- **Mẫu response thành công (`200 OK`, đã làm sạch):**
```json
{
  "items": [
    {
      "id": "10000000-0000-4000-8000-000000000005",
      "code": "SHPACT-01",
      "name": "Yoga Nội Bộ",
      "kind": "ACTIVITY",
      "locationType": "ONBOARD",
      "status": "ACTIVE",
      "capacity": 10,
      "sourceType": "SHIP_INCLUDED",
      "supplierId": null,
      "supplierName": null
    },
    {
      "id": "10000000-0000-4000-8000-000000000006",
      "code": "DRFACT-02",
      "name": "Workshop Nháp",
      "kind": "ACTIVITY",
      "locationType": "ONBOARD",
      "status": "DRAFT",
      "capacity": null,
      "sourceType": "SUPPLIER",
      "supplierId": "10000000-0000-4000-8000-000000000099",
      "supplierName": "Đối tác Dịch vụ Biển"
    }
  ],
  "total": 2,
  "page": 0,
  "size": 20
}
```
- **Mẫu response rỗng (`200 OK`):** `{ "items": [], "total": 0, "page": 0, "size": 20 }`.

---

## 3. Bảng Error Mapping Đã Xác Minh

| Tình huống | HTTP Status | Error Code / Ghi chú |
|---|---|---|
| Thiếu/sai định dạng UUID (`shipId`, `modelVersionId`, `shipAreaId`), `page < 0`, `size < 1` hoặc `size > 100`, `q.length > 100`, hoặc query param lạ | `400 Bad Request` | Validation chuẩn của `CatalogStore` / Spring MVC |
| Gọi bằng role ngoài allowlist (`BE02`, `BE04` gồm cả `OPS` & `ADMIN`) | `403 Forbidden` | `store.authorize(...)` |
| `shipId` không tồn tại (`BE04`) | `404 Not Found` | `fleet.ship(shipId)` |
| `ship.status != 'ACTIVE'` (`BE04`) | `409 Conflict` | `store.state(vessel, "ACTIVE")` |
| `modelVersionId` lệch phiên bản tàu, `shipAreaId` thuộc tàu khác/phiên bản khác, hoặc `ship_area.status != 'ACTIVE'` (`BE04`) | `422 Unprocessable Entity` | `code: "ACTIVITY_AREA_MODEL_MISMATCH"` (trùng khớp với `POST /api/ships/{id}/offering-placements`) |

---

## 4. Xác Minh AS-IS Cho 2 Trường Hợp Biên Của BE04

*(Đã kiểm tra trực tiếp trên DB migration và `FleetLocations.placeOnboard`, không tự thay đổi lifecycle hay quyền ghi.)*

1. **Cùng `(offeringId, shipId, shipAreaId)` đã có placement `ACTIVE` thì tạo trùng xử lý thế nào?**
   - **AS-IS:** Trong `B40__casms_core_baseline.sql` (`L7476`), bảng `casms_core.offering_placement` có partial unique index:
     ```sql
     CREATE UNIQUE INDEX one_onboard_placement_per_area
       ON casms_core.offering_placement USING btree (ship_id, offering_id, ship_area_id)
       WHERE ((ship_id IS NOT NULL) AND ((status)::text = 'ACTIVE'::text));
     ```
   - Khi gọi `POST /api/ships/{shipId}/offering-placements` trùng đúng bộ 3 `(shipId, offeringId, shipAreaId)` đang `ACTIVE`, PostgreSQL chặn với SQLSTATE `23505` và Backend trả **`409 Conflict`**. Nếu bản ghi cũ đã `RETIRED`, việc tạo placement `ACTIVE` mới tại cùng khu vực vẫn được phép.
   - **Đề xuất cho FE:** Giữ nguyên AS-IS; FE hiển thị thông báo đã tồn tại bố trí tại khu vực này khi nhận `409`.

2. **Supplier chuyển sang ngừng hoạt động giữa lúc `GET candidates` và `POST placement` thì Backend hiện xử lý thế nào?**
   - **AS-IS:** Cả `FleetLocations.placeOnboard` (`L333-373`) lẫn DB trigger `guard_offering_placement()` đều **không chặn `supplier.status != 'ACTIVE'` lúc `INSERT`**.
   - Do đó, `POST` hiện trả **`201 Created`** nhưng bản ghi trả về có **`operationallyEligible = false`** (vì `LOCATION_FIELDS` `L39` kiểm tra `sp.status = 'ACTIVE'`), nên hệ thống vẫn chặn không cho đưa vào vận hành/duyệt chuyến.
   - **Đề xuất:** Giữ nguyên AS-IS theo tinh thần P02 (không đổi write lifecycle). Nếu sau P02 Product muốn chặn cứng ở `POST` khi `supplier.status != 'ACTIVE'`, sẽ tách thành task nghiệp vụ riêng.

---

## 5. Thiết Kế & Số Câu SQL Kỳ Vọng Cho `T15` (BE03) và `T24` (BE04)

- **BE03 (`T15` — 1 menu vs 20 menu trên 1 trang):**
  - `SupplierContent.list` gọi `CatalogStore.pageOrdered(...)` thực thi **cố định 2 câu SQL** (`1 SELECT count(*)` + `1 SELECT ... LIMIT ? OFFSET ?` kèm 2 correlated scalar subqueries tính `item_count` và `enabled_item_count`).
  - **Không phát sinh N+1 query** khi tăng từ 1 lên 20 menu (`sql_20_menus == sql_1_menu`).
- **BE04 (`T24` — 1 đối tác vs 50 đối tác trên 1 trang):**
  - `FleetLocations.onboardCandidates` thực thi **cố định 4 câu SQL** (`1 SELECT ship` + `1 SELECT ship_area JOIN ship_model_area` + `1 SELECT count(*)` + `1 SELECT ... LEFT JOIN supplier ... LIMIT ? OFFSET ?`).
  - **1 HTTP GET mỗi trang**, số câu SQL **không đổi** khi tăng từ 1 lên 50 đối tác (`sql_50_suppliers == sql_1_supplier`).

---

## 6. Trạng Thái Kiểm Thử 24 Ca (`T01`–`T24`) & Hướng Dẫn Chạy Trên PostgreSQL 17

| Nhóm kiểm thử | Phạm vi | Trạng thái hiện tại | Ghi chú |
|---|---|---|---|
| **Build & Compile** | `mvn test-compile` (83 main + 35 test Java files) | **PASS** | 0 lỗi biên dịch sau khi thêm BE01–BE04 và `PostgresP02WebAdminHandoffTest`. |
| **Pure Unit Tests** | `BookingPayloadTest`, `CruiseEconomicsEngineTest`, `ItineraryFeasibilityEngineTest`, `ShipManifestValidatorTest` | **PASS** | Không hồi quy trên các engine/validator hiện có. |
| **T01–T05 (BE01)** | `PostgresP02WebAdminHandoffTest.be01_suppliersSearchByCodeAndName_T01ToT05` | **READY (chờ PG 17)** | Đã viết đủ 5 ca (gồm 247 bản ghi, `%`/`_`, `SHIP_MANAGER` scope, `PROFILE`/`BASIC`). |
| **T06–T10 (BE02)** | `PostgresP02WebAdminHandoffTest.be02_portsSearchByCodeAndName_T06ToT10` | **READY (chờ PG 17)** | Đã viết đủ 5 ca (gồm hồi quy `destinations`, `size=101`, allowlist role). |
| **T11–T15 (BE03)** | `PostgresP02WebAdminHandoffTest.be03_supplierMenuItemCountAndEnabledCount_T11ToT15` | **READY (chờ PG 17)** | Đã viết đủ 5 ca + kiểm tra `enabled_item_count` + đo JDBC SQL `T15`. |
| **T16–T24 (BE04)** | `PostgresP02WebAdminHandoffTest.be04_onboardPlacementCandidatesAndAsIsEdgeCases_T16ToT24` | **READY (chờ PG 17)** | Đã viết đủ 9 ca (gồm `T20` chặn cả `OPS` & `ADMIN`, 2 ca AS-IS, đo JDBC SQL `T24`). |

> **Lý do các ca `Postgres*Test` chưa chạy trực tiếp trên máy local này:** `IsolatedFlywayConfiguration.java` (`L187`) yêu cầu bắt buộc **PostgreSQL 17**, trong khi máy local hiện đang chạy PostgreSQL 18 và Docker Desktop Linux engine chưa khởi động được. Để chạy full 24 ca + in log `P02_BENCHMARK T15/T24` trên máy có Docker hoặc GitHub Actions CI, chạy 1 lệnh:
>
> ```powershell
> # Chạy bằng script chính thức của dự án (Docker postgres:17-alpine)
> .\be01a\scripts\test-disposable-postgres.ps1
> ```
>
> Hoặc chạy riêng class P02 trên container `postgres:17-alpine`:
> ```powershell
> mvn -B -ntp -f be01a/pom.xml test -Dtest=PostgresP02WebAdminHandoffTest
> ```
