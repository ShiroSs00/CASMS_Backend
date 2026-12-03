# GET /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots

Đọc ServiceSchedule theo operational window trong chuyến. Trả reserved, remaining và booking availability theo trạng thái hiện tại.

Yêu cầu OPERATIONS_MANAGER và CRUISE_READ, cùng phạm vi hồ sơ chuyến đã nhận. Đường không đúng scope hoặc không có quyền trả lỗi theo lớp bảo mật và service.

[Mermaid và nhánh nghiệp vụ của lượt đặt cố định](../FIXED-SERVICE-RESERVATION-SLOTS.md)

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).
