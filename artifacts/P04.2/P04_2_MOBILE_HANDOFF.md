# CASMS P04.2 — Mobile App Integration Handoff

## 1. Authentication & Activation Flow
- Login with phone number: `POST /api/auth/login` (`username = phone`, `password`).
- Resend activation OTP for auto-provisioned passenger: `POST /api/auth/activate-passenger/resend` (`{"phone": "..."}` -> `200`, `429` if >3 in 15m).
- Activate passenger account: `POST /api/auth/activate-passenger` (`{"phone", "otpCode", "password"}` -> `204 No Content`).
- Note: Do NOT send passenger auto-provision tokens to `/api/auth/activate` (rejected with `403`).

## 2. Mobile Screens -> Backend Endpoints
- **Home Tab:** `GET /api/passenger/me/home`
  - Render `currentTrip` card ONLY when non-null (`IN_PROGRESS`); otherwise highlight `nearestUpcomingTrip`.
- **My Trips Tab:** `GET /api/passenger/me/trips?phase=UPCOMING|IN_PROGRESS|COMPLETED&page=0&size=20&q=...`
- **Trip Detail Screen:** `GET /api/passenger/me/trips/{bookingId}`
  - Display `menus` with an informational badge (`menuProvenance: CURRENT_INFORMATIONAL`).
  - Display `usageHistory` with `syncCompleteness` indicator (`LIVE_SYNCING` during active cruise).
  - Never expect raw QR token here — call `POST /api/bookings/{bookingId}/passengers/{myBookingPassengerId}/qr` when user opens the QR Wallet sheet.
- **Ship Map & 3D Viewer Screen:**
  1. Call `GET /api/passenger/me/trips/{bookingId}/ship-map`.
  2. Always render 2D deck/area list + `cabinMarkers` + `onboardServices` + separate `shoreActivities` section.
  3. Only fetch `GET /api/passenger/me/trips/{bookingId}/ship-map/asset` when `assetAvailability == "AVAILABLE"` (cache locally keyed by `modelVersionId` + `assetSha256` / `ETag`). If `PASSENGER_SAFE_ASSET_PENDING` or `409`, stay on 2D map gracefully.

## 3. OpenAPI Specification
- See `artifacts/P04.2/P04_2_OPENAPI.json` (`281` HTTP operations, 100% runtime parity verified).
