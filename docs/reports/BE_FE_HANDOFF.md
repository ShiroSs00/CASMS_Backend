# Bàn giao Backend cho Frontend

## ASM chuẩn bị chương trình

Mở công việc theo chuyến và đọc tàu, ngày, revision và nhóm công việc trước khi mở editor. Chọn hoạt động, tour, dịch vụ và phiên bản gói. Nhóm thành phần thiếu theo định danh danh mục và hiển thị toàn bộ gói liên quan. Với hoạt động/tour nhập lịch, địa điểm và sức chứa của occurrence. Với dịch vụ, nhập nhu cầu và gửi đề xuất boong tùy chọn. Giữ note tiếng Việt nhiều dòng, selection qua trang và tìm kiếm, bản nháp qua đổi tab và retry. Tách đề xuất batch 1–50 khỏi program update 1–200. Hiện lỗi từng dòng và đọc lại những dòng đã lưu khi API trả thành công một phần.

Xem chi tiết hoặc sửa cấu hình theo quyền. Trong preparation, ẩn thao tác mở đăng ký, ghi danh hộ, điểm danh và điều hành thời tiết. Khi quay lại, giữ cùng cruise, work, asmTab và selection. Chỉ nhận URL nội bộ cùng cruise và tham số allowlist. Trong phần package, hiển thị phiên bản, hạng cabin, mức bao gồm, giới hạn, thời gian và điều kiện. Bỏ thao tác xác nhận cabin. Quy trình mục tiêu đối chiếu thành phần theo nguồn và bổ sung mục thiếu. Dừng gọi ghi binding và dùng đối chiếu theo phiên bản gói.

Khi bàn giao, lấy revision mới nhất, hiển thị blocker theo nhóm, tên đối tượng và owner. Ship xử lý vị trí, HR phân công, OPS cấu hình lượt đặt và duyệt. Khi bị trả lại, đọc lại trạng thái và revision trước khi mở sửa.

## Ship Manager và HR

Ship Manager mở inbox, chọn chuyến, đối chiếu tàu/ngày và bước hiện tại. Đề xuất boong là thông tin tham khảo. Chọn area và POS thật, xem lý do không hợp lệ, rồi lưu và đọc lại actualPlacement. Ví dụ gợi ý A và area/POS hợp lệ thuộc B thì hiển thị B sau khi lưu. Trước khi được giao việc, chỉ xem và hiển thị owner hoặc lý do chờ. Khi trả ASM, nhập lý do qua action workflow. Bỏ nút xác nhận boong hoặc xác nhận cabin riêng.

HR nhận yêu cầu sau khi Ship đã kiểm tra. Mở chi tiết, chọn nhân viên theo role, ca và dịch vụ, hiển thị trùng lịch hoặc trùng phân công trước khi gửi. Reload request sau sửa hoặc xung đột revision. Luồng V2 gửi CRM rà soát sau HR_SUBMITTED và giữ record lịch sử nếu có SHIP_CONFIRMED.

## CRM rà soát

Tải core facts độc lập. Khi plan lỗi, giữ tên tàu và ngày từ core. Phân biệt loading, ready, empty, denied, error và stale. Chỉ hiện chưa gán tàu khi core trả shipId null. Một blocker cần có tên đối tượng, lý do, owner và việc hợp quyền. CRM đọc chương trình, placement và offer, giữ priceRevisionId đã chọn. Hiển thị giá nháp và giá đủ điều kiện theo trạng thái. Khi quay lại, refresh theo chuyến và nguồn, giữ draft/selection/scroll và loại phản hồi muộn của context cũ. Khi nguồn stale hoặc lỗi, khóa submit phụ thuộc nguồn đó và retry riêng.

## OPS, nhân viên và khách

OPS mở chuyến và cấu hình khung vận hành theo dịch vụ, ngày, timezone, nguồn lực và quyền. Dịch vụ đặt trước cần thời lượng và công suất. Xem preview, kiểm số lượt và số chỗ, rồi sinh lượt và đọc lại. Ví dụ 08:00–22:00, 60 phút và 3 chỗ tạo 14 lượt, tối đa 42 chỗ. Khi quản lý lịch có booking, giữ giờ và booking đã chốt và hiển thị tác động của đóng lượt trước thao tác.

