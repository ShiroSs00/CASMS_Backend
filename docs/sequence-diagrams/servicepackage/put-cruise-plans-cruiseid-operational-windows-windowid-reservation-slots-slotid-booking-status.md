# PUT /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots/{slotId}/booking-status

Validate open, khóa nguồn và lượt, kiểm phase và cấu hình trước khi mở. Đóng lượt giữ các yêu cầu hiện có.

Yêu cầu OPERATIONS_MANAGER và CRUISE_VALIDATE, cùng phạm vi hồ sơ chuyến đã nhận. Đường không đúng scope hoặc không có quyền trả lỗi theo lớp bảo mật và service.

[Mermaid và nhánh nghiệp vụ của lượt đặt cố định](../FIXED-SERVICE-RESERVATION-SLOTS.md)

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).
