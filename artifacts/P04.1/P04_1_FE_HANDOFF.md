# P04.1 — WebBooking Frontend Handoff

## 1. Key Integration Points
- **Phone Registration & Login**:
  - `POST /api/auth/register-phone` (`{ "phone": "0901234567", "password": "...", "fullName": "...", "dateOfBirth": "1990-01-10", "nationality": "VN", "personalEmail": "..." }`)
  - `POST /api/auth/login` accepts either local VN phone (`0901234567`), E.164 (`+84901234567`), or legacy username in `username`.
- **Checkout Email Snapshot**:
  - Pass optional `bookerContactEmail` in `POST /api/bookings` so booker receives the post-payment account summary email (supports any valid email domain, not Gmail-only).
  - For children without personal phones, omit `contactPhone` in `PassengerInput` (managed companion under booker scope; never invent fake phones).
- **Post-Payment Provisioning Status**:
  - Poll/display `GET /api/bookings/{id}/provisioning-status` on the Booking Confirmation page to show per-passenger account status (`PROVISIONED`, `ALREADY_EXISTS`, `VERIFICATION_REQUIRED`, `MANAGED_COMPANION`, `IDENTITY_CONFLICT`) and email delivery status (`SENT` / `FAILED_RETRYABLE`).
- **Self-Service Account Flows**:
  - Activation: `POST /api/auth/activate-passenger` (`phone`, `otpCode`, `password`).
  - Recovery: `POST /api/auth/forgot-password` -> `POST /api/auth/reset-password` (re-authenticate after reset because `auth_version` invalidates prior JWTs).
  - Security & Profile: `POST /api/auth/change-password`, `GET`/`PATCH /api/passenger/me/profile` (always pass current `revision`).
