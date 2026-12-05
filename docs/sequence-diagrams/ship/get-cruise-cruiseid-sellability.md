# GET /cruise/{cruiseId}/sellability

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/sellability — CruiseController.getPublicSellability
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/sellability + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getPublicSellability(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.getPublicSellability()
        Controller->>Service: service.requireBookingAgentAssignment()

    Note over Controller,Service: Source branch: for CabinType type : CabinType.values()
    Note over Controller,Service: Source branch: for CruiseTourPackage ctp : ctpList
    Note over Controller,Service: Source branch: if !currentCommercialEligibility
    Note over Controller,Service: Source branch: if !hasInventory || totalAvailableCabinCapacity == 0
    Note over Controller,Service: Source branch: if cruise.getStatus(
    Note over Controller,Service: Source branch: if cruise.getStatus() == CruiseStatus.CANCELLED
    Note over Controller,Service: Source branch: if cruise.getStatus() == CruiseStatus.DRAFT
    Note over Controller,Service: Source branch: if depositPercentage != null && depositPercentage.compareTo(BigDecimal.ONE) > 0
    Note over Controller,Service: Source branch: if includeDetails
    Note over Controller,Service: Source branch: if isStopped
    Note over Controller,Service: Source branch: if pkg == null
    Note over Controller,Service: Source branch: if unified && hasCommercialScope
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```

### Booking chỉ cabin V3

Kết quả gồm `saleScope`. CABIN_ONLY dùng giá phòng VND đã duyệt và tồn kho phòng chưa bị chiếm. `cabinTypes[].approvedRoomPriceVnd` là giá nguyên phòng. Số chỗ khả dụng của mỗi phòng tối đa hai và không có chỗ lẻ trong phòng đã giữ.
