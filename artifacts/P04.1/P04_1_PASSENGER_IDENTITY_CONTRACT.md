# P04.1 — Passenger Identity & Profile Contract

## 1. Canonical Identity Model
- Primary key remains immutable `UUID app_user.id` (phone number is NEVER the primary key).
- `app_user.normalized_phone` (`varchar(24)`, `CHECK ~ '^\+[1-9][0-9]{7,14}$'`) is enforced unique via partial index `uq_app_user_normalized_phone` (`WHERE normalized_phone IS NOT NULL`) — guaranteeing **at most 1 account per canonical phone number**.
- `app_user.phone_verified` (`boolean`, default `false`) and `phone_verified_at` track explicit OTP verification; booking `contact_phone` is NEVER treated as verified identity by default.
- Staff, managers, suppliers, and legacy PASSENGER accounts retain full username login compatibility; JWT subject (`UUID`) and `auth_version` session invalidation semantics remain unchanged.

## 2. Personal Profile vs Immutable Booking Snapshots
- `casms_core.passenger_profile` stores mutable personal attributes (`full_name`, `date_of_birth`, `nationality`, `personal_email`, `email_verified`, `revision`).
- `GET /api/passenger/me/profile` and `PATCH /api/passenger/me/profile` (`PASSENGER` only, optimistic `revision` check -> `409` on stale).
- Updating `passenger_profile` NEVER mutates historical `booking_passenger`, `booking_room`, `passenger_entitlement`, or payment snapshots.
- Phone number is immutable in self-service profile updates (requires verified phone-change workflow if added later); role and account ownership cannot be modified via profile API.
