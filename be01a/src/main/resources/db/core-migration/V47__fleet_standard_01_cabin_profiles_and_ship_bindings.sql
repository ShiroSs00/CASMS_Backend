SET search_path = casms_core, public;

-- =============================================================================
-- V46: FLEET-STANDARD-01.1 — Standard Model Eligibility, Per-Cabin Profiles &
--      Compatibility, Occupancy Consistency, Versioned Ship Model Bindings,
--      Historical Immutability & Least-Privilege Cutover Execution
-- =============================================================================
-- Additive-only migration (preserves B40 & V1..V45 byte-identical).

-- 1. Explicit standard model eligibility separated from cabin profile presence (FS-R03)
ALTER TABLE casms_core.ship_model_version
    ADD COLUMN IF NOT EXISTS standard_eligibility character varying(32) DEFAULT 'LEGACY_ALLOWED'::character varying NOT NULL;

ALTER TABLE casms_core.ship_model_version
    DROP CONSTRAINT IF EXISTS ship_model_version_standard_eligibility_check;

ALTER TABLE casms_core.ship_model_version
    ADD CONSTRAINT ship_model_version_standard_eligibility_check CHECK (
        (standard_eligibility)::text = ANY (ARRAY[
            'STANDARD_DRAFT'::character varying,
            'STANDARD_APPROVED'::character varying,
            'LEGACY_RESTRICTED'::character varying,
            'LEGACY_ALLOWED'::character varying
        ]::text[])
    );

CREATE OR REPLACE FUNCTION casms_core.guard_model_version() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'IMPORTING' OR NOT casms_core.has_fleet_capability(NEW.created_by,
            CASE WHEN NEW.version = 1 THEN 'FLEET_MODEL_PROVISION' ELSE 'FLEET_MODEL_VERSION' END)
            OR NOT EXISTS (SELECT 1 FROM casms_core.ship_model WHERE id = NEW.model_id AND status = 'ACTIVE')
            OR NEW.version <> (SELECT coalesce(max(v.version), 0) + 1 FROM casms_core.ship_model_version v
                WHERE v.model_id = NEW.model_id) THEN
            RAISE EXCEPTION 'Invalid model version or capability' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    -- FLEET-STANDARD-01.2 (FS-R12 & FS-R14): Allow governed standard_eligibility transitions on ACTIVE versions
    -- ONLY through the SECURITY DEFINER governance function owned by casms_be01a_ddl (never direct runtime UPDATE).
    IF OLD.status = 'ACTIVE' AND NEW.status = 'ACTIVE'
        AND current_user = 'casms_be01a_ddl'
        AND NEW.standard_eligibility IS DISTINCT FROM OLD.standard_eligibility
        AND (to_jsonb(NEW) - 'standard_eligibility') IS NOT DISTINCT FROM (to_jsonb(OLD) - 'standard_eligibility') THEN
        RETURN NEW;
    END IF;
    IF OLD.status <> 'IMPORTING' OR NEW.status <> 'ACTIVE'
        OR (to_jsonb(NEW) - 'status') IS DISTINCT FROM (to_jsonb(OLD) - 'status')
        OR NOT EXISTS (SELECT 1 FROM casms_core.ship_model_deck WHERE model_version_id = NEW.id)
        OR NOT EXISTS (SELECT 1 FROM casms_core.ship_model_area WHERE model_version_id = NEW.id)
        OR EXISTS (
            WITH RECURSIVE ancestors(id, parent_id, path, cycle) AS (
                SELECT a.id, a.parent_area_id, ARRAY[a.id], false
                FROM casms_core.ship_model_area a WHERE a.model_version_id = NEW.id
                UNION ALL
                SELECT p.id, p.parent_area_id, path || p.id, p.id = ANY(path)
                FROM ancestors a JOIN casms_core.ship_model_area p ON p.id = a.parent_id
                WHERE NOT a.cycle
            ) SELECT 1 FROM ancestors WHERE cycle
        ) THEN
        RAISE EXCEPTION 'Published or invalid model structure cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

