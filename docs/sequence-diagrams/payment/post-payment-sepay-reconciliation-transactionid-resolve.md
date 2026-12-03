# POST /payment/sepay/reconciliation/{transactionId}/resolve

```mermaid
sequenceDiagram
    title POST /payment/sepay/reconciliation/{transactionId}/resolve — SepayController.resolveReconciliation
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/sepay/reconciliation/{transactionId}/resolve + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke resolveReconciliation(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: reconciliationService.resolve()

    Note over Controller,Service: Source branch: if BookingPaymentBalanceHelper.isHoldExpired(booking, now)
    Note over Controller,Service: Source branch: if amount == null || amount.signum() <= 0
    Note over Controller,Service: Source branch: if amount.compareTo(outstanding) > 0
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled
    Note over Controller,Service: Source branch: if booking.getCurrency(
    Note over Controller,Service: Source branch: if includeAudit && tx.getId() != null
    Note over Controller,Service: Source branch: if linkedBookingId == null
    Note over Controller,Service: Source branch: if paymentRepository.findByProcessorReference(processorRef).isPresent()
    Note over Controller,Service: Source branch: if request.getAction() == SepayReconciliationAction.APPLY_TO_BOOKING
    Note over Controller,Service: Source branch: if request.getTargetBookingId() != null && tx.getBooking() == null
    Note over Controller,Service: Source branch: if tx.getExpectedAmount() != null && tx.getTransferAmount() != null
    Note over Controller,Service: Source branch: if tx.getReconciliationStatus() == SepayReconciliationStatus.RESOLVED
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingRepository.findById()
            Service->>Repository: InstallmentRepository.findByBookingBookingIdOrderBySequenceNoAsc()
            Service->>Repository: PaymentRepository.findByProcessorReference()
            Service->>Repository: PaymentRepository.findForBooking()
            Service->>Repository: PaymentRepository.save()
            Service->>Repository: RefundRepository.findForBooking()
            Service->>Repository: SepayTransactionRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
