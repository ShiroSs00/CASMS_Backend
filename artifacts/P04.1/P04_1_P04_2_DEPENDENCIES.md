# P04.1 — Dependencies & Handoff to P04.2

## 1. Ready Baseline for P04.2
- `V1–V33` schema (`92` base tables), `276` runtime HTTP operations, canonical E.164 phone identity, durable post-payment provisioning, scoped personal trips (`GET /api/passenger/me/trips`), and personal QR ownership.

## 2. Scope Reserved for P04.2 (Not Implemented in P04.1)
1. Passenger-facing ship map & deck/area/service location projection (`CF-18`) using `shipId` + `modelVersionId` already exposed in `PersonalTripView`.
2. Trip-specific public/passenger detail endpoint combining upcoming/current/completed trip filters, personal synced service usage counts (`CF-21`), and activity attendance history.
3. Optional verified phone-number change workflow (phone remains immutable in P04.1 self-service `PATCH /api/passenger/me/profile`).
4. Production SMTP & SMS OTP provider credential wiring (`PROVIDER_CONFIGURATION_REQUIRED`).
