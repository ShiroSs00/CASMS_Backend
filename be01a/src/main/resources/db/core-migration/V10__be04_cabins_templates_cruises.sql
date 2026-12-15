SET LOCAL search_path = casms_core, pg_catalog;

-- BE04-A: Multi-cabin-type catalog, physical cabins, regulations, templates, cruises, port calls,
-- cabin pricing by type (per room per voyage), and cruise cabin inventory snapshot.

CREATE TABLE cabin_type (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    min_occupancy integer NOT NULL CHECK (min_occupancy >= 1),
    max_occupancy integer NOT NULL CHECK (max_occupancy >= min_occupancy),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ship_cabin (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ship_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    deck_code varchar(60) NOT NULL,
    cabin_type_id uuid NOT NULL REFERENCES cabin_type(id),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE','MAINTENANCE')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (ship_id, model_version_id) REFERENCES ship(id, model_version_id),
    FOREIGN KEY (model_version_id, deck_code) REFERENCES ship_model_deck(model_version_id, code),
    UNIQUE (ship_id, code),
    UNIQUE (id, ship_id)
);
CREATE INDEX ship_cabin_by_ship ON ship_cabin(ship_id, cabin_type_id);

CREATE TABLE regulation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    scope_kind varchar(16) NOT NULL CHECK (scope_kind IN ('COMMON','SPECIFIC')),
    title varchar(200) NOT NULL CHECK (btrim(title) <> ''),
    body text NOT NULL CHECK (btrim(body) <> ''),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (code, version)
);

CREATE TABLE cruise_template (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    duration_days integer NOT NULL CHECK (duration_days >= 1 AND duration_days <= 30),
    itinerary_snapshot jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(itinerary_snapshot) = 'array'),
    standard_regulation_ids jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(standard_regulation_ids) = 'array'),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE cruise (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code varchar(60) NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    title varchar(200) NOT NULL CHECK (btrim(title) <> ''),
    ship_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    template_id uuid REFERENCES cruise_template(id),
    template_snapshot jsonb,
    departure_at timestamptz NOT NULL,
    return_at timestamptz NOT NULL,
    sale_open_at timestamptz NOT NULL,
    sale_close_at timestamptz NOT NULL,
    scope_country varchar(2) NOT NULL CHECK (scope_country ~ '^[A-Z]{2}$'),
    max_passengers integer NOT NULL CHECK (max_passengers > 0),
    status varchar(24) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS','COMPLETED','CANCELLED')),
    sale_control varchar(16) NOT NULL DEFAULT 'NOT_OPEN'
        CHECK (sale_control IN ('NOT_OPEN','OPEN','SUSPENDED','CLOSED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    submitted_by uuid REFERENCES app_user(id),
    submitted_at timestamptz,
    approved_by uuid REFERENCES app_user(id),
    approved_at timestamptz,
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (ship_id, model_version_id) REFERENCES ship(id, model_version_id),
    CHECK (return_at > departure_at),
    CHECK (sale_close_at > sale_open_at AND sale_close_at <= departure_at),
    CHECK (approved_by IS NULL OR submitted_by IS NULL OR approved_by <> submitted_by)
);
CREATE INDEX cruise_by_ship_schedule ON cruise(ship_id, departure_at, return_at);
CREATE INDEX cruise_by_status ON cruise(status, sale_control);

CREATE TABLE cruise_port (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    seq integer NOT NULL CHECK (seq >= 1),
    port_id uuid NOT NULL REFERENCES port(id),
    country_code varchar(2) NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    arrival_at timestamptz NOT NULL,
    departure_at timestamptz NOT NULL,
    ship_port_fee_vnd bigint NOT NULL CHECK (ship_port_fee_vnd >= 0),
    UNIQUE (cruise_id, seq),
    CHECK (departure_at >= arrival_at)
);
CREATE INDEX cruise_port_by_cruise ON cruise_port(cruise_id, seq);

CREATE TABLE cruise_regulation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    regulation_id uuid NOT NULL REFERENCES regulation(id),
    regulation_code varchar(60) NOT NULL,
    regulation_version integer NOT NULL CHECK (regulation_version >= 1),
    scope_kind varchar(16) NOT NULL CHECK (scope_kind IN ('COMMON','SPECIFIC')),
    title varchar(200) NOT NULL,
    body text NOT NULL,
    UNIQUE (cruise_id, regulation_id)
);

CREATE TABLE cruise_cabin_price (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cabin_type_id uuid NOT NULL REFERENCES cabin_type(id),
    room_price_vnd bigint NOT NULL CHECK (room_price_vnd > 0),
    frozen boolean NOT NULL DEFAULT false,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_id, cabin_type_id)
);
CREATE INDEX cruise_cabin_price_by_cruise ON cruise_cabin_price(cruise_id);

