# Bàn giao chương trình, kiểm tra tàu và bố trí nhân sự

Các URL dưới đây tính từ context path của API. Dùng [xác thực Bearer](BEARER-AUTHENTICATION.md) và principal hiện hành để xác định vai trò và phạm vi chuyến. Gửi `expectedRevision` từ yêu cầu vừa đọc khi xác nhận hoặc trả lại.

```mermaid
sequenceDiagram
    actor Planner as Quản lý lịch trình
    actor ASM as Quản lý dịch vụ và hoạt động
    actor Ship as Quản lý tàu
    actor HR as Nhân sự
    actor Ops as Vận hành
    participant API as StaffingWorkflowController
    participant WF as StaffingWorkflowService
    participant Handoff as CruiseWorkHandoffService
    participant DB as PostgreSQL
    Planner->>API: Gửi yêu cầu và revision lịch trình
    API->>WF: submit
    WF->>DB: Khóa chuyến và tạo yêu cầu
    alt Chương trình cần bổ sung
        WF->>Handoff: Giao việc cho ASM
        WF-->>Planner: PENDING_ASM và revision
        ASM->>Handoff: Nhận việc và bổ sung chương trình
        ASM->>Handoff: Hoàn tất công việc
        Handoff->>DB: Kiểm tra chương trình trong giao dịch
        alt Chương trình còn thiếu
            Handoff-->>ASM: Phản hồi lỗi và giữ yêu cầu
        else Chương trình đạt
            Handoff->>WF: Tự chuyển sang quản lý tàu
            WF->>DB: Ghi PENDING_SHIP_REVIEW và lịch sử
        end
    else Chương trình đã hoàn tất và còn hợp lệ
        WF->>DB: Ghi PENDING_SHIP_REVIEW
        WF-->>Planner: Yêu cầu chờ quản lý tàu
    end
    Ship->>API: Đọc inbox và review-details
    API->>WF: inbox và reviewDetails
    WF->>DB: Đọc chuyến, cabin, khu vực và terminal
    WF-->>Ship: Dữ liệu rà soát và dịch vụ trên tàu
    Ship->>API: PUT service-placements theo dịch vụ
    API->>WF: Kiểm tra phạm vi yêu cầu và trạng thái
    WF->>DB: Lưu liên kết mới, giữ các cấu hình đã bị tắt
    Ship->>API: SHIP_CHECKED
    API->>WF: transition
    WF->>DB: Khóa chuyến và yêu cầu, kiểm tra POS
    alt Còn khu vực hoặc dịch vụ trên tàu thiếu bố trí POS
        WF-->>Ship: 409
    else Đủ POS
        WF->>DB: Ghi SENT_TO_HR, lịch sử và thông báo quản lý chuyến
        WF-->>Ship: SENT_TO_HR và revision mới
    end
    HR->>API: HR_SUBMITTED sau khi bố trí
    API->>WF: transition
    WF->>DB: Kiểm tra số lượng, khu vực và hoạt động
    alt Thiếu nhân sự
        WF-->>HR: 409
    else Đủ nhân sự
        WF->>DB: Ghi HR_SUBMITTED và lịch sử
        WF-->>HR: Revision mới
    end
    Ship->>API: Đọc roster theo nhân viên và SHIP_CONFIRMED
    API->>WF: reviewDetails và transition
    WF->>DB: Đọc roster, kiểm tra và ghi SHIP_CONFIRMED
    HR->>API: HR_APPROVED hoặc trả lại một phần
    API->>WF: transition
    alt Duyệt HR
        WF->>DB: Ghi HR_APPROVED, phát hành vào inbox vận hành
        Ops->>API: Đọc inbox và OPS_APPROVED
        API->>WF: transition
        WF->>DB: Kiểm tra lại và ghi OPS_APPROVED
    else HR_RETURN_SHIP kèm lý do
        WF->>DB: Ghi PENDING_SHIP_REVIEW
    else HR_RETURN_STAFF kèm lý do
        WF->>DB: Ghi SENT_TO_HR
    end
```

Khi bị trả lại, đọc revision mới và thực hiện tiếp từ phần được chọn. Các thao tác đang xử lý cùng lúc hoặc dùng revision đã cũ bị kiểm tra trước khi ghi. Lịch sử lưu người thao tác và lý do.