Khách chọn ngày và scheduleId từ danh sách server, đọc thời lượng, thời điểm, số còn, giá và quyền lợi. Ẩn ô nhập giờ tự do. Khi hết chỗ hoặc fetch lỗi, giữ lựa chọn chưa gửi và tải lại lượt phù hợp. Với timeout mutation, kiểm tra kết quả lần gửi trước trước khi retry. Nhân viên chỉ mở danh sách và hoàn thành yêu cầu trong phạm vi được giao.

## Hợp đồng API đã rà soát

Các đường dẫn dưới đây tương đối với context /api. Đọc status và quyền từ response thực tế. Các server guard vẫn áp dụng cho mọi thao tác trực tiếp.

| HTTP và route | Mục đích và sử dụng |
|---|---|
| GET /cruise-work/inbox | Danh sách công việc theo quyền. Reload sau khi nhận, nộp hoặc bị trả việc. |
| GET /cruise-work/{cruiseId}/program-context | Đọc dữ liệu công việc chương trình. Giữ riêng trạng thái tải/lỗi của endpoint. |
| GET /cruises/{cruiseId}/staffing-requests | Đọc yêu cầu staffing theo chuyến. Dùng revision từ request hiện hành. |
| GET /cruises/staffing-requests/{requestId}/review-details | Đọc proposal, vị trí thực, option và blocker trước khi cập nhật. |
| PUT /cruises/staffing-requests/{requestId}/service-placements/{serviceId} | Ship lưu vị trí thực. Gửi expectedRevision, areaId, terminalId. Server suy boong từ area và kiểm POS/mapping. Reload chi tiết trước khi tiếp tục. |
| POST /cruises/staffing-requests/{requestId}/{action} | Thao tác theo phase, actor và revision. Sử dụng lý do khi luồng yêu cầu trả việc. |
| GET /cruise/{cruiseId}/cruise-package-offers/program-check | Đối chiếu chương trình theo offer đã gắn. Một resource có thể có nhiều targets. |
| POST /cruise/{cruiseId}/cruise-package-offers/program-update | Bổ sung thành phần thiếu theo nhóm và trả kết quả từng item. Đọc lại khi response có lỗi từng dòng. |
| POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/benefit-bindings | Contract tương thích cũ. Trả 410 BENEFIT_BINDING_REMOVED. Bỏ nút ghi binding và chuyển sang program-check/program-update. |

Ví dụ body placement theo DTO hiện tại

```json
{
  "expectedRevision": 7,
  "areaId": "11111111-1111-4111-8111-111111111111",
  "terminalId": "22222222-2222-4222-8222-222222222222"
}
```

Xử lý 401/403 theo session và quyền, 404 theo đối tượng, 400 theo trường, 409 theo revision hoặc xung đột nghiệp vụ, và giữ chi tiết cùng traceId đã lọc khi server trả. Với 500, lỗi decode, offline hoặc timeout, giữ draft và chỉ refresh/retry nguồn bị ảnh hưởng. Response lỗi cần hiển thị trạng thái riêng với empty.

## Checklist HANDOFF_FE

- 04-AC01–08 kiểm đề xuất khác vị trí thực, readback, stale/sai quyền, nút xác nhận cũ và đường trả việc.
- 06-AC01–07 kiểm core khi plan lỗi, trạng thái theo nguồn, refresh, blocker, priceRevisionId, chế độ CRM đọc và submit.
- 08-AC01–10 kiểm preparation và runtime UI, context URL, capacity phân biệt đăng ký, lỗi coverage và lịch sử.
- PO-AC01–08 kiểm UI theo role, bỏ xác nhận cabin, flow bổ sung nguồn, draft, note dài, selection và giá.
- SLOT-AC15 kiểm danh sách 14 lượt, remaining và trạng thái đóng, lựa chọn giờ cố định, race và giữ draft.
- Kiểm focus, bàn phím, nhãn lỗi, zoom 200%, responsive, giờ 24h và canh cột số.

