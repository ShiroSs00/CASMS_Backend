# POST /cruise/{cruiseId}/cruise-package-offers

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/cruise-package-offers — DepartureCruisePackageController.create
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as DepartureCruisePackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/cruise-package-offers + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke create(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.createOffer()

    Note over Controller,Service: Source branch: for var binding:bindings
    Note over Controller,Service: Source branch: if !"PUBLISHED".equals(version.getStatus())
    Note over Controller,Service: Source branch: if !cabinMappings.requireCategory(input.logicalCategoryId(),version.getId()).name().equals(input.logicalCategory())
    Note over Controller,Service: Source branch: if !input.salesStart().isBefore(input.salesEnd())
    Note over Controller,Service: Source branch: if !offer.getShipId().equals(version.getSourceShipId())
    Note over Controller,Service: Source branch: if !version.getLogicalCategories().contains(input.logicalCategory())
    Note over Controller,Service: Source branch: if binding.getOnboardActivityId()!=null) names.put(binding.getId(
    Note over Controller,Service: Source branch: if binding.getShoreExcursionId()!=null) names.put(binding.getId(
    Note over Controller,Service: Source branch: if cabinMappings.structuralCabinTypes(offer.getShipId()).stream().noneMatch(option -> option.type()==input.proposedCabinType())
    Note over Controller,Service: Source branch: if category.cabinType()!=input.proposedCabinType() || !offer.getShipId().equals(category.sourceShipId())
    Note over Controller,Service: Source branch: if ship==null) fail("FARE_SHIP_REQUIRED","Chuyến khởi hành chưa được phân công tàu."
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePackageRepository.flush()
            Service->>Repository: CruisePackageRepository.insert()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

## Kiểm tra tour khi áp dụng phiên bản mẫu

Service so quyền lợi tour trong phiên bản mẫu với các lần phục vụ trên đúng chuyến bằng ID nguồn. Khi thiếu, trả 422 kèm tên gói và danh sách tour. Giao dịch dừng trước khi lưu cấu hình gói. Khi đủ, tiếp tục kiểm tra và lưu theo luồng hiện hành. [Sơ đồ gắn gói và bổ sung chương trình](../ASM-PACKAGE-PROGRAM-FLOWS.md#gắn-hoặc-nâng-phiên-bản-gói)

## Chuẩn bị và bàn giao ASM

Khóa chuyến và kiểm tra quyền chuẩn bị ASM rồi đối chiếu ID mẫu trên mọi phiên bản đang áp dụng.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).

Kiểm tour còn thiếu khi tạo hoặc nâng phiên bản áp dụng cho quyền lợi INCLUDED và LIMITED_INCLUDED. OPTIONAL không chặn bước này.