-- 1b. Governed Standard Catalog Policy (FS-R12: locks new provisioning to approved canonical models when enabled)
CREATE TABLE IF NOT EXISTS casms_core.fleet_standard_catalog_policy (
    id integer PRIMARY KEY CHECK (id = 1),
    strict_standard_provisioning boolean DEFAULT false NOT NULL,
    allowed_standard_model_codes character varying(500) DEFAULT 'BHAYA_SOUL,CAPELLA_CRUISE'::character varying NOT NULL,
    updated_by uuid REFERENCES casms_core.app_user(id),
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);

INSERT INTO casms_core.fleet_standard_catalog_policy(id, strict_standard_provisioning, allowed_standard_model_codes)
VALUES (1, false, 'BHAYA_SOUL,CAPELLA_CRUISE')
ON CONFLICT (id) DO NOTHING;

-- 2. Model-version-scoped cabin profiles (1 verified default cabin type & non-null occupancy when APPROVED)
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
    CONSTRAINT ship_model_cabin_profile_approved_occ_check CHECK (
        approval_status <> 'APPROVED'
        OR (approved_min_occupancy IS NOT NULL AND approved_max_occupancy IS NOT NULL)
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

-- 3. Per-cabin-profile alternative cabin type compatibility (FS-R05: scoped per cabin position, NOT global model)
CREATE TABLE IF NOT EXISTS casms_core.ship_model_cabin_profile_allowed_type (
    profile_id uuid NOT NULL REFERENCES casms_core.ship_model_cabin_profile(id) ON DELETE CASCADE,
    cabin_type_id uuid NOT NULL REFERENCES casms_core.cabin_type(id),
    approved boolean DEFAULT true NOT NULL,
    created_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    PRIMARY KEY (profile_id, cabin_type_id)
);

-- 4. Explicit per-ship versioned model binding history (FS-R02: read-only for runtime role; mutated only via controlled SECURITY DEFINER function)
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
    CONSTRAINT ship_model_binding_ship_mv_key UNIQUE (ship_id, model_version_id),
    CONSTRAINT ship_model_binding_dates_check CHECK (
        effective_to IS NULL OR effective_to >= effective_from
    ),
    CONSTRAINT ship_model_binding_state_dates_check CHECK (
        (binding_state = 'CURRENT' AND effective_to IS NULL)
        OR (binding_state = 'HISTORICAL' AND effective_to IS NOT NULL)
    )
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

-- Auto-seed initial CURRENT ship_model_binding on new ship INSERT (SECURITY DEFINER owned by casms_be01a_ddl)
CREATE OR REPLACE FUNCTION casms_core.seed_initial_ship_model_binding() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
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

-- 5. Re-point composite (ship_id, model_version_id) FKs to ship_model_binding so historical voyages/areas/cabins stay pinned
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

-- Generation-scoped unique cabin code
ALTER TABLE casms_core.ship_cabin
    DROP CONSTRAINT IF EXISTS ship_cabin_ship_id_code_key;
ALTER TABLE casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_ship_mv_code_key UNIQUE (ship_id, model_version_id, code);

-- 6. Hardened triggers (FS-R02 & FS-R06): NEVER trust session GUC alone; require DDL owner execution context for cutover
CREATE OR REPLACE FUNCTION casms_core.guard_ship() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    model_capacity integer;
    model_elig character varying(32);
    model_code_val character varying(60);
    strict_catalog boolean := false;
    allowed_codes text[];
    in_trusted_cutover boolean;
    has_current_binding boolean;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'ACTIVE' OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_PROVISION')
            OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_MANAGER_ASSIGN')
            OR NEW.updated_by <> NEW.created_by THEN
            RAISE EXCEPTION 'Initial ship provisioning requires two explicit capabilities' USING ERRCODE = '23514';
        END IF;
        SELECT v.standard_eligibility, m.code
        INTO model_elig, model_code_val
        FROM casms_core.ship_model_version v
        JOIN casms_core.ship_model m ON m.id = v.model_id
        WHERE v.id = NEW.model_version_id AND v.status = 'ACTIVE' AND m.status = 'ACTIVE';
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Active model version required' USING ERRCODE = '23514';
        END IF;
        IF model_elig IN ('LEGACY_RESTRICTED', 'STANDARD_DRAFT') THEN
            RAISE EXCEPTION 'MODEL_NOT_STANDARD_ELIGIBLE' USING ERRCODE = '23514';
        END IF;
        SELECT p.strict_standard_provisioning, string_to_array(p.allowed_standard_model_codes, ',')
        INTO strict_catalog, allowed_codes
        FROM casms_core.fleet_standard_catalog_policy p WHERE p.id = 1;
        IF COALESCE(strict_catalog, false) THEN
            IF model_elig <> 'STANDARD_APPROVED' OR NOT (model_code_val = ANY(allowed_codes)) THEN
                RAISE EXCEPTION 'STANDARD_CATALOG_MODEL_REQUIRED' USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSE
        IF OLD.status = 'DECOMMISSIONED' OR ROW(NEW.id, NEW.code, NEW.registration_number,
               NEW.registration_country, NEW.created_at, NEW.created_by)
            IS DISTINCT FROM ROW(OLD.id, OLD.code, OLD.registration_number,
               OLD.registration_country, OLD.created_at, OLD.created_by) THEN
            RAISE EXCEPTION 'Ship identity and model binding are immutable' USING ERRCODE = '23514';
        END IF;

        in_trusted_cutover := (current_user = 'casms_be01a_ddl')
            AND COALESCE(current_setting('casms.authorized_ship_model_cutover', true), '') = 'true';

        IF NEW.model_version_id IS DISTINCT FROM OLD.model_version_id THEN
            SELECT EXISTS (
                SELECT 1 FROM casms_core.ship_model_binding b
                WHERE b.ship_id = NEW.id AND b.model_version_id = NEW.model_version_id AND b.binding_state = 'CURRENT'
            ) INTO has_current_binding;
            IF NOT in_trusted_cutover OR NOT has_current_binding THEN
                RAISE EXCEPTION 'Ship identity and model binding are immutable' USING ERRCODE = '23514';
            END IF;
        END IF;

        IF NEW.status = 'DECOMMISSIONED' THEN
            IF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_DECOMMISSION')
                OR nullif(btrim(NEW.decommission_reason), '') IS NULL
                OR ROW(NEW.name, NEW.operating_capacity) IS DISTINCT FROM ROW(OLD.name, OLD.operating_capacity) THEN
                RAISE EXCEPTION 'Ship decommissioning capability and reason required' USING ERRCODE = '23514';
            END IF;
        ELSIF NOT in_trusted_cutover AND NOT casms_core.manages_ship(NEW.updated_by, NEW.id) THEN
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

CREATE OR REPLACE FUNCTION casms_core.guard_ship_area() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    configurable boolean;
    in_trusted_cutover boolean;
    current_mv uuid;
BEGIN
    in_trusted_cutover := (current_user = 'casms_be01a_ddl')
        AND COALESCE(current_setting('casms.authorized_ship_model_cutover', true), '') = 'true';
    SELECT model_version_id INTO current_mv FROM casms_core.ship WHERE id = NEW.ship_id;

    IF TG_OP = 'INSERT' THEN
        configurable := in_trusted_cutover OR casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_PROVISION');
    ELSE
        IF NOT in_trusted_cutover AND OLD.model_version_id IS DISTINCT FROM current_mv THEN
            RAISE EXCEPTION 'HISTORICAL_GENERATION_IMMUTABLE' USING ERRCODE = '23514';
        END IF;
        configurable := in_trusted_cutover OR casms_core.manages_ship(NEW.updated_by, NEW.ship_id);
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
              OR (in_trusted_cutover AND TG_OP = 'UPDATE' AND NEW.status = 'INACTIVE')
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
    in_trusted_cutover boolean;
    current_mv uuid;
BEGIN
    in_trusted_cutover := (current_user = 'casms_be01a_ddl')
        AND COALESCE(current_setting('casms.authorized_ship_model_cutover', true), '') = 'true';
    SELECT model_version_id INTO current_mv FROM casms_core.ship WHERE id = NEW.ship_id;

    IF NOT in_trusted_cutover AND NOT casms_core.manages_ship(NEW.updated_by, NEW.ship_id) THEN
        RAISE EXCEPTION 'Ship cabin changes require the assigned SHIP_MANAGER' USING ERRCODE = '23514';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM casms_core.ship WHERE id = NEW.ship_id AND status <> 'DECOMMISSIONED') THEN
        RAISE EXCEPTION 'Cannot modify cabins of a decommissioned ship' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NOT in_trusted_cutover AND NEW.model_version_id IS DISTINCT FROM current_mv THEN
            RAISE EXCEPTION 'HISTORICAL_GENERATION_IMMUTABLE' USING ERRCODE = '23514';
        END IF;
        IF NEW.created_by <> NEW.updated_by THEN
            RAISE EXCEPTION 'Ship cabin creation actor mismatch' USING ERRCODE = '23514';
        END IF;
        IF NOT EXISTS (SELECT 1 FROM casms_core.cabin_type WHERE id = NEW.cabin_type_id AND status = 'ACTIVE') THEN
            RAISE EXCEPTION 'Cabin type must be ACTIVE' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF NOT in_trusted_cutover AND OLD.model_version_id IS DISTINCT FROM current_mv THEN
        RAISE EXCEPTION 'HISTORICAL_GENERATION_IMMUTABLE' USING ERRCODE = '23514';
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

