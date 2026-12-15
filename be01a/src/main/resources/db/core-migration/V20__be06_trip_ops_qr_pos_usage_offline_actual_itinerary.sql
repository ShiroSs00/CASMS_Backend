SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V15: BE06 Trip Operations — Cruise Start/Complete, Passenger Check-in & QR,
-- POS Device Credentials, Service Usage (referencing pos_placement_ref_key),
-- Activity Attendance, Offline Session/Sync Inbox & Actual Cost Handoff
-- ============================================================================

-- 1. Cruise actual lifecycle timestamps (planned departure_at/return_at remain 100% immutable!)
ALTER TABLE cruise
    ADD COLUMN actual_departure_at timestamptz,
    ADD COLUMN actual_return_at timestamptz,
    ADD COLUMN started_by uuid REFERENCES app_user(id),
    ADD COLUMN completed_by uuid REFERENCES app_user(id),
    ADD CONSTRAINT cruise_actual_times_check
        CHECK (actual_return_at IS NULL OR (actual_departure_at IS NOT NULL AND actual_return_at >= actual_departure_at));

-- Supporting superkey on pos_device for composite FK
ALTER TABLE pos_device
    ADD CONSTRAINT pos_device_ship_ref UNIQUE (id, ship_id);

-- 2. Cruise lifecycle audit events (append-only)
CREATE TABLE cruise_lifecycle_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    event_type varchar(24) NOT NULL CHECK (event_type IN ('START','COMPLETE')),
    from_status varchar(24) NOT NULL,
    to_status varchar(24) NOT NULL,
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    occurred_at timestamptz NOT NULL,
    note varchar(400),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX cruise_lifecycle_by_cruise ON cruise_lifecycle_event(cruise_id, created_at);

-- 3. Passenger check-in history (append-only)
CREATE TABLE passenger_checkin_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    action varchar(16) NOT NULL CHECK (action IN ('CHECK_IN','REVERSAL')),
    source varchar(24) NOT NULL DEFAULT 'ONLINE' CHECK (source IN ('ONLINE','OFFLINE_SYNC')),
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    occurred_at timestamptz NOT NULL,
    note varchar(400),
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger(id, booking_id)
);
CREATE INDEX passenger_checkin_by_passenger ON passenger_checkin_event(booking_passenger_id, created_at);

-- 4. Passenger QR credentials (opaque SHA-256 hash only — zero PII, zero plaintext secret!)
CREATE TABLE passenger_qr_credential (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    token_hash varchar(64) NOT NULL UNIQUE,
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REVOKED','ROTATED')),
    issued_by uuid NOT NULL REFERENCES app_user(id),
    issued_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    CHECK (expires_at > issued_at),
    FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger(id, booking_id)
);
CREATE UNIQUE INDEX passenger_qr_one_active
    ON passenger_qr_credential(booking_passenger_id) WHERE status = 'ACTIVE';

-- 5. POS Device Credentials (device principal separated from HumanRole — SHA-256 hash only!)
CREATE TABLE pos_device_credential (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    secret_hash varchar(64) NOT NULL UNIQUE,
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REVOKED','ROTATED')),
    issued_by uuid NOT NULL REFERENCES app_user(id),
    issued_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    CHECK (expires_at > issued_at),
    FOREIGN KEY (device_id, ship_id) REFERENCES pos_device(id, ship_id)
);
CREATE UNIQUE INDEX pos_device_cred_one_active
    ON pos_device_credential(device_id) WHERE status = 'ACTIVE';

-- 6. Onboard Service Usage Events (NO retail price, NO payment, NO charge — references V8 pos_placement_ref_key!)
CREATE TABLE service_usage_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    client_event_id uuid NOT NULL UNIQUE,
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    entitlement_id uuid NOT NULL REFERENCES passenger_entitlement(id),
    cruise_offering_id uuid NOT NULL,
    supplier_id uuid REFERENCES supplier(id),
    menu_id uuid REFERENCES supplier_menu(id),
    device_id uuid NOT NULL,
    pos_placement_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    sync_status varchar(24) NOT NULL DEFAULT 'ONLINE'
        CHECK (sync_status IN ('ONLINE','OFFLINE_SYNCED','NEEDS_REVIEW')),
    reversed boolean NOT NULL DEFAULT false,
    FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger(id, booking_id),
    FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES cruise_offering(id, cruise_id),
    FOREIGN KEY (pos_placement_id, device_id, ship_id) REFERENCES pos_placement(id, device_id, ship_id)
);
CREATE INDEX service_usage_by_cruise_offering ON service_usage_event(cruise_id, cruise_offering_id, reversed);
CREATE INDEX service_usage_by_passenger ON service_usage_event(booking_passenger_id, cruise_offering_id);

