# DELETE /api/v1/payment-methods/{id}

```mermaid
sequenceDiagram
    title DELETE /api/v1/payment-methods/{id} — InternationalCruisePaymentController.deletePaymentMethod
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: DELETE /api/v1/payment-methods/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke deletePaymentMethod(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.revokePaymentMethod()

    Note over Controller,Service: Source branch: if isStaffOrFinance(principal)
    Note over Controller,Service: Source branch: if passenger.getUser() != null && principal.getUserId().equals(passenger.getUser().getUserId())
    Note over Controller,Service: Source branch: if principal == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: RegisteredPaymentMethodRepository.findById()
            Service->>Repository: RegisteredPaymentMethodRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
