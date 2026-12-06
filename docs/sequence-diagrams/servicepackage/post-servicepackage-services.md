# POST /servicepackage/services

```mermaid
sequenceDiagram
    title POST /servicepackage/services — ServicepackageController.createService
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ServicepackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /servicepackage/services + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createService(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.saveService()

    Note over Controller,Service: Source branch: if !s.isCanBuyPreCruise() && !s.isCanBuyOnboard()
    Note over Controller,Service: Source branch: if s.getCapacity() != null && s.getCapacity() < 1
    Note over Controller,Service: Source branch: if s.getDefaultRequiredStaff() < 1
    Note over Controller,Service: Source branch: if s.getDefaultRequiredStaff() == null) s.setDefaultRequiredStaff(1
    Note over Controller,Service: Source branch: if s.getPreCruiseUsageLimit() != null) throw new IllegalArgumentException("UNLIMITED must not have a usage limit"
    Note over Controller,Service: Source branch: if s.getPreCruiseUsageLimit() == null || s.getPreCruiseUsageLimit() < 1
    Note over Controller,Service: Source branch: if s.getPreCruiseUsagePolicy() == ServiceUsagePolicy.PER_DAY && !s.isRequiresSchedule()
    Note over Controller,Service: Source branch: if s.getPreCruiseUsagePolicy() == ServiceUsagePolicy.UNLIMITED
    Note over Controller,Service: Source branch: if s.getPreCruiseUsagePolicy() == null
    Note over Controller,Service: Source branch: if s.getPrice() == null
    Note over Controller,Service: Source branch: if s.getPrice().compareTo(new BigDecimal("999999999999")) > 0
    Note over Controller,Service: Source branch: if s.getPrice().signum() < 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ServiceRepository.existsByServiceCodeAndServiceIdNot()
            Service->>Repository: ServiceRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws com.casms.common.exception.BusinessException; HTTP mapping requires exception-handler review
    end
```
