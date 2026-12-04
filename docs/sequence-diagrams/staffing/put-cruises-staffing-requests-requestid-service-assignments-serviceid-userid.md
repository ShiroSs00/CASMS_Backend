# put-cruises-staffing-requests-requestid-service-assignments-serviceid-userid

## Bàn giao trực tiếp theo vai trò

HR phân công dịch vụ khi yêu cầu ở SENT_TO_HR và phương án tàu còn hiệu lực. Giao dịch xác minh người, quyền, định mức và khóa chuyến. Đã phân vào dịch vụ khác trên chuyến trả STAFF_VOYAGE_SERVICE_CONFLICT, rollback mọi cập nhật.

[Sơ đồ bàn giao](../SHIP-STAFFING-HANDOFF.md).

Phần thay đổi đã rà soát về quyền theo tàu, thông báo và bước HR được mô tả trong [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

HR dùng nhu cầu dịch vụ đã bàn giao từ ASM để phân công trong SENT_TO_HR. Placement được bổ sung sau.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md#yêu-cầu-v2-mới-theo-thứ-tự-hr-trước-ship).
