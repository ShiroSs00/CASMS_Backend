# POST /refunds/{refundId}/complete

```mermaid
sequenceDiagram
    title POST /refunds/{refundId}/complete — RefundController.completeRefund
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as RefundController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /refunds/{refundId}/complete + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke completeRefund(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: refundService.completeRefund()

    Note over Controller,Service: Source branch: for var line : lines
    Note over Controller,Service: Source branch: if !invoiceId.equals(invoice.getInvoiceId())
    Note over Controller,Service: Source branch: if !lines.isEmpty()
    Note over Controller,Service: Source branch: if !matches || payment.getCurrency() == null || invoice.getCurrency(
    Note over Controller,Service: Source branch: if !reference.equals(persistedRef)
    Note over Controller,Service: Source branch: if bookingId != null
    Note over Controller,Service: Source branch: if duplicateRef
    Note over Controller,Service: Source branch: if payment == null
    Note over Controller,Service: Source branch: if payment.getBooking() != null) return payment.getBooking().getBookingId(
    Note over Controller,Service: Source branch: if reference == null || reference.isBlank()
    Note over Controller,Service: Source branch: if reference.length() > MAX_REFERENCE_LENGTH
    Note over Controller,Service: Source branch: if refund.getApprovedAmount(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: InvoiceRepository.findFirstByBooking_BookingIdOrderByVersionNoDesc()
            Service->>Repository: RefundLineRepository.findByRefund_RefundId()
            Service->>Repository: RefundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc()
            Service->>Repository: RefundRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
