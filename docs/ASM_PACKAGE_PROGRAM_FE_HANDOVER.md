# Bàn giao FE · Gói du thuyền và chương trình chuyến

Phạm vi là workspace của Activity & Service Manager. Nút kiểm tra dùng chung cho cả chuyến. Màn hình vẫn sử dụng các thẻ gói, giá, quyền lợi và trạng thái hiện có.

Mã FE đã rà tại commit `290057a62e927be78315735df869741e88b3f5cb`. `DepartureCruisePackages.tsx` hiện gọi thao tác tự động liên kết cho từng gói qua `src/domain/cruise-package/api.ts`. `CruisePrograms.tsx` có panel `PackageCoverageWorkspace.tsx` thuộc luồng gói dự kiến. Nút mới thuộc tab **Gói du thuyền và giá bán**, bên trên danh sách gói của chuyến.

## 1. Truy cập Gói du thuyền và giá bán

Hiển thị danh sách gói của chuyến và nút **Kiểm tra và bổ sung dịch vụ, hoạt động**. Giữ các thao tác quản lý gói, giá và quyền lợi đang có. Nếu chuyến chưa có gói, hướng người dùng tới **Thêm gói du thuyền**.

**API.** `GET /api/cruise/{cruiseId}/cruise-package-offers` trả `data[]` dạng OfferView. Dùng `offer.id`, `template.version.name`, `template.benefits`, `bindings`, `prices` và `eligibility` để dựng các thẻ hiện hành. `GET .../context` cung cấp `canConfigure` và các quyền giá cho các thao tác hiện có.

## 2. Lựa chọn và liên kết gói

Activity Manager chọn mẫu và cấu hình gói trong form hiện hành. Dùng nút thêm gói hiện có để lưu. Trong lúc gửi, khóa nút xác nhận để tránh gửi lặp. Giữ nguyên form và các lựa chọn nếu lưu thất bại.

**API.** `POST /api/cruise/{cruiseId}/cruise-package-offers` nhận `templateVersionId`, `logicalCategory`, `logicalCategoryId`, `proposedCabinType`, `salesStart` và `salesEnd`. Tất cả là trường bắt buộc. Thành công trả `data` dạng OfferView. Thay phiên bản dùng `POST .../{offerId}/upgrade-version` với `{ "expectedRevision": 4, "offer": { ... } }`, trong đó `offer` có cùng kiểu request.

Ví dụ body cho lần thêm gói. Dùng các ID từ mẫu và hạng cabin trên chuyến.

```json
{
  "templateVersionId": "10000000-0000-4000-8000-000000000001",
  "logicalCategory": "Phòng hướng biển",
  "logicalCategoryId": "10000000-0000-4000-8000-000000000007",
  "proposedCabinType": "OCEAN_VIEW",
  "salesStart": "2026-12-03T08:00:00+07:00",
  "salesEnd": "2026-12-17T17:00:00+07:00"
}
```

Dùng `data.offer.id` và `data.offer.revision` sau thành công. API giá, duyệt, phát hành và liên kết quyền lợi thủ công tiếp tục dùng client hiện hành.

## 3. Kiểm tra tour khi liên kết

Backend kiểm tra các tour trong mẫu tại thời điểm lưu gói. Nếu thiếu tour, giữ form mở và nêu rõ tên gói cùng các tour thiếu. Cho phép chọn gói khác hoặc mở màn hình quản lý mẫu gói hiện tại. Khi đủ tour, đóng form và làm mới danh sách gói. Nếu một quyền lợi chỉ có một lần phục vụ phù hợp, BE có thể gắn ngay khi áp dụng gói. Nếu có nhiều lần phục vụ, giữ chức năng liên kết thủ công hiện tại để Activity Manager chọn đúng suất.

**API.** Đọc lỗi 422 `FARE_PACKAGE_SHORE_TOURS_MISSING` từ lần lưu gói. Hiển thị `error` và dùng `details.packageName`, `details.missingTours[].name` để dựng danh sách tour.

```json
{
  "success": false,
  "code": "FARE_PACKAGE_SHORE_TOURS_MISSING",
  "error": "Không thể áp dụng gói Luxury vì chuyến chưa có tour Tham quan đảo Cát Bà. Vui lòng lựa chọn gói khác hoặc điều chỉnh thông tin gói du thuyền.",
  "details": {
    "templateVersionId": "10000000-0000-4000-8000-000000000001",
    "packageName": "Luxury",
    "missingTours": [
      { "id": "10000000-0000-4000-8000-000000000002", "name": "Tham quan đảo Cát Bà" }
    ]
  }
}
```

## 4. Nhấn Kiểm tra và bổ sung dịch vụ, hoạt động

