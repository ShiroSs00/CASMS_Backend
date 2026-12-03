# PUT /payment/sepay/config/surcharge

```mermaid
sequenceDiagram
    title PUT /payment/sepay/config/surcharge — SepayController.updateSurchargeConfig
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /payment/sepay/config/surcharge + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateSurchargeConfig(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: sepayService.updateSurchargeConfig()

    Note over Controller,Service: Source branch: if !canManage
    Note over Controller,Service: Source branch: if brand != null && rate != null
    Note over Controller,Service: Source branch: if request == null
    Note over Controller,Service: Source branch: if request.getBrandSurchargeRates() != null && sepayProperties.getBrandSurchargeRates() != null
    Note over Controller,Service: Source branch: if request.getCardSurchargeEnabled() != null
    Note over Controller,Service: Source branch: if request.getCardSurchargePercent() != null
    Note over Controller,Service: Source branch: if request.getDomesticCardSurchargePercent() != null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
