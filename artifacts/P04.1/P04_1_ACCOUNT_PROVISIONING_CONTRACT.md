# P04.1 — Post-Payment Automatic Account Provisioning Contract

## 1. Trigger & Transaction Boundary
- Triggered **EXCLUSIVELY** after verified SePay payment confirmation (`booking_status = 'CONFIRMED'`, `payment_status = 'PAID'`).
- NEVER triggered from quotes, `PENDING_PAYMENT` bookings, expired holds, cancelled bookings, unmatched transfers, or underpayments.
- Inside the payment confirmation transaction: inserts durable `casms_core.passenger_provisioning_task(booking_id, status='PENDING') ON CONFLICT (booking_id) DO NOTHING`.
- Actual provisioning & email dispatch execute via `TransactionSynchronization.afterCommit()` in `Propagation.REQUIRES_NEW` so SMTP/provisioning errors NEVER roll back confirmed payment or entitlements.

## 2. Per-Passenger Outcomes & Concurrency
Serialized per booking (`casms-prov:<bookingId>`) and per canonical phone (`casms-phone:<e164>`):
1. **Booker Self** (`normPhone == booker.normalized_phone`): `link_kind = BOOKER_SELF`, `link_status = ACTIVE`, `provisioning_status = ALREADY_EXISTS`.
2. **Managed Companion** (`contact_phone` blank/null): `link_kind = MANAGED_COMPANION`, `linked_user_id = NULL`, `managed_by_booker_id = bookerId`, `link_status = ACTIVE`, `provisioning_status = MANAGED_COMPANION` (zero fake `app_user`).
3. **Existing Account**:
   - Non-`PASSENGER` role, `DISABLED` status, or DOB mismatch -> `link_status = IDENTITY_CONFLICT`, `provisioning_status = IDENTITY_CONFLICT` (never auto-enables, never resets password, never auto-merges).
   - Valid `ACTIVE` `PASSENGER` -> reuses existing UUID & password hash untouched; creates `EXISTING_ACCOUNT / PENDING_VERIFICATION / VERIFICATION_REQUIRED` and dispatches `BOOKING_CLAIM` OTP.
4. **New Customer Phone**:
   - Creates `PENDING` `app_user(username = e164, normalized_phone = e164, password_hash = NULL)` + `passenger_profile` + hashed `user_invite` + `ACTIVATION_VERIFY` phone OTP; creates `AUTO_PROVISIONED / PENDING_VERIFICATION / PROVISIONED`.
- Re-running provisioning on the same booking is 100% idempotent (zero duplicate accounts, links, entitlements, or emails).
