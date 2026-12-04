# POST /cruise-plans/{cruiseId}/operational-windows/{windowId}/reservation-slots

Validate location, khóa chuyến và nguồn, tái sử dụng lượt đã sinh và ghi các lượt DRAFT trong transaction. Trả danh sách readback.

Yêu cầu OPERATIONS_MANAGER và CRUISE_VALIDATE, cùng phạm vi hồ sơ chuyến đã nhận. Đường không đúng scope hoặc không có quyền trả lỗi theo lớp bảo mật và service.

[Mermaid và nhánh nghiệp vụ của lượt đặt cố định](../FIXED-SERVICE-RESERVATION-SLOTS.md)

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).

POST accepts regenerate=true to replace obsolete, future request-free slots. Historical rows keep their IDs and capacity. The same cruise, window and affected slot locks cover deletion and replacement in one transaction. See [fixed slot flow](../FIXED-SERVICE-RESERVATION-SLOTS.md).
