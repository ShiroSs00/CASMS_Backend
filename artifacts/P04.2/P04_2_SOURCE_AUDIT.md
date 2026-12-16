# CASMS P04.2 — Source Audit Summary

## Audited Components
1. **Identity & Auth (`AccountService.java`, `CoreSecurity.java`, `PassengerIdentityService.java`, `PassengerIdentityApi.java`, `PassengerIdentityDtos.java`)**
   - Confirmed `POST /api/auth/activate` previously lacked `invite_purpose` isolation -> hardened via `V34` (`invite_purpose`) and `403 FORBIDDEN` rejection for `PASSENGER_AUTO_PROVISION`.
   - Confirmed `POST /api/auth/activate-passenger/resend` cleanly exposed in `CoreSecurity` permitAll list and added to `PostgresIamTest` route parity assertion.
   - Confirmed `PassengerIdentityService` self-invocation removed in favor of explicit `TransactionTemplate(PROPAGATION_REQUIRES_NEW)`.
   - Confirmed HMAC-SHA256 OTP hashing, 3/15m resend throttling (`429`), DOB claim verification (`409`), `UNLINKED_ADULT` classification, and `IDENTITY_CONFLICT` duplicate user protection.

2. **Notification Transport (`PassengerNotificationTransport.java`, `be01a/pom.xml`)**
   - Added `spring-boot-starter-mail` (Spring Boot 3.3.4 managed Jakarta Mail).
   - Added real `SMTP` mode (`JavaMailSenderImpl`, STARTTLS, UTF-8, 10s connection/read/write timeouts, sanitized exceptions).
   - Preserved `FAIL_CLOSED` default and strictly blocked `TEST_MEMORY` when `prod` or `production` Spring profile is active.

3. **Cruise Planning & Snapshot Freeze (`CruisePlanningService.java`)**
   - Confirmed `approve()` freezes `benefit_snapshot_provenance = 'APPROVAL_FREEZE'`, `ship_area_id_snapshot`, `model_area_id_snapshot`, and `deck_code_snapshot` from `offering_placement` -> `ship_area` -> `ship_model_area`.
   - Confirmed `minimumEstimatedBookingPriceVnd` computes `MIN(roomPriceVnd + minOccupancy * minPackagePrice)`.

4. **Passenger Workspace & Ship Map (`PassengerWorkspaceApi.java`, `PassengerWorkspaceService.java`, `PassengerWorkspaceDtos.java`)**
   - Strict `PASSENGER` role enforcement (`store.authorize(actor, PASSENGER)`).
   - Strict participant/booker ownership check via `booking_passenger_account_link` (`link_status = 'ACTIVE'`) or `booking.booker_user_id`.
   - Zero internal cost (`unit_cost_vnd`, `commission_rate`, `supplier_cost`), zero booker payment details for non-booker participants, zero raw QR token in workspace detail, zero companion PII (phone/email/ID/QR).
   - Pinned `cruise.model_version_id` used for all ship map queries (decks, areas, geometry, cabin markers, onboard services, separated shore activities).
   - Fail-closed 3D GLB asset exposure (`ship_model_version_asset.passenger_safe DEFAULT false` -> `409 CONFLICT` unless explicitly marked `true`; `200 model/gltf-binary` with `ETag`, `X-Asset-Sha256`, `Cache-Control: private, max-age=3600` when `passenger_safe = true`).
   - Actual stop itinerary reads `casms_core.actual_stop_event` (`actual_at`, `ACTUAL_ARRIVAL` / `ACTUAL_DEPARTURE`).
   - Usage history strictly filters `reversed = false` and reports honest `syncCompleteness`.
