# CASMS — IAM-R02 Database Compatibility & Migration Disposition

## 1. Migration Summary
- **New Migration:** `be01a/src/main/resources/db/core-migration/V46__iam_r02_passenger_self_service_otp.sql`
- **Immutable History:** `B40` and `V1..V45` are **100% untouched** (zero byte/checksum edits). Official `DATA-02 V43.2.1` dump is untouched.
- **No Parallel Identity Table:** Reuses `app_user`, `passenger_profile`, `user_invite`, `identity_verification_challenge`, and `booking_passenger_account_link`.

## 2. Additive Schema Changes in V46
1. **`casms_core.identity_verification_challenge`:**
   - Widened `status` from `varchar(16)` to `varchar(24)` and extended CHECK constraint to include `PENDING_DELIVERY`, `DELIVERY_FAILED`, `REVOKED`, `SUPERSEDED`.
   - Added nullable columns `destination_hash (varchar(64))`, `account_auth_version (bigint)`, `provider_message_id (varchar(128))`, `delivery_error (varchar(255))`, `delivered_at (timestamptz)`.
   - Deduplicated any historical duplicate `ACTIVE` challenges safely (`SUPERSEDED`) before creating unique partial index `uq_ivc_one_active_per_scope` on `(user_id, purpose, COALESCE(target_ref_id, '00000000-0000-0000-0000-000000000000'::uuid)) WHERE status = 'ACTIVE'`.
   - Added lookup index `idx_ivc_user_purpose_created`.
2. **`casms_core.otp_rate_limit_event`:**
   - Short-TTL uniform rate-limit ledger (`scope_type IN ('PHONE','SOURCE')`, HMAC `scope_hash`, `purpose`, `created_at`, `expires_at`) with indexes `idx_otp_rate_limit_lookup` and `idx_otp_rate_limit_expires`.
   - Least-privilege grant: `GRANT SELECT, INSERT, DELETE ON casms_core.otp_rate_limit_event TO casms_be01a_runtime`.
3. **`casms_core.user_invite` DB Guard:**
   - Trigger `trg_user_invite_no_passenger_admin_invite` (`BEFORE INSERT OR UPDATE OF user_id, invite_purpose`) calling `casms_core.guard_no_passenger_admin_invite()` (non-`SECURITY DEFINER`, owned by `casms_be01a_ddl`).
   - Raises SQLSTATE `23514` (`PASSENGER_SELF_SERVICE_REQUIRED`) if `NEW.invite_purpose = 'ADMIN_INVITE'` for a `PASSENGER` account.
   - Does NOT touch existing historical rows and does NOT block internal/partner `ADMIN_INVITE` or legacy `PASSENGER_AUTO_PROVISION` markers.

## 3. Forward & Rollback Compatibility
- **Upgrade Path:** Compatible with Fresh `B40 + V41..V46`, Full historical `V1..V46`, and populated `DATA-02 V43.2.1` (`V43 -> V44 -> V45 -> V46`).
- **Hibernate Validation:** `PassengerIdentitySchemaMappings.java` updated (`IdentityVerificationChallengeMapping` + `OtpRateLimitEventMapping`); `hibernate.ddl-auto=validate` passes.
- **Old-Image Rollback Safety:** All new columns on `identity_verification_challenge` are nullable, existing status values remain valid, and Flyway 10 default `ignoreMigrationPatterns = *:future` allows rolling back to the V45 application binary if needed while V44 & V46 DB triggers remain protective.
- **Live DB Policy:** Zero live DB writes, zero resets, zero truncates performed in this PR.
