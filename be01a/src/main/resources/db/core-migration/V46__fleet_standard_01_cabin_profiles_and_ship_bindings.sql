SET search_path = casms_core, public;

-- =============================================================================
-- V46: FLEET-STANDARD-01 — Model Cabin Profiles, Model-Scoped Cabin Type
--      Allowances, and Versioned Ship Model Bindings (Preserving All History)
-- =============================================================================
-- Additive-only migration (preserves B40 & V1..V45 byte-identical).

-- 1. Model-version-scoped cabin profiles (1 verified default cabin type & label per model cabin)
CREATE TABLE IF NOT EXISTS casms_core.ship_model_cabin_profile (
    id uuid DEFAULT gen_random_uuid() NOT NULL PRIMARY KEY,
    model_version_id uuid NOT NULL,
    deck_code character varying(60) NOT NULL,
    model_cabin_code character varying(60) NOT NULL,
    default_cabin_type_id uuid NOT NULL REFERENCES casms_core.cabin_type(id),
    display_room_label character varying(40) NOT NULL,
    marketed_area_m2 numeric(6,2),
    physical_bays integer DEFAULT 1 NOT NULL CHECK (physical_bays >= 1),
    approved_min_occupancy integer CHECK (approved_min_occupancy IS NULL OR approved_min_occupancy >= 1),
    approved_max_occupancy integer CHECK (approved_max_occupancy IS NULL OR approved_max_occupancy >= 1),
    approval_status character varying(32) DEFAULT 'PENDING_APPROVAL'::character varying NOT NULL
        CHECK (approval_status IN ('PENDING_APPROVAL', 'APPROVED', 'RETIRED')),
    provenance character varying(200) DEFAULT 'REFERENCE_MODEL_NOT_CERTIFIED'::character varying NOT NULL,
    created_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    updated_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ship_model_cabin_profile_occ_bounds_check CHECK (
        approved_min_occupancy IS NULL
        OR approved_max_occupancy IS NULL
        OR approved_max_occupancy >= approved_min_occupancy
    ),
    CONSTRAINT ship_model_cabin_profile_model_cabin_fk
        FOREIGN KEY (model_version_id, deck_code, model_cabin_code)
        REFERENCES casms_core.ship_model_cabin(model_version_id, deck_code, code),
    CONSTRAINT ship_model_cabin_profile_mv_code_key UNIQUE (model_version_id, model_cabin_code),
    CONSTRAINT ship_model_cabin_profile_mv_label_key UNIQUE (model_version_id, display_room_label)
);

CREATE INDEX IF NOT EXISTS idx_smcp_model_version
    ON casms_core.ship_model_cabin_profile (model_version_id, deck_code, model_cabin_code);

CREATE INDEX IF NOT EXISTS idx_smcp_default_cabin_type
    ON casms_core.ship_model_cabin_profile (default_cabin_type_id);

-- 2. Explicit model-version -> allowed cabin types mapping (prevents cross-model & legacy type assignment)
CREATE TABLE IF NOT EXISTS casms_core.ship_model_cabin_type_allowance (
    model_version_id uuid NOT NULL REFERENCES casms_core.ship_model_version(id),
    cabin_type_id uuid NOT NULL REFERENCES casms_core.cabin_type(id),
    approved boolean DEFAULT true NOT NULL,
    created_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    PRIMARY KEY (model_version_id, cabin_type_id)
);

