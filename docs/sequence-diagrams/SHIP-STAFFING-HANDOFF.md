# Bàn giao chương trình, kiểm tra tàu và bố trí nhân sự

## Yêu cầu V2 mới theo thứ tự HR trước Ship

`hrBeforeShip=true` xác định trình tự dưới đây. Các sơ đồ tiếp theo mô tả yêu cầu được tạo trước khi áp dụng cờ.

```mermaid
sequenceDiagram
    actor CRM
    actor ASM
    actor HR
    actor Ship as Ship Manager được chọn
    actor OPS as OPS được chọn
    participant API as Controllers
    participant WF as Handoff và Staffing Services
    participant DB as PostgreSQL
    CRM->>API: Gửi chương trình
    ASM->>API: Hoàn thành bàn giao nhóm ASM
    API->>WF: Kiểm tra quyền, revision và chương trình
    WF->>DB: Ghi SENT_TO_HR và thông báo HR cùng giao dịch
    HR->>API: Gán CAPTAIN, SHIP_MANAGER, OPERATIONS_MANAGER và nhân sự dịch vụ
    API->>WF: Kiểm tra hồ sơ chức vụ, vai trò hiện hành và trạng thái
    WF->>DB: Ghi CruiseStaff và StaffingServiceAssignment theo yêu cầu
    HR->>API: HR_SUBMITTED
    API->>WF: Xác thực roster, độ phủ và revision
    WF->>DB: Ghi PENDING_SHIP_REVIEW và thông báo Ship đã được chọn
    Ship->>API: Lưu placement và SHIP_CHECKED
    API->>WF: Xác thực người được giao, POS và sơ đồ
    WF->>DB: Ghi SHIP_REVIEWED và thông báo CRM
    CRM->>API: Nộp hồ sơ chuyến
    API->>WF: Kiểm tra readiness và revision
    WF->>DB: Gửi thông báo OPS đã được chọn
    OPS->>API: Duyệt hoặc trả hồ sơ cho CRM
    API->>WF: Kiểm tra người được giao và phiên bản
    alt Đủ điều kiện
        WF->>DB: Ghi quyết định và audit trong giao dịch
        API-->>OPS: Kết quả
    else Sai phạm vi hoặc revision
        API-->>OPS: 403 hoặc 409
    end
```

Ship có thể trả HR hoặc ASM. CRM có thể trả Ship hoặc HR. Mỗi lần sửa dùng revision hiện hành. Sơ đồ nhân sự của yêu cầu mới dựa vào lịch nguồn và placement, bỏ qua các lượt đặt khách được sinh từ khung vận hành.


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
# Bàn giao trực tiếp trong luồng V2

ASM hoàn tất chương trình và chuyển yêu cầu tới Ship Manager. Ship Manager xác nhận khu vực, POS và nhu cầu; yêu cầu chuyển thẳng tới HR. HR bàn giao danh sách đủ nhân sự cho Cruise Manager. Cruise Manager nộp hồ sơ chuyến một lần để ghi nhận xác nhận nhân sự và nộp hồ sơ trong cùng giao dịch. OPS phê duyệt qua hồ sơ chuyến hoặc trả về với lý do. Xác nhận sẵn sàng và mở bán là các hành động tiếp theo.

```mermaid
sequenceDiagram
    participant ASM
    participant Ship
    participant HR
    participant CRM
    participant OPS
    ASM->>Ship: COMPLETE / PENDING_SHIP_REVIEW
    Ship->>HR: SHIP_CHECKED / SENT_TO_HR
    HR->>CRM: HR_SUBMITTED
    CRM->>OPS: SUBMIT / PLANNER_CONFIRMED và SUBMITTED
    alt Phê duyệt hồ sơ và nhân sự
        OPS-->>CRM: APPROVE / OPS_APPROVED
    else Trả hồ sơ
        OPS-->>CRM: REQUEST_REVISION và staffing HR_SUBMITTED kèm lý do
    end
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