-- 7. Service Usage Items (consumed product quantities — consumption unit only, NEVER payment!)
CREATE TABLE service_usage_item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    usage_event_id uuid NOT NULL REFERENCES service_usage_event(id),
    product_id uuid NOT NULL REFERENCES product(id),
    quantity integer NOT NULL CHECK (quantity > 0),
    UNIQUE (usage_event_id, product_id)
);

-- 8. Service Usage Reversal (append-only, never hard-delete usage!)
CREATE TABLE service_usage_reversal (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    usage_event_id uuid NOT NULL UNIQUE REFERENCES service_usage_event(id),
    client_reversal_id uuid NOT NULL UNIQUE,
    reason varchar(400) NOT NULL CHECK (btrim(reason) <> ''),
    actor_user_id uuid REFERENCES app_user(id),
    device_id uuid REFERENCES pos_device(id),
    reversed_at timestamptz NOT NULL DEFAULT now(),
    CHECK (actor_user_id IS NOT NULL OR device_id IS NOT NULL)
);

-- 9. Activity Attendance (ONBOARD + ONSHORE unified model — no ShoreExcursion/TourGroup/Guide roster!)
CREATE TABLE activity_attendance (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    client_event_id uuid NOT NULL UNIQUE,
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    entitlement_id uuid NOT NULL REFERENCES passenger_entitlement(id),
    cruise_offering_id uuid NOT NULL,
    offering_window_id uuid NOT NULL REFERENCES offering_window(id),
    location_context varchar(16) NOT NULL CHECK (location_context IN ('ONBOARD','ONSHORE')),
    cruise_port_id uuid REFERENCES cruise_port(id),
    attendance_status varchar(24) NOT NULL DEFAULT 'ATTENDED' CHECK (attendance_status IN ('ATTENDED','REVOKED')),
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    occurred_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (booking_passenger_id, offering_window_id),
    FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger(id, booking_id),
    FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES cruise_offering(id, cruise_id)
);
CREATE INDEX activity_attendance_by_cruise ON activity_attendance(cruise_id, cruise_offering_id);

-- 10. Offline Sessions (scoped to one cruise & actor/device with strict expiration)
CREATE TABLE offline_session (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_type varchar(16) NOT NULL CHECK (actor_type IN ('HUMAN','DEVICE')),
    actor_user_id uuid REFERENCES app_user(id),
    device_id uuid REFERENCES pos_device(id),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    session_token_hash varchar(64) NOT NULL UNIQUE,
    snapshot_version bigint NOT NULL DEFAULT 1 CHECK (snapshot_version >= 1),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REVOKED','EXPIRED')),
    issued_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    last_sync_at timestamptz,
    CHECK (expires_at > issued_at),
    CHECK ((actor_type = 'HUMAN' AND actor_user_id IS NOT NULL AND device_id IS NULL)
        OR (actor_type = 'DEVICE' AND device_id IS NOT NULL AND actor_user_id IS NULL))
);

-- 11. Offline Event Sync Inbox (idempotent audit trail for ACCEPTED/DUPLICATE/REJECTED/NEEDS_REVIEW)
CREATE TABLE offline_event_inbox (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    client_event_id uuid NOT NULL UNIQUE,
    session_id uuid REFERENCES offline_session(id),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    event_type varchar(32) NOT NULL CHECK (event_type IN ('SERVICE_USAGE','ACTIVITY_ATTENDANCE','CHECK_IN')),
    payload_fingerprint varchar(64) NOT NULL,
    occurred_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    status varchar(24) NOT NULL CHECK (status IN ('ACCEPTED','DUPLICATE','REJECTED','NEEDS_REVIEW')),
    note varchar(400)
);
CREATE INDEX offline_inbox_by_cruise_status ON offline_event_inbox(cruise_id, status);

-- Append-only guards on BE06 audit/event tables
CREATE TRIGGER cruise_lifecycle_append_only BEFORE UPDATE OR DELETE ON cruise_lifecycle_event
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER passenger_checkin_append_only BEFORE UPDATE OR DELETE ON passenger_checkin_event
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER service_usage_reversal_append_only BEFORE UPDATE OR DELETE ON service_usage_reversal
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER service_usage_item_append_only BEFORE UPDATE OR DELETE ON service_usage_item
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();

GRANT SELECT, INSERT, UPDATE
    ON cruise_lifecycle_event, passenger_checkin_event, passenger_qr_credential,
       pos_device_credential, service_usage_event, service_usage_item,
       service_usage_reversal, activity_attendance, offline_session, offline_event_inbox
    TO casms_be01a_runtime;

