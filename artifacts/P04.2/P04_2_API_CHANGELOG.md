# CASMS P04.2 — API Changelog (`276` -> `281` HTTP Operations)

## New Endpoints (+5)
1. `POST /api/auth/activate-passenger/resend` — Public passenger activation OTP resend with anti-enumeration (`200 OK`) and rate-limit (`429`, max 3 per 15m).
2. `GET /api/passenger/me/home` — Passenger mobile home summary (`IN_PROGRESS` `currentTrip`, `nearestUpcomingTrip`, counts, `managedCompanionCount`).
3. `GET /api/passenger/me/trips/{bookingId}` — Unified personal trip detail (cabin, planned+actual itinerary, V32/V34 entitlements, `CURRENT_INFORMATIONAL` menus, privacy-safe companions, booker-only managed children, non-reversed usage & attendance, QR metadata, cache metadata).
4. `GET /api/passenger/me/trips/{bookingId}/ship-map` — Pinned `cruise.model_version_id` ship deck/area/geometry map with own/child cabin markers, V34 frozen onboard service locations, and separated shore activities.
5. `GET /api/passenger/me/trips/{bookingId}/ship-map/asset` — Fail-closed binary `model/gltf-binary` download (`200` when `passenger_safe = true` with `ETag`/`X-Asset-Sha256`, `409` when `passenger_safe = false`, `404` when absent).

## Enhanced Existing Endpoints (Backward Compatible)
- `GET /api/passenger/me/trips`: Added optional query filters `phase`, `from`, `to`, `q`, `page`, `size`.
- `POST /api/auth/activate`: Hardened to reject `PASSENGER_AUTO_PROVISION` invites (`403 FORBIDDEN`, `P041-R03`).
- `POST /api/passenger/me/booking-claims`: Hardened with DOB consistency check against `passenger_profile.date_of_birth` (`409 CONFLICT`, `P041-R04`).
- `GET /api/public/cruises`: `minimumEstimatedBookingPriceVnd` now computes `MIN(roomPriceVnd + minOccupancy * minPackagePrice)` (`P04-R01`).
