# POST /payment/sepay/card-checkout

```mermaid
sequenceDiagram
    title POST /payment/sepay/card-checkout — SepayController.createCardCheckout
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/sepay/card-checkout + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createCardCheckout(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: sepayService.createCardCheckout()

    Note over Controller,Service: Source branch: for Installment inst : installments
    Note over Controller,Service: Source branch: if !canReadAll
    Note over Controller,Service: Source branch: if !isAllowed
    Note over Controller,Service: Source branch: if !isCardPaymentEnabled()
    Note over Controller,Service: Source branch: if !sepayProperties.isEnabled()
    Note over Controller,Service: Source branch: if "MASTERCARD".equals(upper
    Note over Controller,Service: Source branch: if "MASTERCARD".equalsIgnoreCase(cardBrand)
    Note over Controller,Service: Source branch: if "USD".equalsIgnoreCase(paymentCurrency)
    Note over Controller,Service: Source branch: if "VISA".equals(upper) || "SEPAY_VISA".equals(upper)
    Note over Controller,Service: Source branch: if (rawCurrency == null || rawCurrency.isBlank())
    Note over Controller,Service: Source branch: if alloc.compareTo(BigDecimal.ZERO) > 0
    Note over Controller,Service: Source branch: if booking != null && payment.getPaymentId() != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingRepository.findById()
            Service->>Repository: InstallmentRepository.findByBookingBookingIdOrderBySequenceNoAsc()
            Service->>Repository: PaymentRepository.findByIdempotencyKey()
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
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
