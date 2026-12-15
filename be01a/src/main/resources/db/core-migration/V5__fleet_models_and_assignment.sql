SET LOCAL search_path = casms_core, pg_catalog;

CREATE TABLE fleet_capability (
    user_id uuid NOT NULL REFERENCES app_user(id),
    capability varchar(32) NOT NULL CHECK (capability IN ('FLEET_MODEL_PROVISION','FLEET_MODEL_VERSION',
        'SHIP_PROVISION','SHIP_MANAGER_ASSIGN','SHIP_MANAGER_REASSIGN','SHIP_DECOMMISSION')),
    granted_at timestamptz NOT NULL DEFAULT now(),
    granted_by uuid REFERENCES app_user(id),
    PRIMARY KEY (user_id, capability)
);

CREATE FUNCTION has_fleet_capability(actor uuid, action text) RETURNS boolean
LANGUAGE sql STABLE SET search_path = pg_catalog, casms_core AS $$
    SELECT casms_core.actor_has_role(actor, 'OPERATIONS_MANAGER') AND EXISTS (
        SELECT 1 FROM casms_core.fleet_capability WHERE user_id = actor AND capability = action)
$$;

CREATE TABLE ship_model (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ship_model_version (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_id uuid NOT NULL REFERENCES ship_model(id),
    version integer NOT NULL CHECK (version > 0),
    status varchar(16) NOT NULL DEFAULT 'IMPORTING' CHECK (status IN ('IMPORTING','ACTIVE')),
    manifest_schema_version integer NOT NULL CHECK (manifest_schema_version = 1),
    manifest_sha256 varchar(64) NOT NULL CHECK (manifest_sha256 ~ '^[a-f0-9]{64}$'),
    manifest jsonb NOT NULL CHECK (jsonb_typeof(manifest) = 'object'),
    manufacturer varchar(200),
    length_m numeric(12,3) NOT NULL CHECK (length_m BETWEEN 0.001 AND 999999999.999),
    beam_m numeric(12,3) NOT NULL CHECK (beam_m BETWEEN 0.001 AND length_m),
    gross_tonnage numeric(12,3) CHECK (gross_tonnage BETWEEN 0.001 AND 999999999.999),
    capacity integer NOT NULL CHECK (capacity > 0),
    coordinate_system varchar(30) NOT NULL CHECK (coordinate_system = 'MODEL_LOCAL'),
    coordinate_unit varchar(30) NOT NULL CHECK (btrim(coordinate_unit) <> ''),
    model_units_per_meter numeric(16,6) NOT NULL CHECK (model_units_per_meter BETWEEN 0.000001 AND 9999999999.999999),
    asset_reference varchar(200),
    asset_sha256 varchar(64) CHECK (asset_sha256 ~ '^[a-f0-9]{64}$'),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (model_id, version),
    UNIQUE (model_id, manifest_sha256),
    CHECK ((asset_reference IS NULL) = (asset_sha256 IS NULL))
);

CREATE TABLE ship_model_deck (
    model_version_id uuid NOT NULL REFERENCES ship_model_version(id),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    ordinal integer NOT NULL CHECK (ordinal >= 0),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    PRIMARY KEY (model_version_id, code),
    UNIQUE (model_version_id, ordinal)
);

CREATE TABLE ship_model_area (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_version_id uuid NOT NULL REFERENCES ship_model_version(id),
    deck_code varchar(60) NOT NULL,
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    area_type varchar(24) NOT NULL CHECK (area_type IN ('SERVICE','ACTIVITY_SPACE','OTHER')),
    capacity integer CHECK (capacity > 0),
    geometry jsonb NOT NULL CHECK (jsonb_typeof(geometry) = 'object'
        AND jsonb_typeof(geometry -> 'worldMatrix') IS NOT DISTINCT FROM 'array'
        AND jsonb_array_length(geometry -> 'worldMatrix') = 16),
    parent_area_id uuid,
    UNIQUE (id, model_version_id),
    UNIQUE (id, model_version_id, deck_code),
    UNIQUE (model_version_id, code),
    FOREIGN KEY (model_version_id, deck_code) REFERENCES ship_model_deck(model_version_id, code),
    FOREIGN KEY (parent_area_id, model_version_id, deck_code)
        REFERENCES ship_model_area(id, model_version_id, deck_code) DEFERRABLE INITIALLY DEFERRED,
    CHECK (parent_area_id IS DISTINCT FROM id)
);

CREATE TABLE ship (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    model_version_id uuid NOT NULL REFERENCES ship_model_version(id),
    registration_number varchar(60) NOT NULL CHECK (registration_number ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    registration_country varchar(2) NOT NULL CHECK (registration_country ~ '^[A-Z]{2}$'),
    operating_capacity integer NOT NULL CHECK (operating_capacity > 0),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE','MAINTENANCE','DECOMMISSIONED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    decommission_reason varchar(1000),
    UNIQUE (id, model_version_id),
    UNIQUE (registration_country, registration_number),
    CHECK ((status = 'DECOMMISSIONED') = (decommission_reason IS NOT NULL))
);

CREATE TABLE ship_manager_assignment (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ship_id uuid NOT NULL REFERENCES ship(id),
    manager_user_id uuid NOT NULL REFERENCES app_user(id),
    assigned_by uuid NOT NULL REFERENCES app_user(id),
    assigned_at timestamptz NOT NULL DEFAULT now(),
    effective_from timestamptz NOT NULL,
    effective_to timestamptz,
    assignment_status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (assignment_status IN ('ACTIVE','CLOSED')),
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    ended_by uuid REFERENCES app_user(id),
    CHECK ((effective_to IS NULL) = (assignment_status = 'ACTIVE')),
    CHECK ((effective_to IS NULL) = (ended_by IS NULL)),
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);
CREATE UNIQUE INDEX ship_active_manager ON ship_manager_assignment(ship_id) WHERE assignment_status = 'ACTIVE';
CREATE INDEX ship_manager_scope ON ship_manager_assignment(manager_user_id, ship_id) WHERE assignment_status = 'ACTIVE';
CREATE INDEX ship_manager_history ON ship_manager_assignment(ship_id, effective_from);

CREATE TABLE ship_area (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ship_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    model_area_id uuid NOT NULL,
    operating_capacity integer CHECK (operating_capacity > 0),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (ship_id, model_version_id) REFERENCES ship(id, model_version_id),
    FOREIGN KEY (model_area_id, model_version_id) REFERENCES ship_model_area(id, model_version_id),
    UNIQUE (ship_id, model_area_id),
    UNIQUE (id, ship_id)
);

DO $$
DECLARE relation_name text;
BEGIN
    FOREACH relation_name IN ARRAY ARRAY['fleet_capability','ship_model','ship_model_version','ship_model_deck',
        'ship_model_area','ship','ship_manager_assignment','ship_area'] LOOP
        EXECUTE format('CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR UPDATE OR DELETE ON casms_core.%I
            FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes()', relation_name);
    END LOOP;
END;
$$;

CREATE FUNCTION guard_model_provision() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.has_fleet_capability(NEW.created_by, 'FLEET_MODEL_PROVISION') THEN
        RAISE EXCEPTION 'Fleet model provisioning capability required' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER model_provision BEFORE INSERT ON ship_model
    FOR EACH ROW EXECUTE FUNCTION guard_model_provision();

CREATE FUNCTION guard_model_version() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER model_version_guard BEFORE INSERT OR UPDATE ON ship_model_version
    FOR EACH ROW EXECUTE FUNCTION guard_model_version();

CREATE FUNCTION check_model_complete() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'ACTIVE' AND NOT EXISTS (
        SELECT 1 FROM casms_core.ship_model_version WHERE model_id = NEW.id AND status = 'ACTIVE') THEN
        RAISE EXCEPTION 'Active model requires an imported version' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER check_model_complete_at_commit AFTER INSERT OR UPDATE ON ship_model
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_model_complete();

CREATE FUNCTION guard_model_structure() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE model_capacity integer;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Model structures are immutable' USING ERRCODE = '23514';
    END IF;
    SELECT capacity INTO model_capacity FROM casms_core.ship_model_version
        WHERE id = NEW.model_version_id AND status = 'IMPORTING';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Model structure can only be added during import' USING ERRCODE = '23514';
    END IF;
    IF TG_TABLE_NAME = 'ship_model_area' THEN
        IF NEW.capacity > model_capacity THEN
            RAISE EXCEPTION 'Area capacity exceeds model capacity' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER model_deck_guard BEFORE INSERT OR UPDATE OR DELETE ON ship_model_deck
    FOR EACH ROW EXECUTE FUNCTION guard_model_structure();
CREATE TRIGGER model_area_guard BEFORE INSERT OR UPDATE OR DELETE ON ship_model_area
    FOR EACH ROW EXECUTE FUNCTION guard_model_structure();

CREATE FUNCTION manages_ship(actor uuid, requested_ship uuid) RETURNS boolean
LANGUAGE sql STABLE SET search_path = pg_catalog, casms_core AS $$
    SELECT casms_core.actor_has_role(actor, 'SHIP_MANAGER') AND EXISTS (
        SELECT 1 FROM casms_core.ship_manager_assignment
        WHERE ship_id = requested_ship AND manager_user_id = actor AND assignment_status = 'ACTIVE')
$$;

CREATE FUNCTION guard_ship() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE model_capacity integer;
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'ACTIVE' OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_PROVISION')
            OR NOT casms_core.has_fleet_capability(NEW.created_by, 'SHIP_MANAGER_ASSIGN')
            OR NEW.updated_by <> NEW.created_by THEN
            RAISE EXCEPTION 'Initial ship provisioning requires two explicit capabilities' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF OLD.status = 'DECOMMISSIONED' OR ROW(NEW.id, NEW.code, NEW.model_version_id, NEW.registration_number,
               NEW.registration_country, NEW.created_at, NEW.created_by)
            IS DISTINCT FROM ROW(OLD.id, OLD.code, OLD.model_version_id, OLD.registration_number,
               OLD.registration_country, OLD.created_at, OLD.created_by) THEN
            RAISE EXCEPTION 'Ship identity and model binding are immutable' USING ERRCODE = '23514';
        END IF;
        IF NEW.status = 'DECOMMISSIONED' THEN
            IF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_DECOMMISSION')
                OR nullif(btrim(NEW.decommission_reason), '') IS NULL
                OR ROW(NEW.name, NEW.operating_capacity) IS DISTINCT FROM ROW(OLD.name, OLD.operating_capacity) THEN
                RAISE EXCEPTION 'Ship decommissioning capability and reason required' USING ERRCODE = '23514';
            END IF;
        ELSIF NOT casms_core.manages_ship(NEW.updated_by, NEW.id) THEN
            IF NOT casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_MANAGER_REASSIGN')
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
            WHERE a.ship_id = NEW.id AND a.operating_capacity > NEW.operating_capacity) THEN
        RAISE EXCEPTION 'Ship operating capacity or model is invalid' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ship_guard BEFORE INSERT OR UPDATE ON ship FOR EACH ROW EXECUTE FUNCTION guard_ship();
CREATE TRIGGER ship_revision BEFORE UPDATE ON ship FOR EACH ROW EXECUTE FUNCTION catalog_revision();

CREATE FUNCTION guard_manager_assignment() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE ship_status text;
DECLARE action text;
BEGIN
    SELECT status INTO ship_status FROM casms_core.ship WHERE id = NEW.ship_id;
    IF TG_OP = 'INSERT' THEN
        action := CASE WHEN EXISTS (SELECT 1 FROM casms_core.ship_manager_assignment WHERE ship_id = NEW.ship_id)
            THEN 'SHIP_MANAGER_REASSIGN' ELSE 'SHIP_MANAGER_ASSIGN' END;
        IF ship_status IS NULL OR ship_status = 'DECOMMISSIONED' OR NEW.assignment_status <> 'ACTIVE'
            OR NEW.effective_from > clock_timestamp()
            OR NOT casms_core.has_fleet_capability(NEW.assigned_by, action)
            OR NOT casms_core.actor_has_role(NEW.manager_user_id, 'SHIP_MANAGER') THEN
            RAISE EXCEPTION 'Invalid ship manager assignment' USING ERRCODE = '23514';
        END IF;
    ELSE
        action := CASE WHEN ship_status = 'DECOMMISSIONED' THEN 'SHIP_DECOMMISSION' ELSE 'SHIP_MANAGER_REASSIGN' END;
        IF OLD.assignment_status <> 'ACTIVE' OR NEW.assignment_status <> 'CLOSED'
            OR (to_jsonb(NEW) - ARRAY['assignment_status','effective_to','ended_by'])
                IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['assignment_status','effective_to','ended_by'])
            OR NOT casms_core.has_fleet_capability(NEW.ended_by, action) THEN
            RAISE EXCEPTION 'Ship manager assignment history cannot be rewritten' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.ship_manager_assignment a WHERE a.ship_id = NEW.ship_id AND a.id <> NEW.id
        AND tstzrange(a.effective_from, a.effective_to, '[)')
            && tstzrange(NEW.effective_from, NEW.effective_to, '[)')) THEN
        RAISE EXCEPTION 'Ship manager effective intervals cannot overlap' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER manager_assignment_guard BEFORE INSERT OR UPDATE ON ship_manager_assignment
    FOR EACH ROW EXECUTE FUNCTION guard_manager_assignment();