CREATE TABLE cruise_cabin (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    ship_cabin_id uuid NOT NULL REFERENCES ship_cabin(id),
    cabin_type_id uuid NOT NULL REFERENCES cabin_type(id),
    cabin_code varchar(60) NOT NULL,
    min_occupancy integer NOT NULL CHECK (min_occupancy >= 1),
    max_occupancy integer NOT NULL CHECK (max_occupancy >= min_occupancy),
    room_price_vnd bigint CHECK (room_price_vnd IS NULL OR room_price_vnd > 0),
    status varchar(16) NOT NULL DEFAULT 'PLANNED' CHECK (status IN ('PLANNED','FROZEN','RELEASED')),
    UNIQUE (cruise_id, ship_cabin_id),
    UNIQUE (id, cruise_id)
);
CREATE INDEX cruise_cabin_by_cruise_type ON cruise_cabin(cruise_id, cabin_type_id);

-- Guards for schedule overlap, post-approval immutability, cabin price freeze, and ship decommission
CREATE FUNCTION guard_cruise_schedule_and_freeze() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status IN ('APPROVED','IN_PROGRESS','COMPLETED') THEN
        IF ROW(NEW.ship_id, NEW.model_version_id, NEW.departure_at, NEW.return_at, NEW.max_passengers)
            IS DISTINCT FROM ROW(OLD.ship_id, OLD.model_version_id, OLD.departure_at, OLD.return_at, OLD.max_passengers) THEN
            RAISE EXCEPTION 'Approved cruise schedule and capacity are immutable' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS') THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise c
            WHERE c.ship_id = NEW.ship_id AND c.id <> NEW.id
              AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
              AND tstzrange(c.departure_at, c.return_at, '[)') && tstzrange(NEW.departure_at, NEW.return_at, '[)')
        ) THEN
            RAISE EXCEPTION 'Overlapping committed cruise schedule on the same ship' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_schedule_guard BEFORE INSERT OR UPDATE ON cruise
    FOR EACH ROW EXECUTE FUNCTION guard_cruise_schedule_and_freeze();

CREATE FUNCTION guard_cruise_cabin_price_freeze() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE cruise_status varchar(24);
BEGIN
    IF TG_OP = 'DELETE' THEN
        SELECT status INTO cruise_status FROM casms_core.cruise WHERE id = OLD.cruise_id;
        IF OLD.frozen OR cruise_status IN ('APPROVED','IN_PROGRESS','COMPLETED') THEN
            RAISE EXCEPTION 'Approved cruise cabin prices are immutable' USING ERRCODE = '23514';
        END IF;
        RETURN OLD;
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.frozen THEN
        RAISE EXCEPTION 'Frozen cruise cabin price cannot be modified' USING ERRCODE = '23514';
    END IF;
    SELECT status INTO cruise_status FROM casms_core.cruise WHERE id = NEW.cruise_id;
    IF cruise_status IN ('APPROVED','IN_PROGRESS','COMPLETED') AND NOT (TG_OP = 'UPDATE' AND NOT OLD.frozen AND NEW.frozen) THEN
        RAISE EXCEPTION 'Cannot change cabin price after cruise approval' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_cabin_price_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_cabin_price
    FOR EACH ROW EXECUTE FUNCTION guard_cruise_cabin_price_freeze();

CREATE FUNCTION guard_ship_decommission_cruise() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'DECOMMISSIONED' AND EXISTS (
        SELECT 1 FROM casms_core.cruise
        WHERE ship_id = NEW.id AND status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
    ) THEN
        RAISE EXCEPTION 'Cannot decommission ship with active or approved cruises' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ship_decommission_cruise_guard BEFORE UPDATE ON ship
    FOR EACH ROW EXECUTE FUNCTION guard_ship_decommission_cruise();

CREATE TRIGGER cabin_type_revision BEFORE UPDATE ON cabin_type
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();
CREATE TRIGGER ship_cabin_revision BEFORE UPDATE ON ship_cabin
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();
CREATE TRIGGER cruise_template_revision BEFORE UPDATE ON cruise_template
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();
CREATE TRIGGER cruise_revision BEFORE UPDATE ON cruise
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();
CREATE TRIGGER cruise_cabin_price_revision BEFORE UPDATE ON cruise_cabin_price
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();

GRANT SELECT, INSERT, UPDATE, DELETE
    ON cabin_type, ship_cabin, regulation, cruise_template, cruise, cruise_port,
       cruise_regulation, cruise_cabin_price, cruise_cabin
    TO casms_be01a_runtime;
