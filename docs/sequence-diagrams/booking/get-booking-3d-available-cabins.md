# GET /booking/3d-available-cabins

```mermaid
sequenceDiagram
    title GET /booking/3d-available-cabins — BookingController.getThreeDimensionalAvailableCabins
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /booking/3d-available-cabins + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getThreeDimensionalAvailableCabins(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.getThreeDimensionalAvailableCabins()
        Controller->>Service: bookingService.requireAssignedCruise()

    Note over Controller,Service: Source branch: for Cabin cabin : cabins
    Note over Controller,Service: Source branch: if !mainflow.usesUnifiedPackages(cruiseId)
    Note over Controller,Service: Source branch: if cabin.getCapacity() != null && cabin.getCapacity() > 20
    Note over Controller,Service: Source branch: if cabin.getModelWidth(
    Note over Controller,Service: Source branch: if cruise.getDepartureDatetime(
    Note over Controller,Service: Source branch: if cruise.getOpenedForSaleAt() == null || cruise.getStatus() != CruiseStatus.PUBLISHED
    Note over Controller,Service: Source branch: if cruise.getShip() == null
    Note over Controller,Service: Source branch: if cruise.getStoppedAt() != null
    Note over Controller,Service: Source branch: if includeModelPlacement
    Note over Controller,Service: Source branch: if itinerary.getStatus() != ItineraryStatus.OPEN_FOR_SALE
    Note over Controller,Service: Source branch: if itinerary.getStatus() == ItineraryStatus.SUSPENDED
    Note over Controller,Service: Source branch: if mapping != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```

Sau khi kiểm tra mở bán, BookingService truy vấn snapshot V3 đã duyệt theo chuyến. `approvedRoomPriceVnd` là giá một phòng cho cả chuyến theo loại cabin và không nhân hệ số boong. Dữ liệu phục vụ hiển thị.

### Booking chỉ cabin V3

Chuyến đã mở CABIN_ONLY dùng kiểm tra điều khoản đã duyệt và danh sách cabin nguyên phòng; dữ liệu vị trí 3D giữ nguyên.
