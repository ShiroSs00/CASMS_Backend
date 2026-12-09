# Bàn giao Backend cho Frontend

## ASM chuẩn bị chương trình

Mở công việc theo chuyến và đọc tàu, ngày, revision và nhóm công việc trước khi mở editor. Chọn hoạt động, tour, dịch vụ và phiên bản gói. Nhóm thành phần thiếu theo định danh danh mục và hiển thị toàn bộ gói liên quan. Với hoạt động/tour nhập lịch, địa điểm và sức chứa của occurrence. Với dịch vụ, nhập nhu cầu và gửi đề xuất boong tùy chọn. Giữ note tiếng Việt nhiều dòng, selection qua trang và tìm kiếm, bản nháp qua đổi tab và retry. Tách đề xuất batch 1–50 khỏi program update 1–200. Hiện lỗi từng dòng và đọc lại những dòng đã lưu khi API trả thành công một phần.

Xem chi tiết hoặc sửa cấu hình theo quyền. Trong preparation, ẩn thao tác mở đăng ký, ghi danh hộ, điểm danh và điều hành thời tiết. Khi quay lại, giữ cùng cruise, work, asmTab và selection. Chỉ nhận URL nội bộ cùng cruise và tham số allowlist. Trong phần package, hiển thị phiên bản, hạng cabin, mức bao gồm, giới hạn, thời gian và điều kiện. Bỏ thao tác xác nhận cabin. Quy trình mục tiêu đối chiếu thành phần theo nguồn và bổ sung mục thiếu. Dừng gọi ghi binding và dùng đối chiếu theo phiên bản gói.

Khi bàn giao, lấy revision mới nhất, hiển thị blocker theo nhóm, tên đối tượng và owner. HR phân công, Ship bố trí vị trí, CRM rà soát, OPS đã được chỉ định cấu hình lượt đặt và duyệt. Khi bị trả lại, đọc lại trạng thái và revision trước khi mở sửa.

## HR phân công

Với yêu cầu mới, đọc `hrBeforeShip=true` và trạng thái `SENT_TO_HR` từ inbox. Mở chi tiết để xem nhu cầu dịch vụ do ASM bàn giao. Gọi GET /cruise/{cruiseId}/staff/options để tải ứng viên. Gọi POST /cruise/{cruiseId}/staff với `userId` và `roleInCruise` để gán một `CAPTAIN`, một `SHIP_MANAGER` và một `OPERATIONS_MANAGER`. Ứng viên thuyền trưởng được xác định từ hồ sơ nhân viên có chức vụ Thuyền trưởng đã được xác thực trong danh mục. Giữ các vai trò tài khoản hiện có.

Bố trí nhân viên cho từng dịch vụ bằng PUT /cruises/staffing-requests/{requestId}/service-assignments/{serviceId}/{userId} với `assigned` và `expectedRevision`. Hiển thị nhu cầu còn thiếu và lý do từ chối khi trùng lịch hoặc phân công. Khi đủ, gửi `HR_SUBMITTED` để tới `PENDING_SHIP_REVIEW`. Khi nhận lại từ CRM hoặc Ship, đọc lại roster và các phân công đã giữ.

## Ship Manager bố trí trên tàu

Quản lý tàu được HR chọn mở inbox và review-details. Chọn area và POS thật từ dữ liệu tàu. Đề xuất boong của ASM dùng làm tham khảo. Lưu rồi đọc lại actualPlacement và revision. Khi hoàn tất, gửi `SHIP_CHECKED` để chuyển `SHIP_REVIEWED` cho CRM. Khi cần bổ sung, dùng `SHIP_RETURN_HR` hoặc `SHIP_RETURN_ASM` với lý do. Chỉ hiện hành động theo trạng thái và tài khoản được giao.

Khi `hrBeforeShip=false`, giữ flow cũ của hồ sơ đang xử lý. Trong V2 cũ, Ship kiểm tra trước HR và HR gửi CRM sau `HR_SUBMITTED`.

## CRM rà soát

Tải core facts độc lập. Khi plan lỗi, giữ tên tàu và ngày từ core. Phân biệt loading, ready, empty, denied, error và stale. Chỉ hiện chưa gán tàu khi core trả shipId null. Một blocker cần có tên đối tượng, lý do, owner và việc hợp quyền. CRM đọc chương trình và gói vé, giữ priceRevisionId đã chọn. Hiển thị giá READY và giá đã duyệt theo các ID trong dữ liệu gói. Khi quay lại, refresh theo chuyến và nguồn, giữ draft/selection/scroll và loại phản hồi muộn của context cũ. Khi nguồn stale hoặc lỗi, khóa submit phụ thuộc nguồn đó và retry riêng.

Khi `SHIP_REVIEWED`, CRM mở GET /cruise-plans/{cruiseId}, đọc blockers, revision, fingerprint và các hành động được phép. Khi đủ điều kiện, nộp bằng POST /cruise-plans/{cruiseId}/submit. Khi cần sửa nhân sự hoặc bố trí, dùng action staffing `CRM_RETURN_HR` hoặc `CRM_RETURN_SHIP` kèm lý do.

## Phạm vi xem hồ sơ theo vai trò

**CRM được giao chuyến.** Dùng GET /cruises/{cruiseId}/staffing-requests để hiển thị tiến độ theo bộ phận. Mỗi phần tử `departmentProgress` có `department`, `status` (WAITING, IN_PROGRESS hoặc COMPLETED), `incompleteCount` và `blockers`. Chỉ hiển thị lỗi thực tế ở bộ phận đang xử lý. GET /cruises/staffing-requests/{requestId} trả trạng thái, revision và tổng số định biên theo dịch vụ. Bỏ nút “Xem điều phối tàu & nhân sự” và “Xem nhân sự chuyến”. Khi nhận 403 từ API chi tiết, quay về trang tổng quan. Các nút nộp hồ sơ và trả bổ sung vẫn dựa vào trạng thái và quyền hiện hành.

**OPS được phân công.** Mở chi tiết khi hồ sơ đến bước xét duyệt. Dùng GET /cruises/staffing-requests/{requestId}/review-details để xem vị trí, nhân sự, hoạt động, POS và kết quả kiểm tra. Dùng GET /cruise/{cruiseId}/staff và /staff/work-plan cho danh sách và ca làm. GET /cruise/{cruiseId}/service-locations đối chiếu dịch vụ với khu vực/boong. Các màn hình này chỉ đọc trong vai trò xét duyệt. Tải GET /cruise-plans và GET /cruise-plans/{cruiseId} bằng phiên OPS để lấy hồ sơ trong phạm vi. OPS duyệt hoặc trả hồ sơ kèm lý do ở cấp chuyến.

## OPS, nhân viên và khách

OPS được HR chỉ định mở hồ sơ đã nộp, đối chiếu revision và fingerprint. Gửi POST /cruise-plans/{cruiseId}/approve hoặc /request-revision kèm `expectedRevision`, `fingerprint` và lý do nếu trả hồ sơ. Tải lại hồ sơ sau quyết định.

OPS mở chuyến và cấu hình khung vận hành theo dịch vụ, ngày, timezone, nguồn lực và quyền. Dịch vụ đặt trước cần thời lượng và công suất. Xem preview, kiểm số lượt và số chỗ, rồi sinh lượt và đọc lại. Ví dụ 08:00–22:00, 60 phút và 3 chỗ tạo 14 lượt, tối đa 42 chỗ. Khi quản lý lịch có booking, giữ giờ và booking đã chốt và hiển thị tác động của đóng lượt trước thao tác.

Khách chọn ngày và scheduleId từ danh sách server, đọc thời lượng, thời điểm, số còn, giá và quyền lợi. Ẩn ô nhập giờ tự do. Khi hết chỗ hoặc fetch lỗi, giữ lựa chọn chưa gửi và tải lại lượt phù hợp. Với timeout mutation, kiểm tra kết quả lần gửi trước trước khi retry. Nhân viên chỉ mở danh sách và hoàn thành yêu cầu trong phạm vi được giao.

## Hợp đồng API đã rà soát

Các đường dẫn dưới đây tương đối với context /api. Đọc status và quyền từ response thực tế. Các server guard vẫn áp dụng cho mọi thao tác trực tiếp.

| HTTP và route | Mục đích và sử dụng |
|---|---|
| GET /cruise-work/inbox | Danh sách công việc theo quyền. Reload sau khi nhận, nộp hoặc bị trả việc. |
| GET /cruise-work/{cruiseId}/program-context | Đọc dữ liệu công việc chương trình. Giữ riêng trạng thái tải/lỗi của endpoint. |
| GET /cruises/{cruiseId}/staffing-requests | Đọc yêu cầu staffing theo chuyến. Dùng revision từ request hiện hành. |
| GET /cruises/staffing-requests/{requestId}/review-details | Ship xem phương án trong bước bố trí. OPS được giao xem chi tiết khi xét duyệt. CRM dùng API tổng quan. |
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

### Phiên bản giá gói vé

1. **ASM** đổi nút “Tạo giá nháp” thành “Tạo phiên bản giá”. Gọi `POST /api/cruise/{cruiseId}/cruise-package-offers/{offerId}/prices` với `{"expectedOfferRevision": 4, "amount": 5000000}`. Server lấy tiền tệ của chuyến và đơn vị `PERSON`. Khi response 200, đọc `data.currentPreparationPriceRevisionId` rồi tìm ID tương ứng trong `data.prices`. Hiển thị `amount`, `currencyCode`, `priceUnit` và trạng thái `READY`. API trả số tiền dưới dạng chuỗi thập phân, ví dụ `{"amount":"5000000","currencyCode":"VND","priceUnit":"PERSON","status":"READY"}`.
2. **ASM** dùng `GET /api/cruise/{cruiseId}/cruise-package-offers` để làm mới lịch sử. Đối chiếu `offerCommercialRevision` với `offer.commercialRevision`, và `templateVersionId` với phiên bản hiện tại. Một giá đã được thay thế có thể vẫn ở trạng thái READY trong lịch sử. Dùng ID hiện hành từ server để phân biệt. Nếu gặp revision cũ, tải lại gói trước khi gửi lại.
3. **HR và Ship Manager** xử lý việc được giao trong luồng phân công hiện hành. Màn hình của họ không có bước duyệt giá.
4. **CRM** lấy `eligiblePriceRevisionId` từ `GET /api/cruise-plans/{cruiseId}/cruise-packages`, làm mới lựa chọn khi ASM lưu giá mới, rồi nộp toàn bộ hồ sơ qua `POST /api/cruise-plans/{cruiseId}/submit`. Hiển thị `FARE_PRICE_REQUIRED` khi thiếu giá hợp lệ.
5. **OPS** duyệt hồ sơ qua `POST /api/cruise-plans/{cruiseId}/approve`. Tải lại gói để đọc `currentApprovedPriceRevisionId`. Thao tác mở bán là bước riêng, theo trạng thái hồ sơ và quyền hiện hành.

Bỏ nút gửi duyệt, duyệt và trả giá riêng. Các route cũ `/prices/{priceId}/submit`, `/approve` và `/return` trả HTTP 410 với mã `FARE_PRICE_REVIEW_REMOVED` khi request hợp lệ và có quyền. Thông tin booking và giá trong snapshot cũ giữ theo phiên bản đã chốt.


Staffing dùng POST /cruises/staffing-requests/{requestId}/{action} với expectedRevision và comment nếu bắt buộc. Dùng hrBeforeShip để chọn thứ tự bước. Với yêu cầu mới, CRM nộp hồ sơ sau SHIP_REVIEWED để giao cho OPS đã được HR chọn. Khi server trả 409, refetch request và points/options trước khi cho phép gửi lại. Ship Manager hoặc OPS ngoài phân công nhận 403 khi gọi trực tiếp API xử lý yêu cầu mới.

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

Nếu OPS gặp FIXED_SLOT_SHARED_CAPACITY, giữ draft và hiển thị xung đột bố trí theo area hoặc POS hiện hành. Hai dịch vụ ở hai vị trí độc lập có thể mở cùng giờ.

Inbox đề xuất của Ship Manager trả thêm canAssign, assignmentBlocker, assignmentRequestId và recipientId. Trước bàn giao, đề xuất vẫn hiển thị. Khi ASM_COMPLETION_REQUIRED, Ship đọc và chờ ASM. Khi STAFFING_REQUEST_REQUIRED, không tự tạo hồ sơ từ thao tác mở trang. Client chỉ mở editor khi canAssign=true và có assignmentRequestId.

### Công suất theo dịch vụ và lượt

OPS mở lượt với PUT /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots/{slotId}/booking-status và body {"open":true}. Công suất lấy từ danh mục theo từng dịch vụ. Khi phương án bố trí cần ít chỗ hơn, OPS có thể gửi slotCapacity tùy chọn. Lượt có lịch sử đặt giữ công suất hiện tại. Chỉ chặn chồng giờ giữa hai dịch vụ khi placement hiện hành xác nhận dùng chung area hoặc POS. UI dùng capacity, reserved và remaining của từng lượt.

### Tái sinh lượt khi danh mục thay đổi

Gửi POST tại prefix reservation-slots với {"location":"Phòng dịch vụ","regenerate":true}. Thao tác này dùng thời lượng và công suất danh mục hiện hành. Chỉ lượt tương lai lệch cấu hình và chưa có bất kỳ lịch sử đặt nào mới được thay. Lượt thay thế ở DRAFT. Lượt có lịch sử đặt, đã qua hoặc đã hủy giữ nguyên. Lượt mới giao với giờ phải giữ sẽ được bỏ qua. Nếu giao với khung khác, server trả FIXED_SLOT_OVERLAP và rollback mọi thay đổi.

Sau khi sinh lại, đọc danh sách theo ID server và refresh lịch đang hiển thị. Không suy số lượt từ duration nếu có giờ đã có khách. Việc thay giờ, dịch vụ hoặc cảng của khung đã có lịch sinh vẫn gặp OPERATIONAL_WINDOW_HAS_FIXED_SLOTS.

## Nhân viên và import Excel

HR hoặc Admin mở form nhân viên, đọc GET /employees/assignable-roles để biết quyền được cấp và GET /employees/profile-options để lấy bộ role, department, position hợp lệ. Chọn role trước rồi lọc phòng ban và chức vụ theo bộ trả về. Giữ nguyên giá trị lịch sử nếu người dùng chưa sửa mục này. Khi đổi, chọn cặp hợp lệ cho role tài khoản. Chức vụ Thuyền trưởng là điều kiện cho vai trò chuyến CAPTAIN theo quyết định PO. Đây là hai trường nghiệp vụ khác nhau.

Tải template mới từ GET /employees/imports/template và giữ cột employeeCode ở Text để bảo toàn số 0 đầu. Luồng dùng cùng upload/preview và confirm hiện tại. Hiện đúng số dòng Excel và lỗi từng dòng. Preview chưa tạo nhân viên. Confirm kiểm lại quyền, mã, email và danh mục. Khi timeout, đọc kết quả batch hiện hành trước khi gửi lại. Không phát sinh quyền mới từ văn bản trong Excel.

Màn hình phục vụ lấy roster theo chuyến và lượt. GET /servicepackage/cruises/{cruiseId}/schedules/{scheduleId}/requests trả danh sách phân trang theo quyền. Nút no-show gọi POST cùng prefix thêm /{requestId}/no-show, áp dụng phase và scope từ Backend. Refresh roster và chi tiết yêu cầu sau thao tác.

### Hợp đồng tải và xác nhận Excel

Các route import dưới context /api yêu cầu HR hoặc Admin có USER_CREATE. GET /employees/imports/template tải XLSX. POST /employees/imports nhận multipart file tối đa 2 MiB và trả HTTP 201 với batch preview. GET /employees/imports/{batchId} đọc lại batch. POST /employees/imports/{batchId}/confirm không có body. GET /employees/imports/{batchId}/result tải XLSX kết quả.

Batch chứa batchId, status và rows. Mỗi row có rowNumber, employeeCode, result, error và employeeId. Hiển thị từng dòng theo PENDING, INVALID, CREATED hoặc FAILED. File sai hoặc thiếu trả EMPLOYEE_XLSX_INVALID. Khi confirm mất kết nối, đọc batch trước để phân biệt PREVIEW và CONFIRMED. Quyền đọc/xác nhận batch còn phụ thuộc chủ batch theo contract hiện hành.


## Danh mục thuế và phí cảng

OPS mở hai tab danh mục. Các route dưới context /api yêu cầu OPERATIONS_MANAGER. GET yêu cầu PORT_READ. POST và PUT yêu cầu PORT_UPDATE. POST trả 201, PUT trả 200. Đọc response `data` dưới dạng danh sách hoặc đối tượng `{id,data,updatedAt}`. Trạng thái hiệu lực phụ thuộc `active` và ngày. `effectiveTo` là ngày đầu tiên ngừng hiệu lực.

| Tab | API | Bộ lọc GET |
| --- | --- | --- |
| Thuế | GET, POST /tax-rates và PUT /tax-rates/{id} | countryCode, taxCode, effectiveOn, active |
| Phí cảng | GET, POST /port-passenger-fees và PUT /port-passenger-fees/{id} | keyword, portId, countryCode, trafficScope, passengerScope, chargeEvent, effectiveOn, active |

Body thuế gồm taxCode, countryCode, nameVi, nameEn, rate, effectiveFrom, effectiveTo, active, sourceRef, sourceUrl và applicabilityNote. Rate là phần số, ví dụ 0.10 cho 10%. Body phí thay taxCode/countryCode/rate bằng portId, feeCode, trafficScope, passengerScope, chargeEvent, amount, currencyCode, vatIncluded và sourceKind. Hiển thị sourceKind theo nhãn PUBLISHED (công bố), CONTRACT (hợp đồng) hoặc INTERNAL_POLICY (quy ước nội bộ CASMS). Chỉ yêu cầu URL công bố cho nguồn PUBLISHED. Dùng DOMESTIC/INTERNATIONAL, CRUISE_PASSENGER/LOCAL_TOURIST_PASSAGE và ARRIVAL/DEPARTURE. Để ngừng sử dụng, gửi PUT với các trường hiện hành và active=false. Khi nhận 409 do thời gian chồng lấn, tải lại danh mục và kiểm khoảng hiệu lực.

CRM bỏ thao tác yêu cầu thiết lập và form nhập thuế, phí theo chuyến. Dùng GET /cruise-plans/{cruiseId}/commercial-terms/sale. Hiển thị READY, MISSING hoặc APPROVED. Trong `catalog`, đọc `tax`, `fees`, `totalFeePerPassenger`, `currency` và `blockers`. Mỗi dòng phí có mã cảng, sự kiện, ngày hiệu lực và tariff với nguồn, ngày cập nhật và vatIncluded. Hồ sơ lịch sử có thể trả `catalog=null` cùng điều khoản đã lưu.

Khi thiếu dữ liệu, hiển thị cảng và lượt trong blocker. Mỗi cảng có bốn cấu hình phí khách cruise theo mặc định. Tổng phí null biểu thị thuế hoặc tiền tệ chưa đủ điều kiện tính. Mức nội bộ hiển thị số tiền trước thuế, tiền thuế áp dụng và tổng phải trả theo từng lượt. Mức nội bộ phải được ghi rõ là quy ước CASMS. Các công việc chuẩn bị vẫn tiếp tục. CRM nộp và OPS duyệt ở cấp hồ sơ. Khi nguồn đổi sau khi nộp, mở lại hồ sơ để cập nhật bằng chứng. Route thiết lập cũ trả 410 SALE_TERMS_SETUP_RETIRED với caller đủ quyền.


Ví dụ body cập nhật mức nội bộ có hiệu lực mới cho lượt rời.

```json
{
  "portId": "b1000000-0000-0000-0000-000000000007",
  "feeCode": "VNHLG-DOM-OUT",
  "nameVi": "Phí hành khách nội bộ - lượt rời",
  "nameEn": "Internal passenger charge - departure",
  "trafficScope": "DOMESTIC",
  "passengerScope": "CRUISE_PASSENGER",
  "chargeEvent": "DEPARTURE",
  "amount": 40000,
  "currencyCode": "VND",
  "vatIncluded": false,
  "effectiveFrom": "2027-01-01",
  "effectiveTo": null,
  "active": true,
  "sourceKind": "INTERNAL_POLICY",
  "sourceRef": "CASMS-PORT-FEE-POLICY-V1",
  "sourceUrl": null,
  "applicabilityNote": "Mức quy ước CASMS. Chưa gồm thuế áp dụng."
}
```

