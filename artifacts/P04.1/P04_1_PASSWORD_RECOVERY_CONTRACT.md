# P04.1 — Forgot Password & Change Password Contract

## 1. Forgot Password (`POST /api/auth/forgot-password`)
- Public anonymous endpoint accepting `{ "phone": "..." }`.
- Normalizes phone to E.164; if an `ACTIVE` `PASSENGER` matches, expires prior active `PASSWORD_RECOVERY` challenges, persists SHA-256 hashed 6-digit OTP (`10m` TTL, `max_attempts = 5`), and dispatches to the passenger's personal channel (NEVER booker email).
- Returns an **identical generic `200 OK`** response for known and unknown phone numbers (zero account enumeration).

## 2. Password Reset (`POST /api/auth/reset-password`)
- Accepts `{ "phone", "code", "newPassword" }` (`newPassword >= 12` chars, `<= 72` bytes).
- Verifies OTP inside an atomic `REQUIRES_NEW` transaction with `SELECT ... FOR UPDATE`:
  - Wrong code durably increments `attempt_count`; on 5th failed attempt sets `status = 'LOCKED'` and returns `429 TOO_MANY_REQUESTS`.
  - Valid code marks challenge `CONSUMED` (one-time use; replay returns `400`).
- Updates `app_user.password_hash` via BCrypt, which triggers `bump_account_version()` -> immediately invalidates all prior JWTs (`401`).

## 3. Authenticated Password Change (`POST /api/auth/change-password`)
- Requires authenticated Bearer token and exact `currentPassword` (`401` on mismatch).
- Updates `password_hash` -> bumps `auth_version` -> invalidates old tokens.
