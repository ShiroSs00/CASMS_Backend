# POST /servicepackage/requests

## Port-call and booking

See the [reviewed flow](../PORT-CALL-BOOKING-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

New usage checks exact catalog hours before recording a request or POS sale. See [exact daily service hours](../PORT-CALL-BOOKING-FLOWS.md#exact-daily-service-hours).

Passenger create/edit also requires the service to belong to an active package attached to the booking cruise (including inherited package components) or have an open future `ServiceSchedule` on that cruise, in addition to active service status and physical ship availability. POS sales remain governed by onboard sale, ship placement and allowance rules. See [passenger service catalogue eligibility](../SERVICE-ACTIVITY-FLOWS.md#passenger-service-catalogue-eligibility).


Thay đổi khi dùng lượt cố định. Sau khi khóa service/lượt và kiểm phạm vi booking, lịch sinh yêu cầu phase PUBLISHED/IN_PROGRESS, tái xác minh hợp lệ và chưa hết thời gian báo trước. [Luồng lượt đặt](../FIXED-SERVICE-RESERVATION-SLOTS.md).

Đối chiếu [scope OPS, revision và công suất dùng chung](../FIXED-SERVICE-RESERVATION-SLOTS.md#ops-cấu-hình-khung-và-kiểm-nguồn-lực).

Dịch vụ walk-in của offer PUBLISHED được đối chiếu trực tiếp với quyền lợi INCLUDED/LIMITED_INCLUDED ở phiên bản áp dụng và mapping đúng tàu. Luồng này đọc theo serviceId và bảo toàn điều kiện ACTIVE.
