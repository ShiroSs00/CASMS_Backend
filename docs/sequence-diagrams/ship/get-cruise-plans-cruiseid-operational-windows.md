# GET /cruise-plans/{cruiseId}/operational-windows

## Đọc yêu cầu nhân sự hiện tại

Đọc kế hoạch chuyến dùng requested_at và request_id để xác định yêu cầu nhân sự mới nhất chưa hủy hoặc trả lại. Bước duyệt kế hoạch dùng cùng thứ tự khi chọn yêu cầu cần phê duyệt trong giao dịch.

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).
