# P04.1 — Account Activation & Credential Security Contract

## 1. Production Security Default (No Shared Password)
- Newly auto-provisioned passenger accounts are created with `status = 'PENDING'` and `password_hash = NULL`.
- `coreiam.demo.allow-shared-passenger-password` defaults to `false`; zero hardcoded production passwords exist in Java source or SQL migrations.
- Existing `user_invite` table is reused with cryptographically secure 256-bit random tokens stored as SHA-256 hashes (24h expiry, one-time use).

## 2. Independent Passenger Verification
- Receiving a summary email as booker does NOT prove phone ownership of another passenger.
- Activating a provisioned account (`POST /api/auth/activate-passenger`) requires:
  1. Canonical phone number.
  2. Valid, unexpired, one-time `ACTIVATION_VERIFY` OTP dispatched to the passenger's own phone.
  3. Personal password (`>= 12` chars, `<= 72` bytes), encoded via BCrypt.
- On success: sets `status = 'ACTIVE'`, `phone_verified = true`, removes `user_invite`, and promotes `AUTO_PROVISIONED` link to `ACTIVE`.
- **Provider Fail-Closed**: In production without configured SMS/OTP provider (`coreiam.notifications.mode=FAIL_CLOSED`), OTP dispatch fails closed (`PROVIDER_CONFIGURATION_REQUIRED`) and never fakes verification success.
