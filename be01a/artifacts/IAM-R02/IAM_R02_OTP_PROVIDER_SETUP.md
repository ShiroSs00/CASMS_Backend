# CASMS — IAM-R02 OTP SMS Provider Configuration & Setup Guide

## 1. Strict Separation from Admin SMTP
OTP delivery is configured independently from Admin/Booker SMTP email (`coreiam.notifications.mode` / `coreiam.smtp.*`).
SMTP is **never** used as an automatic fallback to send passenger phone OTPs, and booker emails never contain companion OTPs or passwords.

## 2. Environment Variables (`coreiam.otp.*`)

| Env Var | Default | Description |
|---|---|---|
| `COREIAM_OTP_MODE` | `FAIL_CLOSED` | `FAIL_CLOSED` (default safe mode), `HTTP_WEBHOOK` (real HTTPS SMS gateway), or `TEST_MEMORY` (strictly forbidden in `prod`/`production` profiles). |
| `COREIAM_OTP_ASYNC_DELIVERY` | `true` | Decouples external gateway latency from public HTTP responses to prevent timing enumeration. |
| `COREIAM_OTP_HTTP_ENDPOINT_URL` | *(empty)* | Real provider HTTPS endpoint URL. Non-HTTPS is rejected in production (loopback HTTP allowed only in non-prod isolated tests). |
| `COREIAM_OTP_HTTP_API_KEY` | *(empty)* | Secret API key / bearer token. Never stored in Git, Docker images, logs, or DB. |
| `COREIAM_OTP_HTTP_AUTH_HEADER` | `Authorization` | HTTP header carrying provider credentials. |
| `COREIAM_OTP_HTTP_AUTH_PREFIX` | `Bearer ` | Prefix prepended before API key. |
| `COREIAM_OTP_HTTP_SENDER_ID` | `OceVie` | Registered SMS sender / brandname. |
| `COREIAM_OTP_HTTP_ALLOWED_HOSTS` | *(empty)* | Comma-separated allowlist of permitted gateway hostnames (e.g. `api.speedsms.vn,rest.esms.vn`). |
| `COREIAM_OTP_HTTP_TIMEOUT_MS` | `5000` | Connect & read timeout in ms (bounded `1000..15000`). |
| `COREIAM_OTP_TTL_MINUTES` | `10` | OTP validity duration (bounded `1..30`). |
| `COREIAM_OTP_MAX_ATTEMPTS` | `5` | Max wrong verification attempts before `LOCKED` (bounded `1..10`). |
| `COREIAM_OTP_MAX_SENDS_PER_WINDOW` | `3` | Max OTP requests per canonical phone per window (bounded `1..10`). |
| `COREIAM_OTP_WINDOW_MINUTES` | `15` | Rate-limit rolling window in minutes (bounded `1..60`). |
| `COREIAM_OTP_RESEND_COOLDOWN_SECONDS` | `60` | Minimum interval between OTP requests per phone (bounded `0..600`). |
| `COREIAM_OTP_MAX_SOURCE_SENDS_PER_WINDOW` | `30` | Max OTP requests per remote socket IP per window (bounded `5..200`). |

## 3. Webhook JSON Payload Contract (BE-Managed 6-Digit OTP)
```json
{
  "challengeId": "uuid",
  "channel": "PHONE_OTP",
  "to": "+84901234567",
  "purpose": "ACTIVATION_VERIFY",
  "sender": "OceVie",
  "code": "123456",
  "ttlSeconds": 600
}
```
- **Headers:** `Content-Type: application/json`, `X-Idempotency-Key: <challengeId>`, `<auth-header>: <auth-prefix><api-key>`.
- **Expected Response:** HTTP `2xx` with optional JSON `{"messageId": "..."}` or `{"id": "..."}` (stored in `identity_verification_challenge.provider_message_id`). Non-2xx or timeout marks the challenge `DELIVERY_FAILED` with a sanitized error string (no credentials, phone, or OTP logged/stored).

## 4. Owner Decision Required for Real SMS E2E (`PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED`)
No production/staging SMS provider account or credentials are provisioned in this repository. Before claiming `PASSENGER_OTP_REAL_DELIVERY_PASS` or `PASSENGER_ACTIVATION_PROVIDER_E2E_GO`, the Product/Infra Owner must:
1. Approve and provision one real SMS provider (e.g. Vietnam Brandname SMS gateway such as eSMS / SpeedSMS / VietGuys or Twilio/AWS SNS) and confirm its exact REST endpoint schema if a provider-specific mapper is preferred over the generic `HTTP_WEBHOOK` adapter.
2. Configure `COREIAM_OTP_MODE=HTTP_WEBHOOK`, `COREIAM_OTP_HTTP_ENDPOINT_URL`, `COREIAM_OTP_HTTP_API_KEY`, `COREIAM_OTP_HTTP_ALLOWED_HOSTS`, and `COREIAM_OTP_HTTP_SENDER_ID` in the target EC2 `/home/ubuntu/casms/.env` (never in Git).
3. Provide one isolated approved test phone number for staging E2E receipt verification.
