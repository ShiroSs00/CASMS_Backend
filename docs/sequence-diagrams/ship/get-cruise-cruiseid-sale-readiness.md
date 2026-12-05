# GET /cruise/{cruiseId}/sale-readiness

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/sale-readiness — CruiseController.getSaleReadiness
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/sale-readiness + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getSaleReadiness(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.validateSaleReadiness()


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

Với dossier đã duyệt CABIN_ONLY, gửi `saleScope=CABIN_ONLY` và bỏ cả hai tập package IDs. Backend đối chiếu scope, giá phòng, điều khoản chung, READY và tồn kho phòng trống nguyên phòng. Fingerprint dùng tập fare trống.

Hồ sơ V3 mới ghi `programSalePricesV3` theo mã lịch dịch vụ, hoạt động và tour bờ còn hiệu lực. Snapshot lưu số tiền, tiền tệ và đơn vị bán. Fingerprint đối chiếu căn cứ này trước khi duyệt và mở bán. Hồ sơ đã nộp trước thay đổi tiếp tục dùng định dạng snapshot đã lưu.
