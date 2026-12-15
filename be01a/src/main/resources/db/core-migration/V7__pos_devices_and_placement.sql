SET LOCAL search_path = casms_core, pg_catalog;

CREATE TABLE pos_device (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ship_id uuid NOT NULL REFERENCES ship(id),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    serial_number varchar(60) NOT NULL UNIQUE CHECK (serial_number ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    device_type varchar(60) NOT NULL CHECK (device_type ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    device_model varchar(200),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE','RETIRED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (id, ship_id)
);
CREATE INDEX pos_devices_by_ship ON pos_device(ship_id, id);

CREATE TABLE pos_placement (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    ship_area_id uuid NOT NULL,
    placed_at timestamptz NOT NULL,
    placed_by uuid NOT NULL REFERENCES app_user(id),
    released_at timestamptz,
    released_by uuid REFERENCES app_user(id),
    FOREIGN KEY (device_id, ship_id) REFERENCES pos_device(id, ship_id),
    FOREIGN KEY (ship_area_id, ship_id) REFERENCES ship_area(id, ship_id),
    CHECK ((released_at IS NULL) = (released_by IS NULL)),
    CHECK (released_at IS NULL OR released_at > placed_at)
);
CREATE UNIQUE INDEX one_current_pos_placement ON pos_placement(device_id) WHERE released_at IS NULL;
CREATE INDEX pos_placement_history ON pos_placement(device_id, placed_at);

CREATE TRIGGER serialize_pos_device BEFORE INSERT OR UPDATE OR DELETE ON pos_device
    FOR EACH STATEMENT EXECUTE FUNCTION serialize_identity_writes();
CREATE TRIGGER serialize_pos_placement BEFORE INSERT OR UPDATE OR DELETE ON pos_placement
    FOR EACH STATEMENT EXECUTE FUNCTION serialize_identity_writes();

CREATE FUNCTION guard_pos_device() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.manages_ship(NEW.updated_by, NEW.ship_id)
        OR NOT EXISTS (SELECT 1 FROM casms_core.ship WHERE id = NEW.ship_id AND status <> 'DECOMMISSIONED') THEN
        RAISE EXCEPTION 'POS device requires the assigned ship manager' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'ACTIVE' OR NEW.created_by <> NEW.updated_by THEN
            RAISE EXCEPTION 'POS device must register active with the same actor' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status = 'RETIRED' OR ROW(NEW.id, NEW.ship_id, NEW.code, NEW.serial_number,
            NEW.device_type, NEW.device_model, NEW.created_by, NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.ship_id, OLD.code, OLD.serial_number,
            OLD.device_type, OLD.device_model, OLD.created_by, OLD.created_at) THEN
        RAISE EXCEPTION 'POS identity or retired history is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER pos_device_guard BEFORE INSERT OR UPDATE ON pos_device
    FOR EACH ROW EXECUTE FUNCTION guard_pos_device();
CREATE TRIGGER pos_device_revision BEFORE UPDATE ON pos_device
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();

CREATE FUNCTION guard_pos_placement() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.released_at IS NOT NULL OR NOT casms_core.manages_ship(NEW.placed_by, NEW.ship_id)
            OR NOT EXISTS (SELECT 1 FROM casms_core.pos_device d
                JOIN casms_core.ship s ON s.id = d.ship_id
                JOIN casms_core.ship_area a ON a.ship_id = s.id AND a.model_version_id = s.model_version_id
                WHERE d.id = NEW.device_id AND d.ship_id = NEW.ship_id AND a.id = NEW.ship_area_id
                    AND d.status = 'ACTIVE' AND s.status = 'ACTIVE' AND a.status = 'ACTIVE') THEN
            RAISE EXCEPTION 'POS placement requires an active same-ship device and area' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF OLD.released_at IS NOT NULL OR NEW.released_at IS NULL
            OR (to_jsonb(NEW) - ARRAY['released_at','released_by']) IS DISTINCT FROM
                (to_jsonb(OLD) - ARRAY['released_at','released_by'])
            OR NOT casms_core.manages_ship(NEW.released_by, NEW.ship_id) THEN
            RAISE EXCEPTION 'POS placement history is immutable' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM casms_core.pos_placement p WHERE p.device_id = NEW.device_id AND p.id <> NEW.id
        AND tstzrange(p.placed_at, p.released_at, '[)') && tstzrange(NEW.placed_at, NEW.released_at, '[)')) THEN
        RAISE EXCEPTION 'POS placement intervals cannot overlap' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER pos_placement_guard BEFORE INSERT OR UPDATE ON pos_placement
    FOR EACH ROW EXECUTE FUNCTION guard_pos_placement();

CREATE FUNCTION check_device_active_placement() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE target uuid;
BEGIN
    IF TG_TABLE_NAME = 'pos_device' THEN target := NEW.id; ELSE target := NEW.device_id; END IF;
    IF EXISTS (SELECT 1 FROM casms_core.pos_device d JOIN casms_core.pos_placement p ON p.device_id = d.id
        WHERE d.id = target AND d.status <> 'ACTIVE' AND p.released_at IS NULL) THEN
        RAISE EXCEPTION 'Inactive device cannot retain a current placement' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER device_placement_status AFTER INSERT OR UPDATE ON pos_device
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_device_active_placement();
CREATE CONSTRAINT TRIGGER placement_device_status AFTER INSERT OR UPDATE ON pos_placement
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_device_active_placement();

CREATE FUNCTION guard_ship_decommission_pos() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'DECOMMISSIONED' AND EXISTS (
        SELECT 1 FROM casms_core.pos_device WHERE ship_id = NEW.id AND status <> 'RETIRED') THEN
        RAISE EXCEPTION 'Retire ship POS devices before decommissioning' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ship_decommission_pos_guard BEFORE UPDATE ON ship
    FOR EACH ROW EXECUTE FUNCTION guard_ship_decommission_pos();

CREATE FUNCTION guard_area_deactivation_pos() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'INACTIVE' AND EXISTS (
        SELECT 1 FROM casms_core.pos_placement WHERE ship_area_id = NEW.id AND released_at IS NULL) THEN
        RAISE EXCEPTION 'Release current POS placement before disabling an area' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER area_deactivation_pos_guard BEFORE UPDATE ON ship_area
    FOR EACH ROW EXECUTE FUNCTION guard_area_deactivation_pos();

GRANT SELECT, INSERT, UPDATE ON pos_device, pos_placement TO casms_be01a_runtime;

