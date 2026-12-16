# CASMS P04.1 — Source Audit

| Finding | Classification | Source Evidence | P04.1 Resolution |
|---|---|---|---|
| `F01` | PARTIAL | `AccountService.login()` queried only `lower(u.username) = lower(?)`. | Added E.164 phone fallback via `AccountDirectory.byNormalizedPhone()` while keeping username login for all 9 roles and legacy PASSENGER accounts. |
| `F02` | PARTIAL | `AccountService.insertUser()` regex `[A-Za-z0-9][A-Za-z0-9_.@-]{2,99}` rejected `+` in E.164 phones. | Allowed canonical E.164 phone usernames for `PASSENGER` and persisted `app_user.normalized_phone` with unique index `uq_app_user_normalized_phone`. |
| `F03` | MISSING | `booking_passenger` had `contact_phone` without account linking. | Added `casms_core.booking_passenger_account_link` with role trigger, provenance, managed companion scope, and one-effective-link unique index. |
| `F04` | MISSING | `booking` lacked `booker_contact_email` snapshot. | Added `booking.booker_contact_email` column + optional `BookingCreateRequest.bookerContactEmail` field. |
| `F05` | MISSING | `BookingPaymentService.handleSepayWebhook()` created entitlements without durable account provisioning. | Added `passenger_provisioning_task` inserted inside payment tx + `afterCommit` execution via `PassengerIdentityService`. |
| `F06` | PARTIAL | `authorizeBookingRead()` checked `booker_user_id` only. | Added scoped personal trip projection `GET /api/passenger/me/trips` without exposing booker payment or other passengers' PII. |
| `F07` | PARTIAL | `TripOperationsService.issuePassengerQr()` / `revokePassengerQr()` checked `booker_user_id` only. | Allowed `ACTIVE` linked `PASSENGER` to issue/revoke their OWN QR while blocking cross-passenger QR access (`403`). |
| `F08` | COMPLETE (Reused) | `user_invite` table already existed for activation tokens. | Reused `user_invite` alongside `identity_verification_challenge` for independent passenger phone OTP verification. |
| `F09` | MISSING | No self-service forgot-password, reset-password, or change-password endpoints. | Added `/api/auth/forgot-password`, `/api/auth/reset-password`, and `/api/auth/change-password` with `REQUIRES_NEW` OTP brute-force lockout and `auth_version` invalidation. |
| `F10` | MISSING | No mutable personal `passenger_profile` separate from immutable `booking_passenger` snapshots. | Added `casms_core.passenger_profile` with optimistic `revision` and `GET`/`PATCH /api/passenger/me/profile`. |
