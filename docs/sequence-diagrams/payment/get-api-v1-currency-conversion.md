# GET /api/v1/currency-conversion

```mermaid
sequenceDiagram
    title GET /api/v1/currency-conversion — InternationalCruisePaymentController.convertCurrency
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /api/v1/currency-conversion + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke convertCurrency(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: currencyExchangeService.convertForDisplay()
        Controller->>Service: currencyExchangeService.convertForSettlement()

    Note over Controller,Service: Source branch: if !from.equals(to) && !explicitCustomerDccConsent
    Note over Controller,Service: Source branch: if "USD".equals(sourceMeta.currencyCode()) && DEFAULT_USD_RATES.containsKey(targetMeta.currencyCode())
    Note over Controller,Service: Source branch: if "USD".equals(targetMeta.currencyCode()) && DEFAULT_USD_RATES.containsKey(sourceMeta.currencyCode())
    Note over Controller,Service: Source branch: if amount == null || amount.signum() < 0
    Note over Controller,Service: Source branch: if dbRate.isPresent()
    Note over Controller,Service: Source branch: if sourceMeta.currencyCode().equals(targetMeta.currencyCode())
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
