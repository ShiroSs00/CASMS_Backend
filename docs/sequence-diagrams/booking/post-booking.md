# POST /booking

```mermaid
sequenceDiagram
    title POST /booking — BookingController.create
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /booking + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke create(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.createBooking()
        Controller->>Service: idempotencyService.executeBookingCreate()

    Note over Controller,Service: Source branch: for Booking candidate : expired
    Note over Controller,Service: Source branch: for BookingPassenger bp : bookingPassengers
    Note over Controller,Service: Source branch: for BookingPassenger bp : passengers
    Note over Controller,Service: Source branch: for Installment inst : installments
    Note over Controller,Service: Source branch: for Map.Entry<CabinType, Long> entry : requestedPassengersByType.entrySet()
    Note over Controller,Service: Source branch: for PassengerBookingItemRequest pReq : request.getPassengers()
    Note over Controller,Service: Source branch: for QuoteLineItem line : matchedQuoteLines
    Note over Controller,Service: Source branch: for UUID cabinId : sortedCabinIds
    Note over Controller,Service: Source branch: for int i = 0; i < maxAttempts; i++
    Note over Controller,Service: Source branch: for int i = 0; i < request.getPassengers().size(); i++
    Note over Controller,Service: Source branch: for var line : lines
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(request.getBookForOthers()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingContractRepository.save()
            Service->>Repository: BookingPassengerPackageRepository.save()
            Service->>Repository: BookingPassengerRepository.countActivePassengersByCruiseId()
            Service->>Repository: BookingPassengerRepository.save()
            Service->>Repository: BookingQuoteRepository.save()
            Service->>Repository: BookingRepository.flush()
            Service->>Repository: BookingRepository.save()
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinAndCruise()
            Service->>Repository: CabinAssignmentRepository.countActiveAssignmentsByCabinTypeAndCruise()
            Service->>Repository: CabinAssignmentRepository.save()
            Service->>Repository: CabinRepository.sumCapacityByShipIdAndCabinType()
            Service->>Repository: PassengerRepository.save()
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

Để đặt phòng V3, gửi `cabinOnly: true` cùng quoteId, cabinId và đúng số hành khách trong từng phòng. Backend khóa chuyến rồi cabin theo UUID, kiểm tra báo giá và revision giá hiện hành, đối chiếu nhóm, kiểm tra cabin chưa có người chiếm chỗ và nguồn cung đang giữ hạng. Transaction lưu Draft, cabin assignments, thời hạn giữ và quote đã sử dụng. Gửi lại với cùng Idempotency-Key theo quy tắc hiện có.

Booking V3 cabin-only tái kiểm tra phạm vi đã mở và điều khoản chung trong giao dịch giữ chỗ.
