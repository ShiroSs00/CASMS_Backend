# P04 — Passenger Booking Workspace & Cancellation Contract

## 1. Booking History (`GET /api/bookings/me`)
- Returns `List<BookingDetail>` strictly scoped to `booker_user_id = actor.id()`.
- Optional filters:
  - `bookingStatus`: `PENDING_PAYMENT` | `CONFIRMED` | `CANCELLED` | `EXPIRED`
  - `paymentStatus`: `UNPAID` | `PAID` | `EXCEPTION` | `REFUND_REQUIRED`
  - `cruisePhase`: `UPCOMING` (`APPROVED`/`IN_PROGRESS`) | `COMPLETED` (`COMPLETED`) — strictly distinct from `bookingStatus` (`400` on invalid value)
  - `q`: keyword matching `bookingCode`, `cruiseCode`, or `cruiseTitle`
  - `page`, `size`: optional pagination (`page >= 0`, `1 <= size <= 100`)
- Enriched `BookingDetail` fields: `cruiseCode`, `cruiseTitle`, `cruiseStatus`, `departureAt`, `returnAt`, `shipName`, `paidAmountVnd`, `activeEntitlementCount`, `qrIssuanceAvailable`, `allowedActions`.

## 2. Passenger Workspace (`GET /api/passenger/me/workspace`)
- Supports optional `bookingStatus` and `cruisePhase` filters.
- Each `PassengerBookingSummary` includes `holdExpiresAt`, `qrIssuanceAvailable`, and `allowedActions`.

## 3. Unpaid Booking Cancellation (`POST /api/bookings/{id}/cancel`)
- Allowed ONLY for `PENDING_PAYMENT` with exact `revision` (by booking owner `PASSENGER` or `OPERATIONS_MANAGER`).
- Atomically releases `booking_room` allocations (`RELEASED`), cancels passengers & `payment_instruction`, and writes `booking_audit_log`.
- `CONFIRMED` bookings return `409 CONFLICT` (`C06-F12` refund/cancellation policy undecided).
