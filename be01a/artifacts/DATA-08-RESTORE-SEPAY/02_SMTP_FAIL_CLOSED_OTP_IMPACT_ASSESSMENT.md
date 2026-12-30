# CASMS — DATA-08: IMPACT ASSESSMENT OF KEEPING SMTP AT `FAIL_CLOSED`

## 1. Architecture Separation (`PassengerNotificationTransport.java`)

In Clean Core `be01a/`, Email transport and Phone SMS/OTP transport are strictly decoupled:
- **Email / SMTP:** controlled by `COREIAM_NOTIFICATIONS_MODE` (`FAIL_CLOSED` | `SMTP_LIVE` | `TEST_MEMORY`) + `COREIAM_SMTP_*`.
- **Phone SMS / OTP:** controlled independently by `COREIAM_OTP_MODE` (`FAIL_CLOSED` | `HTTP_WEBHOOK` | `TEST_MEMORY`) + `COREIAM_OTP_HTTP_*`.

---

## 2. Impact Matrix While `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`

| Flow | Impact While SMTP = `FAIL_CLOSED` | Blocking for Booking/Payment Demo? |
|---|---|---|
| **SePay Booking & Payment Confirmation** | Booking creation, VietQR generation, SePay webhook confirmation, and entitlement issuance succeed normally. Outbox email rows remain `PENDING` (asynchronous, non-blocking; zero emails sent to `@ocevie.invalid` or external addresses). | **NO** |
| **Existing HF03 Passenger / Staff Login** | All 54 HF03 accounts (`ACTIVE` status) log in normally via `POST /api/auth/login` without requiring email/OTP. | **NO** |
| **Self-Service Passenger Activation & Forgot Password (Phone OTP)** | Governed by `COREIAM_OTP_MODE` (independent of SMTP). If `COREIAM_OTP_MODE=FAIL_CLOSED`, OTP challenge endpoints return generic HTTP `200` without dispatching SMS; newly auto-provisioned passengers cannot self-activate via SMS OTP until an approved SMS/OTP gateway (`HTTP_WEBHOOK`) is configured. | Only affects brand-new phone self-activation / forgot-password flows |
| **Admin Internal User Invitations (`AccountService.java:622`)** | Invitation creation succeeds with `deliveryStatus="SKIPPED"` and returns the activation token/link in the API response for manual handoff; zero outbound emails sent. | **NO** |
| **Historical Data Safety (`notification_outbox`)** | HF03 has **0** rows in `casms_core.notification_outbox`, so restoring SMTP later will **not** trigger a backlog storm of historical emails — however, any new bookings confirmed while `FAIL_CLOSED` will enqueue `PENDING` outbox rows that WOULD be retried by `PassengerIdentityService.java:900` once SMTP is turned on. | Important pre-check before future SMTP restore |

---

## 3. Prerequisites Before Proposing Future SMTP / OTP Restore

1. Confirm target demo bookings do not contain real unintended recipient addresses in `casms_core.notification_outbox` (`status='PENDING'`).
2. Confirm SMTP sender credentials (`COREIAM_SMTP_HOST`, `PORT`, `USERNAME`, `PASSWORD`, `FROM`) are valid and domain-verified (SPF/DKIM) with bounce protection against `@ocevie.invalid` synthetic emails.
3. For Phone OTP self-activation, configure an approved HTTPS SMS gateway (`COREIAM_OTP_MODE=HTTP_WEBHOOK`, allowlisted host, TLS enforced) separately from SMTP.
