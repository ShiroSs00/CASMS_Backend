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

    Note over Controller,Service: Source branch: if !paymentGateway.verifyWebhookSignature(rawPayloadJson, signatureHeader)
    Note over Controller,Service: Source branch: if existingEvent.isPresent()
    Note over Controller,Service: Source branch: if payload.paymentId() != null
    Note over Controller,Service: Source branch: if payment != null
    Note over Controller,Service: Source branch: if payment == null && payload.processorReference() != null
    Note over Controller,Service: Source branch: switch payload.eventType().trim().toUpperCase(Locale.ROOT)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: PaymentRepository.findByIdForUpdate()
            Service->>Repository: PaymentRepository.findByProcessorReference()
            Service->>Repository: PaymentRepository.save()
            Service->>Repository: PaymentWebhookEventRepository.findByExternalEventId()
            Service->>Repository: PaymentWebhookEventRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
