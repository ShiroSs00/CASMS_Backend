# POST /refunds

```mermaid
sequenceDiagram
    title POST /refunds — RefundController.createRefund
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as RefundController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /refunds + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createRefund(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: refundService.createRefund()

    Note over Controller,Service: Source branch: for var allocation : refundLineRepository.findAllocationsForLine(lineId)
    Note over Controller,Service: Source branch: for var input : inputs
    Note over Controller,Service: Source branch: for var input : requested
    Note over Controller,Service: Source branch: for var line : existing) byInvoiceLine.put(line.getInvoiceLine().getInvoiceLineId(), line
    Note over Controller,Service: Source branch: for var line : lines
    Note over Controller,Service: Source branch: if !RefundBalance.isRefundableStatus(payment.getStatus())
    Note over Controller,Service: Source branch: if !invoiceId.equals(source.getInvoice().getInvoiceId())
    Note over Controller,Service: Source branch: if !lineIds.add(lineId)
    Note over Controller,Service: Source branch: if !matchesRequestedLines(request.getLines(), lines)
    Note over Controller,Service: Source branch: if !payment.getPaymentId().equals(refund.getOriginalPayment().getPaymentId()
    Note over Controller,Service: Source branch: if "VND".equalsIgnoreCase(currency.strip()) && scale > 0
    Note over Controller,Service: Source branch: if RefundBalance.eligible(payment).signum() <= 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: RefundLineRepository.findByRefund_RefundId()
            Service->>Repository: RefundLineRepository.save()
            Service->>Repository: RefundRepository.findByIdempotencyKey()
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
