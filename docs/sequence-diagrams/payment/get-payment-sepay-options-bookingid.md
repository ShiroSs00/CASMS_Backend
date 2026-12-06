# GET /payment/sepay/options/{bookingId}

```mermaid
sequenceDiagram
    title GET /payment/sepay/options/{bookingId} — SepayController.getPaymentOptions
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /payment/sepay/options/{bookingId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getPaymentOptions(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: sepayService.getPaymentOptions()

    Note over Controller,Service: Source branch: for Installment inst : installments
    Note over Controller,Service: Source branch: if !canCollect
    Note over Controller,Service: Source branch: if !instCancelled && !isPaid && !foundCurrentDue && canCollect
    Note over Controller,Service: Source branch: if !installments.isEmpty()
    Note over Controller,Service: Source branch: if !isBookingVnd
    Note over Controller,Service: Source branch: if !sepayProperties.isEnabled()
    Note over Controller,Service: Source branch: if activeList.isEmpty()
    Note over Controller,Service: Source branch: if bookingContractRepository == null || bookingId == null
    Note over Controller,Service: Source branch: if canReadAll
    Note over Controller,Service: Source branch: if currentDueStage != null
    Note over Controller,Service: Source branch: if fullyPaid
    Note over Controller,Service: Source branch: if holdExpired
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: InstallmentRepository.findByBookingBookingIdOrderBySequenceNoAsc()
            Service->>Repository: PaymentRepository.findForBookingReadOnly()
            Service->>Repository: RefundRepository.findForBooking()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
