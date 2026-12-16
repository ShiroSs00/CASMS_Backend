# P04 — SePay Payment Integration Contract

## 1. Separation of Payment QR vs Passenger QR
- **Payment QR** (`paymentInstruction.qrUrl`): VietQR transfer image URL for paying the exact `expectedAmountVnd` with `paymentReference` (`CASMS...`).
- **Passenger QR** (`POST /api/bookings/{id}/passengers/{passengerId}/qr`): channel-agnostic opaque `QR-...` credential for boarding/service verification after `CONFIRMED` + `PAID`.
- Never share token semantics or expose provider secrets (`sepayApiKey`, raw unmasked receiving account in public catalog).

## 2. Webhook Verification (`POST /api/payments/sepay/webhook`)
- Authenticated via constant-time `Authorization: Apikey <key>` (`401` on invalid/missing).
- Validates incoming direction (`transferType = "in"`), exact receiving account, bank reference code, `VND` currency, exact integer `expectedAmountVnd`, and strict half-open hold window `now < hold_expires_at`.
- Exact match atomically writes `verified_bank_transaction`, transitions booking to `CONFIRMED` / `PAID`, updates `booking_room` & `booking_passenger` & `payment_instruction`, and calls `issueEntitlementsIdempotently()`.
- Duplicate webhooks return `200 DUPLICATE` with zero duplicate entitlements (tampered payload -> `409`).
- Exceptions (`UNDERPAID`, `OVERPAID`, `LATE_AFTER_EXPIRY`, `DUPLICATE_PAYMENT`, `UNMATCHED`, `BOOKING_CANCELLED`) create `OPEN` `payment_reconciliation` records.
- `C06-F12` remains **`DECISION_REQUIRED`**: no automated outbound refund, payout, or paid-booking cancellation.