Khi PUT thay nguồn hoặc số tiền, dùng ngày hiệu lực mới và lưu lại ID trong response. Đối tượng mới có thể có ID khác ID trên URL. Trên màn hình chuyến, mỗi phần tử `catalog.fees` có `feeTaxAmount` và `payableAmount`. `catalog.internalFeeTax` ghi nguồn thuế áp cho phí nội bộ. Số tiền `totalFeePerPassenger` đã gồm phần thuế của phí.


Tìm kiếm với `GET /api/port-passenger-fees?keyword=Ha%20Long`. Server so khớp chuỗi theo tên cảng, mã cảng, mã hoặc tên quốc gia. Bỏ lọc `effectiveOn` và `active` nếu cần xem lịch sử. Dùng `data[].data.portId` nhóm biểu phí theo cảng. Đọc mã và tên cảng từ danh mục cảng hiện hành.

Hồ sơ vé du lịch nội địa Việt Nam theo mô hình giá chưa VAT dùng chính sách `VAT_CRUISE_FARE_EXCLUSIVE`. Hiển thị thuế suất từ `catalog.tax.data.rate` cùng căn cứ và ngày hiệu lực. Khi cả hành trình bán và biểu phí dùng VND, FE gửi số tiền VND bình thường và không yêu cầu nhập tỷ giá. Mã `PORT_FEE_CURRENCY_UNSUPPORTED` báo lệch tiền tệ biểu phí, còn `TAX_CATALOG_POLICY_MISSING` báo chưa có chính sách thuế phù hợp cho phạm vi sản phẩm. Hồ sơ cần rà lại khi nhận `READINESS_FINGERPRINT_STALE` hoặc `PLAN_SNAPSHOT_STALE`. Booking lịch sử tiếp tục đọc tổng tiền đã lưu.

### Màn hình OPS xét duyệt chuyến

OPS được phân công mở hồ sơ đã nhận rồi đọc GET /api/cruise-plans/{cruiseId}/commercial-terms/sale. Hiển thị phạm vi từ catalog.trafficScope và thuế giá vé từ catalog.tax. Trong bảng lượt cảng, dùng stopId nếu có, portCode, portName, event và effectiveOn để phân biệt các lượt ghé cùng cảng. Hiển thị tariff.data.amount, tariff.data.sourceKind, feeTaxAmount và payableAmount. Dùng catalog.totalFeePerPassenger cho tổng phí mỗi khách. Khi hồ sơ đã duyệt, API trả kết quả đã chốt trên hồ sơ đó.

Nút duyệt hồ sơ gọi POST /api/cruise-plans/{cruiseId}/approve bằng revision và fingerprint trên hồ sơ đang hiển thị. Tải lại chi tiết khi nhận 409 do hồ sơ đổi. Các API danh mục chịu quyền PORT_READ hoặc PORT_UPDATE riêng. Nguồn PUBLISHED thiếu URL trả 422 PORT_FEE_PUBLISHED_SOURCE_REQUIRED. API thiết lập cũ trả 410 cho người có quyền gọi route.

## Giả định và dự báo kinh tế chuyến

Dùng GET /api/cruises/{cruiseId}/preparation/economics-assumption để đọc revision và giả định hiện hành. Revision 0 nghĩa là chuyến chưa có giả định. Quyền đọc theo màn hình ngân sách.

Cruise Manager phụ trách gửi PUT trên cùng route khi hồ sơ còn chỉnh sửa được. Ví dụ request {"expectedRevision":0,"minimumOperationalPassengers":20,"forecastNetFareVnd":1200000,"forecastAncillaryNetVnd":0,"assumptionNote":"Dự báo từ phương án bán hiện tại"}. Số tiền là VND thuần trên một khách. Có thể để null nếu chưa có căn cứ. Mỗi lần lưu tăng revision và lưu audit trước/sau. Với 409 STALE_REVISION, tải lại dữ liệu trước khi lưu tiếp.

Đọc lại GET /api/cruises/{cruiseId}/preparation/economics-forecast. Hiển thị minimumOperationalPassengers riêng với breakEvenPassengers. Khi INCOMPLETE, giữ các số chưa tính ở trạng thái thiếu dữ liệu. Khi NO_FINITE_BREAK_EVEN, hiển thị đóng góp trên khách không dương. Sau khi lưu dòng chi phí, tải lại dự báo.


### Dòng chi phí của Cruise Manager

GET /api/cruises/{cruiseId}/preparation/cost-lines trả revision mới nhất của mỗi dòng theo phạm vi đọc ngân sách. Cruise Manager phụ trách lưu bằng PUT trên cùng route khi hồ sơ còn chỉnh sửa được.

Ví dụ tạo dòng mới với {"expectedRevision":0,"category":"SHIP","description":"Chi phí thuê tàu","unit":"TRIP","basis":"FIXED","quantity":1,"unitCost":10000000,"estimateBasis":"Dự toán thuê tàu"}. Backend trả data.lineKey, revision, status và estimatedVnd. Với chi phí biến đổi, gửi quantity là số đơn vị dự kiến cho toàn chuyến ở quy mô dự báo. Khi chỉnh sửa, gửi lineKey, expectedRevision và changeReason. Tải lại khi nhận 409 STALE_REVISION. Dòng trước được giữ với trạng thái SUPERSEDED. Chỉ tính phiên bản mới nhất trong dự báo.

## V3 phần 1 · Phân loại nhà cung cấp

Trang OPS dùng GET /api/suppliers/classifications để xem nhà cung cấp bên ngoài. Có thể lọc theo capability và engagementType. Response data là danh sách supplierId, supplierName, status, verificationStatus, engagementType và capabilities. Loại cung ứng có thể null với dữ liệu cũ. Phân loại chưa đủ điều kiện để chọn nhà cung cấp vào chuyến.

OPS có SUPPLIER_UPDATE lưu với PUT /api/suppliers/{id}/classification và body {"engagementType":"LONG_TERM","capabilities":["ONBOARD_SERVICE","HOUSEKEEPING_CREW"]}. Danh sách capability gửi lên là tập đầy đủ mới. Đọc lại từ response 200. Mã enum không hợp lệ trả 400. Nguồn nội bộ hoặc trạng thái chưa phân loại trong body trả 422 SUPPLIER_CAPABILITY_INVALID. Thiếu quyền ghi trả 403. ID không thuộc danh mục nhà cung cấp bên ngoài trả 404.

Các API hồ sơ Supplier hiện có vẫn dùng cho thông tin danh tính. Hợp đồng, offering, station và workflow lựa chọn vào chuyến sẽ bàn giao theo phần riêng.

## V3 phần 2 · Hợp đồng nháp và phạm vi cung ứng

OPS có SUPPLIER_READ dùng GET /api/suppliers/{id}/contracts và GET /api/suppliers/{id}/contracts/{contractId}/offerings. Response data là danh sách. Loại cung ứng lấy từ engagementType của hợp đồng đang xem. Hợp đồng và offering cũ có thể thiếu engagementType hoặc costComponent.

OPS có SUPPLIER_UPDATE tạo hợp đồng bằng POST trên route hợp đồng. Ví dụ {"code":"HD-BP-01","engagementType":"LONG_TERM","validFrom":"2027-01-01","validTo":"2027-12-31","terms":"Phạm vi theo hồ sơ thương lượng"}. Trả 201 với contractId, code, version, status, engagementType và các trường ngày, điều khoản. Status luôn DRAFT khi tạo.

POST trên route offerings để thêm đối tượng vào hợp đồng nháp. Chọn đúng một trong serviceId, activityId, excursionId hoặc workforcePosition. Gửi code, unit, unitCost, currency và costComponent. Có thể gửi maxQuantity, shipId, areaId và terms. Khu vực phải thuộc tàu đã chọn. costComponent nhận ALL_IN hoặc DIRECT_NON_LABOR. Ví dụ {"code":"BP-01","workforcePosition":"HOUSEKEEPER","unit":"DAY","unitCost":900000,"currency":"VND","costComponent":"ALL_IN"}. Trả 201 với offeringId và các thông tin đã lưu.

Lỗi 403 khi thiếu quyền, 404 khi sai nhà cung cấp hoặc hợp đồng, 409 khi mã trùng hoặc hợp đồng không còn nháp, 422 khi ngày hoặc phạm vi cung ứng không hợp lệ. Việc lưu nháp không xác nhận đối tác, không kích hoạt hợp đồng và chưa mở quyền chọn hợp đồng cho chuyến.

### V3 phần 3 · Kích hoạt và gia hạn hợp đồng

OPS có SUPPLIER_UPDATE gọi POST /api/suppliers/{id}/contracts/{contractId}/activate với {"signedOn":"2026-12-04","documentRef":"HD-2026-001"}. Trả 200 với hợp đồng ACTIVE và thông tin chứng từ. Dùng chứng từ đã ký thực tế. Chỉ kích hoạt bản nháp có offering phù hợp và nhà cung cấp ACTIVE, VERIFIED. Dùng validFrom và validTo để hiển thị hiệu lực thực tế của hợp đồng đã kích hoạt.

OPS gọi POST /api/suppliers/{id}/contracts/{contractId}/renew với engagementType, validFrom, validTo và terms. Ngày bắt đầu phải sau ngày cuối phiên bản trước. Trả 201, bản mới là DRAFT, version tăng một và previousContractId trỏ về hợp đồng cũ. Sau khi tạo phiên bản mới, nhập offering theo điều khoản gia hạn.

Hiển thị 409 SUPPLIER_CONTRACT_PERIOD_OVERLAP khi khoảng hiệu lực trùng, 409 SUPPLIER_CONTRACT_RENEWAL_INVALID khi chọn sai phiên bản, 422 SUPPLIER_CONTRACT_NOT_READY khi thiếu điều kiện và 422 SUPPLIER_CONTRACT_DATES_INVALID khi ngày không hợp lệ. Tải lại danh sách hợp đồng sau mỗi thao tác. API chọn nguồn cung vào chuyến chưa thuộc phần này.

### V3 phần 4 · Station cho dịch vụ dài hạn

OPS mở offering dịch vụ thuộc hợp đồng LONG_TERM. Đọc GET /api/suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations với SUPPLIER_READ. Mỗi station trả stationId, shipId, areaId, terminalId, revision và placementReady. Nếu POS đã chuyển khu vực, bị tắt hoặc mất liên kết, hiển thị station cần kiểm tra lại.

OPS có SUPPLIER_UPDATE lưu tại PUT cùng prefix thêm /{shipId}. Body gồm areaId, terminalId và expectedRevision. Gửi 0 cho station đầu tiên của offering trên tàu đó, sau đó dùng revision vừa đọc. Khu vực phải là cơ sở dịch vụ thuộc mô hình READY cùng tàu. Chọn máy POS đang hoạt động tại đúng khu vực và có SERVICE_READ. Thao tác chỉ lưu cấu hình station cho offering. Việc di chuyển thiết bị vẫn theo luồng POS hiện hành.

Khi nhận 409 STALE_REVISION, tải lại station. SUPPLIER_STATION_OFFERING_INVALID báo loại offering, tàu hoặc khu vực ngoài phạm vi hợp đồng. SUPPLIER_STATION_PLACEMENT_INVALID báo vị trí hoặc POS không phù hợp. SUPPLIER_CONTRACT_NOT_READY báo hợp đồng hoặc nhà cung cấp chưa đủ điều kiện. Các lỗi nghiệp vụ này trả HTTP 422. Việc dùng station khi chọn nguồn cung vào chuyến chưa thuộc phần này.

### V3 phần 5 · Danh mục roster bên ngoài

OPS có SUPPLIER_READ đọc GET /api/suppliers/{id}/workforce, có thể lọc status. Response data là danh sách memberId, memberCode, fullName, positionCode, credentialReference, credentialValidUntil, status và revision. Chỉ hiển thị dữ liệu cá nhân trong trang OPS có quyền.

OPS có SUPPLIER_UPDATE tạo qua POST cùng route. Ví dụ {"memberCode":"CREW-01","fullName":"Tên theo hồ sơ","positionCode":"HOUSEKEEPER","status":"PENDING","expectedRevision":0}. Trả 201 với memberId và revision 1. Nhà cung cấp cần có năng lực CREW_SUPPLY hoặc HOUSEKEEPING_CREW.

Cập nhật bằng PUT /api/suppliers/{id}/workforce/{memberId}. Gửi đủ các trường, giữ memberCode và dùng revision từ response trước. Dùng INACTIVE để ngừng sử dụng. Nếu có tham chiếu chứng chỉ, gửi kèm ngày hết hạn. CAPTAIN cần tham chiếu còn hạn khi chuyển sang ACTIVE. ACTIVE xác định trạng thái danh mục. Kiểm chứng thực tế và đủ điều kiện theo chuyến thực hiện riêng.

Khi nhận 409 STALE_REVISION, tải lại thành viên. SUPPLIER_MEMBER_CODE_EXISTS báo mã trùng. SUPPLIER_MEMBER_CREDENTIAL_INVALID hoặc SUPPLIER_WORKFORCE_CAPABILITY_REQUIRED trả 422. Roster không tạo tài khoản CASMS. Chọn nhân sự theo hợp đồng, kiểm trùng lịch và phân công chuyến chưa thuộc phần này.

### V3 phần 6 · Chọn nguồn cung cho lịch dịch vụ trên tàu

ASM được giao và đang xử lý chuyến dùng POST /api/cruise-plans/{cruiseId}/service-supply/{scheduleId} với {"offeringId":"UUID","quantity":2}. Chọn lịch dịch vụ hiện có trên tàu. Lượt đặt tự sinh và lịch tại điểm dừng nằm ngoài route này. Dùng GET trên route có scheduleId thêm /options để xem lựa chọn, gồm supplierName, code, giá vốn, stationId và selectable. API ghi kiểm lại điều kiện hiện hành.

API trả 201 với assignmentId, serviceScheduleId, supplierId, offeringId, stationId, quantity, unitCost, currency, unit, costComponent, engagementType và status DRAFT. Server chốt giá vốn từ offering. Hợp đồng phải bao phủ thời gian cung cấp theo ngày Việt Nam. LONG_TERM cần station dùng được trên tàu. SHORT_TERM trả stationId null, bước bố trí trên chuyến sẽ xử lý sau.

GET /api/cruise-plans/{cruiseId}/service-supply cho ASM được giao và CRM phụ trách xem các lựa chọn, gồm dữ liệu đã hủy. DELETE trên route có scheduleId trả 204, giữ bản ghi CANCELLED. Khi lịch bị xóa sau khi hủy, serviceScheduleId trong lịch sử có thể null. Lỗi nghiệp vụ gồm CRUISE_SUPPLY_OFFERING_INVALID, CRUISE_SUPPLY_STATION_REQUIRED, CRUISE_SUPPLY_QUANTITY_EXCEEDED (422) và CRUISE_SUPPLY_ALREADY_SELECTED (409).

### V3 phần 7 · Nguồn cung hoạt động và tour bờ

ASM đang phụ trách chuyến đọc GET /api/cruise-plans/{cruiseId}/service-supply/programs/{kind}/{programId}/options. kind nhận ACTIVITY hoặc SHORE. programId là ID occurrence trên chuyến. Offering phải khớp định nghĩa nguồn. Tour bờ phải nằm trong lần ghé cảng có điểm đến hợp lệ và khớp nhà cung cấp hiện hành của occurrence.

POST cùng route bỏ /options với {"offeringId":"UUID","quantity":2} trả 201. Response dùng activityId hoặc excursionId và chốt đơn giá, đơn vị, tiền tệ và thành phần giá vốn như phần dịch vụ. engagementType và stationId để null cho hai nhóm này. DELETE cùng route trả 204 khi hủy lựa chọn DRAFT. Danh sách chung service-supply trả cả hai loại lựa chọn và lịch sử đã hủy.

Cả hai route áp dụng phạm vi ASM được giao, giá vốn lấy từ hợp đồng. CRUISE_SUPPLY_OFFERING_INVALID (422) báo không đủ điều kiện và CRUISE_SUPPLY_ALREADY_SELECTED (409) báo đã có lựa chọn. Phần phân công hướng dẫn nội bộ, khu vực và POS hoạt động vẫn đang triển khai.

### V3 · Văn bản quy định

OPS quản lý danh mục ở /api/regulation-documents. GET hỗ trợ documentCode, status, page và size. POST tạo nháp với documentCode, titleVi, titleEn, scope, contentVi, contentEn, contentFormat, effectiveFrom và effectiveTo. contentFormat hiện hỗ trợ MARKDOWN. Render nội dung có escaping. PUT, DELETE, POST /{id}/publish và POST /{id}/retire dùng If-Match theo revision. POST /{id}/versions tạo bản nháp kế tiếp. effectiveTo là ngày đầu tiên ngừng hiệu lực. Bản công bố giữ nguyên nội dung. Khoảng hiệu lực cùng mã không được chồng lấn.

Trên hồ sơ chuyến, GET /api/cruise-plans/{cruiseId}/regulation-documents trả privateRevision, privateContent và documents theo thứ tự. CRM phụ trách dùng PUT với If-Match và body {"content":"# Quy định riêng"} để cập nhật và lấy các bản OPS đã công bố còn hiệu lực theo phạm vi chuyến. Hồ sơ xét duyệt dùng các phiên bản đã gắn trong fingerprint. Luồng quote và xác nhận của khách chưa dùng contract này.

### V3 · Xác nhận bảo hiểm cơ bản

Finance Officer được phân công gọi GET /api/cruise-plans/{cruiseId}/insurance để đọc programFingerprint, selectionId, current và revision. Dùng PUT /api/cruise-plans/{cruiseId}/insurance/baseline sau khi ASM hoàn thành. Gửi expectedFingerprint, expectedRevision, supplierId, riskLevel, assessmentNote, premiumPerPersonDayVnd, sumInsuredVnd, validFrom, validTo, policyReference, coverageTerms và exclusions. Ngày giờ dùng ISO-8601 có offset. Dữ liệu phải dựa trên hồ sơ thực và bao phủ lịch chuyến.

API trả 409 INSURANCE_PROGRAM_STALE khi chương trình hoặc revision thay đổi và 409 INSURANCE_PROGRAM_NOT_READY khi chưa đúng giai đoạn. Nhà cung cấp hoặc khoảng hiệu lực không phù hợp trả 422 INSURANCE_COVERAGE_INVALID. Phần này chưa tự chuyển nhiệm vụ sang Ship Manager hoặc bán bảo hiểm bổ sung.

### V3 · Chọn thành viên đội cung ứng theo chuyến

CRM phụ trách gọi POST /api/cruise-plans/{cruiseId}/supplier-workforce với offeringId, duty (CAPTAIN, SHIP_CREW hoặc HOUSEKEEPING) và memberIds. ID đến từ roster của đối tác có offering theo chức danh. Trả 201 với assignmentId, offeringId, duty và danh sách memberIds. Backend kiểm hiệu lực hợp đồng, chức danh, chứng chỉ cho crew, đúng một thành viên cho vai trò CAPTAIN và trùng lịch theo toàn bộ thời gian khai thác. DELETE cùng prefix thêm /{assignmentId} hủy lựa chọn nháp và giải phóng lịch, trả 204.

Mã CRUISE_WORKFORCE_OVERLAP trả 409. CRUISE_WORKFORCE_OFFERING_INVALID, CRUISE_WORKFORCE_MEMBER_INVALID hoặc số lượng CAPTAIN trong request sai trả 422. Màn hình tra cứu roster phù hợp dành riêng cho CRM và bước bắt buộc đủ crew trước khi dispatch vẫn đang triển khai.

### Refactor · Giá tham chiếu cabin

