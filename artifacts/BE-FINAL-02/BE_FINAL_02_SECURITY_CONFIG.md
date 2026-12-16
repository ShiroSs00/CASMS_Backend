# CASMS BE-FINAL-02 — Security Configuration (CORS & Rate Limiting)

## 1. CORS Policy (`CoreSecurity.java`)
- Externalized via `COREIAM_CORS_ALLOWED_ORIGINS` (`coreiam.cors.allowed-origins`).
- Wildcard `*` origins are prohibited; `prod` profile fails closed if `COREIAM_CORS_ALLOWED_ORIGINS` is empty or contains `http://` or `*`.
- Known client origins supported: `https://adminocevie.vercel.app`, `https://ocevie.vercel.app` (plus configurable local/staging origins in non-prod).
- Allowed headers: `Authorization`, `Content-Type`, `If-Match`, `Idempotency-Key`, `Accept`, `X-Requested-With`, `X-Pos-Device-Token`, `X-Offline-Session-Token`.
- Exposed headers: `X-Cruise-Revision`, `ETag`, `Content-Disposition`.
- Requests without an `Origin` header (native Passenger Mobile, server-to-server webhooks) remain unaffected.

## 2. Reverse-Proxy Rate Limiting (`be01a/deploy/nginx-rate-limit.conf`)
- Existing application-level OTP and activation resend throttling in `AccountService.java` is preserved.
- Reverse-proxy configuration defines separate zones without introducing Redis or external brokers:
  - `casms_auth_zone` (`10r/m`, burst `5`, HTTP `429`): `/api/auth/login`, `/register`, `/register-phone`, `/activate*`, `/forgot-password`, `/reset-password`.
  - `casms_public_zone` (`60r/m`, burst `20`, HTTP `429`): `/api/public/*`.
  - `casms_webhook_zone` (`120r/m`, burst `30`, HTTP `429`): `/api/payments/sepay/webhook` (strictly isolated so payment notifications are never throttled by interactive login limits).
- **Status Flag**: `PRODUCTION_PROXY_CONFIGURATION_REQUIRED` (no live production reverse proxy was modified).
