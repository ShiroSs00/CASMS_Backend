# POST /booking/quotes

```mermaid
sequenceDiagram
    title POST /booking/quotes — BookingController.createQuote
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /booking/quotes + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createQuote(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.createQuote()

    Note over Controller,Service: Source branch: for Map.Entry<CabinType, Long> entry : requestedPassengersByType.entrySet()
    Note over Controller,Service: Source branch: for Map.Entry<UUID, List<PassengerQuoteItem>> entry : cabinPassengersMap.entrySet()
    Note over Controller,Service: Source branch: for PassengerQuoteItem pReq : request.getPassengers()
    Note over Controller,Service: Source branch: for byte b : hash
    Note over Controller,Service: Source branch: for var choice : requested
    Note over Controller,Service: Source branch: if !assigned
    Note over Controller,Service: Source branch: if !cabin.getShip().getShipId().equals(cruise.getShip().getShipId())
    Note over Controller,Service: Source branch: if !request.getCurrency().trim().equalsIgnoreCase(currency)
    Note over Controller,Service: Source branch: if !unified
    Note over Controller,Service: Source branch: if "CABIN_ONLY".equals(saleScope)
    Note over Controller,Service: Source branch: if actual == null || !expected.equalsIgnoreCase(actual.strip())
    Note over Controller,Service: Source branch: if baseFare == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerRepository.countActivePassengersByCruiseId()
            Service->>Repository: BookingQuoteRepository.save()
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise()
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinTypeAndCruise()
            Service->>Repository: CabinRepository.sumCapacityByShipIdAndCabinType()
            Service->>Repository: CruiseRepository.findById()
            Service->>Repository: CruiseRepository.findByIdForUpdate()
            Service->>Repository: UserRepository.findById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```


Giới hạn bán tách số khách và số cabin; tồn cabin vẫn dùng chung. [Luồng giới hạn](../cruisepackage/put-cruise-cruiseid-cruise-package-offers-offerid-sale-caps.md).

### Booking chỉ cabin V3

Gửi `cabinOnly: true` cùng cabinId vật lý của từng khách để lấy báo giá V3 chính thức. Tối đa 2 người/phòng, không nhận gói. Giá phòng VND từ hồ sơ OPS duyệt tính một lần theo cabin, thuế áp trên tổng tiền phòng và phí cảng tính theo hành khách. Backend lưu `roomRateApprovalRevision` và phân bổ giá phòng vào line đầu của mỗi cabin. Báo giá có thời hạn và chưa giữ chỗ.

Chuyến mở CABIN_ONLY yêu cầu `cabinOnly: true`. Với chuyến WHOLE_CRUISE, điều kiện gói fare đang mở vẫn áp dụng dù khách chỉ chọn cabin.