-- 7. Controlled least-privilege SECURITY DEFINER cutover executor (owned by casms_be01a_ddl, non-superuser)
CREATE OR REPLACE FUNCTION casms_core.execute_authorized_ship_model_cutover(
    p_ship_id uuid,
    p_target_mv_id uuid,
    p_target_capacity integer,
    p_expected_revision bigint,
    p_actor_id uuid,
    p_reason text
) RETURNS TABLE (
    previous_model_version_id uuid,
    retired_cabins integer,
    retired_areas integer,
    materialized_cabins integer,
    materialized_areas integer,
    new_revision bigint
)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_ship record;
    v_mv record;
    v_model_cabins integer;
    v_approved_profiles integer;
    v_sum_max_occ integer;
    v_retired_cabins integer := 0;
    v_retired_areas integer := 0;
    v_mat_areas integer := 0;
    v_mat_cabins integer := 0;
    v_new_rev bigint;
BEGIN
    -- Authoritative actor role & session-context verification inside DB boundary (FS-R14)
    IF NOT (casms_core.actor_has_role(p_actor_id, 'OPERATIONS_MANAGER')
            OR casms_core.actor_has_role(p_actor_id, 'ADMIN')) THEN
        RAISE EXCEPTION 'CUTOVER_UNAUTHORIZED_ACTOR' USING ERRCODE = '42501';
    END IF;
    IF COALESCE(current_setting('casms.actor_id', true), '') <> p_actor_id::text THEN
        RAISE EXCEPTION 'ACTOR_CONTEXT_MISMATCH' USING ERRCODE = '42501';
    END IF;

    IF p_reason IS NULL OR btrim(p_reason) = '' THEN
        RAISE EXCEPTION 'CUTOVER_REASON_REQUIRED' USING ERRCODE = '23514';
    END IF;

    -- Lock target model version (FOR SHARE) before ship (FOR UPDATE) for deterministic ordering with profile edits & cruise creation
    PERFORM 1 FROM casms_core.ship_model_version WHERE id = p_target_mv_id FOR SHARE;
    SELECT * INTO v_ship FROM casms_core.ship WHERE id = p_ship_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'SHIP_NOT_FOUND' USING ERRCODE = '23514';
    END IF;
    IF v_ship.status = 'DECOMMISSIONED' THEN
        RAISE EXCEPTION 'SHIP_DECOMMISSIONED' USING ERRCODE = '23514';
    END IF;
    IF v_ship.revision <> p_expected_revision THEN
        RAISE EXCEPTION 'SHIP_REVISION_CONFLICT' USING ERRCODE = '23514';
    END IF;
    IF v_ship.model_version_id = p_target_mv_id THEN
        RAISE EXCEPTION 'ALREADY_BOUND_TO_TARGET_MODEL' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.ship_model_binding WHERE ship_id = p_ship_id AND model_version_id = p_target_mv_id) THEN
        RAISE EXCEPTION 'TARGET_MODEL_PREVIOUSLY_BOUND' USING ERRCODE = '23514';
    END IF;

    -- Target model must be ACTIVE and STANDARD_APPROVED
    SELECT v.id, v.capacity, v.status AS v_status, v.standard_eligibility, m.status AS m_status
    INTO v_mv
    FROM casms_core.ship_model_version v
    JOIN casms_core.ship_model m ON m.id = v.model_id
    WHERE v.id = p_target_mv_id;
    IF NOT FOUND OR v_mv.v_status <> 'ACTIVE' OR v_mv.m_status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'TARGET_MODEL_NOT_ACTIVE' USING ERRCODE = '23514';
    END IF;
    IF v_mv.standard_eligibility <> 'STANDARD_APPROVED' THEN
        RAISE EXCEPTION 'MODEL_NOT_STANDARD_ELIGIBLE' USING ERRCODE = '23514';
    END IF;
    IF p_target_capacity IS NULL OR p_target_capacity < 1 OR p_target_capacity > v_mv.capacity THEN
        RAISE EXCEPTION 'CAPACITY_EXCEEDS_STANDARD_MODEL' USING ERRCODE = '23514';
    END IF;

    -- Verify complete approved cabin profiles with non-null occupancy matching cabin_type
    SELECT count(*) INTO v_model_cabins FROM casms_core.ship_model_cabin WHERE model_version_id = p_target_mv_id;
    SELECT count(*), COALESCE(SUM(p.approved_max_occupancy), 0)
    INTO v_approved_profiles, v_sum_max_occ
    FROM casms_core.ship_model_cabin_profile p
    JOIN casms_core.cabin_type ct ON ct.id = p.default_cabin_type_id
    WHERE p.model_version_id = p_target_mv_id
      AND p.approval_status = 'APPROVED'
      AND ct.status = 'ACTIVE'
      AND p.approved_min_occupancy IS NOT NULL
      AND p.approved_max_occupancy IS NOT NULL
      AND p.approved_min_occupancy = ct.min_occupancy
      AND p.approved_max_occupancy = ct.max_occupancy;

    IF v_model_cabins = 0 OR v_approved_profiles <> v_model_cabins THEN
        RAISE EXCEPTION 'CABIN_PROFILE_UNAPPROVED' USING ERRCODE = '23514';
    END IF;
    IF p_target_capacity > v_sum_max_occ THEN
        RAISE EXCEPTION 'CAPACITY_EXCEEDS_STANDARD_MODEL' USING ERRCODE = '23514';
    END IF;

    -- Dependency guards inside atomic DB transaction
    IF EXISTS (SELECT 1 FROM casms_core.cruise WHERE ship_id = p_ship_id AND status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS')) THEN
        RAISE EXCEPTION 'COMMITTED_OR_DRAFT_CRUISE_BLOCKER' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.fleet_maintenance_block WHERE ship_id = p_ship_id AND status = 'SCHEDULED' AND ends_at > now()) THEN
        RAISE EXCEPTION 'ACTIVE_MAINTENANCE_BLOCKER' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.pos_placement WHERE ship_id = p_ship_id AND released_at IS NULL) THEN
        RAISE EXCEPTION 'ACTIVE_POS_PLACEMENT_BLOCKER' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.offering_placement WHERE ship_id = p_ship_id AND ship_area_id IS NOT NULL AND status = 'ACTIVE') THEN
        RAISE EXCEPTION 'ACTIVE_OFFERING_PLACEMENT_BLOCKER' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (
        SELECT 1 FROM casms_core.offline_session os
        JOIN casms_core.cruise c ON c.id = os.cruise_id
        WHERE c.ship_id = p_ship_id AND os.status = 'ACTIVE'
    ) OR EXISTS (
        SELECT 1 FROM casms_core.cruise_sync_state css
        JOIN casms_core.cruise c ON c.id = css.cruise_id
        WHERE c.ship_id = p_ship_id AND css.sync_status <> 'CLOSED'
    ) THEN
        RAISE EXCEPTION 'OFFLINE_SYNC_OR_SESSION_BLOCKER' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (
        SELECT 1 FROM casms_core.supplier_settlement ss
        JOIN casms_core.cruise c ON c.id = ss.cruise_id
        WHERE c.ship_id = p_ship_id AND ss.status NOT IN ('FINALIZED', 'PAID')
    ) THEN
        RAISE EXCEPTION 'OPEN_SETTLEMENT_BLOCKER' USING ERRCODE = '23514';
    END IF;

    PERFORM set_config('casms.authorized_ship_model_cutover', 'true', true);

    -- 1. Transition old binding -> HISTORICAL and insert new CURRENT binding
    UPDATE casms_core.ship_model_binding
    SET binding_state = 'HISTORICAL', effective_to = now(), updated_by = p_actor_id, revision = revision + 1
    WHERE ship_id = p_ship_id AND model_version_id = v_ship.model_version_id AND binding_state = 'CURRENT';

    INSERT INTO casms_core.ship_model_binding(
        ship_id, model_version_id, binding_state, effective_from, effective_to, cutover_reason, created_by, updated_by)
    VALUES (p_ship_id, p_target_mv_id, 'CURRENT', now(), NULL, p_reason, p_actor_id, p_actor_id);

    -- 2. Retire old generation cabins & areas (NEVER delete historical rows)
    UPDATE casms_core.ship_cabin
    SET status = 'INACTIVE', updated_by = p_actor_id
    WHERE ship_id = p_ship_id AND model_version_id = v_ship.model_version_id AND status <> 'INACTIVE';
    GET DIAGNOSTICS v_retired_cabins = ROW_COUNT;

    UPDATE casms_core.ship_area
    SET status = 'INACTIVE', updated_by = p_actor_id
    WHERE ship_id = p_ship_id AND model_version_id = v_ship.model_version_id AND status <> 'INACTIVE';
    GET DIAGNOSTICS v_retired_areas = ROW_COUNT;

    -- 3. Update ship current pointer & operating capacity
    UPDATE casms_core.ship
    SET model_version_id = p_target_mv_id, operating_capacity = p_target_capacity, updated_by = p_actor_id
    WHERE id = p_ship_id AND revision = p_expected_revision
    RETURNING revision INTO v_new_rev;

    -- 4. Materialize new generation areas & standardized physical cabins atomically
    INSERT INTO casms_core.ship_area(ship_id, model_version_id, model_area_id, operating_capacity, updated_by)
    SELECT p_ship_id, a.model_version_id, a.id, CASE WHEN a.capacity IS NOT NULL THEN least(a.capacity, p_target_capacity) END, p_actor_id
    FROM casms_core.ship_model_area a
    WHERE a.model_version_id = p_target_mv_id;
    GET DIAGNOSTICS v_mat_areas = ROW_COUNT;

    INSERT INTO casms_core.ship_cabin(
        id, ship_id, model_version_id, deck_code, cabin_type_id, code, model_cabin_code, created_by, updated_by)
    SELECT gen_random_uuid(), p_ship_id, p_target_mv_id, p.deck_code, p.default_cabin_type_id,
           p.display_room_label, p.model_cabin_code, p_actor_id, p_actor_id
    FROM casms_core.ship_model_cabin_profile p
    WHERE p.model_version_id = p_target_mv_id AND p.approval_status = 'APPROVED'
    ORDER BY p.deck_code ASC, p.display_room_label ASC, p.model_cabin_code ASC;
    GET DIAGNOSTICS v_mat_cabins = ROW_COUNT;

    PERFORM set_config('casms.authorized_ship_model_cutover', 'false', true);

    RETURN QUERY SELECT v_ship.model_version_id, v_retired_cabins, v_retired_areas, v_mat_cabins, v_mat_areas, v_new_rev;
