# P04.1 — Booking-Passenger Account Link & Authorization Contract

## 1. Schema & DB Invariants (`casms_core.booking_passenger_account_link`)
- Preserves `booking.booker_user_id` untouched.
- Supports 1:N (`app_user` -> multiple `booking_passenger` across multiple cruises/bookers) and at most 1 effective link per `booking_passenger` via unique partial index `uq_booking_passenger_one_effective_link`.
- Trigger `passenger_account_link_role_guard` enforces `app_user.role = 'PASSENGER'` for every non-null `linked_user_id`.

## 2. Two Strictly Separated Authorization Scopes
1. **Booking Owner Scope (`booker_user_id`)**:
   - Full `GET /api/bookings/{id}`, payment instruction, unpaid cancellation, provisioning status (`GET /api/bookings/{id}/provisioning-status`), and managed companion access strictly within that booking.
2. **Personal Passenger Scope (`GET /api/passenger/me/trips` & own QR)**:
   - Accessible ONLY when `link_status = 'ACTIVE'` (after activation or OTP claim verification).
   - Returns strictly the passenger's own trip, cabin, entitlements, and (if booker) managed companions.
   - NEVER exposes booker payment details/totals, other passengers' PII/documents/phones/emails, or other passengers' QR credentials.
   - `POST /api/bookings/{id}/passengers/{passengerId}/qr` & `/revoke` allow an `ACTIVE` linked passenger to manage their OWN QR only (`403` for unrelated co-passengers).