CRM phụ trách đọc GET /api/cruise-plans/{cruiseId}/cabin-rate-proposals. Kết quả gồm cabinType, nights, nightlyAmountVnd, proposedRoomAmountVnd và sourceNote theo loại phòng trên tàu. Đề xuất bằng giá phòng/đêm nhân số đêm lịch trình. Thiếu số đêm dương hoặc mức tham chiếu thì proposedRoomAmountVnd là null. Đây là giá đề xuất nội bộ CASMS. API chưa làm thay đổi cách chốt giá trong Booking, POS hoặc hóa đơn.

CRM tạo hồ sơ V3 bằng POST /api/cruises/{cruiseId}/staffing-requests với workflowVersion=V3, scheduleRevision và managers gồm financeOfficerId, shipManagerId và operationsManagerId. Nếu đã phân công đủ đúng vai trò, có thể bỏ managers. Không gửi workflowVersion để dùng luồng V2 hiện hành. ASM hoàn thành chuyển PENDING_FINANCE; Finance xác nhận bảo hiểm chuyển PENDING_SHIP_REVIEW. Ship được giao có thể trả lại Finance bằng SHIP_RETURN_FINANCE với expectedRevision và comment.

### Refactor · Tổng giá vốn nguồn cung

GET /api/cruises/{cruiseId}/preparation/supply-costs theo quyền đọc ngân sách chuyến. Response gồm status, missingPriceCount và totals. Mỗi dòng totals có currency, component, amount và assignments. Tổng dùng quantity nhân đơn giá vốn snapshot cho lựa chọn DRAFT hoặc CONFIRMED. Bản hủy được loại khỏi dự toán.

Hiển thị riêng từng currency và thành phần ALL_IN hoặc DIRECT_NON_LABOR. Khi status=INCOMPLETE, tổng hiện có là số liệu một phần. NO_SELECTIONS biểu thị chưa có lựa chọn. API chưa nhập các tổng này vào forecast hay phân bổ lao động giữa offering và các dòng chi phí nhập riêng.

### Refactor · Kiểm nguồn cung trước khi bàn giao ASM

Hồ sơ V3 trả V3_PROGRAM_SUPPLY_REQUIRED hoặc V3_PROGRAM_PRICE_REQUIRED trong danh sách issues nếu lịch dịch vụ trên tàu, hoạt động hoặc tour bờ còn thiếu căn cứ hiện hành. Ca bàn giao trả HTTP 422 khi chưa xử lý. Dòng giá bằng 0 hợp lệ nếu có tiền tệ. Kiểm tra giá dịch vụ đang dùng giá ghi trong danh mục, còn hoạt động và tour dùng giá của occurrence. Chốt giá riêng của chuyến và lựa chọn hướng dẫn nội bộ vẫn cần tích hợp.

### V3 · Hoàn tất kiểm tra tàu và phê duyệt hồ sơ

Ship Manager đã được phân công gửi SHIP_CHECKED bằng route chuyển bước staffing hiện có với expectedRevision. Backend kiểm tra phương án tàu và bằng chứng bảo hiểm theo chương trình hiện hành. Sau khi trạng thái thành SHIP_REVIEWED, CRM dùng route nộp hồ sơ chuyến. OPS được phân công dùng route duyệt hồ sơ chuyến. Backend lưu PLANNER_CONFIRMED và OPS_APPROVED cùng giao dịch hồ sơ tương ứng.

Trạng thái OPS_APPROVED không thay thế kiểm tra sẵn sàng mở bán. V3 kiểm lại người phụ trách, phương án, bảo hiểm và đội cung ứng cho toàn bộ chuyến. Thiếu dữ liệu thuyền trưởng, thủy thủ hoặc buồng phòng làm điều kiện nhân sự chưa đạt READY.

### Refactor · Lưu giá phòng đề xuất

CRM phụ trách gọi PUT /api/cruise-plans/{cruiseId}/cabin-rate-proposals/{cabinType} với {"expectedRevision":0,"enteredRoomAmountVnd":3300000,"reason":"Căn cứ điều chỉnh"}. Gửi revision 0 khi tạo. Lý do bắt buộc khi khác mức tham chiếu của chuyến. Chỉ lưu trong giai đoạn hồ sơ được chỉnh sửa. GET trả thêm enteredRoomAmountVnd, reason, revision, adjustmentPercent và stale. Dùng stale để yêu cầu rà soát lại khi tàu, số đêm hoặc mức tham chiếu thay đổi.

Giá nhập có mặt trong snapshot xét duyệt hồ sơ. Booking chưa dùng nó để tính tiền phòng hoặc giữ phòng độc quyền.

OPS đọc giá đề xuất và tỷ lệ điều chỉnh từ `submittedSnapshot.roomPriceProposals` trong GET /api/cruise-plans/{cruiseId}. Nếu dossier báo `CABIN_RATE_PROPOSAL_STALE`, CRM mở lại màn hình giá, đọc reference theo lịch trình hiện tại, cập nhật đề xuất rồi nộp hồ sơ. Nếu căn cứ thay đổi sau khi nộp, API duyệt trả 409 `READINESS_FINGERPRINT_STALE` hoặc `PLAN_SNAPSHOT_STALE`.

### V3 · Giá phòng trong hồ sơ và tra cứu cabin

Hồ sơ V3 gửi duyệt có `submittedSnapshot.roomRatesV3`, một dòng theo mỗi loại cabin trên tàu. `room_amount_vnd` là đơn giá phòng cho cả chuyến. `rate_source` là `REFERENCE` khi lấy giá đêm nhân số đêm hoặc `PROPOSAL` khi dùng giá CRM đề xuất hợp lệ.

GET /api/booking/available-cabins và GET /api/booking/3d-available-cabins trả thêm `approvedRoomPriceVnd` khi chuyến có snapshot giá V3 đã duyệt. Phòng cùng loại có cùng đơn giá. FE có thể dùng trường này để hiển thị giá đã duyệt. Báo giá và thanh toán vẫn dùng các trường thương mại của quote hiện hành cho đến khi luồng booking V3 được tích hợp.

#### Tính trước tiền phòng V3

Gọi `POST /api/booking/cabin-price-preview` với `cruiseId` và `rooms: [{cabinId, passengerCount}]`. Khách chưa đăng nhập có thể gọi. Booking Agent phải được phân công chuyến. Gửi từ 1 đến 50 phòng khác nhau, mỗi phòng tối đa 2 khách và trong giới hạn sức chứa thực tế.

Phản hồi `200` trả `currency=VND`, `approvedRevision`, `rooms[].roomAmountVnd` và `roomSubtotalVnd`. Nội dung này dùng để hiển thị tiền phòng trước thuế, phí, bảo hiểm và dịch vụ. API chưa giữ chỗ hoặc phát hành mã báo giá thanh toán. Tải lại danh sách phòng khi gặp `409 CABIN_ROOM_UNAVAILABLE`. `409 CABIN_ROOM_RATE_NOT_APPROVED` cho biết chưa có giá duyệt phù hợp. Phòng trùng trả `400 CABIN_ROOM_DUPLICATE`.


### Đặt phòng độc lập V3

1. Chọn cabin vật lý từ danh sách phòng. Mỗi phòng nhận tối đa 2 khách và giá phòng tính một lần.
2. Gửi POST /api/booking/quotes với `cabinOnly: true`, `currency: "VND"`, `cruiseId`, `paymentPlan` và `passengers: [{cabinId}, ...]`. Không gửi gói, giá gói hoặc chế độ giữ hạng. Khách có thể xem giá qua preview trước khi yêu cầu quote. Quote trả thuế, phí theo điều khoản bán của chuyến, quote ID và revision giá phòng đã duyệt.
3. Gửi POST /api/booking cùng `cabinOnly: true`, `quoteId`, cabinId và số người tương ứng, thông tin khách và Idempotency-Key. Khách vãng lai gửi thêm quoteGuestToken. Backend chỉ giữ cabin khi tạo Draft thành công. Nếu cabin vừa được giữ hoặc giá đổi, tải lại lựa chọn và báo giá.
4. Chấp nhận hợp đồng và thanh toán theo luồng booking hiện hành. Xác nhận giữ nguyên giá đã chốt. Để chuyển cả nhóm sang cabin trống cùng hạng, gọi POST /api/booking/change-cabin với bookingPassengerId, newCabinId và assignWholeGroup: true cho nhóm hai người. Chỉ đổi trước khởi hành, khi giữ chỗ còn hiệu lực và nhóm chưa lên hoặc rời tàu. Giá, quote và thanh toán giữ nguyên.

Phạm vi hiện tại áp dụng với chuyến V3 mở bán có snapshot giá phòng VND và điều khoản thương mại chung. Booking phòng độc lập dùng giá phòng và điều khoản thương mại chung; fare không tham gia tính giá hay cấp quyền lợi.

### Mở bán chuyến V3 chỉ có cabin

1. CRM cấu hình giá phòng VND và các bước chuẩn bị V3. Xóa lựa chọn fare trong hồ sơ nếu đã chọn. GET hồ sơ nháp vẫn trả `FARE_PLAN_SELECTION_REQUIRED` cho phương án bán fare mặc định; có thể chọn luồng phòng độc lập khi các điều kiện V3 khác đạt.
2. Khi trình hồ sơ mới, thêm `saleScope: "CABIN_ONLY"` vào payload POST /api/cruise-plans/{cruiseId}/submit cùng revision, fingerprint và bằng chứng chuẩn bị. Hồ sơ đã trình trả `submittedSnapshot.plannedSaleScope: "CABIN_ONLY"`. Nếu vẫn có fare đã chọn, backend trả blocker `CABIN_ONLY_FARE_SELECTION_NOT_ALLOWED`.
3. OPS được phân công duyệt hồ sơ và xác nhận READY như thông thường. Màn hình phê duyệt hiển thị giá từng hạng phòng và giữ nguyên các điều kiện bảo hiểm, nhân sự và điều khoản thương mại.
4. Gọi GET /api/cruise/{cruiseId}/sale-readiness?saleScope=CABIN_ONLY, bỏ các tham số ID gói. Khi đủ điều kiện, POST /api/cruise/{cruiseId}/open-sale với `saleScope: "CABIN_ONLY"`, `expectedRevision`, `fingerprint`, `eventIdentity`. Chuyến mở bán không bật gói fare.
5. Trang khám phá đọc `saleScope` và giá `cabinTypes[].approvedRoomPriceVnd` từ sellability. Dùng luồng báo giá và booking với `cabinOnly: true`; số chỗ hiển thị là chỗ trong phòng còn trống nguyên phòng và tối đa hai người/phòng.

### Giá bán chương trình V3

Trong chi tiết hồ sơ, OPS đọc `submittedSnapshot.programSalePricesV3`. Dùng `kind` và `occurrence_id` để xác định lịch. `amount`, `currency` và `unit_code` là căn cứ giá bán đã trình, tách khỏi giá vốn nhà cung ứng. Hồ sơ cũ có thể thiếu mảng này. API đặt dịch vụ và POS hiện chưa tính tiền theo mảng này.

ASM cập nhật giá qua PUT /api/cruise-plans/{cruiseId}/service-schedules/{id}/sale-price với If-Match là revision chuyến và body gồm `amount` (số nguyên VND, có thể bằng 0) và `reason`. Khi lưu thành công, dùng `cruiseRevision` mới. Hồ sơ có thêm `adjustment_reason` cho dòng đã chỉnh.


---

## Hoàn thiện V3 · CRM, Nguồn cung, Giá chính thức, Service Bundle & Tài chính (V52–V54 / V202–V204)

### 1. Workflow V3 mặc định và gỡ blocker CRM (Group A)

- `POST /api/cruises/{cruiseId}/staffing-requests`: mặc định `workflowVersion="V3"` khi không truyền. Gửi `workflowVersion="V2"` hoặc `"LEGACY"` cho yêu cầu mới trả **HTTP 410 `STAFFING_V2_CREATION_RETIRED`**. Hồ sơ V2/LEGACY đã tồn tại vẫn đọc và hoàn tất theo trạng thái lịch sử.
- Gate trước khi dispatch V3: bắt buộc đủ 3 người phụ trách (`FINANCE_OFFICER`, `SHIP_MANAGER`, `OPERATIONS_MANAGER`) và đủ đội nhân lực thuê ngoài (`CAPTAIN` đúng 1 người, `SHIP_CREW >= 1`, `HOUSEKEEPING >= 1`). Thiếu đội trả **HTTP 422 `CRUISE_WORKFORCE_INCOMPLETE`**.
- `departmentProgress` của hồ sơ V3 trả đúng 5 bước `ASM -> FINANCE_OFFICER -> SHIP_MANAGER -> CRUISE_MANAGER -> OPERATIONS_MANAGER` (không có bước `HR`).
- V3 transitions hợp lệ qua `POST /api/cruises/staffing-requests/{requestId}/{action}`: `SHIP_CHECKED`, `SHIP_RETURN_FINANCE`, `SHIP_RETURN_ASM`, `CRM_RETURN_SHIP` (không có đường chuyển về HR).
- Các API CRM V3 mới (đều dưới `/api/cruise-plans/{cruiseId}/supplier-workforce`):
  - `GET /options` (`CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT`): trả `managers{finance,ship,operations}`, `companyStaff[{userId,fullName,allowedRoles}]`, `offerings[{offeringId,supplierId,supplierName,duty,unitCost,currency,unit,maxQuantity,members[{memberId,memberCode,fullName,positionCode,credentialValidUntil,selectable,blockers}]}]` (không lộ `credentialReference`).
  - `GET` (CRM coordinator hoặc OPS/Ship/Finance được phân công): trả `assignments`, `managers`, `companyStaff`, `blockers`.
  - `PUT /managers` (`CRUISE_MANAGER` + `CRUISE_PREPARATION_SUBMIT`): cập nhật/thay thế 3 người phụ trách trong giai đoạn DRAFT trước dispatch (giữ lịch sử `CruiseStaff`).
  - `POST /company-staff` (`{userId, roleInCruise}`) và `DELETE /company-staff/{userId}`: chọn/hủy nhân viên công ty trên tàu khi hồ sơ còn chỉnh sửa.

### 2. Nguồn cung, Hoạt động hướng dẫn nội bộ, Station & Giá bán chính thức (Group B)

- `ServicepackageService.saveService`: bỏ mặc định `null -> 0`. Dịch vụ `ACTIVE` thiếu giá trả **HTTP 422 `SERVICE_PRICE_REQUIRED`**; giá `0` tường minh hợp lệ cho miễn phí.
- Hoạt động hướng dẫn nội bộ miễn phí (`V52/V202`):
  - Danh mục `OnboardActivity` có `internal_guidance_allowed`; occurrence có `internal_guidance_source` và `pos_terminal_id`.
  - `PUT /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/internal-guidance` (`ACTIVITY_SERVICE_MANAGER`, body `{"responsibleUserId": "UUID"}`): chọn nhân viên công ty đã được CRM phân công vào chuyến, đặt `price=0`, `currency_code='VND'`, không yêu cầu hợp đồng/offering bên ngoài.
  - `ItineraryProgramPolicy.v3CommercialSupplyIssues` kiểm riêng dịch vụ/hoạt động/tour thuê ngoài vs hoạt động hướng dẫn nội bộ hợp lệ (`V3_INTERNAL_GUIDANCE_INVALID`).
- Kế thừa station dài hạn: khi `CruiseServiceSupply.select` chọn offering `LONG_TERM`, đồng bộ `ServiceSchedule.supplier_id`; khi Finance xác nhận bảo hiểm thúc đẩy V3 sang `PENDING_SHIP_REVIEW`, tự động kế thừa `(area_id, terminal_id)` từ `SupplierOfferingStation` vào `StaffingActiveArea` + `StaffingServicePlacement` mà không ghi đè placement Ship Manager đã xác nhận.
- `ApprovedProgramPriceService`: một nguồn đọc giá bán chính thức duy nhất từ `CruisePlanReview.snapshot->'programSalePricesV3'` (`status='APPROVED'`), dùng chung cho Package, ServiceRequest, POS và Invoice. Slot tự sinh resolve về lịch nguồn; nhiều nguồn khác giá trả **HTTP 409 `PROGRAM_PRICE_AMBIGUOUS`**.
- `POST /api/cruise-plans/{cruiseId}/submit`: mặc định `saleScope="CABIN_ONLY"` cho hồ sơ V3 khi FE không truyền `saleScope`.

### 3. Gói dịch vụ độc lập (Service Bundle), Voucher & Booking Cabin+Package (Group C)

- Tái sử dụng `TourPackage` (`commercial_model='SERVICE_BUNDLE'`), `TourPackageService`, `TourPackageActivity`, `BookingPassengerPackage`, bổ sung `BookingServicePackageSnapshot` và mở rộng `BookingFareBenefitSnapshot` thành bảng grant dùng chung cho cả legacy fare và V3 service bundle (`V53/V203`).
- API cấu hình & khám phá gói dịch vụ (không chứa cabin, không chứa shore excursion):
  - `GET / POST /api/cruise-plans/{cruiseId}/service-packages` (`POST`: `ACTIVITY_SERVICE_MANAGER`)
  - `GET / PUT /api/cruise-plans/{cruiseId}/service-packages/{packageId}` (`PUT` yêu cầu `expectedRevision`)
  - `GET /api/cruise/{cruiseId}/service-packages/available` (public `permitAll`, trả `components`, `grossPrice`, `discountAmount`, `netPrice`, `currency`, `quotaRemaining`, `commercialRevision`).
  - Giá gốc tự tính từ tổng `(giá bán chính thức × quantityLimit)`; không cho nhập giá tùy ý. Voucher hỗ trợ `NONE`/`PERCENT`/`FIXED` có hiệu lực và `voucherMaxDiscount`, chỉ giảm phần package.
- Tích hợp Booking Cabin-first (`cabinOnly: true`):
  - `PassengerQuoteItem` và `PassengerBookingItemRequest` bổ sung additive: `servicePackageId`, `servicePackageRevision`, `packageVoucherCode`, `optionalInsuranceSelectionId`.
  - `BookingQuoteResponse` bổ sung additive: `subtotalCabinAmount`, `subtotalPackageGrossAmount`, `packageDiscountAmount`, `subtotalPackageAmount`, `subtotalInsuranceAmount`.
  - `verifyCabinOnlyRates` kiểm tổng `cabinPrice` theo phòng (tối đa 2 khách/phòng, giá 1 khách = 2 khách), không trộn `packagePrice`.
  - Khi `Draft` khóa đồng thời cabin và quota gói; khi `Confirmed` ghi `BookingServicePackageSnapshot` và cấp grant trên `BookingFareBenefitSnapshot`; `CruisePackageEntitlementService` và `ServiceRequestService` hỗ trợ grant V3.
- Hardcoded promo codes (`SUMMER2026`, `VIPCRUISE`, `CASMSWELCOME`, `FAMILYFUN`) trong `GuestPaymentExperienceService.validateAndApplyPromoCode` đã bị xóa và trả **HTTP 410 `PROMO_CODE_RETIRED`**.

### 4. Thuế, POS, Hóa đơn, Bảo hiểm bổ sung, Quy định & Kinh tế chuyến (Groups D & E)

- `PosService.recordServiceSale`: kiểm `schedule.serviceId == input.serviceId` (`POS_SCHEDULE_SERVICE_MISMATCH`), lấy giá từ `ApprovedProgramPriceService` trên chuyến V3 (không fallback giá catalog), tính thuế từ `TaxRateCatalog` theo loại dịch vụ, phạm vi và ngày hiệu lực (ưu tiên `VAT_REDUCED_ELIGIBLE` 8% cho dịch vụ đủ điều kiện trong kỳ hiệu lực, `VAT_STANDARD` 10% cho nhóm loại trừ/ngoài kỳ hiệu lực; trả `422 TAX_CATALOG_POLICY_MISSING` nếu thiếu cấu hình, không mặc định 0), lưu snapshot thuế trên `Charge` (`V54/V204`), và trừ `payableTotal` trên ledger.
- `InvoiceService`:
  - `generateBookingInvoice` tách dòng cabin, service package, optional insurance, và thuế/phí cảng cho booking V3 từ quote snapshot; giữ nguyên 1 dòng fare cho booking lịch sử.
  - `generateOnboardInvoice` đọc đúng `Charge.taxAmount` và `grossAmount`, không đặt `tax=0`.
