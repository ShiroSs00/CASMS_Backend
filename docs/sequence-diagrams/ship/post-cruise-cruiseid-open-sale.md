# POST /cruise/{cruiseId}/open-sale

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/open-sale — CruiseController.openSale
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/open-sale + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke openSale(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.openSale()


        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

### Kiểm tra tàu và bố trí nhân sự

Khi nhánh xử lý gọi kiểm tra chuẩn bị vận hành, yêu cầu nhân sự mới phải được vận hành duyệt và vẫn đáp ứng điều kiện về tàu, POS, định mức dịch vụ, khu vực và hoạt động. Kết quả còn thiếu được phản ánh qua kiểm tra staffing của bước hiện tại. [Luồng kiểm tra và bàn giao](../SHIP-STAFFING-HANDOFF.md).

Xác nhận sẵn sàng phụ thuộc vào fingerprint hồ sơ. Khi bằng chứng giá phòng đề xuất thay đổi và làm mất hiệu lực xác nhận, cổng mở bán trả blocker `READY_CONFIRMATION_REQUIRED`.

Kiểm tra hồ sơ V3 mới tính cả căn cứ giá phòng trong fingerprint. Hồ sơ đã nộp trước khi có `roomRatesV3` tiếp tục dùng định dạng fingerprint tương thích.

### Phạm vi mở bán CABIN_ONLY V3

OPS gửi `saleScope: "CABIN_ONLY"`, expectedRevision, fingerprint từ preflight CABIN_ONLY và eventIdentity, bỏ package IDs. Backend tái kiểm tra dưới khóa chuyến, vô hiệu hóa cờ bán của mọi fare đã cấu hình, lưu phạm vi và mở itinerary. Báo giá cabin chỉ bỏ điều kiện fare đang bán khi phạm vi thực tế và phạm vi đã duyệt cùng là CABIN_ONLY.

Hồ sơ V3 mới ghi `programSalePricesV3` theo mã lịch dịch vụ, hoạt động và tour bờ còn hiệu lực. Snapshot lưu số tiền, tiền tệ và đơn vị bán. Fingerprint đối chiếu căn cứ này trước khi duyệt và mở bán. Hồ sơ đã nộp trước thay đổi tiếp tục dùng định dạng snapshot đã lưu.
