# POST /servicepackage/requests/{id}/reschedule

```mermaid
sequenceDiagram
    title POST /servicepackage/requests/{id}/reschedule — ServicepackageController.rescheduleRequest
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ServicepackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /servicepackage/requests/{id}/reschedule + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke rescheduleRequest(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: serviceRequests.reschedule()

    Note over Controller,Service: Source branch: if !"OPEN".equals(target.getStatus()) || service.getStatus() != ServiceStatus.ACTIVE
    Note over Controller,Service: Source branch: if !ServiceOperatingHours.isRestricted(service.getOperatingWindows(), service.getOperatingPeriods())
    Note over Controller,Service: Source branch: if !oldSchedule.getStartsAt().isAfter(now)
    Note over Controller,Service: Source branch: if !oldScheduleId.equals(expectedScheduleId)
    Note over Controller,Service: Source branch: if !schedule.getStartsAt().isAfter(now.plus(notice, ChronoUnit.MINUTES))
    Note over Controller,Service: Source branch: if !serviceId.equals(target.getService().getServiceId()) || target.getCruise(
    Note over Controller,Service: Source branch: if "PRE_CRUISE".equals(request.getUsageMode()) && request.getFareBenefitSnapshotId(
    Note over Controller,Service: Source branch: if (cruise.getStatus() != CruiseStatus.PUBLISHED && cruise.getStatus() != CruiseStatus.IN_PROGRESS
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.IN_PROGRESS && !service.isCanBuyPreCruise()
    Note over Controller,Service: Source branch: if passenger == null || booking == null || booking.getCruise(
    Note over Controller,Service: Source branch: if posLedger.isPosRequest(id)
    Note over Controller,Service: Source branch: if r.getPassenger().getUser(
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ServiceRepository.findByIdForUpdate()
            Service->>Repository: ServiceRequestRepository.claimRescheduleKey()
            Service->>Repository: ServiceRequestRepository.findRescheduleHash()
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
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
