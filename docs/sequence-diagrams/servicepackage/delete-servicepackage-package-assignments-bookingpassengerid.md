# DELETE /servicepackage/package-assignments/{bookingPassengerId}

```mermaid
sequenceDiagram
    title DELETE /servicepackage/package-assignments/{bookingPassengerId} — ServicepackageController.removePackage
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ServicepackageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: DELETE /servicepackage/package-assignments/{bookingPassengerId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke removePackage(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.removePackageAssignment()
        Controller->>Service: service.requireBookingAgentAssignment()

    Note over Controller,Service: Source branch: if !assigned) throw new AccessDeniedException("Chuyến khởi hành chưa được phân công cho bạn"
    Note over Controller,Service: Source branch: if a.getBookingPassenger().getBooking().getBookingStatus() != BookingStatus.Draft
    Note over Controller,Service: Source branch: if agentId == null
    Note over Controller,Service: Source branch: if passengerId != null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: BookingPassengerPackageRepository.delete()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
