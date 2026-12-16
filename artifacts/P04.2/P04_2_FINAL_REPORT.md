# CASMS P04.2 — Final Implementation & Acceptance Report

## 1. Executive Summary
**P04.2 — Passenger Workspace, Ship Map & Personal Service Experience** is **COMPLETE & VERIFIED** on `be01a/` (`PostgreSQL 17.12`, `V1–V34`, `92` base tables, `281` HTTP operations, `106/106` Fresh & Upgrade regression PASS, executable JAR `BUILD SUCCESS`).

## 2. Key Deliverables
1. **P04.1 & P04 Residuals Closed (`P041-R01..R09`, `P04-R01..R03`):**
   - Real SMTP transport (`spring-boot-starter-mail` + `JavaMailSenderImpl` STARTTLS, timeouts, sanitized errors, `TEST_MEMORY` blocked in `prod`/`production`, default `FAIL_CLOSED`), verified via loopback SMTP wire test.
   - `POST /api/auth/activate-passenger/resend` with anti-enumeration (`200`) and 3/15m throttling (`429`).
   - `V34` `user_invite.invite_purpose` blocking `/api/auth/activate` bypass (`403`).
   - `V34` `UNLINKED_ADULT`, `uq_bpal_one_active_user_per_booking`, HMAC-SHA256 OTP hashing, DOB claim validation (`409`), explicit `TransactionTemplate(REQUIRES_NEW)`.
   - `P04-R01` `minimumEstimatedBookingPriceVnd` honoring `minOccupancy`.
   - `V34` `benefit_snapshot_provenance` (`APPROVAL_FREEZE` | `V32_BACKFILL`) + frozen `ship_area_id_snapshot`, `model_area_id_snapshot`, `deck_code_snapshot`.
2. **Passenger Mobile Workspace & Ship Map (`+4` endpoints -> `281` total):**
   - `GET /api/passenger/me/home`
   - `GET /api/passenger/me/trips` (filtered `phase`, `from`, `to`, `q`, `page`, `size`)
   - `GET /api/passenger/me/trips/{bookingId}`
   - `GET /api/passenger/me/trips/{bookingId}/ship-map`
   - `GET /api/passenger/me/trips/{bookingId}/ship-map/asset` (fail-closed `409` unless `passenger_safe = true`; `200 model/gltf-binary` with `ETag` & `X-Asset-Sha256`)

## 3. Verification Summary
- **Fresh `V1–V34`:** `106/106 PASS` (`V34` checksum `-778497501`, `92` base tables).
- **Upgrade `V33 (5e849125) -> V34 HEAD`:** `106/106 PASS`.
- **OpenAPI & Sequence Parity:** `281/281 PASS`.
- **Executable JAR:** `BUILD SUCCESS`.
- **Provider & Policy Gates:** `P04_2_PROVIDER_CONFIGURATION_REQUIRED` honestly reported for production SMTP/SMS credentials and passenger-safe GLB asset governance; `CF-12` deferred to `CLEAN-07`; `C06-F12` remains `DECISION_REQUIRED`.
