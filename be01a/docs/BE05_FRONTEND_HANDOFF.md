# CASMS Clean Core BE05 Frontend Handoff
- Adds 12 endpoints for Public Quote, Multi-Room Booking + 15-min Hold, SePay VietQR Instruction & Webhook, Hold Expiry, Entitlements, Cruise Finance Summary, Payment Reconciliations, and Supplier Scoped Demand.
- `transactionReady` on Public Catalogue is now dynamically computed from sale window + available cabins + payment infrastructure readiness.
- Legacy deposit, installment, onboard folio, guest charge, and POS retail screens MUST be removed from FE.

# BE05 Frontend Integration Guide
1. Browse `GET /api/public/cruises` & `GET /api/public/cruises/{id}` -> check `transactionReady === true` and `availableCabins > 0`.
2. Call `POST /api/public/cruises/{id}/quote` with selected `cruiseCabinId`s + `servicePackageId` to render exact VND totals.
3. Authenticated `PASSENGER` submits `POST /api/bookings` with `Idempotency-Key` header -> display `paymentInstruction` (`qrUrl`, `bankName`, `accountNumberMasked`, `paymentReference`, `expectedAmountVnd`, `expiresAt`).
4. Poll `GET /api/bookings/{id}` until `bookingStatus === 'CONFIRMED'` (or `EXPIRED`/`CANCELLED`); view entitlements via `GET /api/bookings/{id}/entitlements`.
5. Allow cancel CTA only when `bookingStatus === 'PENDING_PAYMENT'` (`POST /api/bookings/{id}/cancel`).
