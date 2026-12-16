# BE-FINAL-01 Public WebBooking FE Handoff (Contract Freeze)

- **Public Catalog (Unauthenticated):** `GET /api/public/cruises`, `GET /api/public/cruises/{id}`, `GET /api/public/cruises/{id}/available-cabins`, `POST /api/public/cruises/{id}/quote`.
- **Passenger Registration & Auth:** `POST /api/auth/register-phone`, `POST /api/auth/login`, `POST /api/auth/activate-passenger`, `POST /api/auth/forgot-password`, `POST /api/auth/reset-password`.
- **Booking & Payment Status:** `POST /api/bookings`, `GET /api/bookings/{id}` (displays SePay transfer reference & hold expiry; payment confirmation arrives asynchronously via `POST /api/payments/sepay/webhook`).
- **Scope Note:** No outbound refund initiation UI until `C06-F12_DECISION_REQUIRED` is resolved.