Từ tab gói, nhấn nút kiểm tra để mở modal. Hiển thị trạng thái đang tải, sau đó hiện kết quả theo chuyến. Nếu kết nối lỗi, giữ trang gói và cho phép kiểm tra lại.

**API.** `GET /api/cruise/{cruiseId}/cruise-package-offers/program-check`. Không có request body. Dùng `data.cruiseRevision` khi lưu, `data.canUpdate` để hiện nút bổ sung và `data.items` để dựng modal. Kết quả chỉ gồm thành phần chưa có trên chuyến, nên FE dùng trực tiếp thay vì tự so sánh các liên kết quyền lợi.

## 5. Xem danh sách thành phần còn thiếu

Hiển thị hai nhóm **Dịch vụ chưa được bổ sung** và **Hoạt động chưa được bổ sung**. Gắn nhãn **Trên tàu** cho `ACTIVITY`. Hợp đồng gói hiện dùng `EXCURSION` cho tour tại điểm dừng và xử lý loại này ở bước 3. Mỗi dòng hiển thị tên, loại hoạt động nếu có, và các gói sử dụng. Một thành phần dùng chung chỉ xuất hiện một lần. Dòng trống toàn bộ thì hiện “Tất cả dịch vụ và hoạt động thuộc các gói du thuyền đã được bổ sung vào chuyến.” và nút **Đóng**.

**API.** `resourceType` phân nhóm `SERVICE` và `ACTIVITY`. `resourceId` là ID danh mục. `resourceName` là tên dòng và `targets[].offerName` là tên gói. Nếu cùng tên gói xuất hiện nhiều lần, dùng `offerId` làm khóa hiển thị.

```json
{
  "success": true,
  "data": {
    "cruiseRevision": 12,
    "canUpdate": true,
    "items": [
      {
        "resourceType": "SERVICE",
        "resourceId": "10000000-0000-4000-8000-000000000003",
        "resourceName": "Massage",
        "requiresSchedule": true,
        "targets": [
          {
            "offerId": "10000000-0000-4000-8000-000000000004",
            "offerRevision": 3,
            "benefitId": "10000000-0000-4000-8000-000000000005",
            "offerName": "Premium"
          }
        ]
      }
    ]
  }
}
```

## 6. Nhấn Bổ sung

Khi còn mục thiếu và có quyền chỉnh sửa, hiện nút **Bổ sung** cạnh **Đóng**. Mở drawer lớn từ dữ liệu đã có trong modal để người dùng tiếp tục. Giữ dữ liệu đọc để dựng form và kiểm tra phiên bản ở bước lưu.

## 7. Mở form Dịch vụ và Hoạt động

Đưa toàn bộ mục thiếu vào form. Dùng một nhóm có thể thu gọn cho mỗi thành phần. Hoạt động trên bờ đã xác định theo lịch trình được xử lý ở bước chọn gói.

**API.** Dùng lại chính `data.items` đã lấy. Có thể tải cấu hình bằng `GET /api/servicepackage/services/{resourceId}` hoặc `GET /api/activities/{resourceId}`, tùy nhóm. Dùng `capacity` và `defaultRequiredStaff` từ dịch vụ hoặc `capacity` và `requiredStaffCount` từ hoạt động khi có giá trị. Với danh mục có đủ giờ nguồn, có thể dùng chênh lệch từ `startTime` đến `endTime` để gợi ý thời lượng. Khi không có mặc định, để người dùng nhập.

## 8. Nhập thông tin cần thiết

Dùng lại các control ngày giờ, khu vực, boong, sức chứa và nhân sự. Điền trước dữ liệu mặc định hiện có. Chỉ hiện thông tin lịch cho dịch vụ cần đặt lịch. Nhãn **Sức chứa khách** và **Số nhân viên yêu cầu** cần tách rõ. Ghi chú đề xuất boong dùng riêng cho xử lý bố trí. Hiển thị giờ theo chuyến, định dạng 24 giờ.

**API.** `GET /api/cruise-plans/{cruiseId}/program-options` cung cấp `decks`, `cabins`, `activityAreas`, `services` và `suppliers` để dựng dropdown phù hợp.

| Dòng | Trường gửi |
|---|---|
| Dịch vụ | `serviceDeckId` và `serviceLocationNote` bắt buộc cho dịch vụ còn thiếu. Ghi chú tối đa 500 ký tự. |
| Dịch vụ có `requiresSchedule=true` | Thêm `serviceSchedule`. Bắt buộc `startsAt`, `endsAt`, `location`, `capacity`. Tùy chọn `requiredStaffCount`, `supplierId`. |
| Hoạt động | `activitySchedule` có `startTime`, `endTime`, `location` bắt buộc. Có thể gửi `areaId`, `deckId`, `cabinId`, `capacity`, `requiredStaffCount` và `meetingPoint` theo cấu hình. |

