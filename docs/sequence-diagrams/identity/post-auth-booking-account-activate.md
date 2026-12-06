# POST /auth/booking-account/activate

```mermaid
sequenceDiagram
    title POST /auth/booking-account/activate — BookingAccountController.activate
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingAccountController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /auth/booking-account/activate + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke activate(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.activate()

    Note over Controller,Service: Source branch: if password != null && password.getBytes(StandardCharsets.UTF_8).length > 72
    Note over Controller,Service: Source branch: if password == null || password.isBlank(
    Note over Controller,Service: Source branch: if token == null || token.isBlank() || token.length() > MAX_ACTIVATION_TOKEN_LENGTH
    Note over Controller,Service: Source branch: if updated != 1) throw new BusinessException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "Account is disabled"
    Note over Controller,Service: Source branch: if users.isEmpty()) throw invalidSetupToken(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
