# POST /servicepackage/requests

## Port-call and booking

See the [reviewed flow](../PORT-CALL-BOOKING-FLOWS.md) for authorization, validation, transaction boundaries and responses. This note covers the BE-09 to BE-20 change.

New usage checks exact catalog hours before recording a request or POS sale. See [exact daily service hours](../PORT-CALL-BOOKING-FLOWS.md#exact-daily-service-hours).

Passenger create/edit also requires the service to belong to an active package attached to the booking cruise (including inherited package components) or have an open future `ServiceSchedule` on that cruise, in addition to active service status and physical ship availability. POS sales remain governed by onboard sale, ship placement and allowance rules. See [passenger service catalogue eligibility](../SERVICE-ACTIVITY-FLOWS.md#passenger-service-catalogue-eligibility).
