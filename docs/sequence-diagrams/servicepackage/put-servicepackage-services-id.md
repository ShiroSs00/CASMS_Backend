# PUT /servicepackage/services/{id}

## Port-call and booking

See the [reviewed flow](../PORT-CALL-BOOKING-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

Accepts per-service operatingWindows and returns the saved hours. See [exact daily service hours](../PORT-CALL-BOOKING-FLOWS.md#exact-daily-service-hours).


Thay đổi khi dùng lượt cố định. Giữ thời lượng đã lưu nếu bỏ trường; dịch vụ đặt trước vẫn cần đủ thời lượng/công suất trước khi ghi. [Luồng lượt đặt](../FIXED-SERVICE-RESERVATION-SLOTS.md).
