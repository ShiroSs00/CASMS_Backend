SET LOCAL search_path = casms_core, pg_catalog;

CREATE TABLE port (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    country_code varchar(2) NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE destination (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    port_id uuid NOT NULL REFERENCES port(id),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    details varchar(2000),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (port_id, code)
);

CREATE TABLE offering_placement (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    offering_id uuid NOT NULL REFERENCES offering(id),
    ship_id uuid REFERENCES ship(id),
    ship_area_id uuid,
    destination_id uuid REFERENCES destination(id),
    operating_conditions varchar(2000),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (ship_area_id, ship_id) REFERENCES ship_area(id, ship_id),
    CHECK ((ship_id IS NOT NULL AND ship_area_id IS NOT NULL AND destination_id IS NULL)
        OR (ship_id IS NULL AND ship_area_id IS NULL AND destination_id IS NOT NULL))
);
CREATE UNIQUE INDEX one_shore_location_per_offering ON offering_placement(offering_id) WHERE destination_id IS NOT NULL;
CREATE UNIQUE INDEX one_onboard_placement_per_area ON offering_placement(ship_id, offering_id, ship_area_id)
    WHERE ship_id IS NOT NULL;

DO $$
DECLARE relation_name text;
BEGIN
    FOREACH relation_name IN ARRAY ARRAY['port','destination','offering_placement'] LOOP
        EXECUTE format('CREATE TRIGGER serialize_location_writes BEFORE INSERT OR UPDATE OR DELETE ON casms_core.%I
            FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes()', relation_name);
    END LOOP;
END;
$$;

CREATE FUNCTION guard_geography_writer() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.actor_has_role(NEW.created_by, 'OPERATIONS_MANAGER') THEN
        RAISE EXCEPTION 'Only OPS can provision canonical geography' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER port_writer_guard BEFORE INSERT ON port FOR EACH ROW EXECUTE FUNCTION guard_geography_writer();
CREATE TRIGGER destination_writer_guard BEFORE INSERT ON destination FOR EACH ROW EXECUTE FUNCTION guard_geography_writer();

CREATE FUNCTION guard_offering_placement() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE offer casms_core.offering%ROWTYPE;
BEGIN
    SELECT * INTO offer FROM casms_core.offering WHERE id = NEW.offering_id;
    IF NOT FOUND OR offer.status = 'RETIRED' THEN
        RAISE EXCEPTION 'Unavailable placement offering' USING ERRCODE = '23514';
    END IF;
    IF (TG_OP = 'INSERT' AND NEW.updated_by <> NEW.created_by) OR (TG_OP = 'UPDATE' AND (
        OLD.destination_id IS NULL OR ROW(OLD.id, OLD.offering_id, OLD.ship_id, OLD.ship_area_id, OLD.created_by, OLD.created_at)
            IS DISTINCT FROM ROW(NEW.id, NEW.offering_id, NEW.ship_id, NEW.ship_area_id, NEW.created_by, NEW.created_at))) THEN
        RAISE EXCEPTION 'Published placement identity cannot change' USING ERRCODE = '23514';
    END IF;
    IF NEW.destination_id IS NOT NULL THEN
        IF offer.location_type <> 'ONSHORE' OR offer.kind <> 'ACTIVITY' OR offer.source_type <> 'SUPPLIER'
            OR offer.status <> 'DRAFT' OR NOT casms_core.active_supplier_actor(NEW.updated_by, offer.supplier_id)
            OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_capability
                WHERE supplier_id = offer.supplier_id AND capability = 'SHORE_ACTIVITY') THEN
            RAISE EXCEPTION 'Shore placement requires an owned draft activity' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF offer.location_type <> 'ONBOARD' OR NOT casms_core.actor_has_role(NEW.created_by, 'ACTIVITY_SERVICE_MANAGER')
            OR NOT EXISTS (
                SELECT 1 FROM casms_core.ship_area a JOIN casms_core.ship s ON s.id = a.ship_id
                JOIN casms_core.ship_model_area ma ON ma.id = a.model_area_id AND ma.model_version_id = s.model_version_id
                WHERE a.id = NEW.ship_area_id AND a.ship_id = NEW.ship_id AND a.status = 'ACTIVE' AND s.status = 'ACTIVE'
                    AND ma.area_type = CASE WHEN offer.kind = 'ACTIVITY' THEN 'ACTIVITY_SPACE' ELSE 'SERVICE' END
                    AND (offer.capacity IS NULL OR offer.capacity <= s.operating_capacity
                      AND (a.operating_capacity IS NULL OR offer.capacity <= a.operating_capacity)
                      AND (ma.capacity IS NULL OR offer.capacity <= ma.capacity))) THEN
            RAISE EXCEPTION 'ACTIVITY_AREA_MODEL_MISMATCH' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER offering_placement_guard BEFORE INSERT OR UPDATE ON offering_placement
    FOR EACH ROW EXECUTE FUNCTION guard_offering_placement();

-- Narrowly replace the BE02 temporary ban on active shore offerings.
DO $$
DECLARE temporary_guard text;
BEGIN
    SELECT conname INTO STRICT temporary_guard FROM pg_catalog.pg_constraint
        WHERE conrelid = 'casms_core.offering'::regclass AND contype = 'c'
            AND pg_get_constraintdef(oid) LIKE '%ONSHORE%ACTIVITY%ACTIVE%';
    EXECUTE format('ALTER TABLE casms_core.offering DROP CONSTRAINT %I', temporary_guard);
END;
$$;
ALTER TABLE offering ADD CONSTRAINT shore_offering_requires_activity
    CHECK (location_type <> 'ONSHORE' OR kind = 'ACTIVITY');

CREATE FUNCTION guard_shore_activation() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.location_type = 'ONSHORE' AND NEW.status = 'ACTIVE' AND NOT EXISTS (
        SELECT 1 FROM casms_core.offering_placement
        WHERE offering_id = NEW.id AND destination_id IS NOT NULL) THEN
        RAISE EXCEPTION 'Shore activation requires a validated destination' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER shore_activation_guard BEFORE INSERT OR UPDATE ON offering
    FOR EACH ROW EXECUTE FUNCTION guard_shore_activation();

GRANT SELECT, INSERT ON port, destination TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE ON offering_placement TO casms_be01a_runtime;

