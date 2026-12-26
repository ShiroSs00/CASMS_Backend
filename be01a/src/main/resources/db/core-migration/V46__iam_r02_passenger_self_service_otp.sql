SET search_path = casms_core, public;

-- =============================================================================
-- V46: IAM-R02 Passenger Self-Service Activation, Durable OTP Delivery State,
--      Uniform Known/Unknown Rate-Limiting & DB Admin-Invite Guard
-- =============================================================================
-- Additive-only migration (preserves B40 & V1..V45 byte-identical).

-- 1. Extend identity_verification_challenge for durable delivery lifecycle & binding
ALTER TABLE casms_core.identity_verification_challenge
    ALTER COLUMN status TYPE character varying(24);

ALTER TABLE casms_core.identity_verification_challenge
    ADD COLUMN IF NOT EXISTS destination_hash character varying(64),
    ADD COLUMN IF NOT EXISTS account_auth_version bigint,
    ADD COLUMN IF NOT EXISTS provider_message_id character varying(128),
    ADD COLUMN IF NOT EXISTS delivery_error character varying(255),
    ADD COLUMN IF NOT EXISTS delivered_at timestamp with time zone;

ALTER TABLE casms_core.identity_verification_challenge
    DROP CONSTRAINT IF EXISTS identity_verification_challenge_status_check;

ALTER TABLE casms_core.identity_verification_challenge
    ADD CONSTRAINT identity_verification_challenge_status_check CHECK (
        (status)::text = ANY (ARRAY[
            'PENDING_DELIVERY'::character varying,
            'ACTIVE'::character varying,
            'VERIFIED'::character varying,
            'CONSUMED'::character varying,
            'EXPIRED'::character varying,
            'LOCKED'::character varying,
            'DELIVERY_FAILED'::character varying,
            'REVOKED'::character varying,
            'SUPERSEDED'::character varying
        ]::text[])
    );

-- Ensure at most one ACTIVE usable challenge per (user_id, purpose, target_ref_id) including NULL target_ref_id.
-- Supersede any historical duplicate ACTIVE rows first (keeps only newest ACTIVE per scope).
WITH ranked AS (
    SELECT id,
           row_number() OVER (
               PARTITION BY user_id, purpose, COALESCE(target_ref_id, '00000000-0000-0000-0000-000000000000'::uuid)
               ORDER BY created_at DESC, id DESC
           ) AS rn
    FROM casms_core.identity_verification_challenge
    WHERE status = 'ACTIVE'
)
UPDATE casms_core.identity_verification_challenge c
SET status = 'SUPERSEDED'
FROM ranked r
WHERE c.id = r.id AND r.rn > 1;

CREATE UNIQUE INDEX IF NOT EXISTS uq_ivc_one_active_per_scope
    ON casms_core.identity_verification_challenge (
        user_id,
        purpose,
        COALESCE(target_ref_id, '00000000-0000-0000-0000-000000000000'::uuid)
    )
    WHERE status = 'ACTIVE';

CREATE INDEX IF NOT EXISTS idx_ivc_user_purpose_created
    ON casms_core.identity_verification_challenge (user_id, purpose, created_at DESC);

-- 2. Uniform known/unknown OTP request rate-limit ledger (hashed keys, short TTL cleanup)
CREATE TABLE IF NOT EXISTS casms_core.otp_rate_limit_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL PRIMARY KEY,
    scope_type character varying(16) NOT NULL
        CHECK (scope_type IN ('PHONE', 'SOURCE')),
    scope_hash character varying(64) NOT NULL,
    purpose character varying(32) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_otp_rate_limit_lookup
    ON casms_core.otp_rate_limit_event (scope_type, scope_hash, purpose, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_otp_rate_limit_expires
    ON casms_core.otp_rate_limit_event (expires_at);

GRANT SELECT, INSERT, DELETE ON casms_core.otp_rate_limit_event TO casms_be01a_runtime;

-- 3. Narrow DB guard: runtime must never mint ADMIN_INVITE for PASSENGER accounts
CREATE OR REPLACE FUNCTION casms_core.guard_no_passenger_admin_invite() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_role text;
BEGIN
    IF NEW.invite_purpose = 'ADMIN_INVITE' THEN
        SELECT role INTO v_role FROM casms_core.app_user WHERE id = NEW.user_id;
        IF v_role = 'PASSENGER' THEN
            RAISE EXCEPTION 'PASSENGER_SELF_SERVICE_REQUIRED: Cannot issue ADMIN_INVITE for PASSENGER account'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_user_invite_no_passenger_admin_invite ON casms_core.user_invite;
CREATE TRIGGER trg_user_invite_no_passenger_admin_invite
    BEFORE INSERT OR UPDATE OF user_id, invite_purpose ON casms_core.user_invite
    FOR EACH ROW
    EXECUTE FUNCTION casms_core.guard_no_passenger_admin_invite();