- Bảo hiểm bổ sung tùy chọn:
  - `POST /api/cruise-plans/{cruiseId}/insurance/optional-addons` (`FINANCE_OFFICER`) tạo phương án `OPTIONAL_ADDON` (không thay thế baseline).
  - `GET /api/cruise/{cruiseId}/insurance/optional-addons` (public `permitAll`) cho Booking đọc danh sách gói bảo hiểm bổ sung.
  - Lưu `CruisePassengerCoverage` (`PENDING` khi Draft -> `CONFIRMED` kèm `certificate_reference` khi Confirmed) kèm `premium_snapshot_vnd`.
- Quy định: `BookingService.acceptContract` lưu `BookingContract.regulation_snapshot` (JSONB các phiên bản `RegulationDocument` đã công bố + `private_regulation_revision` tại thời điểm chấp nhận) để bản OPS công bố sau không ảnh hưởng booking đã chốt.
- Kinh tế chuyến (`CruisePreparationService.economicsForecast`): tích hợp chi phí `CruiseSupplyAssignment` (`DRAFT`/`CONFIRMED`, chỉ VND; thiếu giá hoặc khác tiền tệ trả `INCOMPLETE`).

### 5. Bổ sung chuẩn hóa sau audit V3 (Post-e0202314)

- **Quota & Schema Service Bundle:** `CruiseServiceBundleService.countActiveOrHeld()` và `captureConfirmedBundles()` sử dụng đúng cột `bp.participation_status <> 'Cancelled'` và enum `b.booking_status = 'Confirmed'` (bỏ giá trị `CheckedIn`/`Completed` không có trong enum `Booking_booking_status`), đồng thời dùng `benefit_type = 'INCLUDED'` đúng schema PostgreSQL. Voucher tự động lưu `appliedCode = null`.
- **Đối chiếu Quote & Chống sửa lựa chọn khi tạo Booking:** `BookingResourceSelection` và `BookingService.matchQuoteLines()` đối chiếu đầy đủ tuple `(cabinId, servicePackageId, servicePackageRevision, packageVoucherCode, optionalInsuranceSelectionId)` theo `matchKey()`, từ chối HTTP 400 `QUOTE_SELECTION_MISMATCH` nếu request lệch báo giá, hỗ trợ hoán đổi lựa chọn giữa 2 hành khách cùng cabin, và ghi `BookingPassengerPackage` / `CruisePassengerCoverage` trực tiếp từ quote đã xác thực.
- **Thuế theo cấu phần & POS TaxRateCatalog:** `BookingService.createQuote` phân bổ voucher gói dịch vụ theo tỷ lệ vào từng thành phần (`SERVICE`/`ACTIVITY`) trước khi tính thuế từng thành phần từ `TaxRateCatalog` (ưu tiên `VAT_REDUCED_ELIGIBLE` 8% cho dịch vụ đủ điều kiện trong kỳ hiệu lực, `VAT_STANDARD` 10% cho nhóm loại trừ/ngoài kỳ hiệu lực), tách `cabinTaxAmount`, `packageTaxAmount`, bảo hiểm tùy chọn miễn thuế 0%, không đánh thuế chồng lên phí cảng và snapshot trên `QuoteLineItem` để `InvoiceService.generateBookingInvoice` đọc trực tiếp; `PosService` đọc chính sách thuế từ `TaxRateCatalog` theo ngày hiệu lực, không fallback 0.
- **Kinh tế chuyến V3 (`CruisePreparationService.economicsForecast`):** chuyến V3 bắt buộc cung cấp cơ cấu phòng `forecastRoomsByType` (không fallback về `forecastNetFareVnd × số khách`), kiểm tra sức chứa cabin, số gói dự kiến (`<= số khách`), giá cabin hợp lệ; chỉ loại trừ dòng chi phí nhân lực thủ công thực sự trùng `supply_assignment_id` hoặc vị trí `ALL_IN` (không xóa mù toàn bộ `CREW`/`LABOR`/`STAFF`); trả `INCOMPLETE` khi thiếu căn cứ.
- **Tích hợp thực tế V3 trên PostgreSQL:** sửa `CruiseServiceSupply.inheritLongTermStations()` (bổ sung `assignment_id`, `DeckServiceAssignment`, `inherit_permissions = true`), mở quyền `CruisePlanOperationsAccess` cho `POST /cruise-plans/{id}/insurance/optional-addons`, sửa `CruiseInsuranceService.createOptionalAddon()` (revision kế tiếp, `status = 'CONFIRMED'`, hỗ trợ `planCode` tùy chỉnh), và cho phép `DepartureSaleTermsService` / `CruiseMainflowService` vận hành hồ sơ V3 `CABIN_ONLY` không cần `DepartureFarePackage`.

### 6. Chặn ghi nghiệp vụ legacy lên chuyến V3 & Kiểm chứng E2E đầy đủ

- **Chặn ghi legacy lên chuyến V3 (giữ nguyên dữ liệu lịch sử để đọc/hoàn tất/hoàn tiền):**
  - `POST /cruises/{cruiseId}/staffing-requests` với `workflowVersion = V2` → **410 `STAFFING_V2_CREATION_RETIRED`**.
  - `PUT /cruise-plans/{cruiseId}/commercial-terms/sale` → **410 `SALE_TERMS_SETUP_RETIRED`**.
  - `PUT /cruise-plans/{cruiseId}/cruise-packages` và `PUT /cruise-plans/{cruiseId}/package-intents` trên chuyến V3 → **410 `LEGACY_FARE_PACKAGE_RETIRED_FOR_V3`**.
  - `CruisePricingPolicyService.savePricingPolicy` (giá fare/hệ số boong cũ) trên chuyến V3 → **410 `LEGACY_PRICING_POLICY_RETIRED_FOR_V3`**.
  - Promo hardcode → **410 `PROMO_CODE_RETIRED`**.
- **Quyền lợi gói dịch vụ V3 & Quyết toán POS:**
  - `CruisePackageEntitlementService` hỗ trợ đồng thời `BookingFareSnapshot` (lịch sử) và `BookingServicePackageSnapshot` (V3); `CruiseServiceBundleService.captureConfirmedBundles` ghi `usage_policy = 'LIMITED'`, `usage_unit = 'SERVICE_UNIT'|'PARTICIPATION'`, `requires_reservation = true`.
  - Sử dụng quyền lợi gói đã mua qua `ServiceRequest` tiêu thụ grant `BookingFareBenefitSnapshot`, không ghi trùng `Charge`/`OnboardTransaction` lên `OnboardAccount`.
  - Giao dịch bán lẻ onboard qua `POST /pos-terminals/{id}/sessions` + `POST /pos/sales` áp dụng đơn giá V3 đã duyệt + thuế `TaxRateCatalog`, ghi `Charge` + `OnboardTransaction`, xuất `FinalStatement` giữ nguyên thuế và quyết toán về `Completed` (`outstandingBalance = 0`) qua `POST /api/v1/settlements` và `POST /api/v1/settlements/{id}/process`.


---

## Internal Guidance Consistency & Activity Supply Mutation Recovery (BE-R11 .. BE-R14)

### 1. Thống nhất `internal_guidance_allowed` theo catalog nguồn (BE-R11)

- `GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}` và `PUT /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/internal-guidance` thống nhất nguồn sự thật theo catalog nguồn: `COALESCE(cat.internal_guidance_allowed, false)` (`cat.catalog_entry = true`). **Không** fallback về cờ trên occurrence.
- Nếu hoạt động không có catalog nguồn (`source_activity_id IS NULL`) hoặc catalog không bật `internal_guidance_allowed = true` → readback trả `internalGuidanceAllowed = false`, `PUT .../internal-guidance` trả **HTTP 422 `V3_INTERNAL_GUIDANCE_NOT_ALLOWED`**.
- Nhân sự hướng dẫn nội bộ phải thỏa đồng thời: thuộc `CruiseStaff` (`status = 'ACTIVE'`) của đúng chuyến, tài khoản `User.status = 'ACTIVE'`, `role_in_cruise IN ('ONBOARD_STAFF','ACTIVITY_SERVICE_MANAGER','TOUR_GUIDE','PORT_COORDINATOR')`, và **không** có vai trò `ADMIN`. Vi phạm trả **HTTP 422 `V3_INTERNAL_GUIDANCE_STAFF_REQUIRED`** (trên readback trả `eligible = false`, `eligibilityBlocker = "V3_INTERNAL_GUIDANCE_STAFF_INVALID"`).

### 2. Đồng bộ eligibility nguồn cung thuê ngoài & chuyển nguồn an toàn (BE-R13)

- `GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}` giữ nguyên toàn bộ 13 trường cũ của `ActivitySupplyReadback` và bổ sung additive:
  - `planningReady` (`boolean`): đủ điều kiện dùng ở giai đoạn lập kế hoạch `DRAFT` (bao gồm offering dự toán V58/V59 hợp lệ).
  - `operationalReady` (`boolean`): đủ điều kiện vận hành thật (supplier `ACTIVE` + `VERIFIED`, hợp đồng `ACTIVE` còn hiệu lực).
  - `operationalBlockers` (`string[]`): danh sách mã chặn vận hành chi tiết (vd: `SUPPLIER_NOT_VERIFIED`, `SUPPLIER_CONTRACT_NOT_SIGNED`, `V3_PROGRAM_SUPPLY_CONTRACT_EXPIRED`, `V3_PROGRAM_SUPPLY_OFFERING_MISMATCH`, `V3_PROGRAM_SUPPLY_SUPPLIER_INELIGIBLE`, `V3_PROGRAM_SUPPLY_SNAPSHOT_INVALID`).
  - `stateVersion` (`string`, vd `"v1:..."`): phiên bản trạng thái nguồn cung dùng cho optimistic concurrency guard.
- Offering dự toán V58/V59 (`MasterDataSourceEvidence.source_kind = 'ESTIMATE'`) trên chuyến `DRAFT` có `eligible = true`, `planningReady = true`, `operationalReady = false` và liệt kê `operationalBlockers` — FE không đánh dấu là không dùng được khi lập kế hoạch.
- Khi chuyển sang hướng dẫn nội bộ (`PUT .../internal-guidance`):
  - Nếu đang có assignment `DRAFT` → hủy `DRAFT` và chuyển sang nội bộ trong cùng transaction.
  - Nếu đang có assignment không phải `DRAFT` (vd `CONFIRMED`) → trả **HTTP 409 `V3_INTERNAL_GUIDANCE_CONFIRMED_ASSIGNMENT_CONFLICT`**; BE không tự hủy assignment đã xác nhận.

### 3. Đồng bộ phân quyền đọc theo vai trò & phạm vi chuyến (BE-R14)

- `GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}` và `GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/operations/{operationId}` cho phép 5 vai trò trong phạm vi chuyến được phân công:
  - `ACTIVITY_SERVICE_MANAGER` (có quyền đọc chương trình chuyến; `canEdit = true` chỉ khi chuyến `DRAFT` và ASM đang giữ handoff có quyền sửa).
  - `CRUISE_MANAGER` (coordinator của chuyến; `canEdit = false`).
  - `OPERATIONS_MANAGER` (được phân công chuyến hoặc đã nhận hồ sơ; `canEdit = false`).
  - `SHIP_MANAGER` (được phân công chuyến; `canEdit = false`).
  - `FINANCE_OFFICER` (được phân công chuyến; `canEdit = false`).
- Tài khoản ngoài chuyến hoặc sai vai trò nhận **HTTP 403**. Các vai trò không phải ASM không có quyền `PUT`/`POST`/`DELETE`.

### 4. Idempotency, Stale Revision Guard & Timeout Recovery cho Activity Supply (BE-R12)

Phạm vi áp dụng: 3 mutation endpoint nguồn cung `ACTIVITY` và 1 endpoint recovery:
- `PUT /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/internal-guidance`
- `POST /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}`
- `DELETE /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}`
- `GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/operations/{operationId}`

#### Hợp đồng Request / Response
- **Header `Idempotency-Key`**: UUID (tùy chọn để tương thích ngược, nhưng **FE bắt buộc truyền** khi muốn retry an toàn sau lỗi mạng/timeout).
- **`expectedStateVersion`**: lấy từ `stateVersion` của `GET .../programs/ACTIVITY/{activityId}` (hoặc response `PUT`/`POST` trước đó).
  - `PUT .../internal-guidance`: `{"responsibleUserId": "<uuid>", "expectedStateVersion": "v1:..."}` → trả về `InternalGuidanceResult` có thêm `stateVersion`.
  - `POST .../programs/ACTIVITY/{activityId}`: `{"offeringId": "<uuid>", "quantity": 1, "allowPlanningEstimate": false, "expectedStateVersion": "v1:..."}` → trả về `Selection` có thêm `stateVersion`.
  - `DELETE .../programs/ACTIVITY/{activityId}?expectedStateVersion=v1:...` (hoặc header `If-Match: v1:...`) → giữ nguyên **HTTP 204 No Content**; retry cùng `Idempotency-Key` trả **204** không báo 404 giả.

#### Mẫu Response `GET .../operations/{operationId}`
```json
{
  "success": true,
  "data": {
    "operationId": "550e8400-e29b-41d4-a716-446655440000",
    "status": "SUCCEEDED",
    "operation": "ACTIVITY_SUPPLY_INTERNAL_GUIDANCE",
    "httpStatus": 200,
    "result": {
      "activityId": "...",
      "internalGuidanceSource": true,
      "responsibleUserId": "...",
      "price": 0,
      "currencyCode": "VND",
      "stateVersion": "v1:..."
    },
    "currentReadback": {
      "activityId": "...",
      "eligible": true,
      "planningReady": true,
      "operationalReady": true,
      "operationalBlockers": [],
      "stateVersion": "v1:..."
    }
  }
}
```
- `status` nhận một trong 3 giá trị: `"SUCCEEDED"`, `"IN_PROGRESS"`, `"UNKNOWN"`. BE **không bao giờ** trả `"FAILED"` chỉ vì chưa tìm thấy bản ghi.
- Chỉ chủ sở hữu (`actor_id`) của `operationId` trên đúng `cruiseId` + `activityId` mới được đọc; sai actor/chuyến/hoạt động trả **HTTP 403 `ACTIVITY_SUPPLY_OPERATION_FORBIDDEN`**.

#### Mã lỗi & Quy tắc xử lý bắt buộc trên FE
| HTTP | Code | Ý nghĩa & Hành động FE |
|---|---|---|
| `400` | `INVALID_IDEMPOTENCY_KEY` | Header `Idempotency-Key` không phải UUID hợp lệ. |
| `409` | `IDEMPOTENCY_CONFLICT` | Cùng `Idempotency-Key` nhưng payload khác. Reload `GET .../ACTIVITY/{activityId}` và tạo UUID mới cho thao tác mới. |
| `409` | `IDEMPOTENCY_IN_PROGRESS` | Yêu cầu cùng key đang xử lý song song. Đợi ngắn rồi gọi `GET .../operations/{operationId}` hoặc retry cùng key. |
| `409` | `ACTIVITY_SUPPLY_REVISION_STALE` | `expectedStateVersion` đã cũ do thay đổi khác. **Bắt buộc reload** `GET .../ACTIVITY/{activityId}` trước khi cho người dùng lưu lại. |
| `409` | `V3_INTERNAL_GUIDANCE_CONFIRMED_ASSIGNMENT_CONFLICT` | Không thể chuyển sang hướng dẫn nội bộ khi có assignment đã xác nhận (`CONFIRMED`). |

- **Quy tắc Timeout / Mất phản hồi mạng:** FE sinh 1 UUID `Idempotency-Key` cho mỗi lần bấm lưu và giữ nguyên key đó suốt quá trình khôi phục. Khi request bị timeout/rớt mạng:
  1. Gọi `GET .../operations/{operationId}` (với `operationId = Idempotency-Key`).
  2. Nếu `status = "SUCCEEDED"` → đồng bộ UI bằng `currentReadback` (hoặc `result`), không gửi lại.
  3. Nếu `status = "IN_PROGRESS"` → đợi ngắn rồi kiểm tra lại.
  4. Nếu `status = "UNKNOWN"` → đối chiếu `currentReadback`; nếu trạng thái chưa thay đổi, retry lại request với **cùng `Idempotency-Key`** và **cùng payload** (không tự báo lỗi thất bại vĩnh viễn ngay).
- **Quy tắc Reload:** luôn cập nhật `stateVersion` từ response `PUT`/`POST`, và gọi lại `GET .../programs/ACTIVITY/{activityId}` sau `DELETE` (`204`) hoặc sau mọi phản hồi `409`.


---

## Final Supplier, Menu & Scope Completion (V60 / V210)

### 1. Migration & Dữ liệu vận hành (V60 consolidated / V210 legacy)

- Tích hợp `V60__capstone_supplier_menu_and_scope_completion.sql` và `V210__capstone_supplier_menu_and_scope_completion.sql` (checksum lock `-571994593`).
- Mở rộng schema tối thiểu:
  - `SupplierMenu`: thêm `activity_id` (`ONBOARD_ACTIVITY`), `service_id` nullable với ràng buộc `CHECK(num_nonnulls(service_id, activity_id) = 1)`.
  - `SupplierMenuProgramItem(menu_id, offering_id, sort_order)`: liên kết danh mục/menu với các offering dịch vụ/hoạt động.
  - `SupplierContractOffering`: thêm `retired_at`, `retired_reason`; offering đã retire bị loại trừ khỏi mọi lựa chọn mới nhưng giữ nguyên khóa ngoại lịch sử.
- Dọn dữ liệu sai (`365Aplus Travel` chuẩn hóa về đúng `SHORE_TOUR`, xóa hợp đồng/offering nháp sai chưa tham chiếu, retire offering lịch sử sai; bảo toàn toàn bộ booking/invoice/POS/settlement).
- Hoàn thiện dữ liệu vận hành CAPSTONE: 52 NCC hoàn thiện (`ACTIVE`/`VERIFIED`), 51 hợp đồng `ACTIVE`, 330 offering hiện hành (phủ đủ dịch vụ/hoạt động/tour/nhân lực), 29 product menu (`MD-SVC-003` và `MD-SVC-029` có thực đơn món gọi `ACTIVE`), 25 program menu, 7 activity product menu, 18 đội ngũ `ACTIVE` và 330 nhân sự roster `ACTIVE`.

### 2. Ràng buộc theo Capability & Supplier Readiness API

- **Workforce (`SupplierWorkforceTeamService`, `SupplierService`):**
  - Kiểm tra capability ngay từ `createTeam` / `updateTeam` (`DRAFT`), `replaceMembers`, `activateTeam` và `createRosterMember`/`updateRosterMember`:
    - `SHIP_CREW` / chức danh thuyền viên → yêu cầu `CREW_SUPPLY` (thiếu trả **422 `WORKFORCE_TEAM_CAPABILITY_MISSING`** / **`SUPPLIER_WORKFORCE_CAPABILITY_REQUIRED`**).
    - `HOUSEKEEPING` / chức danh `HOUSEKEEPING`, `HOUSEKEEPING_SUPERVISOR`, `LAUNDRY` → yêu cầu `HOUSEKEEPING_CREW`.
    - Lệch nhóm chức danh/offering → **422 `WORKFORCE_TEAM_POSITION_GROUP_MISMATCH`** / **`WORKFORCE_MEMBER_POSITION_MISMATCH`** / **`WORKFORCE_OFFERING_GROUP_MISMATCH`**.
    - Offering đã retire → **422 `WORKFORCE_OFFERING_RETIRED`**.
- **Offering & Capability Protection (`SupplierService`):**
  - Tách lỗi offering theo nguyên nhân thực tế: `SUPPLIER_OFFERING_TARGET_INVALID`, `SUPPLIER_OFFERING_UNIT_INVALID`, `SUPPLIER_OFFERING_CAPABILITY_MISSING`, `SUPPLIER_OFFERING_CATALOG_NOT_FOUND`, `SUPPLIER_OFFERING_SHIP_INVALID`, `SUPPLIER_OFFERING_AREA_INVALID`, `SUPPLIER_OFFERING_FULFILLMENT_MODE_INVALID`, `SUPPLIER_OFFERING_MENU_GOODS_INVALID`.
  - Hỗ trợ `HYBRID` / `MENU_ONLY` cho cả `serviceId` và `activityId`.
  - Chặn gỡ capability đang được sử dụng trong `PUT /api/suppliers/{id}/classification` → **409 `SUPPLIER_CAPABILITY_IN_USE`**.
