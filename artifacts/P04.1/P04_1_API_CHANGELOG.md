# P04.1 — API Changelog (`264 -> 276` Runtime HTTP Operations)

## 1. Added Endpoints (+12)
| # | Method | Path | Auth | Purpose |
|---|---|---|---|---|
| 1 | `POST` | `/api/auth/register-phone` | Anonymous | Register `PASSENGER` with canonical E.164 phone + initial profile |
| 2 | `POST` | `/api/auth/activate-passenger` | Anonymous | Activate auto-provisioned `PENDING` passenger with phone OTP + password |
| 3 | `POST` | `/api/auth/forgot-password` | Anonymous | Request password recovery OTP (generic `200`, zero enumeration) |
| 4 | `POST` | `/api/auth/reset-password` | Anonymous | Verify OTP, set new password, bump `auth_version` (invalidates old JWTs) |
| 5 | `POST` | `/api/auth/change-password` | Authenticated | Change password with current password check + `auth_version` bump |
| 6 | `GET` | `/api/passenger/me/profile` | `PASSENGER` | Read personal mutable profile |
| 7 | `PATCH` | `/api/passenger/me/profile` | `PASSENGER` | Update mutable personal profile (optimistic `revision`) |
| 8 | `GET` | `/api/passenger/me/trips` | `PASSENGER` | Scoped personal trips across all bookers + entitlements + managed companions |
| 9 | `POST` | `/api/passenger/me/claims/request` | `PASSENGER` | Request `BOOKING_CLAIM` OTP for pending or historical trip |
| 10 | `POST` | `/api/passenger/me/claims/verify` | `PASSENGER` | Verify `BOOKING_CLAIM` OTP and activate trip link |
| 11 | `GET` | `/api/bookings/{id}/provisioning-status` | `PASSENGER`(booker), `OPS`, `ADMIN` | Sanitized per-passenger provisioning & email outbox status |
| 12 | `POST` | `/api/internal/bookings/{id}/provisioning/retry` | `OPS`, `ADMIN` | Idempotent manual retry of provisioning & pending email delivery |

## 2. Backward-Compatible Enhancements
- `POST /api/auth/login`: supports phone login (`09xx` or `+84xx`) in addition to existing username login for all 9 roles.
- `POST /api/bookings`: accepts optional `bookerContactEmail` for booker summary email delivery.
- `POST /api/bookings/{id}/passengers/{passengerId}/qr` & `/revoke`: allows `ACTIVE` linked passenger to manage their OWN QR (`403` for other passengers).
