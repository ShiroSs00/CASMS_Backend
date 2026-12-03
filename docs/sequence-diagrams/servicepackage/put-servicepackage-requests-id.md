# PUT `/servicepackage/requests/{id}`

Updates quantity/note on a passenger request that remains REQUESTED. The service and request rows are locked before validating capacity and quota.

```mermaid
sequenceDiagram
    actor Passenger
    participant Security as JWT and method security
    participant Controller as ServicepackageController
    participant RequestService as ServiceRequestService
    participant Availability as ShipServiceAvailability
    participant DB as PostgreSQL
    Passenger->>Security: PUT request quantity/note
    alt Missing permission or invalid account
        Security-->>Passenger: 401 / 403
    else Authorized
        Security->>Controller: Validate DTO and ownership scope
        Controller->>RequestService: updatePending in transaction
        RequestService->>DB: Lock request and service
        RequestService->>Availability: require service registered for booking cruise
        Availability->>DB: Check active attached package ancestry or open future cruise schedule
        alt Service no longer registered, wrong owner/status, capacity or quota failure
            RequestService-->>Passenger: Business error; rollback
        else Valid
            RequestService->>DB: Update quantity and note
            RequestService-->>Passenger: 200 updated request
        end
    end
```

See the [service/activity flow](../SERVICE-ACTIVITY-FLOWS.md#passenger-service-catalogue-eligibility). POS charged requests remain immutable and are rejected before this update path.


Cập nhật số lượng trên lượt sinh kiểm thêm phase và thời hạn báo trước. Để đổi lịch hoặc retry theo key, dùng [luồng đổi lượt](post-servicepackage-requests-id-reschedule.md).