## Điều kiện kiểm tra và trường hợp phải làm lại

- Quản lý lịch trình phải là quản lý chuyến phụ trách. Quản lý tàu phải là người quản lý tàu theo hồ sơ tàu hoặc được phân công quản lý tàu cho chuyến. Dùng API cabin theo quyền hiện hành. Đọc thông báo bằng API thông báo cá nhân.
- Kiểm tra tàu yêu cầu tàu có trạng thái READY hoặc IN_SERVICE, có cabin AVAILABLE hoặc OCCUPIED và có mô hình READY hiện hành. Mỗi khu vực phục vụ trong mô hình cần ít nhất một POS đang bật và liên kết đang bật. Lần xác nhận lưu cấu hình POS đã kiểm tra. Nếu mô hình, khu vực hoặc liên kết thay đổi, các bước duyệt tiếp theo yêu cầu quản lý tàu kiểm tra lại. HR có thể trả về phần tàu từ hàng chờ HR hoặc sau khi rà soát và có thể mở lại kết quả đã duyệt nếu cấu hình tàu đã thay đổi.
- HR dùng API phân công theo khu vực và ca hoạt động. Khi gửi, hệ thống kiểm tra định mức dịch vụ, ít nhất một bố trí khu vực còn hiệu lực cho mỗi khu vực phục vụ và ít nhất một người đang hoạt động cho mỗi hoạt động đã lên lịch. Nhân viên có thể có nhiều nhiệm vụ hoặc chưa được gắn khu vực.
- Ở workflow V2, HR cần gán một thành viên chuyến ACTIVE với `role_in_cruise=OPERATIONS_MANAGER` (tài khoản có cùng system role) trước `HR_SUBMITTED`; `CAPTAIN` là vai trò lái tàu và không thay thế. Thiếu vai trò trả `STAFFING_OPERATIONS_MANAGER_REQUIRED` và giữ nguyên trạng thái.
- Ứng viên và roster staffing trả trường `fullName` từ Employee; `CruiseStaffResponse.fullName` cũng dùng tên nhân viên. UI dùng trường này để hiển thị thay cho username/email hoặc mã nhân viên. Khi thiếu hồ sơ Employee, API giữ fallback tên hiển thị tương thích hiện hành.
- Bố trí khu vực thay đổi sau lần gửi HR có thể đưa yêu cầu về SENT_TO_HR và vô hiệu hóa kết quả kiểm tra SAFETY_CREW. Các API chuẩn bị, mở bán và khởi hành sử dụng lại điều kiện nhân sự đã được vận hành duyệt.
- Yêu cầu đã tồn tại trước migration tiếp tục theo nhánh có PLANNER_CONFIRMED. Yêu cầu mới có shipReviewWorkflow và sử dụng bước HR_APPROVED trước vận hành.

## Điểm tích hợp giao diện

1. Quản lý lịch trình dùng POST /cruises/{cruiseId}/staffing-requests. Trong giai đoạn PENDING_ASM, mở hàng chờ của ASM bằng GET /cruise-work/inbox.
2. ASM dùng PUT /cruise-work/{cruiseId}/ASM với ACCEPT và phiên bản công việc. Bổ sung ca phục vụ, hoạt động trên tàu và tour bờ trong nhóm API /cruise-plans/{cruiseId}. Gửi COMPLETE kèm phiên bản hiện hành và nội dung hoàn tất để tự bàn giao.
3. Quản lý tàu dùng GET /cruises/staffing-requests/inbox và mở review-details. Gửi PUT area-pos với terminalId và expectedRevision hoặc PUT service-placements với areaId, terminalId và expectedRevision. Dùng revision trả về từ lần thay đổi gần nhất khi xác nhận SHIP_CHECKED.
4. Sau khi kiểm tra độ phủ POS theo khu vực và dịch vụ, hệ thống ghi SENT_TO_HR và thông báo cá nhân cho quản lý chuyến. Điều kiện bố trí dịch vụ được kiểm tra lại trong các bước duyệt nhân sự.

## Thành phần bắt buộc của gói trong kiểm tra ASM

