# P04 — Quote, Checkout & Booking Idempotency Contract

## 1. Pricing Formula (Server-Authoritative, VND Integer)
- 1 booking selects 1 `ACTIVE` `servicePackageId` and 1+ `cruiseCabinId` rooms.
- Per-room occupancy MUST satisfy `min_occupancy <= passengers <= max_occupancy` (`422` otherwise).
- `RoomTotal = SUM(approved room_price_vnd of selected cabins)`
- `PackageTotal = package.unit_price_vnd * totalPassengers`
- `BookingTotal = RoomTotal + PackageTotal` (full payment only; no deposit/installment; client totals ignored).
- **Golden Verification**: `2,000,000 + 4,200,000 = 6,200,000 VND` rooms + `5 * 1,900,000 = 9,500,000 VND` package = **`15,700,000 VND`**.

## 2. Quote Semantics (`POST /api/public/cruises/{id}/quote`)
- Anonymous `permitAll`, read-only.
- Creates zero hold, zero booking, zero payment instruction, and zero entitlement.

## 3. Booking Creation & Concurrent Idempotency (`POST /api/bookings`)
- Requires `PASSENGER` Bearer token; CORS allows `Idempotency-Key` header.
- Lock ordering (deadlock-free):
  1. When `Idempotency-Key` is present: acquire `pg_advisory_xact_lock('casms-booking-idem:' || actorId || ':' || key)`.
  2. Check existing `(booker_user_id, idempotency_key)`:
     - Same `request_fingerprint` (includes `cruiseId`, `servicePackageId`, sorted cabins, and passenger `(fullName, dateOfBirth, nationality)`) -> return existing booking (`201`).
     - Different `request_fingerprint` -> `409 CONFLICT`.
  3. Acquire `pg_advisory_xact_lock('casms-cruise-inventory:' || cruiseId)`.
  4. Lock selected `cruise_cabin` rows in deterministic UUID order (`FOR UPDATE`).
  5. Re-validate sale state, payment infrastructure (`503` if down), cabin availability, occupancy, remaining cruise capacity, and shared commercial offering capacity.
  6. Atomically persist `booking`, `booking_room`, `booking_passenger`, `booking_package_snapshot`, `booking_offering_snapshot`, `payment_instruction`, and `booking_audit_log`.