END;
$$;

-- 7b. Controlled SECURITY DEFINER governance functions for standard eligibility & catalog policy (FS-R12 & FS-R14)
CREATE OR REPLACE FUNCTION casms_core.set_model_version_standard_eligibility(
    p_version_id uuid,
    p_eligibility text,
    p_actor_id uuid
) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_model_code text;
    v_strict boolean := false;
    v_allowed text[];
BEGIN
    IF NOT casms_core.has_fleet_capability(p_actor_id, 'FLEET_MODEL_VERSION') THEN
        RAISE EXCEPTION 'UNAUTHORIZED_MODEL_ELIGIBILITY_ACTOR' USING ERRCODE = '42501';
    END IF;
    IF COALESCE(current_setting('casms.actor_id', true), '') <> p_actor_id::text THEN
        RAISE EXCEPTION 'ACTOR_CONTEXT_MISMATCH' USING ERRCODE = '42501';
    END IF;
    IF p_eligibility NOT IN ('STANDARD_APPROVED', 'STANDARD_DRAFT', 'LEGACY_RESTRICTED') THEN
        RAISE EXCEPTION 'INVALID_STANDARD_ELIGIBILITY' USING ERRCODE = '23514';
    END IF;

    SELECT m.code INTO v_model_code
    FROM casms_core.ship_model_version v
    JOIN casms_core.ship_model m ON m.id = v.model_id
    WHERE v.id = p_version_id
    FOR UPDATE OF v;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'MODEL_VERSION_NOT_FOUND' USING ERRCODE = '23514';
    END IF;

    SELECT p.strict_standard_provisioning, string_to_array(p.allowed_standard_model_codes, ',')
    INTO v_strict, v_allowed
    FROM casms_core.fleet_standard_catalog_policy p WHERE p.id = 1;

    IF p_eligibility = 'STANDARD_APPROVED' AND COALESCE(v_strict, false)
        AND NOT (v_model_code = ANY(v_allowed)) THEN
        RAISE EXCEPTION 'MODEL_NOT_IN_STANDARD_CATALOG' USING ERRCODE = '23514';
    END IF;

    UPDATE casms_core.ship_model_version
    SET standard_eligibility = p_eligibility
    WHERE id = p_version_id;
