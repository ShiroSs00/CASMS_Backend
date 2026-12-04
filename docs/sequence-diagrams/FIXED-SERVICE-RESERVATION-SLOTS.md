# Lượt đặt cố định theo khung vận hành

Khung vận hành biểu thị thời gian cung cấp dịch vụ và nhu cầu nhân sự. Mỗi lượt đặt sinh từ khung là một dòng ServiceSchedule và dùng cùng ServiceRequest để giữ công suất. Migration V26/V176 gắn dòng sinh mới với khung nguồn và loại riêng dòng đó khỏi view CruiseStaffWorkWindow. Dòng lịch cũ và assignment cũ không bị chuyển đổi.

## API vận hành

Tất cả phương thức dưới đây dùng tiền tố `/api/cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots`. CruisePlanOperationsAccess giới hạn vào hồ sơ thuộc phạm vi OPS, thường là chuyến đã gửi xét duyệt. Quyền đọc là OPERATIONS_MANAGER cùng CRUISE_READ. Quyền ghi là OPERATIONS_MANAGER cùng CRUISE_VALIDATE.

| Hành động | Phương thức và hậu tố | Dữ liệu |
|---|---|---|
| Xem trước | GET /preview | Chia khung theo durationMinutes và ngày địa phương, bỏ dư. Trả lỗi khi lịch cũ chồng lấn |
| Sinh lượt | POST | Ví dụ `{"location":"Spa tầng 3"}`. Các lượt mới ở DRAFT |
| Đọc lại | GET | Các lượt đã ghi của đúng khung theo giờ tăng dần |
| Mở hoặc đóng | PUT /{slotId}/booking-status | `{"open":true}` hoặc `{"open":false}` |

Mỗi lượt trả id, startsAt, endsAt, timeZoneId, capacity, reserved, remaining, status, available và blocker. Preview chưa sinh có id null. Sinh lại đọc các dòng đã khớp cả khung, thời điểm bắt đầu và kết thúc. Location chỉ có tác dụng cho dòng mới. Khóa chuyến và khung tuần tự hóa sinh đồng thời. Unique index bảo vệ cặp khung và giờ bắt đầu. Gặp lịch khác chồng lấn trả 409 FIXED_SLOT_OVERLAP và rollback toàn batch. Tối đa 500 lượt cho một khung.

Ví dụ 08:00–22:00, thời lượng 60 phút, công suất 3 tạo 14 lượt và 42 chỗ. Thời lượng 90 phút tạo 9 lượt và bỏ 30 phút cuối. Hai khung trước và sau giờ nghỉ được sinh riêng. Khung qua ngày được chia tại nửa đêm theo múi giờ cảng, múi giờ dịch vụ hoặc múi giờ tàu.

Chỉ PUBLISHED hoặc IN_PROGRESS được mở. Server kiểm thời hạn đặt, trạng thái dịch vụ, công suất danh mục, cảnh báo cần tái xác minh, phân công thực tế và sơ bộ nguồn lực chồng lấn. Lịch mở hoặc đang giữ chỗ chỉ chặn lịch khác giao giờ khi bố trí đã xác thực cho thấy cùng khu vực phục vụ hoặc cùng POS. Đóng lịch giữ nguyên các ServiceRequest. Khung có lượt sinh bị chặn xóa hoặc đổi dịch vụ, thời gian và cảng. API lịch cũ chặn sửa hoặc xóa trực tiếp lịch đã sinh.

## Tái sinh sau khi đổi thời lượng hoặc công suất danh mục

Sau khi cập nhật cấu hình danh mục, OPS gọi cùng POST sinh lượt với `{"location":"Spa tầng 3","regenerate":true}`. Ở mặc định `regenerate:false`, Backend tiếp tục giữ nguyên ID lịch khớp giờ và trả 409 khi phát hiện lịch chồng lấn.

