# P04.1 — Mobile App Identity & Trip Foundation Handoff (for P04.2)

## 1. Confirmed Scope (`CF-10`, `CF-14..CF-25`)
- Mobile App is **kept** for online passenger use: phone login, personal trips, entitlements, QR, ship map & service locations (read-only), and account management.
- Out of scope: in-cruise service booking (`CF-11`), customer timeslot reservation (`CF-13`), GPS/indoor positioning (`CF-25`), and POS offline redesign (`CF-12` deferred to CLEAN-07).

## 2. Ready Foundation APIs from P04.1
- Auth: `POST /api/auth/login` (phone or username), `POST /api/auth/activate-passenger`, `POST /api/auth/forgot-password`, `POST /api/auth/reset-password`, `POST /api/auth/change-password`.
- Profile: `GET`/`PATCH /api/passenger/me/profile`.
- Personal Trips: `GET /api/passenger/me/trips` — returns `cruiseId`, `cruiseStatus`, `departureAt`, `returnAt`, `shipId`, `shipName`, `modelVersionId`, `myBookingPassengerId`, `myCabinCode`, `myCabinTypeName`, `myEntitlements[]`, and (if booker) `managedCompanions[]`.
- Trip Claiming: `POST /api/passenger/me/claims/request` & `/verify`.
- Shared QR: `POST /api/bookings/{id}/passengers/{passengerId}/qr` & `/revoke` (channel-agnostic opaque `QR-...`, strictly scoped to own active passenger link or booker's managed companions).