Gửi ngày giờ ISO-8601 có múi giờ. Sức chứa và nhân sự là số nguyên dương khi được cung cấp.

## 9. Nhấn Cập nhật

Gửi một lần cho các thành phần cần bổ sung. Giữ form mở nếu có lỗi. Đưa lỗi vào nhóm và trường tương ứng nếu response xác định được trường. Với dữ liệu đã thay đổi, tải lại danh sách thiếu và giữ các giá trị đã nhập để người dùng đối chiếu trước khi gửi lại.

**API.** `POST /api/cruise/{cruiseId}/cruise-package-offers/program-update`. Gửi `expectedCruiseRevision` và từ 1 đến 200 item. Mỗi item gửi `resourceType`, `resourceId` và đủ đích `offerId`, `offerRevision`, `benefitId` từ kết quả GET, rồi thêm trường tương ứng trong bảng ở bước 8.

```json
{
  "expectedCruiseRevision": 12,
  "items": [
    {
      "resourceType": "SERVICE",
      "resourceId": "10000000-0000-4000-8000-000000000003",
      "targets": [
        {
          "offerId": "10000000-0000-4000-8000-000000000004",
          "offerRevision": 3,
          "benefitId": "10000000-0000-4000-8000-000000000005"
        }
      ],
      "serviceDeckId": "10000000-0000-4000-8000-000000000006",
      "serviceLocationNote": "Đề xuất khu vực massage ở boong 2.",
      "serviceSchedule": {
        "startsAt": "2026-12-18T14:00:00+07:00",
        "endsAt": "2026-12-18T16:00:00+07:00",
        "location": "Khu spa",
        "capacity": 4,
        "requiredStaffCount": 2
      }
    }
  ]
}
```

`VALIDATION_FAILED` có thể kèm `details` định vị các trường theo chỉ số item. Lỗi từng dòng có thể trả `details.resourceType`, `details.resourceId`, `details.resourceName` và `details.field`. Với 409 `STALE_REVISION` hoặc `FARE_PROGRAM_STALE`, thực hiện GET lại và giữ bản nháp. Với lỗi phạm vi hoặc quyền, hiển thị thông báo, giữ form và khóa cập nhật đến khi quyền được xác nhận. Lỗi `FARE_PROGRAM_ACTION_INVALID` trả 422 khi nhóm hành động hoặc giá trị nhập chưa phù hợp. Lỗi gắn tour thủ công `FARE_SHORE_TOUR_MISMATCH` yêu cầu chọn suất của đúng nguồn tour và đúng điểm dừng thuộc chuyến.

## 10. Quay lại trang gói rồi kiểm tra kết quả

Khi lưu thành công, đóng form và tải lại gói, dịch vụ, hoạt động. Hiện thông báo thành công. Kiểm tra lại để xác nhận các dòng đã lưu được loại khỏi kết quả. Một đề xuất boong đang chờ hợp lệ hoặc một ca dịch vụ đã có được tính là thành phần đã có trên chuyến. Modal rỗng chỉ xác nhận bước đối chiếu hiện diện. Nếu bước bàn giao báo thiếu ca phục vụ khả dụng hoặc có lỗi ở thành phần đã thiết lập, sửa tại màn hình chương trình hiện hành. Nếu có đề xuất boong, cho biết trạng thái đang chờ Ship Manager theo quy trình hiện tại. Activity Manager tiếp tục xác nhận hoàn tất qua luồng bàn giao.

**API.** POST trả `ProgramCheck` mới. Ví dụ thành công hết mục thiếu là `{"success":true,"data":{"cruiseRevision":13,"canUpdate":true,"items":[]}}`. Tải lại GET danh sách gói, GET `/api/cruise-plans/{cruiseId}/activities`, GET `/api/cruise-plans/{cruiseId}/serving-windows` và GET `/api/cruise/{cruiseId}/service-locations` ở các tab tương ứng. Quy trình hoàn tất ASM hiện hành tiếp tục dùng `PUT /api/cruise-work/{cruiseId}/ASM`. Nếu bị chặn, hiển thị danh sách `details.issues` từ lỗi 422 `ITINERARY_PROGRAMS_INCOMPLETE`. Mỗi issue có `code`, `kind`, `id` và `message`. `PACKAGE_PROGRAM_COMPONENT_MISSING` chỉ ra dịch vụ hoặc hoạt động còn thiếu. `PACKAGE_SHORE_TOUR_MISSING` chỉ ra tour bắt buộc đã mất khỏi lịch trình hoặc thuộc gói được áp dụng trước thay đổi này.