Tái sinh khóa chuyến, khung vận hành và các lượt nguồn theo ID. Backend chỉ thay các lượt tương lai chưa từng có ServiceRequest khi khoảng giờ không còn khớp, công suất vượt danh mục mới, hoặc lượt DRAFT có công suất khác danh mục mới. Các lượt khớp và còn hợp lệ giữ nguyên ID và công suất đã cấp. Lượt đã có lịch sử, đã bắt đầu hoặc đã hủy giữ nguyên. Backend bỏ qua ứng viên chồng lấn các lượt được bảo toàn và trả về danh sách lịch thực tế của khung, gồm cả các lượt bảo toàn. Nếu lịch dịch vụ ngoài khung chồng lấn, trả 409 FIXED_SLOT_OVERLAP và rollback toàn bộ thay đổi.

Lượt tạo thay thế bắt đầu ở DRAFT. OPS kiểm danh sách và mở lại từng lượt theo công suất hiện hành. Khung đã sinh vẫn chặn thay đổi thời gian, dịch vụ hoặc cảng trực tiếp. So sánh giờ và trạng thái trên danh sách trả về trước khi quyết định mở lượt mới.

## Công suất từng dịch vụ và xung đột tài nguyên

Mỗi dịch vụ dùng công suất riêng. OPS có thể gửi `{"open":true,"slotCapacity":2}` khi mở để đặt công suất của lượt. Nếu bỏ slotCapacity, Backend dùng công suất hiện tại. Công suất lượt tối đa bằng công suất danh mục. Lượt đã có lịch sử ServiceRequest giữ nguyên công suất.

Hai dịch vụ được mở đồng thời khi dùng nguồn lực khác nhau hoặc dữ liệu chưa xác nhận dùng chung. Khi bố trí đã xác thực cho thấy cùng khu vực phục vụ hoặc cùng POS, lượt đang OPEN hoặc còn yêu cầu giữ chỗ sẽ chặn dịch vụ khác mở cùng giờ với 409 FIXED_SLOT_SHARED_CAPACITY. Hai khoảng nối tiếp không được coi là giao nhau. Kiểm tra chỉ áp dụng trong cùng chuyến và chạy dưới khóa chuyến.

409 FIXED_SLOT_CAPACITY_HAS_HISTORY giữ công suất của lượt có lịch sử. 409 FIXED_SLOT_CAPACITY_BELOW_RESERVED giữ các chỗ đã đặt. Dùng `{"open":false}` để đóng đặt mới. Các yêu cầu hiện hữu tiếp tục giữ chỗ theo trạng thái.

## Danh mục, khách và POS

POST /api/servicepackage/services và PUT /api/servicepackage/services/{id} nhận durationMinutes > 0 và advanceNoticeMinutes ≥ 0 khi cung cấp. Dịch vụ requiresSchedule cần cả durationMinutes và capacity dương. GET danh sách và chi tiết trả hai trường cấu hình. Dữ liệu cũ vẫn đọc được và cần nhập đủ cấu hình trước khi cập nhật hoặc sinh lượt. Không gán mặc định thời lượng.

Khách gửi scheduleId trong POST /api/servicepackage/requests. Backend khóa Service rồi ServiceSchedule và kiểm công suất dựa trên REQUESTED, ACCEPTED, IN_PROGRESS. Chỉ lịch sinh mở đúng phase, qua kiểm thời gian và tái xác minh mới được đặt. Guard xác nhận booking, người tham gia, phạm vi chuyến, giờ cung cấp, giá, entitlement, quota và khóa idempotency hiện hữu tiếp tục áp dụng. POS dùng cùng ServiceRequest khi bán lượt có scheduleId.

Caller đọc lịch catalog theo route hiện có. Danh sách vận hành dành cho OPS chứa DRAFT, CLOSED và tình trạng sức chứa. Khách xử lý 409 do lượt vừa đầy hoặc quá hạn bằng đọc lại và chọn lượt khác. Không đổi dữ liệu form khi lỗi mạng và dùng key cũ để kiểm kết quả khi chưa biết request trước đã hoàn tất hay chưa.


