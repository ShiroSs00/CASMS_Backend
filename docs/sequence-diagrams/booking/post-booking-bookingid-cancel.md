# POST /booking/{bookingId}/cancel

```mermaid
sequenceDiagram
    title POST /booking/{bookingId}/cancel — BookingController.cancel
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /booking/{bookingId}/cancel + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke cancel(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.cancel()

    Note over Controller,Service: Source branch: for BookingPassenger bp : bookingPassengers
    Note over Controller,Service: Source branch: for BookingPassenger bp : passengers
    Note over Controller,Service: Source branch: for Installment inst : installments
    Note over Controller,Service: Source branch: for Payment p : bookingPayments
    Note over Controller,Service: Source branch: if !isStaff && !booking.getBookedByUser().getUserId().equals(principal.getUserId())
    Note over Controller,Service: Source branch: if BookingAgentCruiseScope.assignee(principal) != null
    Note over Controller,Service: Source branch: if auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Confirmed
    Note over Controller,Service: Source branch: if bookingPayments != null
    Note over Controller,Service: Source branch: if bp.getFareOfferId() != null
    Note over Controller,Service: Source branch: if bpp != null && bpp.getTourPackage() != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingContractRepository.save()
            Service->>Repository: BookingPassengerRepository.findByBookingBookingId()
            Service->>Repository: BookingPassengerRepository.save()
            Service->>Repository: BookingRepository.save()
            Service->>Repository: CabinAssignmentRepository.save()
            Service->>Repository: CruiseCheckinRepository.existsBoardedByBookingId()
            Service->>Repository: InstallmentRepository.findByBookingBookingIdOrderBySequenceNoAsc()
            Service->>Repository: InstallmentRepository.save()
            Service->>Repository: PaymentRepository.findForBooking()
            Service->>Repository: PaymentRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
