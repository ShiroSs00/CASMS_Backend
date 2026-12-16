# CASMS P04.2 — Notification & SMTP Provider Contract

## 1. Transport Modes (`coreiam.notifications.mode`)
- `FAIL_CLOSED` (default): Rejects email and OTP dispatch with `ProviderNotConfiguredException` (`PROVIDER_CONFIGURATION_REQUIRED`).
- `SMTP`: Uses Spring `JavaMailSenderImpl` (`spring-boot-starter-mail`) with STARTTLS, UTF-8 MIME encoding, 10s connection/read/write timeouts, and sanitized error messages (never leaks passwords or tokens).
- `TEST_MEMORY`: In-memory capture strictly for automated tests. **Explicitly blocked in `prod` / `production` Spring profiles** (automatically downgrades to `FAIL_CLOSED`).

## 2. SMTP Environment Configuration (Externalized — Zero Hardcoded Secrets)
- `COREIAM_NOTIFICATIONS_MODE=SMTP`
- `COREIAM_SMTP_HOST=smtp.gmail.com` (or enterprise relay)
- `COREIAM_SMTP_PORT=587`
- `COREIAM_SMTP_USERNAME=<app-email>`
- `COREIAM_SMTP_PASSWORD=<app-password-secret>`
- `COREIAM_SMTP_FROM=no-reply@casms.example`
- `COREIAM_SMTP_STARTTLS=true`
- `COREIAM_SMTP_TIMEOUT_MS=10000`

## 3. Verification Status
- `SMTP_IMPLEMENTATION_PASS`: Verified real JavaMailSenderImpl code path.
- `SMTP_TEST_DELIVERY_PASS`: Verified real SMTP wire protocol (`EHLO`, `MAIL FROM`, `RCPT TO`, `DATA`, `QUIT`) against a local loopback `ServerSocket` SMTP stub in `PostgresP042PassengerWorkspaceTest`.
- `P04_2_PROVIDER_CONFIGURATION_REQUIRED`: Production SMTP credentials and SMS/OTP gateway provider credentials are NOT configured in repository or CI (zero live external calls performed).
