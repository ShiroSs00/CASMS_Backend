# GET /servicepackage/services/{id}/availability

```mermaid
sequenceDiagram
    title GET /servicepackage/services/{id}/availability — ServicepackageController.serviceAvailability
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ServicepackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /servicepackage/services/{id}/availability + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke serviceAvailability(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.serviceAvailable()

    Note over Controller,Service: Source branch: if quantity == null || quantity < 1
    Note over Controller,Service: Source branch: if s.getCapacity() == null
    Note over Controller,Service: Source branch: if s.getStatus() != ServiceStatus.ACTIVE
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ServiceRequestRepository.sumActiveQuantity()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    end
```

Dịch vụ walk-in của offer PUBLISHED được đối chiếu trực tiếp với quyền lợi INCLUDED/LIMITED_INCLUDED ở phiên bản áp dụng và mapping đúng tàu. Luồng này đọc theo serviceId và bảo toàn điều kiện ACTIVE.