-- 3. Explicit per-ship versioned model binding history (preserves immutable ship UUID + historical voyages/cabins/areas)
CREATE TABLE IF NOT EXISTS casms_core.ship_model_binding (
    id uuid DEFAULT gen_random_uuid() NOT NULL PRIMARY KEY,
    ship_id uuid NOT NULL REFERENCES casms_core.ship(id),
    model_version_id uuid NOT NULL REFERENCES casms_core.ship_model_version(id),
    binding_state character varying(16) DEFAULT 'CURRENT'::character varying NOT NULL
        CHECK (binding_state IN ('CURRENT', 'HISTORICAL')),
    effective_from timestamp with time zone DEFAULT now() NOT NULL,
    effective_to timestamp with time zone,
    cutover_reason character varying(1000),
    created_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    updated_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ship_model_binding_ship_mv_key UNIQUE (ship_id, model_version_id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_ship_model_binding_one_current
    ON casms_core.ship_model_binding (ship_id)
    WHERE binding_state = 'CURRENT';

-- Backfill established bindings from existing ships (no guessing)
INSERT INTO casms_core.ship_model_binding(
    ship_id, model_version_id, binding_state, effective_from, cutover_reason, created_by, updated_by, created_at)
SELECT s.id, s.model_version_id, 'CURRENT', s.created_at, 'Initial baseline model binding', s.created_by, s.updated_by, s.created_at
FROM casms_core.ship s
ON CONFLICT (ship_id, model_version_id) DO NOTHING;

-- Auto-seed initial CURRENT ship_model_binding on new ship INSERT so all existing & new provisioning flows stay atomic
CREATE OR REPLACE FUNCTION casms_core.seed_initial_ship_model_binding() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    INSERT INTO casms_core.ship_model_binding(
        ship_id, model_version_id, binding_state, effective_from, cutover_reason, created_by, updated_by, created_at)
    VALUES (NEW.id, NEW.model_version_id, 'CURRENT', NEW.created_at, 'Initial ship provisioning binding',
            NEW.created_by, NEW.updated_by, NEW.created_at)
    ON CONFLICT (ship_id, model_version_id) DO NOTHING;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_ship_seed_initial_binding ON casms_core.ship;
CREATE TRIGGER trg_ship_seed_initial_binding
    AFTER INSERT ON casms_core.ship
    FOR EACH ROW
    EXECUTE FUNCTION casms_core.seed_initial_ship_model_binding();

-- 4. Re-point composite (ship_id, model_version_id) FKs to ship_model_binding so historical voyages/areas/cabins stay pinned
ALTER TABLE casms_core.cruise
    DROP CONSTRAINT IF EXISTS cruise_ship_id_model_version_id_fkey;
ALTER TABLE casms_core.cruise
    ADD CONSTRAINT cruise_ship_id_model_version_id_fkey
        FOREIGN KEY (ship_id, model_version_id)
        REFERENCES casms_core.ship_model_binding(ship_id, model_version_id);

ALTER TABLE casms_core.ship_area
    DROP CONSTRAINT IF EXISTS ship_area_ship_id_model_version_id_fkey;
ALTER TABLE casms_core.ship_area
    ADD CONSTRAINT ship_area_ship_id_model_version_id_fkey
        FOREIGN KEY (ship_id, model_version_id)
        REFERENCES casms_core.ship_model_binding(ship_id, model_version_id);

ALTER TABLE casms_core.ship_cabin
    DROP CONSTRAINT IF EXISTS ship_cabin_ship_id_model_version_id_fkey;
ALTER TABLE casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_ship_id_model_version_id_fkey
        FOREIGN KEY (ship_id, model_version_id)
        REFERENCES casms_core.ship_model_binding(ship_id, model_version_id);

-- Generation-scoped unique cabin code (allows rebinding a ship to a new model generation without deleting historical cabins)
ALTER TABLE casms_core.ship_cabin
    DROP CONSTRAINT IF EXISTS ship_cabin_ship_id_code_key;
ALTER TABLE casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_ship_mv_code_key UNIQUE (ship_id, model_version_id, code);

-- 5. Update guard_ship() preserving V42 planning-speed governance while allowing ONLY explicitly authorized cutover
CREATE OR REPLACE FUNCTION casms_core.guard_ship() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    model_capacity integer;
    authorized_cutover boolean;
    has_current_binding boolean;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'ACTIVE' OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_PROVISION')
            OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_MANAGER_ASSIGN')
            OR NEW.updated_by <> NEW.created_by THEN
            RAISE EXCEPTION 'Initial ship provisioning requires two explicit capabilities' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF OLD.status = 'DECOMMISSIONED' OR ROW(NEW.id, NEW.code, NEW.registration_number,
               NEW.registration_country, NEW.created_at, NEW.created_by)
            IS DISTINCT FROM ROW(OLD.id, OLD.code, OLD.registration_number,
               OLD.registration_country, OLD.created_at, OLD.created_by) THEN
            RAISE EXCEPTION 'Ship identity and model binding are immutable' USING ERRCODE = '23514';
        END IF;

        IF NEW.model_version_id IS DISTINCT FROM OLD.model_version_id THEN
            authorized_cutover := COALESCE(current_setting('casms.authorized_ship_model_cutover', true), '') = 'true';
            SELECT EXISTS (
                SELECT 1 FROM casms_core.ship_model_binding b
                WHERE b.ship_id = NEW.id AND b.model_version_id = NEW.model_version_id AND b.binding_state = 'CURRENT'
            ) INTO has_current_binding;
            IF NOT authorized_cutover OR NOT has_current_binding THEN
                RAISE EXCEPTION 'Ship identity and model binding are immutable' USING ERRCODE = '23514';
            END IF;
        END IF;

        IF NEW.status = 'DECOMMISSIONED' THEN
            IF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_DECOMMISSION')
                OR nullif(btrim(NEW.decommission_reason), '') IS NULL
                OR ROW(NEW.name, NEW.operating_capacity) IS DISTINCT FROM ROW(OLD.name, OLD.operating_capacity) THEN
                RAISE EXCEPTION 'Ship decommissioning capability and reason required' USING ERRCODE = '23514';
            END IF;
        ELSIF NEW.model_version_id IS NOT DISTINCT FROM OLD.model_version_id AND NOT casms_core.manages_ship(NEW.updated_by, NEW.id) THEN
            IF casms_core.actor_has_role(NEW.updated_by, 'OPERATIONS_MANAGER')
                AND ROW(NEW.name, NEW.operating_capacity, NEW.status, NEW.decommission_reason,
                        NEW.max_speed_knots, NEW.max_speed_source)
                    IS NOT DISTINCT FROM ROW(OLD.name, OLD.operating_capacity, OLD.status, OLD.decommission_reason,
                        OLD.max_speed_knots, OLD.max_speed_source) THEN
                NULL; -- Narrow OPS reference planning-speed governance update allowed (V42)
            ELSIF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_MANAGER_REASSIGN')
                OR ROW(NEW.name, NEW.operating_capacity, NEW.status)
                    IS DISTINCT FROM ROW(OLD.name, OLD.operating_capacity, OLD.status) THEN
                RAISE EXCEPTION 'Ship changes require the assigned manager' USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;

    SELECT v.capacity INTO model_capacity FROM casms_core.ship_model_version v
        JOIN casms_core.ship_model m ON m.id = v.model_id
        WHERE v.id = NEW.model_version_id AND v.status = 'ACTIVE' AND (TG_OP = 'UPDATE' OR m.status = 'ACTIVE');
    IF NOT FOUND OR NEW.operating_capacity > model_capacity
        OR EXISTS (SELECT 1 FROM casms_core.ship_area a
            WHERE a.ship_id = NEW.id AND a.model_version_id = NEW.model_version_id
              AND a.operating_capacity > NEW.operating_capacity) THEN
        RAISE EXCEPTION 'Ship operating capacity or model is invalid' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

-- Allow authorized cutover transactions (casms.authorized_ship_model_cutover='true') to materialize new-generation
-- areas/cabins and retire old-generation areas/cabins while preserving all existing immutability & booking guards.
CREATE OR REPLACE FUNCTION casms_core.guard_ship_area() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    configurable boolean;
    authorized_cutover boolean;
BEGIN
    authorized_cutover := COALESCE(current_setting('casms.authorized_ship_model_cutover', true), '') = 'true';
    IF TG_OP = 'INSERT' THEN
        configurable := authorized_cutover OR casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_PROVISION');
    ELSE
        configurable := authorized_cutover OR casms_core.manages_ship(NEW.updated_by, NEW.ship_id);
        IF ROW(NEW.id, NEW.ship_id, NEW.model_area_id, NEW.model_version_id)
            IS DISTINCT FROM ROW(OLD.id, OLD.ship_id, OLD.model_area_id, OLD.model_version_id) THEN
            RAISE EXCEPTION 'ACTIVITY_AREA_MODEL_MISMATCH' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NOT configurable OR NOT EXISTS (
        SELECT 1 FROM casms_core.ship s
        JOIN casms_core.ship_model_binding b ON b.ship_id = s.id AND b.model_version_id = NEW.model_version_id
        JOIN casms_core.ship_model_area a ON a.model_version_id = NEW.model_version_id AND a.id = NEW.model_area_id
        WHERE s.id = NEW.ship_id
          AND s.status <> 'DECOMMISSIONED'
          AND (
              (b.binding_state = 'CURRENT' AND s.model_version_id = NEW.model_version_id)
              OR (authorized_cutover AND TG_OP = 'UPDATE' AND NEW.status = 'INACTIVE')
          )
          AND (NEW.operating_capacity IS NULL OR (NEW.operating_capacity <= s.operating_capacity
              AND (a.capacity IS NULL OR NEW.operating_capacity <= a.capacity)))
    ) THEN
        RAISE EXCEPTION 'Invalid ship area model, capacity or scope' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION casms_core.guard_ship_cabin() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    authorized_cutover boolean;
BEGIN
    authorized_cutover := COALESCE(current_setting('casms.authorized_ship_model_cutover', true), '') = 'true';
    IF NOT authorized_cutover AND NOT casms_core.manages_ship(NEW.updated_by, NEW.ship_id) THEN
        RAISE EXCEPTION 'Ship cabin changes require the assigned SHIP_MANAGER' USING ERRCODE = '23514';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM casms_core.ship WHERE id = NEW.ship_id AND status <> 'DECOMMISSIONED') THEN
        RAISE EXCEPTION 'Cannot modify cabins of a decommissioned ship' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.created_by <> NEW.updated_by THEN
            RAISE EXCEPTION 'Ship cabin creation actor mismatch' USING ERRCODE = '23514';
        END IF;
        IF NOT EXISTS (SELECT 1 FROM casms_core.cabin_type WHERE id = NEW.cabin_type_id AND status = 'ACTIVE') THEN
            RAISE EXCEPTION 'Cabin type must be ACTIVE' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.id, NEW.ship_id, NEW.model_version_id, NEW.deck_code, NEW.code, NEW.created_by, NEW.created_at)
       IS DISTINCT FROM ROW(OLD.id, OLD.ship_id, OLD.model_version_id, OLD.deck_code, OLD.code, OLD.created_by, OLD.created_at) THEN
        RAISE EXCEPTION 'Ship cabin identity is immutable' USING ERRCODE = '23514';
    END IF;
    IF NEW.cabin_type_id IS DISTINCT FROM OLD.cabin_type_id THEN
        IF NOT EXISTS (SELECT 1 FROM casms_core.cabin_type WHERE id = NEW.cabin_type_id AND status = 'ACTIVE') THEN
            RAISE EXCEPTION 'Target cabin type must be ACTIVE' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (SELECT 1 FROM casms_core.cruise_cabin WHERE ship_cabin_id = OLD.id) THEN
            RAISE EXCEPTION 'CABIN_TYPE_CHANGE_BLOCKED_REFERENCED' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.status <> 'ACTIVE' AND OLD.status = 'ACTIVE' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.booking_room br
            JOIN casms_core.cruise_cabin cc ON cc.id = br.cruise_cabin_id
            JOIN casms_core.cruise c ON c.id = br.cruise_id
            WHERE cc.ship_cabin_id = OLD.id
              AND br.allocation_status IN ('HELD','CONFIRMED')
              AND c.status NOT IN ('COMPLETED','CANCELLED')
        ) THEN
            RAISE EXCEPTION 'CABIN_HAS_ACTIVE_BOOKING' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise_cabin cc
            JOIN casms_core.cruise c ON c.id = cc.cruise_id
            WHERE cc.ship_cabin_id = OLD.id
              AND c.status IN ('APPROVED','IN_PROGRESS')
        ) THEN
            RAISE EXCEPTION 'CABIN_COMMITTED_IN_CRUISE' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- 6. Least-privilege runtime grants
GRANT SELECT, INSERT, UPDATE ON casms_core.ship_model_cabin_profile TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON casms_core.ship_model_cabin_type_allowance TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON casms_core.ship_model_binding TO casms_be01a_runtime;
