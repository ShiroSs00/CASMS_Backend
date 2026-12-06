# GET /booking/{bookingId}/contract/print

```mermaid
sequenceDiagram
    title GET /booking/{bookingId}/contract/print — BookingController.printContract
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /booking/{bookingId}/contract/print + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke printContract(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.generateContractHtml()

    Note over Controller,Service: Source branch: for BookingPassenger bp : bookingPassengers
    Note over Controller,Service: Source branch: for Installment inst : installments
    Note over Controller,Service: Source branch: if !isStaff && !booking.getBookedByUser().getUserId().equals(principal.getUserId())
    Note over Controller,Service: Source branch: if BookingAgentCruiseScope.assignee(principal) != null
    Note over Controller,Service: Source branch: if auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Confirmed
    Note over Controller,Service: Source branch: if bp.getFareOfferId() != null
    Note over Controller,Service: Source branch: if bpp != null && bpp.getTourPackage() != null
    Note over Controller,Service: Source branch: if c.getDeck() != null
    Note over Controller,Service: Source branch: if cancelled
    Note over Controller,Service: Source branch: if inst.getSequenceNo() == 1
    Note over Controller,Service: Source branch: if inst.getSequenceNo() == 2
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
