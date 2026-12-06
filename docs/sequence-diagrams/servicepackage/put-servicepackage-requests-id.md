# PUT /servicepackage/requests/{id}

```mermaid
sequenceDiagram
    title PUT /servicepackage/requests/{id} — ServicepackageController.updateRequest
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ServicepackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /servicepackage/requests/{id} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateRequest(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: serviceRequests.updatePending()

    Note over Controller,Service: Source branch: if !ServiceOperatingHours.isRestricted(service.getOperatingWindows(), service.getOperatingPeriods())
    Note over Controller,Service: Source branch: if !lockedSchedule.getService().getServiceId().equals(service.getServiceId()
    Note over Controller,Service: Source branch: if !schedule.getStartsAt().isAfter(now.plus(notice, ChronoUnit.MINUTES))
    Note over Controller,Service: Source branch: if "PRE_CRUISE".equals(request.getUsageMode()) && request.getFareBenefitSnapshotId(
    Note over Controller,Service: Source branch: if (cruise.getStatus() != CruiseStatus.PUBLISHED && cruise.getStatus() != CruiseStatus.IN_PROGRESS
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.IN_PROGRESS && !service.isCanBuyPreCruise()
    Note over Controller,Service: Source branch: if lockedSchedule != null) fareEntitlements.validateServiceWindow(r.getFareBenefitSnapshotId(), lockedSchedule
    Note over Controller,Service: Source branch: if other + quantity > lockedSchedule.getCapacity()
    Note over Controller,Service: Source branch: if p.hasRole(Role.ONBOARD_STAFF)
    Note over Controller,Service: Source branch: if posLedger.isPosRequest(id)
    Note over Controller,Service: Source branch: if quantity == null || quantity < 1
    Note over Controller,Service: Source branch: if r.getBooking() == null || r.getBooking().getCruise() == null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ServiceRepository.findByIdForUpdate()
            Service->>Repository: ServiceRequestRepository.lockById()
            Service->>Repository: ServiceRequestRepository.sumActiveQuantityForSchedule()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalArgumentException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
