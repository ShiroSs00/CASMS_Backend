# POST /payment/sepay/webhook

```mermaid
sequenceDiagram
    title POST /payment/sepay/webhook — SepayController.handleWebhook
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SepayController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/sepay/webhook + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke handleWebhook(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: sepayService.processWebhook()

    Note over Controller,Service: Source branch: if !ingestion.newlyCreated(
    Note over Controller,Service: Source branch: if !sepayProperties.isEnabled()
    Note over Controller,Service: Source branch: if !valid
    Note over Controller,Service: Source branch: if authHeader != null && !authHeader.isBlank()
    Note over Controller,Service: Source branch: if payload.getTransferType(
    Note over Controller,Service: Source branch: if sepayProperties.getApiKey() == null || sepayProperties.getApiKey().isBlank()
    Note over Controller,Service: Source branch: if token.regionMatches(true, 0, "Apikey ", 0, 7)
    Note over Controller,Service: Source branch: if token.regionMatches(true, 0, "Bearer ", 0, 7)
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