CREATE FUNCTION check_ship_manager_at_commit() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE target uuid;
DECLARE ship_status text;
DECLARE has_assignment boolean;
BEGIN
    IF TG_TABLE_NAME = 'ship' THEN target := NEW.id; ELSE target := NEW.ship_id; END IF;
    SELECT status INTO ship_status FROM casms_core.ship WHERE id = target;
    SELECT EXISTS (SELECT 1 FROM casms_core.ship_manager_assignment
        WHERE ship_id = target AND assignment_status = 'ACTIVE') INTO has_assignment;
    IF (ship_status IS NOT NULL AND ship_status <> 'DECOMMISSIONED') IS DISTINCT FROM has_assignment THEN
        RAISE EXCEPTION 'Operational ship requires one current manager' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER ship_manager_required AFTER INSERT OR UPDATE ON ship
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_ship_manager_at_commit();
CREATE CONSTRAINT TRIGGER assignment_manager_required AFTER INSERT OR UPDATE ON ship_manager_assignment
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_ship_manager_at_commit();

CREATE FUNCTION guard_ship_area() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE configurable boolean;
BEGIN
    IF TG_OP = 'INSERT' THEN
        configurable := casms_core.has_fleet_capability(NEW.updated_by, 'SHIP_PROVISION');
    ELSE
        configurable := casms_core.manages_ship(NEW.updated_by, NEW.ship_id);
        IF ROW(NEW.id, NEW.ship_id, NEW.model_area_id, NEW.model_version_id)
            IS DISTINCT FROM ROW(OLD.id, OLD.ship_id, OLD.model_area_id, OLD.model_version_id) THEN
            RAISE EXCEPTION 'ACTIVITY_AREA_MODEL_MISMATCH' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NOT configurable OR NOT EXISTS (
        SELECT 1 FROM casms_core.ship s JOIN casms_core.ship_model_area a ON a.model_version_id = s.model_version_id
        WHERE s.id = NEW.ship_id AND s.model_version_id = NEW.model_version_id
            AND a.id = NEW.model_area_id AND s.status <> 'DECOMMISSIONED'
            AND (NEW.operating_capacity IS NULL OR (NEW.operating_capacity <= s.operating_capacity
                AND (a.capacity IS NULL OR NEW.operating_capacity <= a.capacity)))) THEN
        RAISE EXCEPTION 'Invalid ship area model, capacity or scope' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ship_area_guard BEFORE INSERT OR UPDATE ON ship_area FOR EACH ROW EXECUTE FUNCTION guard_ship_area();
CREATE TRIGGER ship_area_revision BEFORE UPDATE ON ship_area FOR EACH ROW EXECUTE FUNCTION catalog_revision();

GRANT SELECT ON fleet_capability TO casms_be01a_runtime;
GRANT SELECT, INSERT ON ship_model, ship_model_deck, ship_model_area TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON ship_model_version, ship, ship_area, ship_manager_assignment TO casms_be01a_runtime;