## Đổi lượt hoặc số lượng của yêu cầu đang chờ

Chủ yêu cầu gọi POST /api/servicepackage/requests/{id}/reschedule với SERVICE_REQUEST_CREATE. Ví dụ JSON:

```json
{
  "expectedScheduleId": "7e13b024-12fc-4e7a-93d5-102ba9ab00e1",
  "scheduleId": "25263710-abcf-4c4c-85ad-163b445a98ad",
  "quantity": 2,
  "idempotencyKey": "reschedule-form-febcef23"
}
```

Số lượng phải dương và key chứa 1–100 ký tự. Chọn lại cùng scheduleId để chỉ đổi số lượng. API trả requestId, scheduleId và quantity đã áp dụng. Lấy GET /api/servicepackage/requests/{id} nếu cần đọc trạng thái hiện tại và phần snapshot khác. Chỉ yêu cầu REQUESTED chưa phân công và chưa tính tiền qua POS mới đổi được. Backend không ghi giá mới hoặc sinh thao tác giữ chỗ/ghi phí thứ hai.

Trong một transaction, Backend khóa yêu cầu, lấy quyền sở hữu, claim key bằng ràng buộc duy nhất của IdempotencyRecord, rồi khóa dịch vụ và hai slot theo UUID. Destination phải thuộc đúng dịch vụ và chuyến, đang OPEN, còn đủ chỗ và thời hạn báo trước. Booking/passenger phải còn hiệu lực; giờ cung cấp, quyền lợi trên snapshot, quota và placement tiếp tục được kiểm tra. Ghép đúng key và payload trả kết quả đã thực hiện kể cả yêu cầu đã thay đổi sau đó. Cùng key khác payload trả 409 IDEMPOTENCY_CONFLICT. Nếu lịch đọc trước đã đổi, trả 409 SERVICE_REQUEST_SLOT_CHANGED. Nếu slot đích đầy, trả 409 SERVICE_SCHEDULE_FULL. Giao dịch lỗi giữ slot và số lượng cũ, đồng thời rollback claim key.

Khi gặp timeout, gửi lại đúng payload với cùng key để xác minh kết quả. Khi gặp 409 lịch cũ hoặc đầy, tải lại yêu cầu và danh sách lượt, giữ lựa chọn đang nhập, dùng key mới khi xác nhận một payload khác.

## OPS cấu hình khung và kiểm nguồn lực

```mermaid
sequenceDiagram
    actor OPS
    participant Security as JWT, interceptor và quyền
    participant API as CruiseScopedProgramsController
    participant Service as CruiseServiceOperationalWindowService
    participant DB as PostgreSQL
    OPS->>Security: POST, PUT hoặc DELETE operational-windows với If-Match
    Security->>API: CRUISE_VALIDATE, chuyến DRAFT đã có tàu và điều phối viên
    API->>DB: Khóa chuyến, kiểm hồ sơ editable và revision hiện tại
    API->>Service: Ghi khung vận hành trong cùng transaction
    Service->>DB: Kiểm scope, giờ hoạt động, khung trùng và lịch đã sinh
    alt Có lịch phụ thuộc hoặc revision sai
        Service-->>OPS: 409 và rollback
    else Thao tác hợp lệ
        Service->>DB: Lưu khung và tăng revision chuyến
        API-->>OPS: HTTP 200
    end
```

ASM giữ đường chỉnh khung trong nhiệm vụ chuẩn bị hiện hữu. OPS có thể đọc và sinh lượt DRAFT trong chuyến đủ phạm vi trước khi hồ sơ được nhận. Thao tác mở đặt tiếp tục kiểm phase khai thác, bố trí và nguồn lực. Khi thiếu mô hình công suất chung, backend chặn lịch dịch vụ khác chồng giờ nếu lịch kia đang OPEN hoặc còn yêu cầu giữ chỗ. Quy tắc có hiệu lực cả khi tạo lịch thủ công cạnh lượt cố định. Các chuyến khác nhau tính riêng.
