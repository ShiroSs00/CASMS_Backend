# CASMS — IAM-R02 Passenger Self-Service Activation & Recovery Contract

## 1. Account & OTP Lifecycle State Machines

### Passenger Account Lifecycle
- **`PENDING` (Auto-Provisioned after Confirmed Paid Booking):**
  - `role = 'PASSENGER'`, `status = 'PENDING'`, `password_hash IS NULL`, `normalized_phone = <E.164>`, `phone_verified = false`.
  - **Self-service eligibility does NOT expire** after 24 hours; the passenger may request an activation OTP at any time while `PENDING` and trusted phone binding remains valid.
  - Transition `PENDING -> ACTIVE`: ONLY via `POST /api/auth/activate-passenger` with valid 6-digit `ACTIVATION_VERIFY` OTP + compliant password (12–72 UTF-8 bytes). Atomically consumes OTP, sets `password_hash`, `status = 'ACTIVE'`, `phone_verified = true`, `phone_verified_at = now()`, cleans `user_invite`, and promotes eligible `AUTO_PROVISIONED` links on `CONFIRMED` bookings to `ACTIVE`.
- **`ACTIVE`:**
  - Cannot re-enter `PENDING`. Activation resend requests are harmless (`200` generic, zero OTP sent).
  - Password recovery ONLY via `POST /api/auth/forgot-password` + `POST /api/auth/reset-password` (`PASSWORD_RECOVERY` purpose). Bumps `auth_version` via DB trigger, immediately revoking all prior JWTs.
- **`DISABLED`:**
  - Cannot self-activate or self-recover. Disabling immediately revokes all `PENDING_DELIVERY` / `ACTIVE` OTP challenges (`REVOKED`).
  - Admin cannot enable a `PENDING` passenger with no password (`409 ACCOUNT_PENDING_ACTIVATION`). Admin may re-enable a previously activated `DISABLED` passenger (preserving existing credential, never issuing new credentials; pre-disable OTPs remain invalid).

### OTP Challenge Delivery Lifecycle (`casms_core.identity_verification_challenge`)
1. `PENDING_DELIVERY` (TX1): Reserved with HMAC `code_hash`, `destination_hash`, `account_auth_version`, 10-minute TTL, `max_attempts = 5`. Does NOT disturb any still-valid prior `ACTIVE` challenge.
2. External delivery (outside TX; bounded async executor in real modes to prevent timing enumeration).
3. `ACTIVE` (TX2 on provider acceptance): Atomically marks any prior `ACTIVE` challenge in the same `(user_id, purpose, target_ref_id)` scope as `SUPERSEDED` and promotes the new challenge to `ACTIVE` with `provider_message_id` and `delivered_at`. Enforced by unique partial index `uq_ivc_one_active_per_scope`.
4. `DELIVERY_FAILED` (TX2 on provider error/timeout/unconfigured or stale >120s cleanup): Records sanitized `delivery_error` (zero secrets/PII); prior `ACTIVE` challenge remains usable.
5. Terminal states: `CONSUMED` (atomic with business mutation), `EXPIRED`, `LOCKED` (after 5 wrong attempts; blocks resend during 15m window), `REVOKED` (on disable/auth_version change), `SUPERSEDED`.

## 2. Rate-Limiting & Security Invariants
- **OTP:** 6-digit `SecureRandom`, HMAC-SHA256 keyed by sub-key derived from `coreiam.token-secret` (no weak default), constant-time `MessageDigest.isEqual`.
- **Defaults (configurable, bounded):** TTL `10m`, max wrong attempts `5`, max sends `3 / 15m` per canonical phone hash, minimum cooldown `60s`, max source IP sends `30 / 15m` (`request.getRemoteAddr()` only; untrusted `X-Forwarded-For` ignored).
- **Uniform Anti-Enumeration:** Known, unknown, `ACTIVE`, `DISABLED`, and non-`PASSENGER` phones receive the exact same `HTTP 200 {accepted:true, message}` and identical `429` rate-limit policy.

## 3. Role / Action Matrix

| Actor | Action | Target | Result |
|---|---|---|---|
| `ADMIN` | `POST /api/admin/users` | `role = PASSENGER` | **409 `PASSENGER_SELF_SERVICE_REQUIRED`** |
| `ADMIN` | `POST /api/admin/users` | 8 internal/partner roles | **201 Created** (unchanged, incl. IAM-04 email) |
| `ADMIN` | `POST /api/admin/users/{id}/reset` | `PASSENGER` (any status) | **409 `PASSENGER_SELF_SERVICE_REQUIRED`** (zero mutation, zero email) |
| `ADMIN` | `POST /api/admin/users/{id}/reset` | 8 internal/partner roles (`ACTIVE`/`PENDING`) | **200 OK** (unchanged) |
| `ADMIN` | `PUT /api/admin/users/{id}/role` | `PASSENGER` ↔ non-`PASSENGER` | **409 `PASSENGER_ROLE_IMMUTABLE`** (IAM-R01 / V44 preserved) |
| `ADMIN` | `POST /api/admin/users/{id}/enable` | `PASSENGER` (`PENDING`, no password) | **409 `ACCOUNT_PENDING_ACTIVATION`** (self-service guidance) |
| `ADMIN` | `POST /api/admin/users/{id}/disable` | `PASSENGER` | **200 OK** (revokes `user_invite` & active OTP challenges) |
| Public | `POST /api/auth/activate` | Any `PASSENGER` token (`ADMIN_INVITE` or `PASSENGER_AUTO_PROVISION`) | **403 Forbidden** (token not consumed, zero mutation) |
| Public | `POST /api/auth/activate-passenger/resend` | Valid phone | **200** generic / **400** malformed / **429** throttled |
| Public | `POST /api/auth/activate-passenger` | Valid `PENDING` passenger + OTP + password | **204 No Content** / **400** invalid / **429** locked |
| Public | `POST /api/auth/forgot-password` | Valid phone | **200** generic / **400** malformed / **429** throttled |
| Public | `POST /api/auth/reset-password` | Valid `ACTIVE` passenger + OTP + newPassword | **204 No Content** / **400** invalid / **429** locked |
| `PASSENGER` | Any `/api/admin/**` endpoint | Any | **403 Forbidden** |