Đã đọc source FE qua GitHub tại 6d132decd9328e357bbf12da643441525f8e7d28 cho PackageCoverageWorkspace, CruisePrograms và cruise-context. Các mục UI ở trên là hành vi bàn giao, chờ người thực hiện FE xác nhận theo code hiện hành.


### API mới cho lượt cố định

Prefix là /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots. Vai trò OPERATIONS_MANAGER cần đúng phạm vi hồ sơ chuyến. Hai GET dùng CRUISE_READ. POST và PUT dùng CRUISE_VALIDATE.

| HTTP | Khi gọi | Dữ liệu |
|---|---|---|
| GET /preview | Khi mở màn xem trước | Trả danh sách dự kiến, id có thể null ở lượt chưa sinh. |
| POST tại prefix | Khi duyệt preview | Gửi {"location":"Phòng dịch vụ tầng 4"}. Sinh theo cấu hình hiện hành và trả danh sách ngay sau ghi. Sau timeout, GET trước khi retry. |
| GET tại prefix | Sau generate hoặc đổi trạng thái | Trả các lượt đã tạo thuộc khung. |
| PUT /{slotId}/booking-status | Mở hoặc đóng một lượt | Gửi {"open":true} hoặc {"open":false}. Cần tải lại khi backend báo lịch/nguồn đã thay đổi hoặc điều kiện mở thiếu. |

Mỗi lượt trả id, startsAt, endsAt, timeZoneId, capacity, reserved, remaining, status, available và blocker. Dùng timezone từ response khi hiển thị và giữ ISO timestamps cho API. Generate tạo ở DRAFT. Mở đặt là hành động riêng. Các route mới không dùng expectedRevision trong body. Đặt dịch vụ qua POST /servicepackage/requests dùng serviceScheduleId và contract idempotency sẵn có; recovery qua GET /servicepackage/requests/by-operation-key. Danh sách lịch hiện hữu đọc qua GET /servicepackage/services/{id}/schedules. Áp dụng kiểm quyền và trạng thái gốc của từng route.

Khách và nhân viên vẫn cần kiểm thử từ UI. Điều chỉnh giờ đã đặt, hạn mức chung giữa nhiều khu vực và bằng chứng tranh chỗ cuối vẫn là phần BE cần theo dõi. Hành vi đóng lượt giữ các booking đã có. Chi tiết kỹ thuật theo luồng [lượt cố định](../sequence-diagrams/FIXED-SERVICE-RESERVATION-SLOTS.md).

OPS có thể tạo, sửa và xóa khung vận hành bằng POST /cruise-plans/{cruiseId}/operational-windows và PUT/DELETE cùng prefix thêm /{id}. Yêu cầu CRUISE_VALIDATE, chuyến DRAFT có tàu và điều phối viên, hồ sơ còn chỉnh được và If-Match là revision hiện tại. Đọc lại khung và revision sau ghi. Khung đã có lượt sinh có thể trả OPERATIONAL_WINDOW_HAS_FIXED_SLOTS khi đổi giờ, dịch vụ, cảng hoặc xóa. Quyền tạo khung trong nhiệm vụ chuẩn bị ASM tiếp tục dùng phạm vi hiện có.

### Giá và thao tác staffing

Trong editor offer, ASM có TOUR_PACKAGE_MANAGE tạo revision qua POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/prices và gửi qua POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/prices/{priceId}/submit. OPS có CRUISE_PRICING_APPROVE duyệt hoặc trả qua cùng prefix với /approve hoặc /return. CRM giữ đúng priceRevisionId đã chọn khi nguồn hợp lệ. Nếu revision mất điều kiện sau refresh, hiện cảnh báo để người dùng chọn lại. Các bước giá độc lập với trạng thái chuyến APPROVED, READY và OPEN_FOR_SALE.

Staffing dùng POST /cruises/staffing-requests/{requestId}/{action} với expectedRevision và comment nếu bắt buộc. SHIP_CHECKED từ V2 chuyển SENT_TO_HR, HR_SUBMITTED chuyển hồ sơ sang CRM. Khi server trả 409, refetch request và points/options trước khi cho phép gửi lại. Với người dùng Ship khác tàu, trạng thái scope có hiệu lực là 403 kể cả gọi trực tiếp.

