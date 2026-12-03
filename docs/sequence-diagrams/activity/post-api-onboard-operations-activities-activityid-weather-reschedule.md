# POST /api/onboard-operations/activities/{activityId}/weather-reschedule

```mermaid
sequenceDiagram
    title POST /api/onboard-operations/activities/{activityId}/weather-reschedule — OnboardOperationController.rescheduleActivity
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as OnboardOperationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/onboard-operations/activities/{activityId}/weather-reschedule + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke rescheduleActivity(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: operationService.dynamicWeatherReschedule()

    Note over Controller,Service: Source branch: for Registration reg : registeredList
    Note over Controller,Service: Source branch: if activity.getCruise() != null && activity.getCruise().getStatus() == CruiseStatus.DRAFT
    Note over Controller,Service: Source branch: if newEndTime != null
    Note over Controller,Service: Source branch: if newMeetingPoint != null && !newMeetingPoint.isBlank()
    Note over Controller,Service: Source branch: if newStartTime != null
    Note over Controller,Service: Source branch: if recipient != null
    Note over Controller,Service: Source branch: if reg.getBookingPassenger() != null
    Note over Controller,Service: Source branch: if reg.getBookingPassenger().getBooking() != null && reg.getBookingPassenger().getBooking().getBookedByUser() != null
    Note over Controller,Service: Source branch: if reg.getBookingPassenger().getPassenger() != null && reg.getBookingPassenger().getPassenger().getUser() != null
    Note over Controller,Service: Source branch: if reg.getStatus() == RegistrationStatus.CONFIRMED || reg.getStatus() == RegistrationStatus.PENDING
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: NotificationRepository.save()
            Service->>Repository: OnboardActivityRepository.lockActivity()
            Service->>Repository: RegistrationRepository.findByOnboardActivity_OnboardActivityId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