-- ============================================================================
-- BE06-B & BE06-C Extensions (ITX/HITX Integration):
-- 11. Actual Stop Events referencing stable cruise_port(id, cruise_id) without
--     ever mutating planned snapshots!
-- 12. POS Device Offering Scope enforcing device-to-offering authorization.
-- ============================================================================
CREATE TABLE actual_stop_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_port_id uuid NOT NULL,
    event_type varchar(32) NOT NULL CHECK (event_type IN (
        'ACTUAL_ARRIVAL', 'ACTUAL_DISEMBARK', 'ACTUAL_RETURN_TO_SHIP', 'ACTUAL_DEPARTURE')),
    actual_at timestamptz NOT NULL,
    deviates_from_plan boolean NOT NULL DEFAULT false,
    operational_note varchar(1000),
    recorded_by uuid NOT NULL REFERENCES app_user(id),
    recorded_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT actual_stop_event_port_cruise_fk
        FOREIGN KEY (cruise_port_id, cruise_id) REFERENCES cruise_port(id, cruise_id)
);
CREATE INDEX idx_actual_stop_event_cruise ON actual_stop_event(cruise_id, actual_at);

CREATE TABLE pos_device_offering_scope (
    device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    offering_id uuid NOT NULL REFERENCES offering(id),
    assigned_by uuid NOT NULL REFERENCES app_user(id),
    assigned_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (device_id, offering_id),
    CONSTRAINT pos_device_offering_scope_device_ship_fk
        FOREIGN KEY (device_id, ship_id) REFERENCES pos_device(id, ship_id)
);

GRANT SELECT, INSERT ON actual_stop_event TO casms_be01a_runtime;
GRANT SELECT, INSERT, DELETE ON pos_device_offering_scope TO casms_be01a_runtime;

-- ============================================================================
-- R01: Hardened SQL Assignment Integrity on casms_core.cruise_manager
-- (Immutable history columns, no hard delete, explicit revocation metadata)
-- ============================================================================
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_role_assignment() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.active IS DISTINCT FROM true OR NEW.revoked_at IS NOT NULL OR NEW.revoked_by IS NOT NULL THEN
            RAISE EXCEPTION 'New cruise role assignment must be active without revocation metadata'
                USING ERRCODE = '23514';
        END IF;
        IF NOT casms_core.actor_has_role(NEW.manager_user_id, NEW.assignment_type) THEN
            RAISE EXCEPTION 'Assigned user does not hold active role %', NEW.assignment_type
                USING ERRCODE = '23514';
        END IF;
        IF NEW.assignment_type = 'CRUISE_MANAGER' THEN
            IF NOT (
                casms_core.actor_has_role(NEW.assigned_by, 'OPERATIONS_MANAGER')
                OR (casms_core.actor_has_role(NEW.assigned_by, 'CRUISE_MANAGER')
                    AND NEW.assigned_by = NEW.manager_user_id)
            ) THEN
                RAISE EXCEPTION 'Only CRUISE_MANAGER (self-create) or OPS can assign CRUISE_MANAGER'
                    USING ERRCODE = '23514';
            END IF;
        ELSE
            IF NOT casms_core.actor_has_role(NEW.assigned_by, 'OPERATIONS_MANAGER') THEN
                RAISE EXCEPTION 'Only OPERATIONS_MANAGER can assign %', NEW.assignment_type
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF ROW(NEW.id, NEW.cruise_id, NEW.manager_user_id, NEW.assignment_type, NEW.assigned_by, NEW.assigned_at)
           IS DISTINCT FROM
           ROW(OLD.id, OLD.cruise_id, OLD.manager_user_id, OLD.assignment_type, OLD.assigned_by, OLD.assigned_at) THEN
            RAISE EXCEPTION 'Cruise role assignment history fields are immutable; revoke and insert a new assignment'
                USING ERRCODE = '23514';
        END IF;
        IF OLD.active = false THEN
            RAISE EXCEPTION 'Revoked cruise role assignment cannot be modified or reactivated'
                USING ERRCODE = '23514';
        END IF;
        IF OLD.active = true AND NEW.active = false THEN
            IF NEW.revoked_at IS NULL OR NEW.revoked_by IS NULL THEN
                RAISE EXCEPTION 'Revoking a cruise role assignment requires revoked_at and revoked_by'
                    USING ERRCODE = '23514';
            END IF;
            IF NOT (casms_core.actor_has_role(NEW.revoked_by, 'OPERATIONS_MANAGER')
                    OR casms_core.actor_has_role(NEW.revoked_by, 'ADMIN')) THEN
                RAISE EXCEPTION 'Only OPERATIONS_MANAGER or ADMIN can revoke cruise role assignment'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION casms_core.forbid_cruise_role_assignment_delete() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    RAISE EXCEPTION 'Cruise role assignment history cannot be hard-deleted'
        USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER cruise_role_assignment_no_delete
    BEFORE DELETE ON casms_core.cruise_manager
    FOR EACH ROW EXECUTE FUNCTION casms_core.forbid_cruise_role_assignment_delete();
