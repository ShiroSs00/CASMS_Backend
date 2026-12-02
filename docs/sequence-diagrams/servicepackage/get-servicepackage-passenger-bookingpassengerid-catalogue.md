# GET `/servicepackage/passenger/{bookingPassengerId}/catalogue`

Returns services for the authenticated passenger's active confirmed booking. Results are restricted to service IDs included in active packages attached to the cruise (including inherited package components) or having an open future service schedule on that cruise. Physical ship placement and service status still apply.

```mermaid
sequenceDiagram
    actor Passenger
    participant Security as JWT and method security
    participant Controller as PassengerServiceCatalogueController
    participant Catalogue as PassengerServiceCatalogue
    participant Availability as ShipServiceAvailability
    participant DB as PostgreSQL
    Passenger->>Security: GET passenger catalogue
    alt Missing permission or invalid account
        Security-->>Passenger: 401 / 403
    else Authorized
        Security->>Controller: Resolve bookingPassengerId and principal
        Controller->>Catalogue: list(bookingPassengerId, userId)
        Catalogue->>DB: Resolve booking passenger, owner, cruise and ship
        alt Wrong owner
            Catalogue-->>Passenger: 403
        else Booking inactive, cruise unavailable or onboard booking closed
            Catalogue-->>Passenger: 200 with empty services
        else Eligible booking
            Catalogue->>DB: Read active installed services, placements and cruise schedules
            Catalogue->>Availability: registeredServiceIds(cruiseId)
            Availability->>DB: Recursive active package membership UNION open future ServiceSchedule
            Catalogue->>Catalogue: Filter entries to eligible service IDs
            Catalogue-->>Passenger: 200 cruise-scoped service catalogue
        end
    end
```

Service request create/edit repeats the same cruise registration check before mutation. POS sales do not use this passenger-booking eligibility gate; they retain ship availability and POS authorization/allowance checks. See the [reviewed service and activity flow](../SERVICE-ACTIVITY-FLOWS.md#passenger-service-catalogue-eligibility).
