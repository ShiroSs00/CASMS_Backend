# P04 — Passenger Entitlement & Shared QR Contract (`P04-F05`)

## 1. Entitlement Issuance & Read (`GET /api/bookings/{id}/entitlements`)
- Issued exclusively upon verified payment confirmation (`CONFIRMED` + `PAID`), idempotently via `ON CONFLICT (booking_passenger_id, cruise_offering_id) DO NOTHING`.
- Covers BOTH:
  - `SERVICE_PACKAGE`: commercial offerings in the booked package snapshot.
  - `SHIP_INCLUDED`: cruise-level complimentary offerings.
- Unpaid bookings have `0` entitlements.

## 2. Channel-Agnostic Shared QR (`POST /api/bookings/{id}/passengers/{passengerId}/qr` & `/revoke`)
- Strictly verifies booking ownership (`booker_user_id == actor.id()` for `PASSENGER`), `booking_status == CONFIRMED`, `payment_status == PAID`, and passenger membership in booking.
- Issues opaque `QR-...` token stored only as SHA-256 `token_hash` in `casms_core.passenger_qr_credential` with expiration `return_at + 12h`.
- Raw QR token is returned ONLY in the `201` issuance response — NEVER persisted in plaintext, NEVER leaked in `GET /api/bookings/{id}`, `GET /api/bookings/me`, or public catalog endpoints, and NEVER auto-rotated on read.
- **Preserved Consumers**: All existing Mobile, POS (`POST /api/pos/service-usage`), activity attendance (`POST /api/cruises/{id}/attendance`), and offline sync (`POST /api/offline/sync-batch`) consumers remain 100% intact pending PO decisions `CF-10`–`CF-13`.
