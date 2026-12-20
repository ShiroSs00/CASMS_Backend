# P04 Frontend Contract Handoff (`P04-R04`)

## 1. Official Release & Environment Metadata
- **Backend Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Official Merged Main SHA (PR #123):** `cfc19c40838368605ee4794d008feb4078ab9638`
- **Post-Merge Main CI:** Run `50611354319` (`BE01A Clean Core CI`, 129/129 PASS)
- **SePay Webhook Response Fix Branch (Follow-Up PR):** `feat/p04-release-verification-and-sepay-contract` (adds `"success": true` to `SepayWebhookResponse` per `docs.sepay.vn`)
- **Shared Demo API Base URL:** `https://fcraft.io.vn/api`
  - **Online Status:** Public catalogue (`200`) & auth gate (`401`) LIVE; CodeDeploy update to `cfc19c40` is **BLOCKED** by CodeDeploy rollback to Legacy Compose (AWS Owner action pending — running container is prior Clean Core `be01a` build `2026-12-19T13:22:17Z`).
  - **SePay Status on Shared Demo:** `DISABLED` (`transactionReady: false` on all OPEN cruises).
- **Isolated Staging API Base URL:** `PENDING_PROVISIONING` (required for SePay Test Mode & SMTP/OTP E2E).
- **Test Accounts:** Distributed exclusively via private operator channel (`CASMS_DATA02_V43_2_PRIVATE_LOGINS.zip`; zero credentials in Git).

## 2. Frozen P04 WebBooking & Passenger Contract
Canonical detailed spec: `be01a/docs/P04_BE_WEBBOOKING_HANDOFF.md`

### Key Contract Guarantees
1. **`BookingCreateRequest` (`POST /api/bookings`):**
   - Optional `Idempotency-Key` header: canonicalized across `cruiseId`, `servicePackageId`, normalized `bookerContactEmail`, sorted `rooms`, and normalized passenger fields (`fullName`, `dateOfBirth`, `nationality`, `identityDocumentType`, `identityDocumentNumber`, E.164 `contactPhone`).
   - Exact replay returns `201` with original booking; any intent mutation with same key returns `409` `{"code": "IDEMPOTENCY_CONFLICT"}`.
   - Invalid passenger fields return `400` `{"code": "PASSENGER_INVALID", "field": "rooms[i].passengers[j].<fieldName>"}`.
2. **`QuoteResponse` & Public Catalogue:**
   - `sellable = true` reflects schedule/open-sale/capacity eligibility.
   - `transactionReady = true` ONLY when `sellable = true` AND real SePay provider configuration is enabled & complete. FE must NOT allow live payment checkout when `transactionReady = false`.
3. **`BookingDetail` (`GET /api/bookings/{id}`, `GET /api/bookings/me`):**
   - `paymentInstruction` is **nullable** (`null` when `EXPIRED`, `CANCELLED`, `CONFIRMED`/`PAID`, or when `now >= holdExpiresAt`).
   - Hold expiry uses strict half-open interval `[createdAt, holdExpiresAt)` (`now >= holdExpiresAt` projects as `EXPIRED` immediately on read, omits `PAY`/`CANCEL` from `allowedActions`, and rejects `POST /api/bookings/{id}/cancel` with `409 HOLD_EXPIRED`).
   - `allowedActions` dynamically reflects valid actions (`PAY`, `CANCEL`, `ISSUE_QR`); `ISSUE_QR` is omitted when cruise is `COMPLETED` or `CANCELLED`.
4. **Passenger Workspace & Passenger QR (`POST /api/bookings/{id}/passengers/{passengerId}/qr`):**
   - Booker: may issue QR for all passengers in their confirmed/paid booking on active cruises.
   - Linked Passenger (`ACTIVE` link): may issue QR ONLY for their own `booking_passenger` row (`403` on managed companions).
   - Unclaimed / `PENDING_VERIFICATION` linked passenger or outsider: `403`.
   - Non-confirmed/cancelled/unpaid booking or `COMPLETED`/`CANCELLED` cruise: `409` `{"code": "QR_UNAVAILABLE"}`.

## 3. Verification Scope Split
- **Verified Online (Read-Only on `https://fcraft.io.vn`):** `GET /api/public/cruises`, `GET /api/public/cruises/{id}`, unauthenticated `GET /api/auth/me` (`401`).
- **Verified on PG17 CI Only (Pending Staging E2E):** `POST /api/bookings`, `POST /api/bookings/{id}/cancel`, `POST /api/payments/sepay/webhook`, `POST /api/bookings/{id}/passengers/{passengerId}/qr`, Passenger Workspace & Identity endpoints.
- **Product Owner / Operator Decisions Pending:**
  1. AWS Owner: resolve CodeDeploy rollback on demo EC2 and redeploy `main`.
  2. AWS + SePay Owner: provision isolated staging environment + SePay Test Mode account/webhook + staging SMTP.
  3. Product Owner: select external SMS/OTP gateway vendor for `PassengerNotificationTransport.sendOtp()` (or approve email-OTP fallback if SMS is deferred).