- **Readiness & Danh mục chuẩn:**
  - `GET /api/suppliers/{id}/readiness` (`ADMIN`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`, `FINANCE_OFFICER`): trả `classified`, `active`, `verified`, `engagementType`, `capabilities`, `applicableActions`, `planningReady`, `operationalReady`, `blockers`, `activeContractCount`, `activeOfferingCount`, `activeMenuCount`, `activeTeamCount`, `activeRosterCount`, `insurancePlanCount`.
  - `GET /api/suppliers/reference-options`: trả danh sách chuẩn `units`, `crewPositions`, `housekeepingPositions`.

### 3. Hợp nhất Phạm vi cung ứng, Menu Hoạt động & Lưu tổng hợp

- **Kiểm tra capability ngay khi tạo/sửa/phiên bản mới/kích hoạt menu:** chỉ NCC có `ONBOARD_SERVICE` (cho `serviceId`) hoặc `ONBOARD_ACTIVITY` (cho `activityId`) được quản lý menu; NCC `SHORE_TOUR` / `INSURANCE` / workforce thuần trả **422 `SUPPLIER_MENU_CAPABILITY_MISSING`**.
- **Lưu tổng hợp trong 1 transaction:** `POST /api/suppliers/{supplierId}/menus/aggregate` (`OPERATIONS_MANAGER` + `SUPPLIER_UPDATE`):
  - Tự suy ra `serviceId`/`activityId` từ `offeringId` nếu FE không truyền lặp.
  - Nếu chưa có `offeringId` và hợp đồng còn `DRAFT`, cho phép truyền `createDraftOffering` để tạo offering + `SupplierMenu` + `SupplierMenuProgramItem` + `SupplierMenuItem` trong cùng transaction (nếu hợp đồng đã `ACTIVE` trả **409 `SUPPLIER_CONTRACT_IMMUTABLE`**; bất kỳ dòng nào lỗi đều rollback toàn bộ).
  - `SERVICE_ONLY` chặn gắn product (**422 `SUPPLIER_MENU_PRODUCT_NOT_ALLOWED_FOR_SERVICE_ONLY`**). Offering đã retire trả **422 `SUPPLIER_MENU_OFFERING_RETIRED`**.
- **Menu hoạt động trên chuyến & POS:**
  - `GET /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/menu-options` (5 vai trò đọc theo phạm vi chuyến).
  - `PUT /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/menu` (`ACTIVITY_SERVICE_MANAGER`).
  - `CruiseMainflowService` chụp snapshot duyệt và `PosService` bán `saleKind=PRODUCT` cho cả dịch vụ (`ServiceSchedule`) và hoạt động (`OnboardActivity`) qua `CruiseSupplyAssignment.activity_id`, không tạo `ServiceSchedule` giả.

### 4. Danh mục tham chiếu chỉ đọc cho OPS

- `GET /api/ship-types`: bổ sung quyền đọc cho `OPERATIONS_MANAGER` (chỉ đọc; `POST`/`PUT` vẫn khóa `ADMIN`/`SHIP_MANAGER`).
- `GET /api/servicepackage/products` và `GET /api/servicepackage/products/{id}`: bổ sung quyền đọc cho `OPERATIONS_MANAGER` (chỉ đọc; `POST`/`PUT`/`DELETE` vẫn yêu cầu `PRODUCT_MANAGE`).


---

## SUP-R01 .. SUP-R08 — Post-Integration Final Fix & Unified Supply Catalog

### 1. Supplier Readiness chính xác theo hiệu lực & từng offering (SUP-R01)
- `GET /api/suppliers/{id}/readiness` giữ nguyên 18 trường cũ và bổ sung additive:
  - `usableOfferingCount` (`int`): số offering đang hiệu lực đã đủ cấu hình/menu.
  - `missingMenuOfferingCount` (`int`): số offering `MENU_ONLY`/`HYBRID` đang hiệu lực nhưng chưa có menu `ACTIVE` còn hiệu lực.
- `insurancePlanCount` đếm `InsuranceReferencePlan` có `status = 'ESTIMATE'` còn hiệu lực theo ngày (`effective_from <= today <= effective_to`), không yêu cầu trạng thái `ACTIVE`.
- `activeContractCount`, `activeOfferingCount`, `activeMenuCount` chỉ tính các bản ghi đang nằm trong khoảng ngày hiệu lực thực tế (`Asia/Ho_Chi_Minh`).
- Blocker chi tiết: `INSURANCE_REFERENCE_PLAN_REQUIRED`, `ACTIVE_MENU_REQUIRED`, `OFFERING_MISSING_ACTIVE_MENU`.

### 2. Thống nhất Menu Dịch vụ & Menu Hoạt động (SUP-R02)
- `GET / PUT /api/cruise-plans/{cruiseId}/service-supply/{scheduleId}/menu*` và `GET / PUT /api/cruise-plans/{cruiseId}/service-supply/programs/ACTIVITY/{activityId}/menu*` dùng chung toàn bộ logic kiểm tra:
  - `expectedAssignmentRevision` → **409 `MENU_ASSIGNMENT_REVISION_STALE`**.
  - `expectedMenuVersion` → **409 `MENU_VERSION_STALE`**.
  - Hiệu lực ngày của hợp đồng (`MENU_CONTRACT_DATES_INVALID`) và menu (`MENU_EFFECTIVE_DATES_INVALID`) trong cả `GET` lẫn `PUT`.
  - Offering chưa retire (`MENU_OFFERING_RETIRED`), supplier đủ điều kiện (`MENU_SUPPLIER_NOT_ELIGIBLE`).
  - `allowPlanningEstimate` dùng `Boolean.TRUE.equals(...)` (bỏ trống không gây 500), yêu cầu marker `PLAN_MENU` khi dùng `ESTIMATE`.
  - Chặn trùng `menuItemId` (`MENU_ITEM_DUPLICATE`), bắt buộc `proposedSaleReason` khi đổi giá so với `referenceSalePriceVnd` (`MENU_ITEM_PRICE_REASON_REQUIRED`), kiểm `plannedQuantity >= 0` (`MENU_ITEM_QUANTITY_INVALID`) và `stockLimit >= 0` (`MENU_ITEM_STOCK_INVALID`).
  - Hỗ trợ cả menu gắn trực tiếp `m.offering_id` lẫn menu liên kết qua `SupplierMenuProgramItem`.

### 3. Danh mục cung ứng tổng hợp — Hợp nhất Phạm vi cung ứng & Menu (SUP-R03, SUP-R08)
- **API đọc thống nhất cho FE:** `GET /api/suppliers/{supplierId}/supply-catalog?contractId={optional}`
  - Trả về 1 payload duy nhất gồm `services[]`, `activities[]`, `products[]` (đã loại trùng, kèm `offeringId`, `contractId`, `menuIds`/`menuId`, `menuItemId`, `fulfillmentMode`, `unitCost`, `referenceSalePriceVnd`, `unit`, `maxQuantity`, `costComponent`, `status`, `contextType`, `contextId`, `blockers`).
  - FE có thể hợp nhất 2 màn hình **Phạm vi cung ứng** và **Menu** thành 1 màn hình **Danh mục cung ứng** duy nhất cho NCC `ONBOARD_SERVICE` / `ONBOARD_ACTIVITY`.
- **API lưu tổng hợp 1 transaction:** `POST /api/suppliers/{supplierId}/menus/aggregate`
  - Hỗ trợ tạo/tái sử dụng **nhiều** offering dịch vụ/hoạt động trong mảng `programItems[]` (truyền `offeringId` để gắn offering có sẵn, hoặc truyền `serviceId`/`activityId` + `unit`/`unitCost`/`currency`/`maxQuantity`/`costComponent`/`fulfillmentMode` để BE tự tái sử dụng offering khớp hoặc tạo mới trên hợp đồng `DRAFT` trong cùng transaction, không tạo trùng).
  - Dùng chung validation của `SupplierService.createOffering()`: không mặc định thiếu `unitCost` thành `0` (`SUPPLIER_OFFERING_COST_INVALID`), kiểm chuẩn `unit` (`SUPPLIER_OFFERING_UNIT_INVALID`), `currency`, `maxQuantity`, `costComponent`, `fulfillmentMode`.
  - Kiểm chặt `programItems`: cùng supplier, cùng hợp đồng với menu (`SUPPLIER_MENU_PROGRAM_CONTRACT_MISMATCH`), chưa retire (`SUPPLIER_MENU_OFFERING_RETIRED`), không gắn `MENU_ONLY` làm dòng dịch vụ thu phí độc lập (`SUPPLIER_MENU_PROGRAM_ITEM_MENU_ONLY_INVALID`); tái kiểm toàn bộ khi kích hoạt menu.

### 4. Nhất quán Retired Offering (SUP-R04)
- Loại trừ `o.retired_at IS NULL` khỏi mọi lựa chọn mới trên `CruiseSupplierWorkforceService` (`CRUISE_WORKFORCE_OFFERING_RETIRED`), `SupplierWorkforceTeamService` (`WORKFORCE_OFFERING_RETIRED`), `CruiseSupplierMenuService` (`MENU_OFFERING_RETIRED`), `CruiseServiceSupply` và `SupplierMenuService`.
- `CruiseMainflowService.menuReadinessBlockers` gắn blocker cho assignment `DRAFT` tham chiếu offering đã retire; giữ nguyên assignment `CONFIRMED` và snapshot lịch sử.
- `PosService` hỗ trợ bán `saleKind=PRODUCT` cho cả menu liên kết qua `SupplierMenuProgramItem`.

---

## Final Supplier CRUD & Supply Catalog Consistency (Post-V61/V211)

### 1. Hoàn thiện CRUD Nhà cung cấp, Hợp đồng, Offering & Station
- **Chỉnh sửa thông tin liên hệ NCC:** dùng `PUT /api/suppliers/{id}` (không tạo API trùng). Đổi chỉ thông tin liên hệ giữ nguyên `ACTIVE`/`VERIFIED`; đổi định danh làm hạ `VERIFIED -> PENDING` sẽ xóa đồng thời `verifiedAt`, `verifiedBy` và `verificationNotes` cũ.
- **Xóa NCC chưa sử dụng (`DELETE /api/suppliers/{id}`):** kiểm tra đầy đủ toàn bộ FK (`ShoreExcursion`, `SupplierContract`, `SupplierMenu`, `SupplierWorkforceTeam`, `SupplierWorkforceMember`, `InsuranceReferencePlan`, `CruiseInsuranceSelection`, `CruiseSupplyAssignment`, `ServiceSchedule`, `SupplierServiceStation`, `SupplierInternalShip`). Nếu còn bất kỳ tham chiếu nào trả **HTTP 409 `SUPPLIER_IN_USE`** kèm danh sách blocker cụ thể.
- **CRUD Hợp đồng DRAFT & Offering DRAFT:**
  - `PUT /api/suppliers/{id}/contracts/{contractId}` (`SUPPLIER_UPDATE`): sửa `code`, `engagementType`, `validFrom`, `validTo`, `terms` cho hợp đồng `DRAFT` (hợp đồng `ACTIVE`/khác trả **409 `SUPPLIER_CONTRACT_IMMUTABLE`**).
  - `DELETE /api/suppliers/{id}/contracts/{contractId}` (`SUPPLIER_UPDATE`): xóa cứng hợp đồng `DRAFT` chưa có tham chiếu (menu, team, assignment); hợp đồng `ACTIVE` hoặc còn tham chiếu trả **409**.
  - `PUT /api/suppliers/{id}/contracts/{contractId}/offerings/{offeringId}` (`SUPPLIER_UPDATE`): sửa offering thuộc hợp đồng `DRAFT` (cùng validation giá/đơn vị/capability/fulfillmentMode).
  - `DELETE /api/suppliers/{id}/contracts/{contractId}/offerings/{offeringId}` (`SUPPLIER_UPDATE`): xóa cứng offering thuộc hợp đồng `DRAFT` chưa có tham chiếu (`SupplierMenu`, `SupplierMenuProgramItem`, `SupplierWorkforceTeam`, `CruiseSupplyAssignment`, `SupplierServiceStation`); còn tham chiếu trả **409 `SUPPLIER_OFFERING_IN_USE`**.
  - `POST /api/suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/retire` (`SUPPLIER_UPDATE`, body `{"reason": "..."}`): đặt `retired_at` + `retired_reason` để ngừng cung ứng mà không phá lịch sử.
  - `DELETE /api/suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId}` (`SUPPLIER_UPDATE`): gỡ station không còn sử dụng (nếu đang gắn trên assignment `DRAFT`/`CONFIRMED` trả **409 `SUPPLIER_STATION_IN_USE`**).

### 2. Xung đột Danh mục cung ứng, Idempotency & Readiness
- **Aggregate Idempotency (`POST /api/suppliers/{supplierId}/menus/aggregate`):**
  - Hỗ trợ header tùy chọn `Idempotency-Key` (lưu nguyên tử trong cùng transaction trên `"IdempotencyRecord"`, operation `SUPPLIER_MENU_AGGREGATE`).
  - Gửi lại cùng key + cùng payload trả lại `MenuView` đã lưu (không tạo trùng menu/offering/product).
  - Gửi lại cùng key + khác payload trả **HTTP 409 `IDEMPOTENCY_CONFLICT`**.
  - Không gửi `Idempotency-Key` vẫn cho phép tạo menu/phiên bản mới có chủ đích.
- **Strict Offering Reuse trong Aggregate:** khi `programItems[]` truyền inline offering trùng phạm vi (`serviceId`/`activityId` + `shipId` + `areaId`) trên cùng hợp đồng `DRAFT`:
  - Khớp toàn bộ thuộc tính thương mại (`unit`, `unitCost`, `currency`, `maxQuantity`, `costComponent`, `fulfillmentMode`, `menuGoodsIncludedInContract`, `terms`) → tái sử dụng offering hiện có.
  - Khác bất kỳ thuộc tính thương mại nào → trả **HTTP 409 `SUPPLIER_OFFERING_COMMERCIAL_CONFLICT`** (không âm thầm ghi đè/bỏ giá mới).
- **Ngữ cảnh Menu & Lifecycle:**
  - `SupplierMenu` bắt buộc `effectiveTo > effectiveFrom` (khớp ràng buộc PostgreSQL `SupplierMenu_check`).
  - `PUT /api/suppliers/{supplierId}/menus/{menuId}` tự dọn `SupplierMenuProgramItem` lạc ngữ cảnh khi đổi `offeringId`/`serviceId`/`activityId`.
  - `CruiseSupplierMenuService` lọc chặt `SupplierMenuProgramItem` theo `po.retired_at IS NULL` và khớp đúng `service_id`/`activity_id` của ngữ cảnh hiện tại.
- **Readiness cho Menu Header-Only:** `GET /api/suppliers/{id}/readiness` chỉ tính offering `MENU_ONLY`/`HYBRID` là đủ menu khi menu `ACTIVE` (còn hiệu lực ngày) có **ít nhất 1 `SupplierMenuItem` đang bật (`enabled = true`) gắn với `Product.status = 'ACTIVE'`**. Menu chỉ có header (0 sản phẩm hợp lệ) sẽ không được tính `operationalReady = true`.

### 3. Phân quyền Finance Scope (BE-R01)
- `GET /api/suppliers/{id}/readiness` và `GET /api/suppliers/{id}/supply-catalog` áp dụng phạm vi `FINANCE_OFFICER` chỉ bảo hiểm:
  - NCC không có năng lực `INSURANCE` → **HTTP 403**.
  - NCC bảo hiểm đủ điều kiện → **HTTP 200**.

### 4. Chuẩn hóa Validation, Impact Guard cho DRAFT & Payload chính thức FE (Supplier CRUD Final Regression)

- **Thống nhất validation offering (`createOffering`, `updateDraftOffering`, `menus/aggregate`):**
  - Toàn bộ 3 đường ghi dùng chung `validateOfferingInput`: kiểm định nghĩa catalog (`Service`, `OnboardActivity` có `catalog_entry=true`, `ShoreExcursion` chuẩn), `shipId` (`archived_at IS NULL`), `areaId` (bắt buộc kèm `shipId` và thuộc tàu đó → `422 SUPPLIER_OFFERING_AREA_INVALID`), `workforcePosition` thuộc danh mục chuẩn (`422 SUPPLIER_OFFERING_WORKFORCE_POSITION_INVALID`), `capability`, `unit`, `fulfillmentMode`, `menuGoodsIncludedInContract`.
- **Chặn tác động khi sửa hợp đồng / offering DRAFT đã được tham chiếu:**
  - `PUT /api/suppliers/{id}/contracts/{contractId}`:
    - Đổi `engagementType` khỏi `LONG_TERM` khi đang có station hoạt động → **409 `SUPPLIER_CONTRACT_STATIONS_CONFLICT`**.
    - Thu hẹp `validFrom`/`validTo` ngoài hiệu lực menu đang liên kết → **409 `SUPPLIER_CONTRACT_DATES_CONFLICT_WITH_MENUS`**.
    - Thu hẹp `validFrom`/`validTo` ngoài lịch chuyến đang tham chiếu → **409 `SUPPLIER_CONTRACT_DATES_CONFLICT_WITH_ASSIGNMENTS`**.
  - `PUT /api/suppliers/{id}/contracts/{contractId}/offerings/{offeringId}`:
    - Đổi đối tượng (`serviceId`/`activityId`/`excursionId`/`workforcePosition`) khi đang có menu / workforce / station / assignment tham chiếu → **409 `SUPPLIER_OFFERING_TARGET_IMMUTABLE_WHEN_REFERENCED`** / **`SUPPLIER_OFFERING_REFERENCED_BY_WORKFORCE`** / **`SUPPLIER_OFFERING_REFERENCED_BY_STATIONS`** / **`SUPPLIER_OFFERING_REFERENCED_BY_ASSIGNMENTS`**.
    - Chuyển sang `SERVICE_ONLY` khi menu gắn trực tiếp đã có sản phẩm hoặc chuyến đã chọn sản phẩm → **409 `SUPPLIER_OFFERING_MODE_CONFLICT_WITH_MENU_ITEMS`** / **`SUPPLIER_OFFERING_MODE_CONFLICT_WITH_ASSIGNMENTS`**.
    - Chuyển sang `MENU_ONLY` khi offering đang nằm trong `SupplierMenuProgramItem` → **409 `SUPPLIER_OFFERING_MODE_CONFLICT_WITH_PROGRAM_MENU`**.
- **Ngữ cảnh sản phẩm đa dịch vụ/hoạt động:**
  - `SupplierMenuService` chặn gắn offering `HYBRID` khác dịch vụ/hoạt động vào menu sản phẩm (**422 `SUPPLIER_MENU_PROGRAM_CONTEXT_CONFLICT`**).
  - `CruiseSupplierMenuService` dùng chung đúng một điều kiện ngữ cảnh giữa `GET .../menu-options` và `PUT .../menu` (khớp `m.service_id`/`m.activity_id` và `po.retired_at IS NULL`), không để sản phẩm rò sang ngữ cảnh khác.
- **Payload chính thức FE cho màn hình Danh mục cung ứng thống nhất:**
  - **Đọc danh mục:** `GET /api/suppliers/{supplierId}/supply-catalog?contractId={optional}` → `{ supplierId, contractId, services[], activities[], products[] }`.
  - **Tạo mới / Cập nhật tổng hợp (`POST /api/suppliers/{supplierId}/menus/aggregate`, khuyến nghị gửi header `Idempotency-Key: <uuid>`):**
    ```json
    {
      "menuId": null,
      "expectedVersion": null,
      "contractId": "UUID",
      "offeringId": "UUID (tùy chọn nếu tạo inline qua createDraftOffering hoặc programItems)",
      "serviceId": "UUID (hoặc activityId)",
      "menuCode": "MENU-01 (tùy chọn)",
      "menuName": "Danh mục đồ uống & dịch vụ",
      "effectiveFrom": "2026-12-08",
      "effectiveTo": "2028-12-31",
      "evidence": "Hợp đồng HD-01",
      "programItems": [
        {
          "offeringId": "UUID (hoặc để null và truyền serviceId/activityId + shipId/areaId + unit + unitCost + currency + maxQuantity + costComponent + fulfillmentMode)",
          "sortOrder": 0
        }
      ],
      "items": [
        {
          "productId": "UUID",
          "itemCode": "DRK-01",
          "displayName": "Nước ép cam",
          "portionDescription": "330ml",
          "unitCode": "ITEM",
          "unitCostVnd": 30000,
          "referenceSalePriceVnd": 70000,
          "taxCode": "VAT_STANDARD",
          "taxIncluded": false,
          "enabled": true,
          "evidence": "Bảng giá HD-01"
        }
      ],
      "activate": false
    }
    ```
    *(Để **sửa** menu DRAFT: truyền `menuId` và `expectedVersion`. Để **ngừng áp dụng (retire)** menu từ cùng endpoint: truyền `{"menuId": "UUID", "expectedVersion": 1, "retire": true}` hoặc gọi `POST /api/suppliers/{supplierId}/menus/{menuId}/retire`. Để ngừng áp dụng offering: gọi `POST /api/suppliers/{supplierId}/contracts/{contractId}/offerings/{offeringId}/retire` với `{"reason": "..."}`.)*

### 5. Phân loại nhà cung cấp & Xử lý 409 `SUPPLIER_CAPABILITY_IN_USE` (`PUT /api/suppliers/{id}/classification`)

- **Quy tắc độc quyền 3 nhóm năng lực (đồng bộ FE & BE):**
  - `SERVICE_ACTIVITY`: `ONBOARD_SERVICE`, `ONBOARD_ACTIVITY`, `SHORE_TOUR`
  - `STAFFING`: `CREW_SUPPLY`, `HOUSEKEEPING_CREW`
  - `INSURANCE`: `INSURANCE`
  - Gửi kết hợp từ 2 nhóm trở lên trả **HTTP 422 `SUPPLIER_CAPABILITY_GROUP_CONFLICT`** (`details: { groups, capabilities }`).
  - FE chỉ gửi danh sách capability của nhóm đang chọn và **không tự ý loại bỏ** capability đang có nếu người dùng chỉ đổi `engagementType` (`SHORT_TERM` ↔ `LONG_TERM`).
- **Đổi riêng `engagementType` giữ nguyên capability:** thành công **HTTP 200** nếu không gỡ capability đang sử dụng.
- **Phân biệt vòng đời khi gỡ capability:**
  - **Chặn (`409 SUPPLIER_CAPABILITY_IN_USE`):** offering thuộc hợp đồng `DRAFT` hoặc `ACTIVE` còn hạn (`valid_to >= today`, `retired_at IS NULL`); `SupplierMenu` / `SupplierMenuProgramItem` chưa `RETIRED` và còn hạn (`effective_to >= today`); định nghĩa `ShoreExcursion` (`DRAFT`/`ACTIVE`); `SupplierWorkforceTeam` (`DRAFT`/`ACTIVE`); `SupplierWorkforceMember` (`PENDING`/`ACTIVE`); `InsuranceReferencePlan` (`ESTIMATE`, còn hạn); `CruiseSupplyAssignment` (`DRAFT`/`CONFIRMED`) hoặc `CruiseInsuranceSelection` trên chuyến chưa `COMPLETED`/`CANCELLED`.
  - **Không chặn (dữ liệu lịch sử):** hợp đồng `EXPIRED`/`TERMINATED`/`CANCELLED` hoặc `ACTIVE` đã quá hạn `valid_to < today`; offering đã `retired_at IS NOT NULL`; menu/team/plan đã `RETIRED`; nhân sự `INACTIVE`; assignment đã `CANCELLED` hoặc thuộc chuyến `COMPLETED`/`CANCELLED`.
  - **Rollback nguyên tử:** khi trả `409`, toàn bộ thay đổi `engagementType` và `SupplierCapability` đều không được ghi.
- **Cấu trúc Error Response chính thức cho `409 SUPPLIER_CAPABILITY_IN_USE`:**
  ```json
  {
    "success": false,
    "code": "SUPPLIER_CAPABILITY_IN_USE",
    "message": "Không thể gỡ năng lực SHORE_TOUR vì còn 5 đối tượng đang liên kết.",
    "details": {
      "blockedCapabilities": ["SHORE_TOUR"],
      "blockerCount": 5,
      "blockers": [
        {
          "capability": "SHORE_TOUR",
          "entityType": "CONTRACT_OFFERING | SUPPLIER_MENU | MENU_PROGRAM_ITEM | SHORE_EXCURSION | WORKFORCE_TEAM | WORKFORCE_ROSTER | INSURANCE_PLAN | CRUISE_ASSIGNMENT",
          "entityId": "UUID hoặc plan_code",
          "code": "CP26-SHORT_TERM/CP26-3f1fb26e9b7eba84d326",
          "status": "DRAFT | ACTIVE | ESTIMATE | PENDING | CONFIRMED",
          "category": "DRAFT_UNUSED | ACTIVE_EFFECTIVE | ACTIVE_ASSIGNMENT",
          "recommendedAction": "Ngừng áp dụng (retire) offering hoặc kết thúc hợp đồng hiệu lực trước khi gỡ năng lực."
        }
      ]
    }
  }
  ```
- **Cách FE xử lý blocker:** hiển thị danh sách `details.blockers` theo từng `capability` gồm `entityType`, `code`, `status` và `recommendedAction` để OPS xử lý (xóa/retire offering nháp, retire menu/offering đang hiệu lực, hoặc hủy assignment trên chuyến) trước khi gửi lại `PUT /classification`.

---

## Hoàn thiện 3 Nhóm Nhà Cung Cấp & Danh Mục Bảo Hiểm (V62/V212)

### 1. Kiến trúc 3 nhóm nhà cung cấp độc quyền & Quy tắc hiển thị theo `applicableActions`
Giữ chung bảng `"Supplier"` và `"SupplierCapability"`; `GET /api/suppliers/{id}/readiness` trả về `supplierGroup` (`SERVICE_ACTIVITY` | `STAFFING` | `INSURANCE` | `UNCLASSIFIED`) và `applicableActions[]` để FE hiển thị đúng 1 trong 3 giao diện quản trị:

| Nhóm (`supplierGroup`) | Capabilities | `applicableActions` FE hiển thị | Không hiển thị / BE chặn ghi | Điều kiện `operationalReady` |
|---|---|---|---|---|
| **SERVICE_ACTIVITY** | `ONBOARD_SERVICE`, `ONBOARD_ACTIVITY`, `SHORE_TOUR` | `PROFILE`, `CLASSIFICATION`, `CONTRACTS`, `OFFERINGS`, `MENUS` (nếu có service/activity), `STATIONS` (nếu có service), `SHORE_TOURS` (nếu có tour) | Hồ sơ nhân sự, đội nhân lực, gói bảo hiểm (`422 INSURANCE_SUPPLIER_INELIGIBLE`) | Có hợp đồng & offering hiệu lực; offering `MENU_ONLY`/`HYBRID` có menu `ACTIVE` kèm >= 1 sản phẩm `ACTIVE` |
| **STAFFING** | `CREW_SUPPLY`, `HOUSEKEEPING_CREW` | `PROFILE`, `CLASSIFICATION`, `CONTRACTS`, `OFFERINGS`, `WORKFORCE_ROSTER`, `WORKFORCE_TEAMS` | Danh mục cung ứng/menu, sản phẩm, station, gói bảo hiểm | Có hợp đồng & offering hiệu lực + đội ngũ & roster `ACTIVE` |
| **INSURANCE** | `INSURANCE` | `PROFILE`, `CLASSIFICATION`, `INSURANCE_PLANS` | Hợp đồng cung ứng thường (`422 INSURANCE_SUPPLIER_CONTRACT_NOT_APPLICABLE`), offering, menu, station, nhân sự/đội ngũ | Có >= 1 `InsuranceReferencePlan` `status=ESTIMATE` còn hạn, đủ `coverage_note`, `exclusions` và (`BASELINE` hoặc `premium > 0`); **không yêu cầu hợp đồng/offering/menu/roster** |

### 2. API Quản trị Danh mục Gói Bảo hiểm (OPS)
- **Prefix:** `/api/suppliers/{supplierId}/insurance-plans`
- **Phân quyền:**
  - `GET`, `GET /{planCode}`: `OPERATIONS_MANAGER` + `SUPPLIER_READ`
  - `POST`, `PUT /{planCode}`, `POST /{planCode}/retire`, `DELETE /{planCode}?expectedRevision={rev}`: `OPERATIONS_MANAGER` + `SUPPLIER_UPDATE`
  - `FINANCE_OFFICER`: **403 Forbidden** trên route quản trị này (Finance đọc qua `/api/cruise-plans/{cruiseId}/insurance/plan-options`).
- **Payload mẫu Tạo / Sửa (`POST` / `PUT /{planCode}`):**
  ```json
  {
    "planCode": "BH-PVI-VN-L-B",
    "nameVi": "Bảo hiểm cơ sở nội địa — Rủi ro thấp",
    "nameEn": "Domestic Baseline Insurance — Low Risk",
    "scope": "DOMESTIC",
    "riskLevel": "LOW",
    "coverageKind": "BASELINE",
    "premiumPerPersonDayVnd": 35000,
    "targetSumInsuredVnd": 200000000,
    "effectiveFrom": "2026-01-01",
    "effectiveTo": "2029-12-31",
    "sourceUrl": "https://example.internal/terms",
    "coverageNote": "Chi trả y tế, tai nạn cá nhân và hỗ trợ khẩn cấp nội địa.",
    "exclusions": "Không bao gồm hành vi cố ý, bệnh nền không khai báo.",
    "expectedRevision": 1
  }
  ```
  *(Khi tạo mới bỏ qua `expectedRevision`; khi sửa bắt buộc `expectedRevision` khớp revision hiện hành.)*
- **Response mẫu (`Plan`):**
  ```json
  {
    "planCode": "BH-PVI-VN-L-B",
    "supplierId": "UUID",
    "nameVi": "...",
    "nameEn": "...",
    "scope": "DOMESTIC",
    "riskLevel": "LOW",
    "coverageKind": "BASELINE",
    "premiumPerPersonDayVnd": 35000.0000,
    "targetSumInsuredVnd": 200000000.0000,
    "effectiveFrom": "2026-01-01",
    "effectiveTo": "2029-12-31",
    "sourceUrl": "...",
    "coverageNote": "...",
    "exclusions": "...",
    "status": "ESTIMATE",
    "revision": 1,
    "updatedAt": "2026-12-08T13:54:00Z"
  }
  ```
- **Ngừng áp dụng (`POST /{planCode}/retire`):** body `{"expectedRevision": 1}` → chuyển `status=RETIRED` (tăng revision), **không sửa** snapshot của các chuyến/booking đã xác nhận.
- **Xóa gói chưa dùng (`DELETE /{planCode}?expectedRevision=1`):** trả `204 No Content` nếu chưa có `CruiseInsuranceSelection` tham chiếu; nếu đã có lịch sử trả **409 `INSURANCE_PLAN_IN_USE`**.
- **Mã lỗi CRUD bảo hiểm:** `422 INSURANCE_SUPPLIER_INELIGIBLE`, `422 INSURANCE_PLAN_INVALID`, `422 INSURANCE_PLAN_CODE_INVALID`, `422 INSURANCE_PLAN_CODE_IMMUTABLE`, `404 INSURANCE_PLAN_NOT_FOUND`, `409 INSURANCE_PLAN_CODE_EXISTS`, `409 INSURANCE_PLAN_REVISION_STALE`, `409 INSURANCE_PLAN_IMMUTABLE`, `409 INSURANCE_PLAN_IN_USE`.

### 3. Luồng Finance lựa chọn gói bảo hiểm trên chuyến
1. **Đọc danh sách gói đủ điều kiện cho chuyến:**
   `GET /api/cruise-plans/{cruiseId}/insurance/plan-options?supplierId={uuid}&coverageKind={BASELINE|OPTIONAL_ADDON}&riskLevel={LOW|MEDIUM|HIGH}`
   - Quyền: `FINANCE_OFFICER` được phân công chuyến + `SUPPLIER_READ`.
   - BE tự lọc theo `planned_scope` (`DOMESTIC`/`INTERNATIONAL`) và ngày khởi hành/trở về của chuyến (múi giờ `Asia/Ho_Chi_Minh`), nhà bảo hiểm thuần `INSURANCE` đang `ACTIVE` + `VERIFIED`, gói `ESTIMATE` chưa `RETIRED`, đủ điều khoản & loại trừ.
   - Với `coverageKind=OPTIONAL_ADDON`: bắt buộc chuyến đã có `BASELINE` `CONFIRMED` khớp chương trình hiện hành (`409 INSURANCE_BASELINE_REQUIRED`) và `riskLevel` phải khớp mức rủi ro của `BASELINE` (`422 INSURANCE_OPTIONAL_RISK_MISMATCH`).
2. **Xác nhận bảo hiểm cơ sở (`PUT /api/cruise-plans/{cruiseId}/insurance/baseline`):**
   - Payload bắt buộc: `expectedFingerprint`, `expectedRevision`, `supplierId`, `planCode`, `expectedPlanRevision`, `riskLevel`, `assessmentNote`, `validFrom`, `validTo`, `policyReference`.
   - `premiumPerPersonDayVnd`, `sumInsuredVnd`, `coverageTerms`, `exclusions` là **tùy chọn** (server tự lấy giá & điều khoản chuẩn từ `InsuranceReferencePlan`; nếu FE gửi kèm để đối chiếu mà lệch giá/điều khoản master sẽ trả **409 `INSURANCE_PLAN_TERMS_CHANGED`**).
   - `GET /api/cruise-plans/{cruiseId}/insurance` trả thêm `planCode` (nullable đối với bản ghi lịch sử cũ).
3. **Tạo / Cập nhật / Ngừng bán bảo hiểm bổ sung (`POST /PUT /POST .../retire` trên `/api/cruise-plans/{cruiseId}/insurance/optional-addons`):**
   - `POST` và `PUT` yêu cầu `supplierId`, `planCode`, `expectedPlanRevision`, `validFrom`, `validTo`, `policyReference` (`PUT` yêu cầu thêm `expectedRevision` của selection).
   - Server tự đối chiếu `baselineRisk` từ `BASELINE` hiện hành, xác thực gói qua `InsuranceReferencePlanService.requireForCruise()`, lưu snapshot bất biến trên `CruiseInsuranceSelection`.
   - Không làm thay đổi bảo hiểm/báo giá/hóa đơn của booking đã xác nhận; chi phí bảo hiểm cơ sở tính đúng 1 lần trong giá chuyến, bảo hiểm bổ sung chỉ tính khi hành khách chọn mua.

---

## Cruise Plan API Recovery (CR-01/CR-02), Giá Cabin Thống Nhất & Quy Định Chuyến

### 1. Nguyên nhân gốc 2 lỗi HTTP 500 (CR-01 & CR-02) và cách khắc phục
- **Correlation IDs đã điều tra trên `localhost:8080`:**
  - CR-01 (`GET /api/cruise-plans/6e48faf9-68fc-429d-bae4-3dddc553c34d/cabin-rate-proposals`, `fd9ab905-7572-4bbe-b575-3161ce10cba3`, traceId `988d1e71-d0ac-43ab-89fd-26d2e1667fd6`).
  - CR-02 (`GET /api/cruise-plans/6e48faf9-68fc-429d-bae4-3dddc553c34d`, `8d307c05-944d-4cd4-a857-f04028ae4674`, traceId `09c32f78-1681-48ee-95f8-b64e89b21444`).
- **Nguyên nhân gốc chung (`SQLState 42883` — `org.springframework.jdbc.BadSqlGrammarException`):**
  - Trên track DB legacy (`V1..V212`), cột `"Cabin".cabin_type` có kiểu `character varying`, trong khi `"CabinNightlyBaseRate".cabin_type` (`V48/V198`) và `"CruiseRoomPriceProposal".cabin_type` (`V50/V200`) là enum `"Cabin_cabin_type"`.
  - Các câu JOIN so sánh trực tiếp `r.cabin_type = b.cabin_type`, `p.cabin_type = b.cabin_type` và `b.cabin_type = p.cabin_type` trong `CabinRateProposalController.proposals()`, `CruiseMainflowService.currentV3RoomRates()` và `CruiseMainflowService.roomPriceProposals()` gây lỗi `operator does not exist: "Cabin_cabin_type" = character varying`.
- **Khắc phục:** chuẩn hóa ép kiểu `::text` ở cả hai vế so sánh `cabin_type::text` (tương thích hoàn toàn cả track legacy `VARCHAR` lẫn track consolidated enum, không sửa migration đã chạy).

### 2. Công thức giá cabin chính thức (Thống nhất toàn hệ thống)
- **Nguồn tính số đêm (`nights`) duy nhất** áp dụng đồng bộ tại `CabinRateProposalController`, `CruiseMainflowService` và `CruisePreparationService.economicsForecast()`:
  1. Nếu `Itinerary` có `start_date`, `end_date` và `end_date > start_date` → `nights = (end_date - start_date)`.
  2. Ngược lại, nếu `Cruise` có `departure_datetime`, `return_datetime` và ngày trở về > ngày khởi hành theo múi giờ `Asia/Ho_Chi_Minh` → `nights = (return_date_vn - departure_date_vn)`.
  3. Thiếu dữ liệu lịch trình hoặc chuyến trong ngày (`0` đêm) → `nights = null`, `proposedRoomAmountVnd = null` (trả blocker `CABIN_RATE_BASIS_MISSING`, **không** tự mặc định `1` đêm, **không** trả 500).
- **Công thức giá phòng đề xuất:** `proposedRoomAmountVnd = nightlyAmountVnd × nights` (không nhân hệ số boong, không nhân số người).
- **Bảo vệ chia 0 (`adjustmentPercent`):** cả Java (`Proposal.getAdjustmentPercent()`) và SQL (`roomPriceProposals()`) kiểm tra mẫu số `> 0` (`NULLIF(..., 0)`).
- **Stale detection:** khi đổi tàu (`ship_id`), đổi số đêm (`nights`) hoặc đổi giá tham chiếu (`nightly_reference_vnd`), đề xuất cũ tự đánh dấu `stale = true`, bị loại khỏi dự toán và kích hoạt blocker `CABIN_RATE_PROPOSAL_STALE` cho tới khi CRM cập nhật lại bằng `PUT /cabin-rate-proposals/{cabinType}` với `expectedRevision` hiện hành.

### 3. Logic tự động gán quy định chung & Quyền chỉnh sửa quy định riêng
- **Danh mục chuẩn hiện có (đã xác minh `PUBLISHED` từ `2026-12-04`):** `POL-BOOKING` (`ALL`), `POL-GUEST` (`ALL`), `POL-DOMESTIC` (`DOMESTIC`), `POL-INTERNATIONAL` (`INTERNATIONAL`). Không hardcode số lượng — hỗ trợ bổ sung văn bản OPS sau này.
- **Căn cứ chọn phiên bản:** trạng thái `PUBLISHED`, `scope IN ('ALL', planned_scope)` và khoảng hiệu lực `[effective_from, effective_to)` tại **ngày khởi hành chuyến theo múi giờ `Asia/Ho_Chi_Minh`** (fallback `Itinerary.start_date` nếu chưa có `departure_datetime`). Không tự mặc định `DOMESTIC` khi thiếu `planned_scope` (trả blocker `CRUISE_SCOPE_REQUIRED`).
- **Tách đồng bộ khỏi lưu quy định riêng (không ghi DB trên `GET`):**
  - Tự động đồng bộ `CruiseRegulationDocument` tại các bước ghi: `CruiseService.create()`, `CruiseService.updateDraft()`, `RegulationDocumentService.saveCruiseDocuments()`, và `CruiseMainflowService.submit()`.
  - `GET /api/cruise-plans/{cruiseId}/regulation-documents` không ghi DB: khi hồ sơ còn nháp (`privateRevision = 0` hoặc chưa đồng bộ), trả trực tiếp danh sách văn bản `PUBLISHED` dự kiến áp dụng; khi hồ sơ đã khóa (`SUBMITTED`/`APPROVED`), trả đúng bản đã gắn trong hồ sơ.
- **Quy định riêng (`PUT /api/cruise-plans/{cruiseId}/regulation-documents`):**
  - Header bắt buộc `If-Match: <privateRevision>`, body `{"content": "Markdown văn bản hoặc chuỗi rỗng"}`.
  - Chỉ CRM phụ trách chuyến khi hồ sơ còn chỉnh sửa (`DRAFT` / `REVISION_REQUESTED`); sai revision trả `409 STALE_REVISION`; cho phép rỗng (`""` / `null` → xóa nội dung riêng, giữ nguyên quy định chung).

### 4. Contract API Quy định & Cách FE nhận biết quyền chỉnh sửa / blocker
- **Response chính thức `GET / PUT /api/cruise-plans/{cruiseId}/regulation-documents`:**
  ```json
  {
    "privateRevision": 0,
    "privateContent": null,
    "documents": [
      {
        "id": "UUID (document_version_id)",
        "documentCode": "POL-BOOKING",
        "version": 1,
        "revision": 2,
        "titleVi": "...",
        "titleEn": "...",
        "scope": "ALL",
        "contentVi": "...",
        "contentEn": "...",
        "contentFormat": "MARKDOWN",
        "effectiveFrom": "2026-12-04",
        "effectiveTo": null,
        "status": "PUBLISHED",
        "publishedAt": "..."
      }
    ],
    "plannedScope": "DOMESTIC",
    "effectiveDate": "2026-12-18",
    "planStatus": "DRAFT",
    "editable": true,
    "readOnlyReason": null,
    "synced": false,
    "blockers": []
  }
  ```
  - `editable = false` đi kèm `readOnlyReason`: `"PLAN_LOCKED"` (hồ sơ đã gửi/duyệt/khóa) hoặc `"NOT_COORDINATOR"` (không phải CRM phụ trách).
  - `blockers[]`: `"CRUISE_SCOPE_REQUIRED"`, `"CRUISE_DEPARTURE_DATE_REQUIRED"`, `"GENERAL_REGULATION_DOCUMENTS_MISSING"`.

### 5. Snapshot xét duyệt & Đọc phiên bản văn bản lịch sử
- Khi CRM gửi hồ sơ (`POST /api/cruise-plans/{cruiseId}/submit`), BE tự đồng bộ `CruiseRegulationDocument` và chụp đồng thời:
  - `submittedSnapshot.regulationDocumentVersions`: mảng `document_version_id`.
  - `submittedSnapshot.regulationDocumentsSnapshot`: mảng đầy đủ `{ documentVersionId, documentCode, version, titleVi, titleEn, scope, effectiveFrom, effectiveTo, contentVi, contentEn, contentFormat }` bất biến khi OPS phát hành/retire phiên bản mới.
  - `submittedSnapshot.privateRegulation`: `{ private_regulation_revision, private_regulation_content }`.
- **Đọc lại đúng phiên bản lịch sử theo ID (không cần quyền quản trị OPS):**
  - `GET /api/cruise-plans/{cruiseId}/regulation-documents/versions/{documentVersionId}` (quyền `mayReadPrograms` — CRM/OPS/ASM phụ trách chuyến).
  - Xác thực `documentVersionId` thuộc `CruiseRegulationDocument`, `CruisePlanReview.snapshot` hoặc `BookingContract.regulation_snapshot` của chính chuyến đó; trả đúng `Document` lịch sử hoặc `404` nếu ngoài phạm vi chuyến.

### 6. Bổ sung `excursions[]` vào Danh mục cung ứng (`GET /api/suppliers/{id}/supply-catalog`)
- `SupplyCatalogView` bổ sung mảng `excursions[]` (additive, giữ nguyên `services[]`, `activities[]`, `products[]`) JOIN trực tiếp `SupplierContractOffering.excursion_id` → `ShoreExcursion.shore_excursion_id` + `Destination`, **không** lọc theo `ShoreExcursion.supplier_id` để hỗ trợ nhiều nhà cung cấp cùng cung ứng một định nghĩa tour.
- **Cấu trúc từng phần tử `excursions[]`:**
  ```json
  {
    "offeringId": "UUID",
    "offeringCode": "CP26-...",
    "contractId": "UUID",
    "contractCode": "CP26-SHORT_TERM",
    "contractStatus": "ACTIVE",
    "excursionId": "UUID",
    "excursionCode": "MD-EX-001",
    "excursionName": "Tham quan vịnh bằng tàu địa phương",
    "definitionStatus": "ACTIVE",
    "destinationId": "UUID",
    "destinationName": "Vịnh Hạ Long",
    "portId": "UUID hoặc null",
    "unit": "TOUR",
    "unitCost": 850000,
    "currency": "VND",
    "maxQuantity": 40,
    "costComponent": "ALL_IN",
    "planningReady": true,
    "operationalReady": true,
    "blockers": []
  }
  ```
- **Đánh giá điều kiện (đồng nhất với `CruiseServiceSupply.programOfferings`):** kiểm tra `SUPPLIER_INACTIVE`, `SUPPLIER_NOT_VERIFIED`, `SHORE_TOUR_CAPABILITY_MISSING`, `EXCURSION_DEFINITION_INVALID`, `EXCURSION_DEFINITION_NOT_ACTIVE`, `DESTINATION_NOT_ACTIVE`, `CONTRACT_NOT_ACTIVE`, `CONTRACT_OUT_OF_WINDOW`, `OFFERING_COST_INVALID`, `OFFERING_COST_COMPONENT_MISSING`.
- FE `SupplierCatalogPanel.tsx` đọc trực tiếp `excursions[]` từ `GET /api/suppliers/{id}/supply-catalog` thay vì gọi `GET /shore-excursions/definitions?supplierId=...`.

---

## Hoàn thiện Workforce, Khóa Nhóm NCC, Phân Công Quản Lý, Đổi Tàu & Gói Dịch Vụ V3 (2026-12-09)

### 1. Duyệt định mức nhân sự (Task 1 — Fix 422 `WORKFORCE_REQUIREMENT_TARGET_REQUIRED`)
- **Nguyên nhân lỗi 422 (`d7cf3c96-eb7e-4dcb-96bb-720f92207518`):** Bản ghi `PRD26-REQ-L` (`e06f8cfb-edf0-51b8-d1b2-24a12a779a81`) có `ship_id = NULL` và `ship_type_id = NULL`, vi phạm ràng buộc `APPROVED` phải gắn với tàu hoặc loại tàu; đồng thời `approveRequirement()` trước đây chặn cứng mọi `ESTIMATE`.
- **Thay đổi BE:**
  - `POST /api/workforce-requirements/{requirementId}/approve` cho phép OPS duyệt trực tiếp `ESTIMATE` hoặc `DRAFT` nếu đã đủ dữ liệu hợp lệ (không phải nhập lại toàn bộ).
  - Kiểm tra trùng phạm vi hiệu lực (`409 WORKFORCE_REQUIREMENT_SCOPE_OVERLAP`), chặn duyệt lại bản đã `APPROVED` (`409 WORKFORCE_REQUIREMENT_ALREADY_APPROVED`), và trả danh sách `blockers[]` cụ thể (`WORKFORCE_REQUIREMENT_TARGET_REQUIRED`, `WORKFORCE_REQUIREMENT_EVIDENCE_REQUIRED`, `WORKFORCE_REQUIREMENT_ROLES_REQUIRED`, `WORKFORCE_REQUIREMENT_DATES_INVALID`, `WORKFORCE_REQUIREMENT_SHIP_NOT_FOUND`, `WORKFORCE_REQUIREMENT_SHIP_TYPE_NOT_FOUND`).
  - Bổ sung `GET /api/workforce-requirements/{requirementId}` và mở rộng `RequirementView` thêm `canEdit`, `canApprove`, `blockers[]`.
- **Hướng dẫn FE:** Dựa vào `canEdit`, `canApprove`, `blockers[]` để bật/tắt nút Duyệt và hiển thị đúng trường còn thiếu (ví dụ yêu cầu chọn tàu hoặc loại tàu trước khi duyệt).

### 2. Khóa nhóm nhà cung cấp (Task 2 — `SUPPLIER_GROUP_LOCKED`)
- Giữ 3 nhóm độc quyền (`SERVICE_ACTIVITY`, `STAFFING`, `INSURANCE`).
- `PUT /api/suppliers/{id}/classification` khóa row `"Supplier" FOR UPDATE` (đồng bộ khóa với `createContract`, `createTeam`, `InsuranceReferencePlanService.create` tránh race condition).
- Khi NCC đã phát sinh dữ liệu nghiệp vụ hoặc dữ liệu lịch sử thuộc nhóm hiện tại (hợp đồng kể cả hết hạn/đã đóng, offering, menu, tour, station, lịch dịch vụ, đội/hồ sơ nhân sự, gói bảo hiểm, assignment), chuyển sang nhóm khác trả `409 SUPPLIER_GROUP_LOCKED` kèm `{ currentGroup, requestedGroup, groupLocked: true, groupLockReasons }`.
- `Classification` và `SupplierReadiness` trả thêm `supplierGroup`, `groupLocked`, `groupLockReasons[]`.
- **Hướng dẫn FE:** Khóa radio chuyển nhóm khi `groupLocked = true` và hiển thị `groupLockReasons`; vẫn cho bổ sung/gỡ capability hợp lệ trong cùng nhóm và sửa thông tin liên hệ qua `PUT /api/suppliers/{id}`.

### 3. Phân công quản lý chuyến (Task 3 — Fix 409 `CRUISE_STAFFING_ALREADY_DISPATCHED`)
- **Nguyên nhân lỗi 409 (`8e6e3603-6167-4e98-95c2-1ae8800e3e90`):** `selectV3Manager()` kiểm tra `StaffingRequest` đã bàn giao trước khi so sánh người phụ trách hiện tại.
- **Thay đổi BE:**
  - `PUT /api/cruise-plans/{cruiseId}/supplier-workforce/managers` so sánh 3 quản lý hiện tại trước: nếu không thay đổi người nào → trả `200 OK` (no-op, không báo 409 kể cả sau bàn giao).
  - Nếu có thay đổi thực tế sau khi bàn giao (`StaffingRequest` không phải `CANCELLED`/`RETURNED`) → trả `409 CRUISE_STAFFING_ALREADY_DISPATCHED`.
  - `WorkforceSummary` trả thêm `canEditManagers` và `managerEditBlockers[]`.

### 4. Chính sách đổi tàu chuyến nháp (Task 4 — `CruiseShipAssignmentPolicy`)
- Đối với chuyến `DRAFT` chưa có booking / giữ chỗ / lịch sử đặt chỗ / snapshot đã mua:
  - Không dùng các liên kết gói vé legacy `DRAFT`/`RETIRED`, `SERVICE_BUNDLE` độc lập cabin, hay cấu hình chung không gắn vị trí vật lý làm blocker vô điều kiện.
  - Vẫn chặn cứng nếu còn booking, `ACTIVITY_SHIP_LOCATION`, `SERVICE_LOCATIONS`, `SHIP_MODEL_BINDING`, `STAFFING_WORKFLOW`, `CRUISE_PLAN_APPROVAL`, `PREPARATION_SUBMISSION`.
- `ShipAssignmentSafetyResponse` bổ sung `actionableBlockers[]` (`{ code, target, count, reason, recommendedAction }`) và `postChangeReviewItems[]` (`REVIEW_NEW_SHIP_CABINS`, `REVIEW_CABIN_RATE_PROPOSALS`, `REVIEW_SHIP_AREAS_AND_POS`, `REVIEW_WORKFORCE_REQUIREMENT`).

### 5. Gói dịch vụ V3, tự sinh mã, danh sách thành phần & tái sử dụng mẫu (Tasks 5–9)
- **Tự sinh mã & Idempotency:** `POST /api/cruise-plans/{cruiseId}/service-packages` không yêu cầu `packageCode` (BE tự sinh `PK-xxxx` qua `BusinessCodeGenerator` sequence an toàn đồng thời; hỗ trợ header `Idempotency-Key`; `packageCode` bất biến khi `PUT`). **FE bỏ trường nhập mã gói khi tạo mới.**
- **Nguồn thành phần chuẩn không cần `ServiceSchedule`:**
  - `GET /api/cruise-plans/{cruiseId}/service-packages/component-options` trả dịch vụ từ chương trình chuẩn của chuyến (`ServiceSchedule`, `CruiseServiceLocationRequest`, `CruisePlannedService`, `CruiseAvailablePackageService`, `CruiseSupplyAssignment`) và hoạt động của chuyến (`OnboardActivity`, `NOT catalog_entry`).
  - Mỗi mục trả: `kind`, `resourceId`, `occurrenceId`, `code`, `name`, `unitCode`, `referenceUnitPrice`, `currency`, `fulfillmentMode`, `status`, `priceStatus` (`APPROVED`/`ESTIMATED`/`MISSING`), `eligible`, `blockers[]`. `MENU_ONLY` bị loại với `SERVICE_MENU_ONLY_NOT_PACKAGABLE`.
  - `POST/PUT .../service-packages` dùng cùng tập điều kiện, cho phép ASM tạo gói nháp `INACTIVE` khi dịch vụ đã thuộc chuyến nhưng chưa có `ServiceSchedule`.
- **Tái sử dụng gói danh mục:**
  - `GET /api/cruise-plans/{cruiseId}/service-packages/catalog-templates` trả danh sách gói danh mục (`owner_cruise_id IS NULL`, không có tour trên bờ) kèm `compatible`, `missingComponents[]`, `resolvedComponents[]`.
  - `POST /api/cruise-plans/{cruiseId}/service-packages/from-template/{templatePackageId}` (hỗ trợ `Idempotency-Key`) tạo gói `SERVICE_BUNDLE` độc lập cho chuyến (không làm thay đổi mẫu gốc); trả `422 SERVICE_PACKAGE_TEMPLATE_COMPONENTS_MISSING` kèm `missingComponents[]` nếu chuyến thiếu thành phần.
- **CRUD & giá gói:** `BundleView` trả đầy đủ `grossPrice`, `discountAmount`, `netPrice`, `currency`, `priceStatus`, `components[]` breakdown, `commercialRevision`, `soldOrHeldCount`, `quotaRemaining`. Chặn giảm hạn mức dưới số đã bán (`409 SERVICE_PACKAGE_QUOTA_BELOW_SOLD`), chặn sửa gói đã lưu trữ (`409 SERVICE_PACKAGE_ARCHIVED`). `PUT /api/servicepackage/packages/{id}` cho phép cập nhật mô tả đối với gói danh mục `ACTIVE` mà không phá snapshot giá.

### 6. Bàn giao ASM V3 & Gỡ dịch vụ/hoạt động/tour nguyên tử (Tasks 10–11)
- **Bàn giao ASM V3:** `CruiseWorkHandoffService` nhận diện chuyến Cabin-first V3, bỏ các blocker gói vé legacy không áp dụng (`PACKAGE_SHORE_TOUR_MISSING`, `PACKAGE_COVERAGE_INCOMPLETE`, `PACKAGE_PROGRAM_COMPONENT_MISSING` từ `DepartureFarePackage`), thay bằng kiểm tra tính toàn vẹn thành phần `SERVICE_BUNDLE` của chuyến. Chuyến legacy vẫn giữ nguyên validation cũ.
- **Gỡ thành phần khỏi chương trình chuyến (nguyên tử, yêu cầu header `If-Match` revision chuyến, không xóa dữ liệu master):**
  - **Mới:** `DELETE /api/cruise-plans/{cruiseId}/services/{serviceId}` — kiểm tra gói đang dùng (`409 CRUISE_SERVICE_IN_USE_BY_PACKAGE` kèm `affectedPackages[]`), quyền lợi đã mua/yêu cầu dịch vụ (`409 CRUISE_SERVICE_HAS_PURCHASED_ENTITLEMENTS`), nhân sự (`409 CRUISE_SERVICE_HAS_STAFFING_DEPENDENCIES`), NCC đã xác nhận (`409 CRUISE_SERVICE_SUPPLY_CONFIRMED`); nếu sạch sẽ hủy nguyên tử menu nháp, supply assignment nháp, rút location request, hủy schedule và xóa `CruisePlannedService`.
  - **Mở rộng:** `DELETE /api/cruise-plans/{cruiseId}/activities/{id}` và `DELETE /api/cruise-plans/{cruiseId}/excursions/{id}` — bổ sung chặn khi còn gói tham chiếu (`affectedPackages[]`), quyền lợi đã mua hoặc NCC `CONFIRMED`, và tự hủy `DRAFT` `CruiseSupplyAssignment` / `CruiseSupplierMenuItem` liên kết.
  - **Thứ tự thao tác FE:** (1) Gỡ/điều chỉnh khỏi gói dịch vụ nếu API trả `affectedPackages` → (2) Hủy phân công nhân sự/NCC `CONFIRMED` nếu có → (3) Gọi `DELETE` kèm `If-Match`.

---

## D04 — Finance Insurance Inbox, Cruise Context & Workflow Readback (2026-12-09)

### 1. Finance Insurance Inbox (`GET /api/cruise-plans/insurance/inbox`)
- **Phân quyền:** Chỉ `FINANCE_OFFICER` (`@PreAuthorize("hasRole('FINANCE_OFFICER')")`), lọc chặt theo `AssignedCruiseManagers.exists("c.cruise_id", actorId, "FINANCE_OFFICER")`. Không mở quyền Finance sang `/cruise-work/inbox`, `/cruises/staffing-requests/inbox` hay `/cruise-plans/{id}`.
- **Phạm vi danh sách:**
  - Bao gồm toàn bộ chuyến mà Finance hiện tại đang được phân công: cả chuyến đang `PENDING_FINANCE` và chuyến đã xác nhận bảo hiểm cơ sở để tiếp tục quản lý gói bảo hiểm bổ sung (`PENDING_SHIP_REVIEW`, `SHIP_REVIEWED`, `PLANNER_CONFIRMED`, `OPS_APPROVED`, ...).
  - Mỗi `cruiseId` chỉ xuất hiện **tối đa 1 bản ghi** (kể cả khi có nhiều `StaffingRequest` lịch sử); ưu tiên `StaffingRequest` V3 đang hoạt động (`status NOT IN ('CANCELLED','RETURNED')`), sau đó tới V3 mới nhất, sau đó tới request lịch sử mới nhất.
  - Không trả dữ liệu hành khách, nhân sự, giá hợp đồng nguồn cung hay toàn bộ hồ sơ CRM.
- **Response JSON mẫu (`ApiResponse<List<InboxItem>>`):**
  ```json
  {
    "success": true,
    "data": [
      {
        "cruiseId": "6e48faf9-68fc-429d-bae4-3dddc553c34d",
        "cruiseCode": "CR-2026-001",
        "cruiseName": "Hành trình Vịnh Hạ Long 3N2Đ",
        "plannedScope": "DOMESTIC",
        "cruiseStatus": "DRAFT",
        "departureAt": "2026-12-20T08:00:00Z",
        "returnAt": "2026-12-22T17:00:00Z",
        "staffingRequestId": "9a01b2c3-...",
        "workflowVersion": "V3",
        "workflowStatus": "PENDING_FINANCE",
        "workflowRevision": 0,
        "asmHandoffStatus": "COMPLETED",
        "baselineSelectionId": null,
        "baselineStatus": null,
        "baselineCurrent": false,
        "baselineRevision": 0,
        "baselineRiskLevel": null,
        "baselinePlanCode": null,
        "activeOptionalAddonCount": 0,
        "canConfirmBaseline": true,
        "canCreateOptionalAddon": false,
        "readOnly": false,
        "blockers": ["INSURANCE_BASELINE_REQUIRED"]
      }
    ]
  }
  ```

### 2. Mở rộng Cruise Context & Capabilities (`GET / PUT /api/cruise-plans/{cruiseId}/insurance`)
- Giữ nguyên toàn bộ 18 field hiện có của `CruiseInsuranceService.View` (tương thích ngược hoàn toàn cho Finance, CRM coordinator và OPS được phân công).
- Bổ sung 2 object mới: `context` và `capabilities`, đồng thời mỗi phần tử trong `optionalAddons[]` (và `GET /POST /PUT /POST .../retire` trên `/optional-addons`) có thêm `canUpdate`, `canRetire`, `blockers[]`.
- **Response JSON mẫu sau khi `PUT /api/cruise-plans/{cruiseId}/insurance/baseline` thành công:**
  ```json
  {
    "success": true,
    "data": {
      "programFingerprint": "a1b2c3...64-hex",
      "selectionId": "UUID",
      "current": true,
      "revision": 1,
      "supplierId": "UUID",
      "supplierName": "Bảo hiểm PVI",
      "planCode": "BH-PVI-VN-L-B",
      "riskLevel": "LOW",
      "assessmentNote": "Đã kiểm tra chứng từ bảo hiểm cơ sở",
      "premiumPerPersonDayVnd": 35000.0000,
      "sumInsuredVnd": 200000000.0000,
      "validFrom": "2026-12-19T08:00:00Z",
      "validTo": "2026-12-23T17:00:00Z",
      "policyReference": "POL-BASE-001",
      "coverageTerms": "...",
      "exclusions": "...",
      "status": "CONFIRMED",
      "optionalAddons": [
        {
          "selectionId": "UUID",
          "cruiseId": "UUID",
          "supplierId": "UUID",
          "planCode": "BH-PVI-VN-L-O",
          "premiumPerPersonDayVnd": 25000.0000,
          "sumInsuredVnd": 150000000.0000,
          "validFrom": "2026-12-19T08:00:00Z",
          "validTo": "2026-12-23T17:00:00Z",
          "policyReference": "POL-OPT-001",
          "coverageTerms": "...",
          "exclusions": "...",
          "status": "CONFIRMED",
          "revision": 2,
          "canUpdate": true,
          "canRetire": true,
          "blockers": []
        }
      ],
      "context": {
        "cruiseId": "6e48faf9-68fc-429d-bae4-3dddc553c34d",
        "cruiseCode": "CR-2026-001",
        "cruiseName": "Hành trình Vịnh Hạ Long 3N2Đ",
        "plannedScope": "DOMESTIC",
        "cruiseStatus": "DRAFT",
        "departureAt": "2026-12-20T08:00:00Z",
        "returnAt": "2026-12-22T17:00:00Z",
        "staffingRequestId": "9a01b2c3-...",
        "workflowVersion": "V3",
        "workflowStatus": "PENDING_SHIP_REVIEW",
        "workflowRevision": 1,
        "asmHandoffStatus": "COMPLETED"
      },
      "capabilities": {
        "canConfirmBaseline": false,
        "baselineBlockers": ["INSURANCE_PROGRAM_NOT_READY"],
        "canCreateOptionalAddon": true,
        "optionalAddonBlockers": []
      }
    }
  }
  ```

### 3. Quy tắc phân biệt 4 loại Revision & Điều kiện Null
- **Không dùng lẫn 4 revision sau:**
  1. `view.revision`: revision của lựa chọn `BASELINE` (`CruiseInsuranceSelection`, bắt đầu từ `0` khi chưa có) → truyền vào `expectedRevision` của `PUT .../baseline`.
  2. `optionalAddon.revision`: revision của từng lựa chọn `OPTIONAL_ADDON` → truyền vào `expectedRevision` của `PUT .../optional-addons/{selectionId}` và `POST .../retire`.
  3. `plan.revision`: revision của gói tham chiếu `InsuranceReferencePlan` (từ `GET .../plan-options`) → truyền vào `expectedPlanRevision`.
  4. `context.workflowRevision`: revision của `StaffingRequest` (tăng `+1` khi `PUT .../baseline` chuyển `PENDING_FINANCE -> PENDING_SHIP_REVIEW`).
- **Điều kiện `null` (không sinh giá trị giả):**
  - `staffingRequestId`, `workflowVersion`, `workflowStatus`, `workflowRevision` = `null` nếu chuyến chưa tạo `StaffingRequest`.
  - `asmHandoffStatus` = `null` nếu CRM chưa gửi bàn giao ASM.
  - `plannedScope`, `departureAt`, `returnAt` = `null` nếu chuyến nháp chưa khai báo; khi có giá trị, `departureAt` và `returnAt` luôn là ISO-8601 kèm offset múi giờ.
  - `baselineSelectionId`, `baselineStatus`, `baselineRiskLevel`, `baselinePlanCode` = `null` (và `baselineRevision = 0`) khi chưa có baseline `CONFIRMED`.

### 4. Quy tắc Capability, Blocker & Quy trình Refresh FE sau Mutation
- **Các mã blocker / error code chuẩn (tái sử dụng nguyên trạng):**
  - `INSURANCE_FINANCE_SCOPE_FORBIDDEN`: không phải `FINANCE_OFFICER` được phân công chuyến (ví dụ CRM/OPS đọc chỉ xem).
  - `INSURANCE_READ_SCOPE_FORBIDDEN`: ngoài phạm vi đọc (Finance khác hoặc bị thu hồi phân công).
  - `INSURANCE_PROGRAM_NOT_READY`: ASM chưa `COMPLETED`, hồ sơ đã khóa hoặc chưa có `StaffingRequest` V3 đang `PENDING_FINANCE` (hoặc workflow legacy đang hoạt động).
  - `INSURANCE_PROGRAM_STALE`: `programFingerprint` hoặc `expectedRevision` baseline không khớp.
  - `INSURANCE_BASELINE_REQUIRED`: chưa có `BASELINE` `CONFIRMED` khớp `programFingerprint` hiện hành.
  - `INSURANCE_COVERAGE_INVALID`: thiếu hoặc sai khoảng thời gian `departureAt`/`returnAt`/`validFrom`/`validTo`.
  - `INSURANCE_PLAN_TERMS_CHANGED`, `OPTIONAL_INSURANCE_NOT_ACTIVE`, `OPTIONAL_INSURANCE_ALREADY_RETIRED`, `STALE_REVISION`.
- **Ghi nhận policy trạng thái chuyến với Optional Insurance:** Hiện tại BE cho phép Finance được phân công quản lý `OPTIONAL_ADDON` (create/update/retire) không phụ thuộc bước `PENDING_FINANCE`, miễn đáp ứng baseline hiện hành, risk khớp và thời hạn phủ chuyến; không tự áp dụng khóa mới cho trạng thái `PUBLISHED`/`IN_PROGRESS`/`COMPLETED`/`CANCELLED` và không sửa snapshot lịch sử khách đã mua.
- **Quy trình Refresh FE sau mutation:**
  1. Sau `PUT .../insurance/baseline`: cập nhật trực tiếp UI từ `response.data` (`context.workflowStatus = "PENDING_SHIP_REVIEW"`, `context.workflowRevision`, `capabilities.canConfirmBaseline = false`, `capabilities.canCreateOptionalAddon = true`) và invalidate cache `GET /api/cruise-plans/insurance/inbox`.
  2. Sau `POST` / `PUT` / `POST .../retire` trên `optional-addons`: gọi lại `GET /api/cruise-plans/{cruiseId}/insurance` (hoặc cập nhật danh sách từ response + invalidate inbox để cập nhật `activeOptionalAddonCount`).

---

## UI-03B — Điều Chỉnh Quy Mô Khách Dự Kiến Trên Chuyến Draft (2026-12-09)

### 1. Endpoint & Request DTO chính thức
- **Endpoint:** `PATCH /api/cruise/{cruiseId}/draft`
- **Phân quyền:** `CRUISE_UPDATE_DRAFT` (`@PreAuthorize("hasAuthority('CRUISE_UPDATE_DRAFT')")`) + kiểm tra phạm vi CRM phụ trách chuyến (`preparationCoordinator`, trừ `ADMIN`; ngoài phạm vi trả `403 CRUISE_SCOPE_FORBIDDEN`).
- **Request DTO (`CruiseUpdateDraftRequest` — giữ tương thích ngược hoàn toàn):**
  ```json
  {
    "expectedPassengerCount": 300,
    "expectedRevision": 12
  }
  ```
  - Chấp nhận alias `expectedPassengers`.
  - **Bỏ qua `expectedPassengerCount`** trong JSON: giữ nguyên giá trị hiện tại.
  - **Truyền `null`, `0`, hoặc số âm:** bị từ chối `422 INVALID_EXPECTED_PASSENGER_COUNT`.
  - **Truyền số thực (`300.5`) hoặc chuỗi (`"300"`):** bị từ chối `400` bởi `PassengerCountDeserializer`.
  - **Truyền đúng giá trị hiện tại (no-op):** trả `200 OK`, **không** tăng `revision`, **không** invalidate hồ sơ chuẩn bị (`passengerScaleImpact.changed = false`).

### 2. Lifecycle cho phép và không cho phép
- **Cho phép:** `CruiseStatus.DRAFT` khi chưa có đặt chỗ (`bookingCount == 0`) và `CruisePlanReview.status` chưa khóa (`null` / `DRAFT` / `WITHDRAWN` / `REVISION_REQUESTED`).
- **Không cho phép:**
  - `PUBLISHED`, `IN_PROGRESS`, `COMPLETED`, `CANCELLED` → `409 CRUISE_NOT_DRAFT`.
  - `CruisePlanReview.status` thuộc `SUBMITTED`, `APPROVED`, `REJECTED` → `409 CRUISE_PLAN_LOCKED`.
  - Đã có đặt chỗ → `409 CANNOT_MODIFY_COMMITTED_CRUISE_DIRECTLY` (hoặc `409 EXPECTED_PASSENGER_COUNT_BELOW_COMMITTED` nếu thấp hơn số khách đã ghi nhận/giữ chỗ).

### 3. Response DTO chính thức (`CruiseResponse` + `passengerScaleImpact`)
Giữ nguyên toàn bộ field của `CruiseResponse` (`expectedPassengerCount`, `expectedPassengers`, `revision`, `status`, ...) và bổ sung trường additive `passengerScaleImpact` (chỉ xuất hiện khi request có truyền `expectedPassengerCount`):
```json
{
  "success": true,
  "data": {
    "cruiseId": "6e48faf9-68fc-429d-bae4-3dddc553c34d",
    "cruiseCode": "CR-2026-001",
    "status": "DRAFT",
    "expectedPassengerCount": 300,
    "expectedPassengers": 300,
    "revision": 13,
    "passengerScaleImpact": {
      "previousExpectedPassengerCount": 600,
      "currentExpectedPassengerCount": 300,
      "changed": true,
      "workforceRequirementStatus": "MATCHED",
      "workforceRequirementCode": "PRD26-REQ-M",
      "workforceRequirementMaxPassengers": 350,
      "selectedWorkforceTeamCount": 1,
      "selectedTeamsStillEligible": true,
      "workforceBlockers": [],
      "invalidatedPreparationSections": ["SAFETY_CREW", "HOTEL_CABIN"],
      "reviewRequiredAreas": [
        "WORKFORCE_REQUIREMENTS",
        "WORKFORCE_TEAMS",
        "ECONOMICS_FORECAST",
        "PREPARATION_SECTIONS"
      ],
      "blockers": []
    }
  }
}
```

### 4. Tác động nghiệp vụ, Error Code & API FE cần gọi lại
- **Định biên & Đội nhân lực (`CruiseSupplierWorkforceService`):** `loadCruiseContextOrNull()` ưu tiên `Cruise.expected_passenger_count` (khi `> 0`, fallback `Ship.total_capacity` khi null). Mọi đội/phân công đã chọn được **bảo toàn** (không tự hủy/đổi); nếu đội đã chọn không còn đáp ứng quy mô mới, `workforceBlockers` báo `WORKFORCE_TEAM_PASSENGER_CAPACITY_EXCEEDED:<code>` và `selectedTeamsStillEligible = false`. Không chặn cập nhật nếu chưa có đội phù hợp.
- **Kinh tế & Bằng chứng chuẩn bị:**
  - `economicsForecast` & `supplyCostSummary` tự tính lại các thành phần biến đổi phụ thuộc quy mô khách, giữ nguyên hợp đồng/giá/cam kết đã xác nhận.
  - Chỉ invalidate có chọn lọc `SAFETY_CREW` và `HOTEL_CABIN` (nếu đang `SUBMITTED`/`CONFIRMED` → `STALE`); giữ nguyên `TECHNICAL_NAUTICAL` và `ENTERTAINMENT_SHORE`.
  - `CruiseMainflowService.planSnapshot()` tự cập nhật fingerprint theo `expected_passenger_count` mới.
- **Error codes:** `400` (non-integer), `403 CRUISE_SCOPE_FORBIDDEN`, `409 CRUISE_NOT_DRAFT`, `409 CRUISE_PLAN_LOCKED`, `409 CANNOT_MODIFY_COMMITTED_CRUISE_DIRECTLY`, `409 EXPECTED_PASSENGER_COUNT_BELOW_COMMITTED`, `409 SHIP_CAPACITY_INSUFFICIENT`, `409 STALE_REVISION`, `422 INVALID_EXPECTED_PASSENGER_COUNT`.
- **API FE cần gọi lại sau khi `PATCH /api/cruise/{cruiseId}/draft` thành công (`changed = true`):**
  1. `GET /api/cruise-plans/{cruiseId}/supplier-workforce` (đọc lại định biên mới, danh sách đội đã chọn và blocker).
  2. `GET /api/cruise-plans/{cruiseId}/supplier-workforce/teams` (tải lại danh sách đội đủ điều kiện theo quy mô khách mới).
  3. `GET /api/cruise-plans/{cruiseId}/economics-forecast` (tải lại dự toán theo quy mô khách mới).
  4. `GET /api/cruise-plans/{cruiseId}` (nếu đang mở màn tổng quan/readiness để đồng bộ `revision` và `preparationSections`).

---

## Hoàn thiện Dự báo Kinh tế, Cơ cấu Phòng & Gói Dịch vụ (2026-12-09)

### 1. Tồn kho phòng theo hạng cho CRM (`GET /api/cruise/{cruiseId}/inventory-summary`)
- **Phân quyền:** `hasAnyAuthority('CRUISE_READ', 'BOOKING_READ', 'CRUISE_PREPARATION_SUBMIT', 'CRUISE_PREPARATION_CONFIRM')` — **không yêu cầu `CABIN_READ`**.
- **Field additive trên từng phần tử `cabinTypeInventory[]` (`CabinTypeInventoryItem`):**
  - `availableSingleCabins`: số phòng `AVAILABLE` hợp lệ có `capacity = 1` và `minimum_occupancy = 1`.
  - `availableDoubleCabins`: số phòng `AVAILABLE` hợp lệ có `capacity >= 2` và `minimum_occupancy BETWEEN 1 AND 2`.
  - `maxForecastRooms`: số phòng tối đa hợp lệ để lập cơ cấu dự báo (`availableSingleCabins + availableDoubleCabins`, loại trừ `MAINTENANCE`, `OUT_OF_SERVICE`, `OCCUPIED`).
  - `maxForecastPassengers`: sức chứa thực tế tối đa (`availableSingleCabins + 2 × availableDoubleCabins`, tối đa 2 khách/phòng, **không** nhân dư khi cùng hạng có cả phòng 1 khách và 2 khách).

### 2. Giả định dự báo (`GET / PUT /api/cruises/{cruiseId}/preparation/economics-assumption`)
- **Bỏ yêu cầu nhập tay `forecastAvgOccupancy`:** BE tự tính `derivedAvgOccupancy = expectedPassengerCount / totalPlannedRooms` (làm tròn 2 chữ số thập phân) khi cơ cấu phòng hợp lệ.
- **Đề xuất gói dịch vụ (`SERVICE_BUNDLE`):**
  - `suggestedPackageCount` mặc định bằng tổng số phòng dự kiến có khách (`totalPlannedRooms`) khi hợp lệ (ví dụ 350 phòng & 600 khách → `suggestedPackageCount = 350`).
  - Cho phép CRM nhập `forecastPackageCount = 0` (không dự kiến bán gói → `packagePriceBasis = "NONE"`, `packageRevenueVnd = 0`).
  - Cho phép điều chỉnh trong khoảng `0..expectedPassengerCount`; nếu có đúng 1 gói `SERVICE_BUNDLE` trên chuyến (tự áp dụng voucher tự động không yêu cầu mã nếu có) thì tự lấy giá thuần; nếu có nhiều gói mà chưa truyền `forecastPackageNetVnd` sẽ trả `422 FORECAST_MULTI_PACKAGE_PRICE_REQUIRED` (**không** tự lấy trung bình giá).
  - Response bổ sung `derivedAvgOccupancy`, `suggestedPackageCount`, `packageOptions[]`, `blockers[]`.
- **Validation chặt trước khi ghi DB (`PUT /economics-assumption` — không lưu dữ liệu sai rồi trả `INCOMPLETE`):**
  - `403 PREPARATION_BUDGET_EDIT_FORBIDDEN`, `409 STALE_REVISION`.
  - `422 FORECAST_CABIN_TYPE_INVALID`, `422 FORECAST_CABIN_TYPE_DUPLICATE`, `422 FORECAST_ROOM_COUNT_INVALID`, `422 FORECAST_ROOMS_EXCEED_AVAILABLE`, `422 FORECAST_ROOMS_EXCEED_PASSENGERS`, `422 FORECAST_CAPACITY_INSUFFICIENT`, `422 FORECAST_BELOW_MINIMUM_OCCUPANCY`, `422 FORECAST_EXPECTED_PASSENGERS_REQUIRED`, `422 FORECAST_PACKAGE_COUNT_INVALID`, `422 FORECAST_PACKAGE_PRICE_INVALID`, `422 FORECAST_PACKAGE_PRICE_REQUIRED`, `422 FORECAST_MULTI_PACKAGE_PRICE_REQUIRED`, `422 FORECAST_MINIMUM_PASSENGERS_INVALID`, `422 FORECAST_AMOUNT_INVALID`.
  - Cho phép lưu nháp khi chưa nhập cơ cấu phòng (`forecastRoomsByType` rỗng/null), nhưng dự báo sẽ mang trạng thái `INCOMPLETE` kèm blocker `FORECAST_ROOM_MIX_REQUIRED`.

### 3. Dự báo kinh tế chuẩn hóa (`GET /api/cruises/{cruiseId}/preparation/economics-forecast`)
- **Giữ nguyên 11 field cũ và bổ sung canonical breakdown:**
  - Doanh thu: `roomRevenueVnd`, `packageRevenueVnd`, `ancillaryRevenueVnd`, `projectedMenuRevenueVnd`, `totalRevenueVnd`.
  - Chi phí & Lợi nhuận: `fixedVnd`, `variablePerPassengerVnd`, `projectedCostVnd`, `projectedProfitVnd`, `profitMarginPercent` (đã chống tính trùng dòng chi phí nhân lực thủ công với hợp đồng nhân lực `ALL_IN`).
  - Cơ cấu & Điểm hòa vốn: `derivedAvgOccupancy`, `plannedRoomsTotal`, `plannedRoomMaxCapacity`, `suggestedPackageCount`, `packagePriceBasis`, `breakEvenPassengers`, `minimumOperationalPassengers`, `breakEvenNote`, `blockers[]`.
- **Readiness & Final Approval (`CruiseMainflowService`):** Khi chuyến đã có `CruiseEconomicsAssumption` nhưng dữ liệu bị stale/mâu thuẫn sau khi đổi số khách hoặc giá phòng stale, `planBlockers` tự trả `ECONOMICS_FORECAST_INVALID` để chặn duyệt.
- **UI-03B (`PATCH /api/cruise/{cruiseId}/draft`):** Khi `expectedPassengerCount` thay đổi, BE **không** tự xóa/sửa cơ cấu phòng đã lưu mà đưa các blocker kinh tế phát sinh vào `passengerScaleImpact.blockers[]` để FE yêu cầu rà soát và refresh 3 API: `inventory-summary`, `economics-assumption`, `economics-forecast`.

