# POST /employees/{employeeId}/activation-email/retry

```mermaid
sequenceDiagram
    title POST /employees/{employeeId}/activation-email/retry — EmployeeAccountController.retryActivationEmail
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as EmployeeAccountController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /employees/{employeeId}/activation-email/retry + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke retryActivationEmail(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.retryActivationEmail()

    Note over Controller,Service: Source branch: if !"PENDING_ACTIVATION".equals(employee.status())
    Note over Controller,Service: Source branch: if !email.equals(before.email())
    Note over Controller,Service: Source branch: if "PENDING_ACTIVATION".equals(before.status())
    Note over Controller,Service: Source branch: if actor == null || !actor.isEnabled() || !actor.isAccountNonLocked(
    Note over Controller,Service: Source branch: if updated == 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