END;
$$;

CREATE OR REPLACE FUNCTION casms_core.set_fleet_standard_catalog_policy(
    p_strict boolean,
    p_allowed_codes text,
    p_actor_id uuid
) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.actor_has_role(p_actor_id, 'ADMIN') THEN
        RAISE EXCEPTION 'UNAUTHORIZED_CATALOG_POLICY_ACTOR' USING ERRCODE = '42501';
    END IF;
    IF COALESCE(current_setting('casms.actor_id', true), '') <> p_actor_id::text THEN
        RAISE EXCEPTION 'ACTOR_CONTEXT_MISMATCH' USING ERRCODE = '42501';
    END IF;
    IF p_allowed_codes IS NULL OR btrim(p_allowed_codes) = '' THEN
        RAISE EXCEPTION 'ALLOWED_STANDARD_MODELS_REQUIRED' USING ERRCODE = '23514';
    END IF;

    UPDATE casms_core.fleet_standard_catalog_policy
    SET strict_standard_provisioning = COALESCE(p_strict, false),
        allowed_standard_model_codes = btrim(p_allowed_codes),
        updated_by = p_actor_id,
        updated_at = now()
    WHERE id = 1;
END;
$$;

-- 8. Least-privilege runtime grants & strict PUBLIC revocation on SECURITY DEFINER functions (FS-R02 & FS-R14)
REVOKE ALL ON FUNCTION casms_core.seed_initial_ship_model_binding() FROM PUBLIC;
REVOKE ALL ON FUNCTION casms_core.execute_authorized_ship_model_cutover(uuid, uuid, integer, bigint, uuid, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION casms_core.set_model_version_standard_eligibility(uuid, text, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION casms_core.set_fleet_standard_catalog_policy(boolean, text, uuid) FROM PUBLIC;

GRANT SELECT ON casms_core.fleet_standard_catalog_policy TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON casms_core.ship_model_cabin_profile TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON casms_core.ship_model_cabin_profile_allowed_type TO casms_be01a_runtime;
GRANT SELECT ON casms_core.ship_model_binding TO casms_be01a_runtime;
GRANT EXECUTE ON FUNCTION casms_core.execute_authorized_ship_model_cutover(uuid, uuid, integer, bigint, uuid, text) TO casms_be01a_runtime;
GRANT EXECUTE ON FUNCTION casms_core.set_model_version_standard_eligibility(uuid, text, uuid) TO casms_be01a_runtime;
GRANT EXECUTE ON FUNCTION casms_core.set_fleet_standard_catalog_policy(boolean, text, uuid) TO casms_be01a_runtime;
