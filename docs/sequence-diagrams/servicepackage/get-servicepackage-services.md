# GET /servicepackage/services

## Port-call and booking

See the [reviewed flow](../PORT-CALL-BOOKING-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

Catalog response includes operatingWindows. See [exact daily service hours](../PORT-CALL-BOOKING-FLOWS.md#exact-daily-service-hours).


Thay đổi khi dùng lượt cố định. ServiceView bổ sung durationMinutes và advanceNoticeMinutes. [Luồng lượt đặt](../FIXED-SERVICE-RESERVATION-SLOTS.md).

Dịch vụ walk-in của offer PUBLISHED được đối chiếu trực tiếp với quyền lợi INCLUDED/LIMITED_INCLUDED ở phiên bản áp dụng và mapping đúng tàu. Luồng này đọc theo serviceId và bảo toàn điều kiện ACTIVE.
