# POST /api/onboard-operations/activities/book

```mermaid
sequenceDiagram
    title POST /api/onboard-operations/activities/book — OnboardOperationController.bookActivity
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as OnboardOperationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/onboard-operations/activities/book + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke bookActivity(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationService.bookActivityWithFolio()

    Note over Controller,Service: Source branch: if AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireActivity(activityId
    Note over Controller,Service: Source branch: if account == null
    Note over Controller,Service: Source branch: if activity.getCapacity() != null && occupied + effectiveQuantity >= maxCapacity
    Note over Controller,Service: Source branch: if activity.getCruise() != null && activity.getCruise().getStatus() == CruiseStatus.DRAFT
    Note over Controller,Service: Source branch: if activity.getStatus() != OnboardActivityStatus.OPEN
    Note over Controller,Service: Source branch: if bppOpt.isPresent() && bppOpt.get().getTourPackage() != null
    Note over Controller,Service: Source branch: if budget.remainingAmount().compareTo(totalCharge) < 0
    Note over Controller,Service: Source branch: if occupied + effectiveQuantity > maxCapacity
    Note over Controller,Service: Source branch: if overageQuantity > 0 && !"CHARGE_CATALOG_PRICE".equals(mapping.getOveragePolicy())
    Note over Controller,Service: Source branch: if overageQuantity > 0 && "BLOCK".equals(mapping.getOveragePolicy())
    Note over Controller,Service: Source branch: if packageActivity.isPresent(
    Note over Controller,Service: Source branch: if totalCharge.compareTo(BigDecimal.ZERO) > 0
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerPackageRepository.lockByBookingPassengerId()
            Service->>Repository: BookingPassengerRepository.findById()
            Service->>Repository: OnboardActivityRepository.lockActivity()
            Service->>Repository: OnboardTransactionRepository.save()
            Service->>Repository: RegistrationRepository.existsByBookingPassenger_BookingPassengerIdAndOnboardActivity_OnboardActivityIdAndStatusIn()
            Service->>Repository: RegistrationRepository.save()
            Service->>Repository: RegistrationRepository.sumOnboardParticipants()
            Service->>Repository: RegistrationRepository.sumQuantityByPassengerAndActivity()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
