# POST /booking/change-cabin

```mermaid
sequenceDiagram
    title POST /booking/change-cabin — BookingController.changeCabin
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /booking/change-cabin + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke changeCabin(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.changeCabin()

    Note over Controller,Service: Source branch: for BookingPassenger bp : bookingPassengers
    Note over Controller,Service: Source branch: for Installment inst : installments
    Note over Controller,Service: Source branch: if !isStaff && !booking.getBookedByUser().getUserId().equals(principal.getUserId())
    Note over Controller,Service: Source branch: if !newCabin.getShip().getShipId().equals(cruise.getShip().getShipId())
    Note over Controller,Service: Source branch: if BookingAgentCruiseScope.assignee(principal) != null
    Note over Controller,Service: Source branch: if auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Confirmed
    Note over Controller,Service: Source branch: if bp.getFareOfferId() != null
    Note over Controller,Service: Source branch: if bpp != null && bpp.getTourPackage() != null
    Note over Controller,Service: Source branch: if c.getDeck() != null
    Note over Controller,Service: Source branch: if cancelled
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerRepository.save()
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise()
            Service->>Repository: CabinAssignmentRepository.flush()
            Service->>Repository: CabinAssignmentRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```

## CASMS-92 changed behavior review

See [booking end-to-end flows](../CASMS-92-BOOKING-FLOWS.md) for reviewed ownership, identity mapping, financial projection, physical contract and transaction changes. Unchanged branches retain their earlier review status.

### Phòng độc lập V3

Với booking phòng độc lập V3, `bookingPassengerId` xác định cả nhóm đã mua phòng. Gửi `assignWholeGroup: true` khi nhóm có hai người. Cabin đích phải trống, cùng loại đã chốt trong báo giá và đủ sức chứa. Hết hạn giữ, đã qua giờ khởi hành, có bằng chứng lên tàu hoặc rời tàu đều chặn thao tác. Hai lần gửi cùng cabin đích không ghi thêm lịch sử. Quote, giá, hạn giữ và khoản thanh toán giữ nguyên.

```mermaid
sequenceDiagram
    actor Client
    participant Security
    participant Controller as BookingController
    participant Service as BookingService
    participant Checkin as CruiseCheckinRepository
    participant Inventory as FareHoldInventory
    participant DB as PostgreSQL
    Client->>Security: POST /booking/change-cabin
    Security->>Controller: Kiểm tra quyền đổi cabin
    Controller->>Service: changeCabin(request, principal)
    Service->>DB: Khóa booking, hành khách và chuyến
    Service->>Service: Kiểm tra quyền truy cập và trạng thái giữ chỗ
    Service->>DB: Đọc cả nhóm đang ở cùng cabin
    alt Cabin đích là cabin hiện tại
        Service-->>Controller: Trả booking hiện tại
    else Khác cabin
        Service->>Checkin: Kiểm tra check-in và gangway đã chấp nhận
        Checkin->>DB: Đọc bằng chứng theo thành viên
        Service->>DB: Khóa cabin nguồn và đích theo thứ tự UUID
        Service->>Service: Kiểm tra xác nhận cả nhóm, loại cabin và sức chứa
        Service->>DB: Đóng phân phòng cũ và tạo phân phòng mới cho cả nhóm
        Service->>Inventory: Kiểm tra giữ hạng fare dùng chung
        Inventory->>DB: Đọc tồn kho sau thay đổi trong cùng transaction
        alt Bất kỳ điều kiện nào không đạt
            Service-->>Controller: Lỗi nghiệp vụ và rollback
        else Thành công
            Service-->>Controller: Booking và cabin đã cập nhật
        end
    end
    Controller-->>Client: Phản hồi HTTP
```
