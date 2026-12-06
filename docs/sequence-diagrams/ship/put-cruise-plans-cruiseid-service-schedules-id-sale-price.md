# PUT /cruise-plans/{cruiseId}/service-schedules/{id}/sale-price

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/service-schedules/{id}/sale-price — CruiseScopedProgramsController.updateServiceSalePrice
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseScopedProgramsController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/service-schedules/{id}/sale-price + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateServiceSalePrice(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Note over Controller: Handler contains inline logic; no application service invocation detected

    Note over Controller,Service: Source branch: if !"VND".equals(currency) || input.amount().stripTrailingZeros().scale() > 0
    Note over Controller,Service: Source branch: if changed == 0
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body

        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
