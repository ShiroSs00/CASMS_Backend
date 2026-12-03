# POST /refunds/{refundId}/approve

```mermaid
sequenceDiagram
    title POST /refunds/{refundId}/approve — RefundController.approveRefund
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as RefundController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /refunds/{refundId}/approve + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke approveRefund(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: refundService.approveRefund()

    Note over Controller,Service: Source branch: if "VND".equalsIgnoreCase(currency.strip()) && scale > 0
    Note over Controller,Service: Source branch: if amount == null || currency == null
    Note over Controller,Service: Source branch: if approvedByUserId == null
    Note over Controller,Service: Source branch: if approvedByUserId.equals(existingApprover
    Note over Controller,Service: Source branch: if auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal
    Note over Controller,Service: Source branch: if refund.getStatus() != RefundStatus.Requested
    Note over Controller,Service: Source branch: if refund.getStatus() == RefundStatus.Approved
    Note over Controller,Service: Source branch: if request.getApprovedAmount(
    Note over Controller,Service: Source branch: if request.getApprovedAmount().compareTo(refund.getRequestedAmount()) > 0
    Note over Controller,Service: Source branch: if scale > 4
    Note over Controller,Service: Source branch: if scope.getBookingId() != null && bookingRepository != null
    Note over Controller,Service: Source branch: if scope.getOriginalPaymentId(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: RefundLineRepository.findByRefund_RefundId()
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
