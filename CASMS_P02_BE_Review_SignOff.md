# CASMS · P02 | Báo Cáo Rà Soát & Chốt Triển Khai 4 Yêu Cầu API (BE → FE)

- **Ngày phản hồi:** 22/12/2026
- **Nguồn đối chiếu:** Bộ bàn giao `CASMS_P02_BE_Handoff.zip` (`CASMS_P02_BE_Handoff.md`, `02_Acceptance.csv`, `03_Examples.json`) & mã nguồn Backend hiện tại (`be01a/src/main/java/com/casms/coreiam/`)
- **Mục tiêu:** Chốt phạm vi, hợp đồng API, quy tắc nghiệp vụ và kế hoạch kiểm thử 24 ca nghiệm thu trước khi triển khai code cho WebAdmin P02.

---

## 1. Bảng Chốt Trạng Thái Từng Yêu Cầu

| Mã | Ưu tiên | Trạng thái | Kế hoạch PR | Tóm tắt thay đổi |
|---|---|---|---|---|
| **BE01** | P1 | **Nhận làm** | PR #1 (chung BE02) | Mở rộng `q` trên `GET /api/suppliers` tìm theo `name` hoặc `code` (không phân biệt hoa/thường, khớp chuỗi con, `%`/`_` theo nghĩa đen). |
| **BE02** | P1 | **Nhận làm** | PR #1 (chung BE01) | Mở rộng `q` trên `GET /api/ports` tìm theo `name` hoặc `code`, giữ nguyên allowlist 6 role và không đổi phạm vi `destinations`. |
| **BE03** | P2 | **Nhận làm** | PR #2 (độc lập) | Bổ sung `item_count` (số nguyên không âm) vào từng dòng `GET /api/supplier/me/menus` bằng 1 truy vấn không N+1. |
| **BE04** | P1 | **Nhận làm** *(chờ chốt mục 3)* | PR #3 (riêng) | Thêm `GET /api/ships/{shipId}/offering-placement-candidates` tổng hợp ứng viên bố trí (`SHIP_INCLUDED` + đối tác) và phân trang phía BE. |

> **Cam kết phạm vi:** Không thay đổi quyền ghi, vòng đời bản ghi, dữ liệu thật hay contract các API hiện có ngoài 4 mục trên.

---

## 2. Xác Nhận Hiện Trạng Mã Nguồn `be01a`