Ví dụ hình dạng dữ liệu một lượt vừa sinh, dùng ID giả minh họa contract

```json
{
  "id": "33333333-3333-4333-8333-333333333333",
  "startsAt": "2030-02-01T01:00:00Z",
  "endsAt": "2030-02-01T02:00:00Z",
  "timeZoneId": "Asia/Ho_Chi_Minh",
  "capacity": 3,
  "reserved": 0,
  "remaining": 3,
  "status": "DRAFT",
  "available": false,
  "blocker": "DRAFT"
}
```

## Consumer WebAdmin đã đối chiếu

| File | Điểm tích hợp |
|---|---|
| PreparationReviewSummary.tsx | Có query coverage theo user, cruise và refreshKey. Giữ core facts riêng với loading/error của coverage, và refresh theo nguồn khi trở lại. |
| PlanPackageSelection.tsx | Workspace intent có draft và khóa mutation khi query đang tải, refresh hoặc lỗi. Giữ hành vi này. Đọc offer và priceRevisionId từ nguồn lựa chọn giá riêng. |
| api/plan-packages.ts | packageCoverage đọc /cruise-plans/{id}/package-coverage. Decoder kỳ vọng summary, requiredItems và optionalItems. List rỗng thành công và lỗi cần thành hai trạng thái riêng. Coverage chính dựa vào offer đã áp dụng. |
| PackageCoverageWorkspace.tsx | Hiển thị PLANNED, MISSING, INVALID và lỗi API. Giữ lỗi từng nguồn và phân biệt package intent với offer coverage. |
| CruisePrograms.tsx, ActivityDetailPage.tsx, cruise-context.ts | Giữ entry từ chương trình, back an toàn trong cùng cruise và refresh activity/availability riêng. Với DRAFT, dùng capability thật để quyết định operation panel. |


### Đổi lượt đã đặt

Với yêu cầu đang chờ, chưa phân công và chưa ghi thanh toán POS, người sở hữu có SERVICE_REQUEST_CREATE gửi POST /servicepackage/requests/{id}/reschedule. Body gồm expectedScheduleId, scheduleId, quantity và idempotencyKey. Lấy expectedScheduleId theo dữ liệu vừa tải và khóa nút gửi khi đang chờ kết quả. Thành công trả requestId, scheduleId và quantity. Retry cùng key và payload trả lại kết quả ban đầu. Khi schedule đã thay đổi hoặc lượt đích hết chỗ, tải lại yêu cầu và danh sách lượt, giữ lựa chọn để người dùng chọn lại. Chỉ dùng key mới khi tạo ý định thay đổi mới.

Nếu OPS gặp FIXED_SLOT_SHARED_CAPACITY, giữ draft và hiển thị khung giờ đang xung đột. Backend bảo vệ chồng giờ của dịch vụ khác ở phạm vi chuyến khi lịch kia đang mở hoặc còn người giữ chỗ. Khi cần phục vụ song song phải có mô hình xác nhận nguồn lực phù hợp.

Inbox đề xuất của Ship Manager trả thêm canAssign, assignmentBlocker, assignmentRequestId và recipientId. Trước bàn giao, đề xuất vẫn hiển thị. Khi ASM_COMPLETION_REQUIRED, Ship đọc và chờ ASM. Khi STAFFING_REQUEST_REQUIRED, không tự tạo hồ sơ từ thao tác mở trang. Client chỉ mở editor khi canAssign=true và có assignmentRequestId.

### Công suất nguồn lực dùng chung

OPS dùng PUT /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots/{slotId}/booking-status. Khi mở lần đầu với công suất chung đã xác minh, có thể gửi {"open":true,"poolCapacity":5,"slotCapacity":2}. poolCapacity cố định theo chuyến sau khi xác lập. slotCapacity tùy chọn, không vượt catalog và không thể đổi khi lượt có lịch sử đặt. Đọc poolCapacity và poolAllocated từ API đọc lượt. Lượt đang mở chiếm phần đã cấp, lượt đóng còn yêu cầu giữ chỗ chiếm phần đang giữ. Khi FIXED_SLOT_SHARED_CAPACITY, giữ dữ liệu form và hiển thị xung đột thay vì gửi lại tự động.
