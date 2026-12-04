# PUT /cruise-work/{cruiseId}/{group}

## Operations preparation

See the [reviewed flow](../CRUISE-PREPARATION-REVIEW-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

### Bàn giao chương trình trước khi kiểm tra tàu

Với yêu cầu staffing chờ ASM, COMPLETE kiểm tra chương trình trước khi chuyển việc cho quản lý tàu. Lỗi dữ liệu hoặc revision giữ nguyên trạng thái của cả hai yêu cầu. Khóa chuyến và cập nhật cả hai trong cùng giao dịch.

[Xem luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

## Thành phần bắt buộc từ gói du thuyền

Khi ASM chọn COMPLETE, kiểm tra thêm dịch vụ, hoạt động và tour bắt buộc từ các gói đang áp dụng. Nếu thiếu, trả 422 ITINERARY_PROGRAMS_INCOMPLETE và rollback cả trạng thái lẫn lịch sử. [Luồng kiểm tra và bổ sung chương trình](../ASM-PACKAGE-PROGRAM-FLOWS.md#hoàn-tất-asm)

Coverage gom theo ID dịch vụ từ gói đã gắn. Một dịch vụ đã bố trí trên tàu, đã lập hoặc có ca phục vụ còn hiệu lực được tính đã lập. Nhánh ghi giữ khóa chuyến, kiểm tra revision và phạm vi từng dịch vụ, bỏ qua dịch vụ đã lập và trả lỗi từng dòng khi dịch vụ nằm ngoài gói.

## Chuẩn bị và bàn giao ASM

Bàn giao ASM và sửa cấu hình đều khóa cùng chuyến. Hàng đợi Ship Manager đọc đề nghị sau ASM COMPLETED.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).

Kiểm tra hoàn tất ASM đọc liên kết quyền lợi của từng gói còn gắn với chuyến. Nếu quyền lợi áp dụng chưa liên kết hợp lệ với hoạt động, tour hoặc dịch vụ của chính chuyến, `issues` có `PACKAGE_BENEFIT_UNBOUND`. Kiểm tra này không yêu cầu duyệt giá hoặc duyệt bố trí của Ship Manager.

Scope Quản lý tàu của phần thay đổi này lấy từ quan hệ tàu và tài khoản còn hoạt động. Xem [luồng staffing](../SHIP-STAFFING-HANDOFF.md#phạm-vi-quản-lý-tàu-và-chuyển-giao-v2).

## Yêu cầu mới HR trước Ship

Khi ASM hoàn tất trên yêu cầu mới, service chuyển staffing tới SENT_TO_HR và ghi thông báo trong cùng giao dịch.

[Luồng đầy đủ](../SHIP-STAFFING-HANDOFF.md).

Với hồ sơ V3, ASM thấy V3_PROGRAM_SUPPLY_REQUIRED nếu lịch dịch vụ, hoạt động hoặc tour chưa có snapshot nguồn cung còn khớp thời gian và hợp đồng. V3_PROGRAM_PRICE_REQUIRED báo thiếu giá hoặc tiền tệ. Khi hoàn thành bước ASM, hệ thống kiểm lại và trả 422 nếu còn lỗi.
