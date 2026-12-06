# POST /api/v1/payments/webhooks/{provider}

```mermaid
sequenceDiagram
    title POST /api/v1/payments/webhooks/{provider} — InternationalCruisePaymentController.handlePaymentWebhook
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/payments/webhooks/{provider} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke handlePaymentWebhook(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.processGatewayWebhook()

    Note over Controller,Service: Source branch: if (payment.getProcessorReference() == null || payment.getProcessorReference().isBlank()
    Note over Controller,Service: Source branch: if alreadySettled
    Note over Controller,Service: Source branch: if eligibleAmt.signum() > 0 && newTotal.compareTo(eligibleAmt) > 0
    Note over Controller,Service: Source branch: if eligibleAmt.signum() > 0 && newTotal.compareTo(eligibleAmt) >= 0
    Note over Controller,Service: Source branch: if existingEvent.isPresent()
    Note over Controller,Service: Source branch: if payment != null
    Note over Controller,Service: Source branch: if payment.getBooking(
    Note over Controller,Service: Source branch: if payment.getBooking() != null
    Note over Controller,Service: Source branch: if paymentGateway == null || !paymentGateway.isAvailable()
    Note over Controller,Service: Source branch: if terminalState
    Note over Controller,Service: Source branch: switch eventType
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