API program context trả danh sách vấn đề về các thành phần bắt buộc chưa có trên chuyến. Action COMPLETE kiểm tra lại ở phía máy chủ khi giữ khóa chuyến và rollback nếu còn vấn đề. Khi tạo yêu cầu nhân sự, bước kiểm tra lại ASM đã hoàn tất sử dụng cùng dữ liệu. [Xem luồng gói và chương trình](ASM-PACKAGE-PROGRAM-FLOWS.md#hoàn-tất-asm)

## Phân tách đề xuất ASM và phân công thực tế của Quản lý tàu (Prompt 04 / Contract bàn giao Prompt 05)

- Đề xuất vị trí dịch vụ của ASM (`CruiseServiceLocationRequest`: `deckName`, `note`, `status`) chỉ mang tính tham khảo. Quản lý tàu có toàn quyền chọn boong, khu vực phục vụ và máy POS thực tế hợp lệ trên cùng tàu (kể cả khác boong ASM gợi ý) trong giai đoạn `PENDING_SHIP_REVIEW`.
- Trong `StaffingWorkflowService.placeV2`:
  - `PUT /cruises/staffing-requests/{requestId}/areas/{areaId}/pos`: xác thực khu vực đang mở thuộc `StaffingV2EligibleArea` và máy POS đang bật có quyền `SERVICE_READ`, tạo liên kết `PosTerminalArea` còn thiếu (không tự bật lại liên kết đã bị tắt `POS_AREA_LINK_DISABLED`) rồi gán `terminal_id` cho `StaffingActiveArea`.
  - `PUT /cruises/staffing-requests/{requestId}/services/{serviceId}/placement`: suy ra `deck_id` thực tế từ khu vực được chọn (không dùng `deck_id` đề xuất của ASM), tự tạo `DeckServiceAssignment` (trên boong thực tế) và `AreaServiceAssignment` còn thiếu (không tự bật lại cấu hình đã tắt `POS_AREA_SERVICE_DISABLED`), kiểm tra lại quyền qua view `StaffingPlannedServicePlacement` (`STAFFING_SERVICE_POS_PERMISSION_REQUIRED`) rồi ghi `StaffingServicePlacement`. Toàn bộ thao tác nằm trong một `@Transactional`; mọi lỗi 409/403 đều rollback toàn phần.
  - Lưu ý phạm vi dữ liệu: `DeckServiceAssignment`, `AreaServiceAssignment` và `PosTerminalArea` là bảng cấp tàu/khu vực dùng chung giữa các chuyến trên cùng tàu.
- Khóa endpoint xác nhận boong riêng lẻ (`PUT /cruises/{cruiseId}/service-locations/{serviceId}/review`):
  - `confirm=true`: không còn gọi `deckServices.assign(...)` theo boong đề xuất; trả `409 SERVICE_LOCATION_ASSIGNMENT_REQUIRED` nếu dịch vụ chưa có phân công thực tế hợp lệ trong `StaffingServicePlacement` + `StaffingPlannedServicePlacement`.
  - `confirm=false`: nếu chuyến đã có `StaffingRequest` đang mở (`asm_program_workflow=true`) vượt qua `PENDING_ASM`, trả `409 HANDOFF_MANAGED_BY_STAFFING` (kèm `assignmentRequestId`, `staffingStatus`) để Quản lý tàu dùng `POST /cruises/staffing-requests/{requestId}/SHIP_RETURN_ASM` mở lại quyền chỉnh sửa cho ASM.
- Các trường additive bàn giao cho UI Prompt 05 (tương thích ngược với các consumer cũ):
  - `GET /cruises/service-locations/inbox` (`InboxItem`): bổ sung `shipId`, `shipName`, `departureAt`, `returnAt`.
  - `GET /cruises/{cruiseId}/service-locations` (`View`): bổ sung `assignmentRequestId` (nullable), `canAssign` (boolean), `assignmentBlocker` (`STAFFING_REQUEST_REQUIRED` | `ASM_COMPLETION_REQUIRED` | `STAFFING_STAGE_LOCKED` | `SHIP_MANAGER_ASSIGNMENT_REQUIRED` | `CRUISE_NOT_EDITABLE` | `null`). Endpoint `GET` là read-only tuyệt đối, không bao giờ tự tạo `StaffingRequest`.
  - `GET /cruises/{cruiseId}/service-locations` (`Request.actualPlacement`): nullable `{ deckId, deckName, areaId, areaName, terminalId, terminalName, valid }`. Đề xuất `CONFIRMED` lịch sử không có `StaffingServicePlacement` trả `actualPlacement: null`.
  - `GET /cruises/staffing-requests/{requestId}/review-details` (`PlannedService.assignmentOptions[]`): danh sách `{ deckId, deckName, areaId, areaName, terminalId, terminalName, assignable, blockers[], availableActions[] }` với blockers (`ACTIVITY_AREA_CONFLICT`, `SERVICE_POS_PERMISSION_REQUIRED`, `POS_AREA_LINK_DISABLED`, `AREA_SERVICE_DISABLED`, `AREA_NOT_ACTIVE`, `AREA_POS_NOT_SELECTED`) và actions (`OPEN_AREA`, `ASSIGN_AREA_POS`, `ASSIGN_SERVICE`), giữ nguyên `eligiblePlacements` và `configuredPlacements`.

```json
{
  "assignmentRequestId": "11111111-1111-1111-1111-111111111111",
  "canAssign": true,
  "assignmentBlocker": null,
  "requests": [
    {
      "serviceId": "22222222-2222-2222-2222-222222222222",
      "serviceName": "Cocktail Lounge",
      "deckName": "Main Deck",
      "status": "CONFIRMED",
      "note": "Gợi ý Boong A",
      "actualPlacement": {
        "deckId": "33333333-3333-3333-3333-333333333333",
        "deckName": "Sun Deck B",
        "areaId": "44444444-4444-4444-4444-444444444444",
        "areaName": "Sky Bar B",
        "terminalId": "55555555-5555-5555-5555-555555555555",
        "terminalName": "POS Sky B",
        "valid": true
      }
    }
  ]
}
```

## Phạm vi Quản lý tàu và chuyển giao V2

```mermaid
sequenceDiagram
    actor ASM
    actor Ship as Quản lý tàu
    actor HR
    participant Security as Spring Security và quyền theo chuyến
    participant API as CruiseWorkHandoffController / StaffingWorkflowController
    participant Service as CruiseWorkHandoffService / StaffingWorkflowService
    participant DB as PostgreSQL
    ASM->>Security: COMPLETE nhóm ASM với revision hiện tại
    Security->>API: Vai trò và quyền nhóm ASM
    API->>Service: respond và khóa chuyến
    Service->>DB: Kiểm coverage theo nguồn và công việc chương trình
    alt Thành phần bắt buộc còn thiếu
        Service-->>API: 422 kèm issues, không ghi trạng thái
    else Chương trình đủ
        Service->>DB: Ghi handoff, nâng PENDING_SHIP_REVIEW, audit và thông báo
        Note over Service,DB: Cùng transaction. Người nhận là quản lý tàu ACTIVE có role SHIP_MANAGER hiện tại.
        Service-->>API: Task và revision sau cập nhật
    end
    Ship->>Security: Inbox và thao tác placement/ship plan
    Security->>API: Vai trò, quyền, phạm vi tàu
    API->>Service: Kiểm phân công theo tàu và bước PENDING_SHIP_REVIEW
    Service->>DB: So revision, khóa và ghi vị trí cùng mapping
    Service-->>Ship: Response có readback hoặc 403/409
    Ship->>API: SHIP_CHECKED với revision hiện tại
    API->>Service: Kiểm kế hoạch tàu và định biên
    Service->>DB: Ghi SENT_TO_HR ở V2 và audit
    HR->>API: HR_SUBMITTED với revision hiện tại
    API->>Service: Kiểm phân công thực tế
    Service->>DB: Ghi HR_SUBMITTED và thông báo CRM
    Note over Service,DB: OPS phê duyệt ở bước riêng. V2 giữ đường đọc record SHIP_CONFIRMED lịch sử.
```

Cùng nguồn phạm vi tàu cho công việc, danh sách staffing và placement.
Quan hệ tàu theo creator đã được domain quy định hoặc phân công đang hoạt động trên cùng tàu ở chuyến chưa kết thúc.
Tài khoản phải ACTIVE và đang có role SHIP_MANAGER. Lỗi cấu hình khi gửi công việc nhóm SHIP là SHIP_MANAGER_CONFIGURATION_REQUIRED.
Endpoint HR ship-manager-needed tiếp tục đọc để tương thích và chỉ trả chuyến thiếu quản lý hợp lệ theo nguồn mới.
