SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V33: P04.1 Passenger Identity, Automatic Account Provisioning,
--      Booking-Passenger Account Linking, Managed Companions,
--      Email Notification Outbox & Password Recovery Challenges.
-- Additive over V1-V32; zero checksum drift on applied migrations.
-- Preserves all legacy app_user, booking, Mobile, POS, and offline tables.
-- ============================================================================

-- 1. Canonical E.164 phone identity on app_user (UUID remains primary key!)
ALTER TABLE casms_core.app_user
    ADD COLUMN normalized_phone varchar(24)
        CHECK (normalized_phone IS NULL OR normalized_phone ~ '^\+[1-9][0-9]{7,14}$'),
    ADD COLUMN phone_verified boolean NOT NULL DEFAULT false,
    ADD COLUMN phone_verified_at timestamptz;

CREATE UNIQUE INDEX uq_app_user_normalized_phone
    ON casms_core.app_user(normalized_phone)
    WHERE normalized_phone IS NOT NULL;

-- 2. Booker contact email snapshot on booking (nullable for legacy bookings)
ALTER TABLE casms_core.booking
    ADD COLUMN booker_contact_email varchar(254);

-- 3. Mutable personal passenger profile (strictly separate from immutable booking_passenger snapshots)
CREATE TABLE casms_core.passenger_profile (
    user_id uuid PRIMARY KEY REFERENCES casms_core.app_user(id),
    full_name varchar(200),
    date_of_birth date,
    nationality varchar(2) CHECK (nationality IS NULL OR nationality ~ '^[A-Z]{2}$'),
    personal_email varchar(254),
    email_verified boolean NOT NULL DEFAULT false,
    email_verified_at timestamptz,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TRIGGER passenger_profile_revision
    BEFORE UPDATE ON casms_core.passenger_profile
    FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();

-- 4. Canonical booking_passenger <-> app_user link & managed companion scope
CREATE TABLE casms_core.booking_passenger_account_link (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    cruise_id uuid NOT NULL REFERENCES casms_core.cruise(id),
    linked_user_id uuid REFERENCES casms_core.app_user(id),
    managed_by_booker_id uuid REFERENCES casms_core.app_user(id),
    normalized_phone_snapshot varchar(24),
    link_kind varchar(24) NOT NULL CHECK (link_kind IN (
        'BOOKER_SELF', 'AUTO_PROVISIONED', 'EXISTING_ACCOUNT', 'MANAGED_COMPANION', 'CLAIMED_HISTORICAL'
    )),
    link_status varchar(24) NOT NULL CHECK (link_status IN (
        'PENDING_VERIFICATION', 'ACTIVE', 'IDENTITY_CONFLICT', 'REVOKED'
    )),
    provisioning_status varchar(24) NOT NULL CHECK (provisioning_status IN (
        'PENDING', 'PROVISIONED', 'ALREADY_EXISTS', 'MANAGED_COMPANION',
        'VERIFICATION_REQUIRED', 'IDENTITY_CONFLICT', 'FAILED_RETRYABLE'
    )),
    provenance varchar(40) NOT NULL,
    conflict_reason varchar(400),
    verified_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (booking_passenger_id, booking_id)
        REFERENCES casms_core.booking_passenger(id, booking_id),
    CHECK (link_kind <> 'MANAGED_COMPANION' OR (linked_user_id IS NULL AND managed_by_booker_id IS NOT NULL)),
    CHECK (link_kind = 'MANAGED_COMPANION' OR link_status = 'IDENTITY_CONFLICT' OR linked_user_id IS NOT NULL)
);

CREATE UNIQUE INDEX uq_booking_passenger_one_effective_link
    ON casms_core.booking_passenger_account_link(booking_passenger_id)
    WHERE link_status IN ('PENDING_VERIFICATION', 'ACTIVE', 'IDENTITY_CONFLICT');

CREATE INDEX ix_bpal_linked_user
    ON casms_core.booking_passenger_account_link(linked_user_id, link_status);

CREATE INDEX ix_bpal_booking
    ON casms_core.booking_passenger_account_link(booking_id);

-- Enforce that linked_user_id always references a PASSENGER account (never staff/supplier/admin!)
CREATE OR REPLACE FUNCTION casms_core.guard_passenger_account_link_role() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_role varchar(32);
BEGIN
    IF NEW.linked_user_id IS NOT NULL THEN
        SELECT role INTO v_role FROM casms_core.app_user WHERE id = NEW.linked_user_id;
        IF v_role IS DISTINCT FROM 'PASSENGER' THEN
            RAISE EXCEPTION 'Only PASSENGER accounts may be linked to booking_passenger'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER passenger_account_link_role_guard
    BEFORE INSERT OR UPDATE ON casms_core.booking_passenger_account_link
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_passenger_account_link_role();

-- 5. Durable post-payment provisioning task outbox (1 per confirmed booking)
CREATE TABLE casms_core.passenger_provisioning_task (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL UNIQUE REFERENCES casms_core.booking(id),
    status varchar(24) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED_RETRYABLE')),
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_error varchar(400),
    last_attempt_at timestamptz,
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- 6. Durable deduplicated email notification outbox (zero plaintext secrets stored!)
CREATE TABLE casms_core.email_notification_outbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dedupe_key varchar(120) NOT NULL UNIQUE,
    booking_id uuid REFERENCES casms_core.booking(id),
    recipient_email varchar(254) NOT NULL,
    template_type varchar(48) NOT NULL,
    subject varchar(200) NOT NULL,
    sanitized_payload jsonb NOT NULL DEFAULT '{}'::jsonb,
    status varchar(24) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'SENT', 'FAILED_RETRYABLE', 'FAILED_PERMANENT')),
    retry_count integer NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    last_attempt_at timestamptz,
    sent_at timestamptz,
    last_error varchar(400),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_email_outbox_pending
    ON casms_core.email_notification_outbox(status, next_attempt_at);

-- 7. Hashed verification challenges (activation verify, booking claim, password recovery, email verify)
CREATE TABLE casms_core.identity_verification_challenge (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES casms_core.app_user(id),
    purpose varchar(32) NOT NULL CHECK (purpose IN (
        'ACTIVATION_VERIFY', 'BOOKING_CLAIM', 'PASSWORD_RECOVERY', 'EMAIL_VERIFY'
    )),
    target_ref_id uuid,
    channel varchar(16) NOT NULL CHECK (channel IN ('PHONE_OTP', 'EMAIL_OTP')),
    destination_masked varchar(120) NOT NULL,
    code_hash varchar(64) NOT NULL,
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    max_attempts integer NOT NULL DEFAULT 5 CHECK (max_attempts >= 1),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'VERIFIED', 'CONSUMED', 'EXPIRED', 'LOCKED')),
    expires_at timestamptz NOT NULL,
    verified_at timestamptz,
    consumed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX ix_ivc_user_purpose
    ON casms_core.identity_verification_challenge(user_id, purpose, status);

-- Runtime least-privilege grants
GRANT SELECT, INSERT, UPDATE, DELETE
    ON casms_core.passenger_profile,
       casms_core.booking_passenger_account_link,
       casms_core.passenger_provisioning_task,
       casms_core.email_notification_outbox,
       casms_core.identity_verification_challenge
    TO casms_be01a_runtime;
