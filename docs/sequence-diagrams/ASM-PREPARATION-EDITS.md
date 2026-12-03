# Chỉnh sửa trong bước chuẩn bị chương trình ASM

ASM thao tác khi có quyền quản lý gói hoặc đề nghị và `mayConfigurePrograms` cho phép sửa chuyến. Backend khóa bản ghi chuyến trước khi kiểm tra điều kiện ghi. Hoàn tất bàn giao ASM cũng khóa bản ghi đó nên thao tác chuẩn bị không vượt qua ranh giới bàn giao khi có yêu cầu đồng thời.

## Gói du thuyền

- Thêm và nâng phiên bản giữ kiểm tra tour bờ theo đúng ID nguồn. Mỗi chuyến chỉ được áp dụng một gói thuộc cùng ID mẫu, kể cả khác phiên bản. Xung đột trả `409 FARE_TEMPLATE_ALREADY_APPLIED`. Gói đã gỡ không tham gia kiểm tra trùng.
- Gỡ gói dùng `DELETE /cruise/{cruiseId}/cruise-package-offers/{offerId}?expectedRevision=...`. Nếu gói được dùng trong dữ liệu đặt chỗ hoặc lựa chọn hồ sơ chuyến, trả `409 FARE_OFFER_IN_USE`. Khi gỡ được, gói chuyển `RETIRED`, tắt yêu cầu và trạng thái bán. Bản ghi giá, quyền lợi và dữ liệu lịch sử được giữ; danh sách đang áp dụng, kiểm tra chương trình và khả năng bán loại gói đã gỡ.
- Các sửa đổi cấu hình ASM qua luồng hiện có kiểm tra điều kiện chuẩn bị. Quy trình duyệt giá và phát hành khi có đủ điều kiện vẫn dùng các endpoint riêng.

## Dịch vụ mua thêm

- Cấu hình nhận hoạt động gắn với chuyến và dịch vụ đã được đưa vào chương trình qua dịch vụ dự kiến, đề nghị bố trí còn phù hợp với tàu hoặc lịch phục vụ chưa bị hủy trong chương trình. Bố trí mặc định trên tàu chưa đủ để đưa dịch vụ vào danh sách ứng viên.
- Khi lưu, backend kiểm tra lại ứng viên, thời gian, đơn vị và cấu hình trùng. Khi phát hành, backend vẫn kiểm tra bố trí thực tế theo tàu và các điều kiện mở bán hiện có.
- Gỡ bằng `DELETE /cruise/{cruiseId}/cruise-package-addons/{offerId}?expectedRevision=...`. Thao tác chỉ xóa cấu hình mua thêm của chuyến. Hoạt động, dịch vụ và lịch phục vụ được giữ.

## Đề nghị bố trí dịch vụ

- `PUT /cruise/{cruiseId}/service-locations/{serviceId}` nhận `expectedRevision`, `deckId`, `note`. ASM có thể đổi boong và ghi chú trong giai đoạn chuẩn bị. Đề nghị trở về `PENDING`, xóa thông tin duyệt hiện hành và tăng revision.
- `DELETE /cruise/{cruiseId}/service-locations/{serviceId}?expectedRevision=...` chuyển đề nghị sang `WITHDRAWN` và tăng revision. Đề nghị đã gỡ không hiển thị. Nếu gửi mới lại, backend dùng cùng bản ghi và tiếp tục tăng revision. Cả sửa và gỡ đều giữ lịch, dịch vụ dự kiến, bố trí thực tế và quyền POS hiện có. Sai revision hoặc đề nghị không còn tồn tại trả `409 SERVICE_LOCATION_CHANGED`.
- Ship Manager chỉ nhận đề nghị trong hàng đợi và tiến hành rà soát sau khi bàn giao ASM hoàn tất. `GET /cruise/{cruiseId}/service-locations` trả `proposedDeckId` để form sửa có thể điền boong đang đề nghị, riêng với bố trí thực tế. Rà soát sớm trả `409 ASM_HANDOFF_REQUIRED`.
- Dịch vụ đang hoạt động không yêu cầu lịch, có đề nghị `PENDING` trên boong của tàu hiện tại, được tính là đã có trong kiểm tra độ phủ gói. Kiểm tra khung giờ và hết chỗ cho các dịch vụ yêu cầu lịch vẫn thực thi theo quy tắc hiện hành.

```mermaid
sequenceDiagram
    actor ASM
    participant API as Controller
    participant Svc as Package, Add-on hoặc Location Service
    participant H as CruiseWorkHandoffService
    participant Db as PostgreSQL
    ASM->>API: Sửa hoặc gỡ cấu hình cùng revision
    API->>API: Xác thực quyền và dữ liệu
    API->>Svc: Mở giao dịch
    Svc->>Db: Khóa chuyến
    Svc->>H: Kiểm tra quyền sửa chương trình
    H->>Db: Đọc trạng thái chuyến, hồ sơ và bàn giao
    alt ASM không còn quyền chỉnh sửa
        Svc-->>API: Từ chối thao tác, rollback
    else Cho phép chỉnh sửa
        Svc->>Db: Kiểm tra revision và tham chiếu cần bảo vệ
        alt Revision đổi hoặc tham chiếu ngăn gỡ
            Svc-->>API: 409, rollback
        else Hợp lệ
            Svc->>Db: Ghi thay đổi trong phạm vi cấu hình
            Svc-->>API: Commit, trả ApiResponse
        end
    end
    API-->>ASM: Kết quả thao tác
```
