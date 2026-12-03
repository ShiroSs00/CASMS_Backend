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

Chỉ PUBLISHED hoặc IN_PROGRESS được mở. Server kiểm thời hạn đặt, trạng thái dịch vụ, công suất danh mục, cảnh báo cần tái xác minh, phân công thực tế và sơ bộ nguồn lực chồng lấn. Lịch mở hoặc đang giữ chỗ giao nhau phải qua kiểm tra công suất nguồn lực dùng chung. Đóng lịch giữ nguyên các ServiceRequest. Khung có lượt sinh bị chặn xóa hoặc đổi dịch vụ, thời gian và cảng. API lịch cũ bị chặn sửa/xóa trực tiếp dòng sinh; luồng tái sinh tự động khi đổi cấu hình chưa có.

## Công suất nguồn lực dùng chung

Khi mở lượt, OPS có thể gửi `{"open":true,"poolCapacity":5,"slotCapacity":2}` sau khi xác minh chuyến chỉ sử dụng một nguồn lực chung có công suất 5. Cấu hình đầu tiên áp dụng theo cruiseId và không đổi qua API này. Sau khi xác lập, các lượt mở tiếp theo tự dùng công suất chung. Nếu vẫn gửi poolCapacity, giá trị phải khớp cấu hình đã lưu. Một lượt đã tham gia nguồn lực giữ liên kết khi đóng rồi mở lại. Dùng poolCapacity và poolAllocated trong SlotView để hiển thị cấu hình và trạng thái của từng lượt. Khi chưa có lượt để đọc, preview dự kiến vẫn trả công suất cấu hình nếu đã xác lập.

slotCapacity là phần công suất cấp trước cho lượt. Giá trị mặc định là công suất hiện tại và tối đa bằng công suất danh mục. Khi đã có lịch sử ServiceRequest, lượt giữ nguyên công suất. Dưới khóa chuyến, Backend tính cực đại theo các đoạn thời gian đồng thời. Lượt OPEN chiếm công suất đã cấp, lượt không mở chỉ chiếm số lượng REQUESTED, ACCEPTED, IN_PROGRESS. Khoảng giờ dùng [bắt đầu, kết thúc), vì vậy hai lượt nối nhau không cộng công suất. Chuyến khác được tính riêng. Khi có lượt giao giờ mà công suất nguồn lực chưa xác minh, trả 409 FIXED_SLOT_SHARED_CAPACITY. Lượt cũ và khu vực khác không được tự suy diễn là có nguồn lực độc lập. Backend vẫn hỗ trợ mở từng dịch vụ khi không có lịch khác giao giờ mà chưa xác minh được công suất chung. Nếu một chuyến thực sự có nhiều nguồn lực độc lập, contract hiện tại dùng chung một mức trần bảo thủ.

409 FIXED_SLOT_POOL_CAPACITY_MISMATCH yêu cầu OPS tải lại và dùng công suất đã xác lập. 409 FIXED_SLOT_CAPACITY_HAS_HISTORY giữ công suất của lượt có lịch sử, 409 FIXED_SLOT_CAPACITY_BELOW_RESERVED giữ các chỗ đã đặt. Đóng lượt chỉ dùng `{"open":false}`, vì giữ chỗ đang có vẫn chiếm nguồn lực.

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
