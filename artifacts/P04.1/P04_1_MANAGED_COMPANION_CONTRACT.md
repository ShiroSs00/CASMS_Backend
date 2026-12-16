# P04.1 — Children & Managed Companions Contract

## 1. Rules
- Children/companions without a personal phone number are stored in `booking_passenger` with `contact_phone = NULL`.
- Provisioning creates `booking_passenger_account_link` with `link_kind = 'MANAGED_COMPANION'`, `linked_user_id = NULL`, `managed_by_booker_id = booking.booker_user_id`, `link_status = 'ACTIVE'`.
- **Zero fake identities**: no fake `app_user`, no fake phone, no fake email, no fake password, and never reuses booker's phone to create duplicate accounts.
- Each child retains their own `booking_passenger.id`, cabin occupancy, pricing inclusion, individual `passenger_entitlement` rows, and individual QR issuance under booker's booking scope.
- Management authority is strictly scoped to that `booking_id` (no global guardian relationship inferred).
- Future independent claim when the child obtains a personal account requires explicit verified identity proof (never auto-merged by name + DOB).
