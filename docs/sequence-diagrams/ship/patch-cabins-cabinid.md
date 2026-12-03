# PATCH /cabins/{cabinId}

```mermaid
sequenceDiagram
    title PATCH /cabins/{cabinId} — CabinController.update
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CabinController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PATCH /cabins/{cabinId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke update(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.update()

    Note over Controller,Service: Source branch: if cabin.getStatus(
    Note over Controller,Service: Source branch: if hasModelFixedFields(request)
    Note over Controller,Service: Source branch: if request.getCapacity() != null
    Note over Controller,Service: Source branch: if request.getCapacity() < 1
    Note over Controller,Service: Source branch: if request.getIsAccessible() != null) cabin.setIsAccessible(request.getIsAccessible()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CabinRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
