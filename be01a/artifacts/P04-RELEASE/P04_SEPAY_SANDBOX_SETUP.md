# P04 SePay Test Mode Contract Audit & Isolated Staging Design (R02.2 – R02.4)

## 1. SePay Test Mode Official Contract Audit (`docs.sepay.vn`)
Reviewed official SePay documentation:
- `https://docs.sepay.vn/test-mode.html`
- `https://docs.sepay.vn/gia-lap-giao-dich.html`
- `https://docs.sepay.vn/tich-hop-webhooks.html`

### Field & Auth Parity Check against `BookingDtos.java` & `BookingPaymentService.java`
| Contract Item | SePay Official Spec | CASMS Backend Implementation | Status |
|---|---|---|---|
| Webhook Auth | `Authorization: Apikey <WEBHOOK_API_KEY>` (separate from SePay REST API token) | `verifySepayApiKey()` checks `Apikey ` prefix + constant-time `MessageDigest.isEqual` | **MATCH** |
| Deduplication ID | `id` (integer SePay transaction ID) | `provider_event_id = "SEPAY-" + payload.id()` + `pg_advisory_xact_lock` + `payload_fingerprint` tamper check | **MATCH** |
| Receiving Account | `accountNumber` | Strict match against `COREIAM_SEPAY_ACCOUNT_NUMBER`; masked when stored | **MATCH** |
| Amount & Currency | `transferAmount` (integer VND; `currency` omitted in SePay payload) | Exact integer VND (`RoundingMode.UNNECESSARY`), null/blank `currency` defaults to `"VND"` | **MATCH** |
| Payment Reference | `code`, `content`, `description` | `extractPaymentReference()` scans `code` -> `content` -> `description` via `REF_PATTERN` | **MATCH** |
| Direction | `transferType` (`"in"` / `"out"`) | Non-`"in"` recorded as `IGNORED_OUTGOING` | **MATCH** |
| Extra Payload Fields | `subAccount`, `accumulated` | `@JsonIgnoreProperties(ignoreUnknown = true)` on `SepayWebhookRequest` | **MATCH** |
| Transaction Date | `transactionDate` (`YYYY-MM-DD HH:mm:ss`, VN time) | `SEPAY_DT` parsed in `Asia/Ho_Chi_Minh` (`VN_ZONE`) | **MATCH** |
| **Webhook HTTP Response Body** | **HTTP `200`/`201` AND JSON containing `"success": true`** within timeout (<= 30s). Missing `"success": true` causes SePay to mark the webhook delivery as **Failed** (distinct from automatic Fibonacci retry, which applies to connection/network errors and—when enabled—non-2xx HTTP status codes). | `SepayWebhookResponse` previously returned `{"accepted": true, ...}` **without `"success": true`** | **CONTRACT MISMATCH — FIXED** |

### Evidence-Backed Backend Fix
- Added `@JsonProperty("success") public boolean success() { return accepted; }` to `BookingDtos.SepayWebhookResponse` (100% backward-compatible with `accepted`, `processingStatus`, `eventId`, `bookingId`, `message`; zero route changes; zero Flyway migrations).
- Added assertion `assertThat(whResp.path("success").asBoolean()).isTrue()` in `PostgresBookingPaymentTest`.

## 2. Isolated Staging / Test Environment Design (R02.3)
**Strict Isolation Rule:** NEVER configure SePay Test Mode or `TEST_MEMORY` against shared demo (`https://fcraft.io.vn`, `casms_be01a_demo`). Do NOT weaken `provision-clean-core.sh` or `reset-demo-data.sh` demo/prod safety guards.

| Component | Shared Demo (Preserved) | Isolated Staging / Payment Test Target |
|---|---|---|
| Domain / HTTPS Endpoint | `https://fcraft.io.vn` | Dedicated staging subdomain (e.g., `https://staging-api.fcraft.io.vn`) |
| Backend Container / Host | `casms-backend` on demo EC2 | Separate EC2 instance or separate Compose project (`casms-staging`) on isolated port/network |
| PostgreSQL 17 DB | `casms_be01a_demo` | Separate DB/cluster `casms_be01a_staging` initialized from Flyway `B40+V41..V43` + DATA-02 V43.2.1 dump |
| SePay Mode | `COREIAM_SEPAY_ENABLED=false` | `COREIAM_SEPAY_ENABLED=true` with **Test Mode** bank account & **Test Mode** webhook API key ONLY |
| SePay Webhook URL | Not registered | `https://staging-api.fcraft.io.vn/api/payments/sepay/webhook` (Auth: `Apikey <STAGING_WEBHOOK_KEY>`) |
| QR Safety | Disabled (`transactionReady=false`) | Test Mode virtual/sandbox account only (never a real live-transfer account) |
| Notifications | `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED` | `COREIAM_NOTIFICATIONS_MODE=SMTP` with test-only SMTP sandbox (e.g., Mailtrap/SES sandbox/allowlisted test inbox) |

## 3. Single Consolidated Owner Checklist (AWS + SePay + OTP/SMTP)
1. **Unblock Shared Demo CodeDeploy (`P04_R01_ONLINE_RUNTIME_VERIFIED`):**
   - Check AWS CodeDeploy failure log for `cfc19c40` on `i-06e21e7a9772eabe5`.
   - Ensure `file_exists_behavior=OVERWRITE` on CodeDeploy deployment group (preserving `.env` and `/var/backups/casms/cutover-checkpoint`), redeploy latest `main`, and verify `Verify Clean Core Online` (`include_ssm_check=true`) returns `BACKEND_ONLINE_GO = PASS`.
2. **Provision Isolated Staging Target (`PAYMENT_TEST_DATABASE_ISOLATED`):**
   - Provision separate staging host/container + PostgreSQL 17 DB (`casms_be01a_staging`) + TLS reverse proxy (`https://staging-api.<domain>`).
3. **Configure SePay Test Mode (`SEPAY_TEST_MODE_CONFIGURED`, `SEPAY_WEBHOOK_AUTH_VERIFIED`):**
   - Enable **Test Mode** in `my.sepay.vn` (orange banner).
   - Create a Test Mode bank account & Test Mode webhook pointing to `https://staging-api.<domain>/api/payments/sepay/webhook` with Security = `API Key`.
   - Inject `COREIAM_SEPAY_ENABLED=true`, `COREIAM_SEPAY_API_KEY=<webhook_api_key>`, `COREIAM_SEPAY_BANK_NAME`, `COREIAM_SEPAY_ACCOUNT_NUMBER`, `COREIAM_SEPAY_ACCOUNT_NAME` into staging `.env` only.
4. **Configure SMTP & Decide SMS/OTP Provider (`PASSENGER_NOTIFICATION_PROVIDER_VERIFIED`):**
   - Provide staging SMTP credentials (`COREIAM_NOTIFICATIONS_MODE=SMTP`, `COREIAM_SMTP_*`) restricted to test recipient emails.
   - Product Owner decision required for SMS/OTP gateway vendor (currently `PassengerNotificationTransport.sendOtp()` has no external SMS adapter and fails closed with `PROVIDER_CONFIGURATION_REQUIRED`).
