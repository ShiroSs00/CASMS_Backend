# POST /servicepackage/services

## Port-call and booking

See the [reviewed flow](../PORT-CALL-BOOKING-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

Accepts per-service operatingWindows and returns the saved hours. See [exact daily service hours](../PORT-CALL-BOOKING-FLOWS.md#exact-daily-service-hours).


Thay đổi khi dùng lượt cố định. Dịch vụ đặt trước yêu cầu durationMinutes và capacity dương, thiếu trả 422. [Luồng lượt đặt](../FIXED-SERVICE-RESERVATION-SLOTS.md).
