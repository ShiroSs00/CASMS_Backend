# P04.1 — Email Delivery & Outbox Contract

## 1. Recipient & Provider Independence
- Booker email is captured via `BookingCreateRequest.bookerContactEmail` -> `booking.booker_contact_email` (fallback to booker's `passenger_profile.personal_email`).
- Accepts any valid RFC-style email domain (not restricted to Gmail). Never assumes `username` is an email.

## 2. Transactional Outbox (`casms_core.email_notification_outbox`)
- Deduplicated via `UNIQUE dedupe_key = 'BOOKING_ACCOUNT_SUMMARY:' || booking_id`.
- Tracks `status` (`PENDING`, `SENT`, `FAILED_RETRYABLE`, `FAILED_PERMANENT`), `retry_count`, `next_attempt_at`, `last_attempt_at`, `sent_at`, and sanitized `last_error`.
- Executed after payment commit; transient SMTP failures mark `FAILED_RETRYABLE` with 5-minute backoff and NEVER roll back confirmed bookings or payments.
- Retried automatically by `@Scheduled` worker and manually via `POST /api/internal/bookings/{id}/provisioning/retry`.

## 3. Non-Disclosure & Sanitized Payload
- `sanitized_payload` contains ONLY `bookingCode`, `cruiseTitle`, `departureAt`, `returnAt`, `bookingStatus`, masked passenger phones, `accountStatus`, and activation instructions.
- NEVER stores or sends plaintext passwords, existing account secrets, `password_hash`, CCCD/passport numbers, raw QR tokens, or other passengers' historical trips.

## 4. Production Provider Status (`PROVIDER_CONFIGURATION_REQUIRED`)
- `PassengerNotificationTransport` defaults to `FAIL_CLOSED`.
- Automated tests use `TEST_MEMORY` mode without calling real Gmail/SMTP.
- Production deployment requires configuring SMTP credentials strictly via environment/secret manager (never committed in source).
