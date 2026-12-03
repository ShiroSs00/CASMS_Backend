# POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/upgrade-version

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/upgrade-version — DepartureCruisePackageController.upgrade
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as DepartureCruisePackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/cruise-package-offers/{offerId}/upgrade-version + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke upgrade(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.upgradeOffer()

    Note over Controller,Service: Source branch: for var binding:bindings
    Note over Controller,Service: Source branch: if !"PUBLISHED".equals(version.getStatus())
    Note over Controller,Service: Source branch: if !cabinMappings.requireCategory(input.logicalCategoryId(),version.getId()).name().equals(input.logicalCategory())
    Note over Controller,Service: Source branch: if !input.salesStart().isBefore(input.salesEnd())
    Note over Controller,Service: Source branch: if !offer.getCruiseId().equals(cruiseId)) fail("FARE_OFFER_CRUISE_MISMATCH","Gói vé không thuộc chuyến khởi hành."
    Note over Controller,Service: Source branch: if !offer.getShipId().equals(version.getSourceShipId())
    Note over Controller,Service: Source branch: if !old.getTemplateId().equals(version.getTemplateId())) fail("FARE_TEMPLATE_MISMATCH","Chỉ nâng phiên bản trong cùng mẫu gói vé."
    Note over Controller,Service: Source branch: if !version.getLogicalCategories().contains(input.logicalCategory())
    Note over Controller,Service: Source branch: if binding.getOnboardActivityId()!=null) names.put(binding.getId(
    Note over Controller,Service: Source branch: if binding.getShoreExcursionId()!=null) names.put(binding.getId(
    Note over Controller,Service: Source branch: if cabinMappings.structuralCabinTypes(offer.getShipId()).stream().noneMatch(option -> option.type()==input.proposedCabinType())
    Note over Controller,Service: Source branch: if category.cabinType()!=input.proposedCabinType() || !offer.getShipId().equals(category.sourceShipId())
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePackageRepository.flush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```

## Kiểm tra tour khi áp dụng phiên bản mẫu

Service so quyền lợi tour trong phiên bản mẫu với các lần phục vụ trên đúng chuyến bằng ID nguồn. Khi thiếu, trả 422 kèm tên gói và danh sách tour. Giao dịch dừng trước khi lưu cấu hình gói. Khi đủ, tiếp tục kiểm tra và lưu theo luồng hiện hành. [Sơ đồ gắn gói và bổ sung chương trình](../ASM-PACKAGE-PROGRAM-FLOWS.md#gắn-hoặc-nâng-phiên-bản-gói)

## Chuẩn bị và bàn giao ASM

Điều kiện chuẩn bị ASM và kiểm tra mẫu trùng theo chuyến được thực thi trong cùng giao dịch.

[Sơ đồ chi tiết](../ASM-PREPARATION-EDITS.md).

Kiểm tour còn thiếu khi tạo hoặc nâng phiên bản áp dụng cho quyền lợi INCLUDED và LIMITED_INCLUDED. OPTIONAL không chặn bước này.