| Hạng mục | File & vị trí hiện tại | Hiện trạng đã xác minh |
|---|---|---|
| **BE01** | `SupplierCatalog.java` (`L25-29`), `CatalogStore.java` (`L84-115`) | Chỉ truyền cột `"name"` vào `store.page(...)`. Phạm vi `SHIP_MANAGER` đang lọc `kind = 'CREW'`, `ASM` nhận `PROFILE`, các role khác nhận `BASIC`. |
| **BE02** | `FleetLocations.java` (`L55-58`) | Chỉ truyền `"name"` vào `store.page(...)` với allowlist 6 role (`OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `SUPPLIER`). |
| **BE03** | `SupplierContent.java` (`L28-49`, `L293-298`) | List trả `SELECT * FROM casms_core.supplier_menu` chưa có số món; Detail gọi `withItems(...)` truy vấn `casms_core.supplier_menu_item WHERE menu_id = ? AND supplier_id = ?`. |
| **BE04** | `FleetLocations.java` (`L30-42`, `L123-134`, `L333-373`), `FleetAccess.java` (`L25-32`, `L81-91`) | Hàm ghi `placeOnboard` kiểm tra `ACTIVITY_SERVICE_MANAGER`, tàu `ACTIVE`, `modelVersionId` khớp tàu, `shipArea` thuộc đúng tàu & version (`ACTIVITY_AREA_MODEL_MISMATCH`), `area.status = 'ACTIVE'`, khớp `area_type` (`ACTIVITY → ACTIVITY_SPACE`, `SERVICE → SERVICE`), `location_type = 'ONBOARD'`, `status <> 'RETIRED'`, và so `capacity` (giữ `null`). |

---

## 3. Chốt 3 Điểm Nghiệp Vụ Trước Khi Code

### 3.1. Cách đếm món đang tắt (`enabled = false`) ở BE03
- **Quyết định đề xuất:** **Chốt theo đề xuất FE** — `item_count` đếm **tất cả dòng trong `casms_core.supplier_menu_item`** theo đúng `(menu_id, supplier_id)` bao gồm cả `enabled = false`.
- **Lý do:** Đảm bảo `item_count` trên danh sách **khớp 100% với `items.length`** khi mở chi tiết cùng phiên bản (`T12`, `T14`), menu chưa có món trả `0` (`T11`), không lẫn phiên bản hoặc tenant khác (`T13`).
- **Tùy chọn mở rộng:** Nếu FE cần hiển thị số món đang bật riêng (ví dụ `"2/3 món đang bật"`), BE có thể bổ sung thêm `enabled_item_count` trong cùng 1 câu SQL (0 truy vấn phát sinh).

### 3.2. Trạng thái dịch vụ `DRAFT` ở BE04
- **Thực tế source:** `FleetLocations.placeOnboard` (`L349`) hiện chỉ chặn `RETIRED` (`!"RETIRED".equals(offer.get("status"))`), **vẫn cho phép bố trí `DRAFT` offering** trong giai đoạn chuẩn bị; còn điều kiện vận hành (`o.status = 'ACTIVE'`, đối tác `ACTIVE`, hợp đồng/đơn giá hợp lệ) được đánh giá bằng cờ `operationally_eligible` ở `LOCATION_FIELDS` (`L30-41`).
- **Quyết định đề xuất (Phương án A — Khuyên dùng):**
  - **Giữ cả `ACTIVE` và `DRAFT`** (chỉ loại `RETIRED`), trả kèm trường `status` để FE hiển thị nhãn trạng thái (`Đang hoạt động` / `Bản nháp`).
  - Đảm bảo **GET và POST nhất quán 100%**, không tự thêm rule chặn mới ngoài hàm ghi hiện tại (`T21`).
- *(Phương án B — dự phòng)*: Chỉ trả `ACTIVE` nếu Product xác nhận muốn ẩn `DRAFT` khỏi dropdown chọn mới (giữ nguyên `POST` ở đợt P02).

### 3.3. Phạm vi nhà cung cấp & quy tắc loại trùng ở BE04
- **Quyết định đề xuất:**
  1. **Nguồn dữ liệu ứng viên:** Bao gồm **nguồn nội bộ `source_type = 'SHIP_INCLUDED'`** (`supplierId = null`, `supplierName = null`) **HOẶC** **nguồn đối tác `source_type = 'SUPPLIER'`** thuộc nhóm **`kind = 'SERVICE_ACTIVITY'`** và **`supplier.status = 'ACTIVE'`**.
  2. **Lý do:** Khớp đúng phạm vi UX của FE (tránh ASM chọn nhầm đối tác `CREW` hoặc đối tác đã ngừng hoạt động khi tạo bố trí mới), trong khi các bố trí lịch sử vẫn đọc bình thường từ `GET /api/ships/{shipId}/offering-placements` và không thêm rule chặn mới vào `POST`.
  3. **Quy tắc loại trùng:** **Mỗi `offeringId` xuất hiện tối đa 1 lần** trong response (`ORDER BY o.name ASC, o.id ASC`). **Không** tự loại dịch vụ đã được bố trí ở khu vực khác trên cùng tàu (nhất quán với `placeOnboard`).

---

## 4. Hợp Đồng API Chốt Chi Tiết

### 4.1. BE01 & BE02 — Mở rộng tham số `q`
- **Endpoints:**
  - `GET /api/suppliers?q={keyword}&page=0&size=20`
  - `GET /api/ports?q={keyword}&page=0&size=20`
- **Quy tắc xử lý `q`:**
  - Cắt khoảng trắng hai đầu (`q.strip()`). Nếu thiếu `q` hoặc sau khi cắt là rỗng → bỏ điều kiện lọc tìm kiếm (`T04`, `T07`).
  - Giới hạn độ dài `q <= 100`, `page >= 0`, `1 <= size <= 100` (mặc định `page=0, size=20`).
  - Tìm chuỗi con không phân biệt hoa/thường bằng `strpos(lower(col), lower(?)) > 0` trên danh sách cột cố định `("name", "code")` → ký tự `%`, `_` được xử lý theo nghĩa đen, không SQL injection.
  - Áp phạm vi quyền (`WHERE <scope>`) trước `COUNT` và `SELECT`, cùng mệnh đề `WHERE` cho cả hai, thứ tự ổn định (`ORDER BY id`).

### 4.2. BE03 — Bổ sung `item_count` trên danh sách thực đơn
- **Endpoint:** `GET /api/supplier/me/menus?q=...&page=0&size=20`
- **Quyền:** Chỉ `SUPPLIER` (chính tenant sở hữu).
- **Trường bổ sung trên mỗi item:** `item_count` (số nguyên `>= 0`).
- **Tối ưu truy vấn:** Dùng subquery đếm tương quan hoặc gom nhóm theo `(menu_id, supplier_id)` trên trang hiện tại → **không N+1 query** khi tăng từ 1 lên 20 menu (`T15`), không trả mảng `items` trong list, không làm thay đổi `total`.

### 4.3. BE04 — Tra cứu ứng viên bố trí trên tàu
- **Endpoint:**
  ```http
  GET /api/ships/{shipId}/offering-placement-candidates?modelVersionId={versionId}&shipAreaId={areaId}&q={keyword}&page=0&size=20
  ```
- **Quyền:** Chỉ `ACTIVITY_SERVICE_MANAGER` (các role khác kể cả `SUPPLIER`, `SHIP_MANAGER`, `FINANCE_OFFICER`, `CRUISE_MANAGER`, `STAFF_MANAGER` → `403 Forbidden`).
- **Tham số bắt buộc:** `shipId`, `modelVersionId`, `shipAreaId` (UUID hợp lệ).
- **Tham số tùy chọn:** `q` (tìm theo `o.name` hoặc `o.code`), `page` (mặc định `0`), `size` (mặc định `20`, hợp lệ `1..100`).
- **DTO mỗi dòng trong `items`:**
  ```json
  {
    "id": "uuid",
    "code": "string",
    "name": "string",
    "kind": "ACTIVITY | SERVICE",
    "locationType": "ONBOARD",
    "status": "ACTIVE | DRAFT",
    "capacity": 8,
    "sourceType": "SHIP_INCLUDED | SUPPLIER",
    "supplierId": "uuid | null",
    "supplierName": "string | null"
  }
  ```
  *(Không trả giá, hoa hồng, thông tin hợp đồng, liên hệ hoặc dữ liệu ngoài quyền.)*
- **Điều kiện lọc ứng viên (dùng chung logic với `placeOnboard`):**
  1. Tàu tồn tại và `ship.status = 'ACTIVE'`; `modelVersionId == ship.model_version_id`.
  2. Khu vực thuộc đúng `(shipId, modelVersionId)` và `ship_area.status = 'ACTIVE'`.
  3. `offering.location_type = 'ONBOARD'` và `offering.status <> 'RETIRED'` *(giữ `ACTIVE` & `DRAFT` theo mục 3.2)*.
  4. Khớp loại khu vực: `ACTIVITY_SPACE → kind = 'ACTIVITY'`, `SERVICE → kind = 'SERVICE'`.
  5. Phạm vi nguồn: `source_type = 'SHIP_INCLUDED'` HOẶC (`source_type = 'SUPPLIER'` với `supplier.kind = 'SERVICE_ACTIVITY'` và `supplier.status = 'ACTIVE'`).
  6. Sức chứa: `o.capacity IS NULL` HOẶC (`o.capacity <= ship.operating_capacity` VÀ (`area.operating_capacity IS NULL OR o.capacity <= area.operating_capacity`) VÀ (`model_area.capacity IS NULL OR o.capacity <= model_area.capacity`)). Giữ nguyên `null`, không ép thành `0`.
- **Mapping lỗi chuẩn dự án (`T19`, `T20`):**
  - Không có ứng viên khớp lọc → `200 OK` với `items: []`, `total: 0`.
  - Thiếu / sai định dạng UUID, `size > 100`, `page < 0`, `q.length > 100` → `400 Bad Request`.
  - Vai trò ngoài `ACTIVITY_SERVICE_MANAGER` → `403 Forbidden`.
  - `shipId` không tồn tại → `404 Not Found`.
  - `ship.status != 'ACTIVE'` → `409 Conflict`.
  - `modelVersionId` lệch phiên bản tàu, `shipAreaId` không thuộc tàu/phiên bản, hoặc `ship_area.status != 'ACTIVE'` → `FleetRuleViolation("ACTIVITY_AREA_MODEL_MISMATCH")` (cùng mapping lỗi với `POST /api/ships/{shipId}/offering-placements`).

---

## 5. Rà Soát 24 Test Case Nghiệm Thu (`02_Acceptance.csv`)

- **BE01 (`T01`–`T05`):** Khớp 100%, triển khai đầy đủ bằng JUnit + PostgreSQL test cô lập.
- **BE02 (`T06`–`T10`):** Khớp 100%, gồm hồi quy `destinations` (`T10`) và allowlist/validation `size=101` (`T09`).
- **BE03 (`T11`–`T15`):** Khớp 100%, đo số câu SQL trên trang 1 menu vs 20 menu (`T15`).
- **BE04 (`T16`–`T24`):**
  - `T16`–`T19`, `T21`–`T24`: Khớp 100%, đo số câu SQL khi tăng từ 1 lên 50 đối tác (`T24`), xác nhận `POST` kiểm tra lại nếu trạng thái đổi sau `GET` (`T23`).
  - **Lưu ý điều chỉnh nhỏ ở `T20`:** Trong `FleetAccess.java` (`L25-32`), hiện `ACTIVITY_SERVICE_MANAGER` có quyền bố trí trên toàn đội tàu (chỉ `SHIP_MANAGER` và `STAFF_MANAGER` bị khóa theo từng tàu). Vì vậy `T20` sẽ kiểm thử từ chối quyền với các role ngoài allowlist (`SUPPLIER`, `SHIP_MANAGER`, `FINANCE_OFFICER`, `CRUISE_MANAGER`, `STAFF_MANAGER` → `403 Forbidden`).

---

## 6. Bộ Bàn Giao Ngược Lại Cho FE Sau Khi Hoàn Thành Code

Sau khi chốt mục 3 và triển khai xong, BE sẽ gửi lại cho FE theo từng PR:
1. Link PR, commit SHA và môi trường đã triển khai (local/staging).
2. Contract cuối cùng (DTO / OpenAPI) và bảng mã lỗi đã xác minh.
3. Mẫu request/response đã làm sạch (thành công, danh sách rỗng, lỗi `400`/`403`/`404`/`409`).
4. Kết quả chạy thật của đủ 24 ca `T01`–`T24` trong `02_Acceptance.csv`, kèm log số câu SQL thực tế cho `T15` (BE03) và `T24` (BE04).
