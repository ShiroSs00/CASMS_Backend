# Gói du thuyền và bổ sung chương trình chuyến

## Gắn hoặc nâng phiên bản gói

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant Security as Spring Security
    participant Controller as DepartureCruisePackageController
    participant Service as CruisePackageService
    participant Repository as Repository/JDBC
    participant DB as PostgreSQL
    ASM->>Security: POST gói hoặc upgrade-version
    Security->>Controller: Xác thực role và TOUR_PACKAGE_MANAGE
    Controller->>Service: OfferInput hoặc UpgradeOffer đã validate
    Service->>Repository: Khóa chuyến và kiểm tra gói/mẫu
    Repository->>DB: Lấy quyền lợi tour và lịch tour ở đúng chuyến theo ID nguồn
    alt Thiếu tour
        Service-->>Controller: 422 tên gói và các tour thiếu
        Controller-->>ASM: Giữ form, chọn gói khác hoặc sửa mẫu
    else Đủ tour
        Service->>Repository: Lưu gói và các liên kết dùng lại đủ điều kiện
        Repository->>DB: Ghi trong giao dịch
        Controller-->>ASM: 200 OfferView
    end
```

## Kiểm tra chương trình từ gói

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant Security as Spring Security
    participant Controller as DepartureCruisePackageController
    participant Service as CruisePackageService
    participant Repository as Repository/JDBC
    participant DB as PostgreSQL
    ASM->>Security: GET program-check
    Security->>Controller: Xác thực role và TOUR_PACKAGE_MANAGE
    Controller->>Service: Kiểm tra quyền đọc chương trình
    Service->>Repository: Đọc revision và các thành phần chưa có theo ID nguồn
    Repository->>DB: Đối chiếu các gói áp dụng với chương trình chuyến
    DB-->>Repository: Dịch vụ và hoạt động còn thiếu
    Service-->>Controller: Gộp theo loại và ID nguồn
    Controller-->>ASM: 200 ProgramCheck
```

## Cập nhật những thành phần còn thiếu

```mermaid
sequenceDiagram
    actor ASM as Activity Manager
    participant Security as Spring Security
    participant Controller as DepartureCruisePackageController
    participant Service as CruisePackageService
    participant Existing as Dịch vụ nghiệp vụ
    participant Repository as Repository/JDBC
    participant DB as PostgreSQL
    ASM->>Security: POST program-update
    Security->>Controller: Xác thực role và TOUR_PACKAGE_MANAGE
    Controller->>Service: DTO, các thành phần và revision
    Service->>Repository: Khóa chuyến, kiểm tra chỉnh sửa và phiên bản hiện tại
    Repository->>DB: Tính lại tập thành phần thiếu
    loop Các dòng đã chọn
        Service->>Existing: Lưu theo quy tắc lịch, khu vực và bố trí hiện hành
        Existing->>Repository: Ghi chương trình hoặc đề xuất boong
        Service->>Repository: Gắn quyền lợi thích hợp
        Repository->>DB: Lưu trong cùng giao dịch
    end
    alt Có lỗi ở bất kỳ dòng nào
        Service-->>Controller: Lỗi và rollback
    else Lưu thành công
        Service-->>Controller: ProgramCheck sau cập nhật
        Controller-->>ASM: 200 và danh sách còn thiếu mới
    end
```

## Hoàn tất ASM

Kết quả kiểm tra thành phần bắt buộc tham gia điều kiện hoàn tất ASM hiện hành. Nếu thiếu, action COMPLETE trả 422 `ITINERARY_PROGRAMS_INCOMPLETE`, gồm chi tiết `issues`. Thao tác hoàn tất và ghi lịch sử quay lui trong cùng giao dịch. Đọc program context và khởi tạo yêu cầu nhân sự sử dụng cùng điều kiện ASM. Xem [luồng bàn giao](SHIP-STAFFING-HANDOFF.md).

Đọc và ghi hai API chương trình yêu cầu quyền chương trình tương ứng trên chuyến. Nhánh đề xuất boong yêu cầu thêm `CRUISE_READ`. Các thành phần hiện hữu được loại khỏi bước kiểm tra. Với gói nháp, lần bổ sung có thể gắn quyền lợi theo helper hiện có. Điều kiện phát hành, giá và bước duyệt boong vẫn được xét ở các luồng riêng.

## Tương thích luồng gói dự kiến

Danh sách dịch vụ đã có xét các dịch vụ dự kiến của chuyến. API cập nhật đăng ký dịch vụ bổ sung vào cùng danh sách gói dự kiến trong giao dịch. Kiểm tra quyền lợi gói đã áp dụng ở bước hoàn tất ASM.

Coverage gom theo ID dịch vụ từ gói đã gắn. Một dịch vụ đã bố trí trên tàu, đã lập hoặc có ca phục vụ còn hiệu lực được tính đã lập. Nhánh ghi giữ khóa chuyến, kiểm tra revision và phạm vi từng dịch vụ, bỏ qua dịch vụ đã lập và trả lỗi từng dòng khi dịch vụ nằm ngoài gói.

Kiểm tra hoàn tất ASM đọc liên kết quyền lợi của từng gói còn gắn với chuyến. Nếu quyền lợi áp dụng chưa liên kết hợp lệ với hoạt động, tour hoặc dịch vụ của chính chuyến, `issues` có `PACKAGE_BENEFIT_UNBOUND`. Kiểm tra này không yêu cầu duyệt giá hoặc duyệt bố trí của Ship Manager.
