# POST /payment/sepay/checkout

```mermaid
sequenceDiagram
    title POST /payment/sepay/checkout — SepayController.createCheckout
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/sepay/checkout + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createCheckout(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: sepayService.createCheckout()

    Note over Controller,Service: Source branch: for Payment stalePending : activePendingList
    Note over Controller,Service: Source branch: for Throwable cause = error; cause != null; cause = cause.getCause()
    Note over Controller,Service: Source branch: if !"VIETQR".equalsIgnoreCase(paymentChannel)
    Note over Controller,Service: Source branch: if !activePendingList.isEmpty()
    Note over Controller,Service: Source branch: if !isCheckoutUniquenessConflict(conflict)
    Note over Controller,Service: Source branch: if !matchesBookingCurrency && !matchesVndOptionsUsd
    Note over Controller,Service: Source branch: if !sepayProperties.isEnabled()
    Note over Controller,Service: Source branch: if "VIETQR".equalsIgnoreCase(paymentChannel
    Note over Controller,Service: Source branch: if BookingPaymentBalanceHelper.isHoldExpired(booking, now)
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled
    Note over Controller,Service: Source branch: if cap.signum() <= 0
    Note over Controller,Service: Source branch: if existing.getRequestedAmount(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
