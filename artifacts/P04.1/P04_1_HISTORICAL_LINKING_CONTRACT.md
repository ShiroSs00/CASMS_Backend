# P04.1 — Historical Trip Linking & Legacy Migration Contract

## 1. Zero Destructive Auto-Merge on Upgrade (`V32 -> V33`)
- Upgrading to `V33` does **NOT** auto-link historical `booking_passenger` rows solely by `contact_phone`, does **NOT** bulk-create accounts with default passwords, does **NOT** send bulk emails, and does **NOT** mutate historical booking/payment/settlement/usage snapshots.
- Legacy `app_user` accounts without `normalized_phone` continue logging in by `username`.

## 2. Controlled Claim Workflow
- Returning or legacy passengers with a canonical phone identity can claim unlinked historical trips (or verify `PENDING_VERIFICATION` links) via:
  1. `POST /api/passenger/me/claims/request` (`{ "bookingCode", "bookingPassengerId"? }`) -> verifies phone match on `CONFIRMED` booking, rejects if already actively linked to another account (`409`), dispatches `BOOKING_CLAIM` OTP.
  2. `POST /api/passenger/me/claims/verify` (`{ "bookingPassengerId", "otpCode" }`) -> serializes via `casms-claim:<bookingPassengerId>` advisory lock, consumes OTP, marks `phone_verified = true`, and activates `booking_passenger_account_link` (`CLAIMED_HISTORICAL` or `EXISTING_ACCOUNT`, `link_status = ACTIVE`).
- Once `ACTIVE`, the trip appears in `GET /api/passenger/me/trips` alongside all other trips across different bookers.
