SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V26: CLEAN-03 — Fleet, 3D Model Cabin Binding, Ship Cabin Lifecycle,
-- Time-Based Maintenance Blocks, Dynamic Capacity & Committed-Dependency Guards
-- Additive over V1-V25; zero checksum drift on applied migrations.
-- ============================================================================

-- 1. Model lifecycle audit columns & retirement guard (ADMIN only)
ALTER TABLE ship_model
    ADD COLUMN updated_by uuid REFERENCES app_user(id),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now();

UPDATE ship_model SET updated_by = created_by WHERE updated_by IS NULL;

CREATE OR REPLACE FUNCTION casms_core.guard_model_update() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF ROW(NEW.id, NEW.code, NEW.name, NEW.created_by, NEW.created_at)
       IS DISTINCT FROM ROW(OLD.id, OLD.code, OLD.name, OLD.created_by, OLD.created_at) THEN
        RAISE EXCEPTION 'Ship model identity is immutable' USING ERRCODE = '23514';
    END IF;
    IF OLD.status = 'RETIRED' THEN
        RAISE EXCEPTION 'Retired ship model cannot be modified or reactivated' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'RETIRED' THEN
        IF NEW.updated_by IS NULL OR NOT casms_core.has_fleet_capability(NEW.updated_by, 'FLEET_MODEL_VERSION') THEN
            RAISE EXCEPTION 'Model retirement requires ADMIN authority' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (
            SELECT 1 FROM casms_core.ship s
            JOIN casms_core.ship_model_version v ON v.id = s.model_version_id
            WHERE v.model_id = OLD.id AND s.status <> 'DECOMMISSIONED'
        ) THEN
            RAISE EXCEPTION 'Cannot retire ship model referenced by non-decommissioned ships' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise c
            JOIN casms_core.ship_model_version v ON v.id = c.model_version_id
            WHERE v.model_id = OLD.id AND c.status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS')
        ) THEN
            RAISE EXCEPTION 'Cannot retire ship model referenced by active or draft cruises' USING ERRCODE = '23514';
        END IF;
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

CREATE TRIGGER model_update_guard BEFORE UPDATE ON ship_model
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_update();

GRANT UPDATE ON ship_model TO casms_be01a_runtime;

-- 2. 3D Model Cabin table (stable FK target for physical ship_cabin -> 3D scene node)
CREATE TABLE ship_model_cabin (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    model_version_id uuid NOT NULL REFERENCES ship_model_version(id),
    deck_code varchar(60) NOT NULL,
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    geometry jsonb NOT NULL CHECK (
        jsonb_typeof(geometry) = 'object'
        AND jsonb_typeof(geometry -> 'worldMatrix') IS NOT DISTINCT FROM 'array'
        AND jsonb_array_length(geometry -> 'worldMatrix') = 16
    ),
    UNIQUE (model_version_id, code),
    UNIQUE (model_version_id, deck_code, code),
    FOREIGN KEY (model_version_id, deck_code) REFERENCES ship_model_deck(model_version_id, code)
);
CREATE INDEX ship_model_cabin_by_version ON ship_model_cabin(model_version_id, deck_code);

-- Backfill ship_model_cabin from existing ship_model_version.manifest -> 'cabins' before attaching immutability trigger
INSERT INTO ship_model_cabin(model_version_id, deck_code, code, name, geometry)
SELECT v.id,
       upper(btrim(c ->> 'deckCode')),
       upper(btrim(c ->> 'code')),
       btrim(c ->> 'name'),
       c -> 'geometry'
FROM ship_model_version v
CROSS JOIN LATERAL jsonb_array_elements(COALESCE(v.manifest -> 'cabins', '[]'::jsonb)) AS c
WHERE jsonb_typeof(v.manifest -> 'cabins') = 'array'
ON CONFLICT (model_version_id, code) DO NOTHING;

CREATE TRIGGER serialize_fleet_model_cabin_writes BEFORE INSERT OR UPDATE OR DELETE ON ship_model_cabin
    FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();
CREATE TRIGGER model_cabin_guard BEFORE INSERT OR UPDATE OR DELETE ON ship_model_cabin
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_structure();

GRANT SELECT, INSERT ON ship_model_cabin TO casms_be01a_runtime;

-- 3. Bind physical ship_cabin to optional stable 3D model_cabin_code on the exact deck & model_version
ALTER TABLE ship_cabin
    ADD COLUMN model_cabin_code varchar(60);

ALTER TABLE ship_cabin
    ADD CONSTRAINT ship_cabin_model_cabin_fk
        FOREIGN KEY (model_version_id, deck_code, model_cabin_code)
        REFERENCES ship_model_cabin(model_version_id, deck_code, code);

CREATE UNIQUE INDEX ship_cabin_unique_model_cabin
    ON ship_cabin(ship_id, model_cabin_code)
    WHERE model_cabin_code IS NOT NULL;

-- 4. Fleet capability governance via SECURITY DEFINER functions (runtime role retains ZERO direct INSERT/DELETE on fleet_capability!)
CREATE OR REPLACE FUNCTION casms_core.grant_fleet_capability(p_actor uuid, p_target uuid, p_capability text) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.actor_has_role(p_actor, 'ADMIN') THEN
        RAISE EXCEPTION 'Only ADMIN can grant fleet capabilities' USING ERRCODE = '23514';
    END IF;
    IF p_actor = p_target THEN
        RAISE EXCEPTION 'Actor cannot grant fleet capabilities to self' USING ERRCODE = '23514';
    END IF;
    IF NOT casms_core.actor_has_role(p_target, 'OPERATIONS_MANAGER') THEN
        RAISE EXCEPTION 'Fleet governance capabilities can only be granted to active OPERATIONS_MANAGER' USING ERRCODE = '23514';
    END IF;
    IF p_capability NOT IN ('SHIP_MANAGER_REASSIGN', 'SHIP_DECOMMISSION') THEN
        RAISE EXCEPTION 'Unsupported runtime fleet capability grant: %', p_capability USING ERRCODE = '23514';
    END IF;
    INSERT INTO casms_core.fleet_capability(user_id, capability, granted_by)
    VALUES (p_target, p_capability, p_actor)
    ON CONFLICT (user_id, capability) DO NOTHING;
END;
$$;

CREATE OR REPLACE FUNCTION casms_core.revoke_fleet_capability(p_actor uuid, p_target uuid, p_capability text) RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.actor_has_role(p_actor, 'ADMIN') THEN
        RAISE EXCEPTION 'Only ADMIN can revoke fleet capabilities' USING ERRCODE = '23514';
    END IF;
    DELETE FROM casms_core.fleet_capability
    WHERE user_id = p_target AND capability = p_capability;
END;
$$;

REVOKE ALL ON FUNCTION casms_core.grant_fleet_capability(uuid, uuid, text) FROM PUBLIC;
REVOKE ALL ON FUNCTION casms_core.revoke_fleet_capability(uuid, uuid, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION casms_core.grant_fleet_capability(uuid, uuid, text) TO casms_be01a_runtime;
GRANT EXECUTE ON FUNCTION casms_core.revoke_fleet_capability(uuid, uuid, text) TO casms_be01a_runtime;

-- 5. Physical ship_cabin RBAC & committed-booking/cruise dependency guard
CREATE TRIGGER serialize_ship_cabin_writes BEFORE INSERT OR UPDATE OR DELETE ON ship_cabin
    FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();

CREATE OR REPLACE FUNCTION casms_core.guard_ship_cabin() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NOT casms_core.manages_ship(NEW.updated_by, NEW.ship_id) THEN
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

CREATE TRIGGER ship_cabin_guard BEFORE INSERT OR UPDATE ON ship_cabin
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_cabin();

-- 6. Time-based maintenance / availability block table [starts_at, ends_at)
CREATE TABLE fleet_maintenance_block (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ship_id uuid NOT NULL REFERENCES ship(id),
    scope_type varchar(16) NOT NULL CHECK (scope_type IN ('SHIP','CABIN','AREA')),
    ship_cabin_id uuid,
    ship_area_id uuid,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    reason varchar(1000) NOT NULL CHECK (btrim(reason) <> ''),
    status varchar(16) NOT NULL DEFAULT 'SCHEDULED' CHECK (status IN ('SCHEDULED','CANCELLED')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    cancelled_by uuid REFERENCES app_user(id),
    cancelled_at timestamptz,
    FOREIGN KEY (ship_cabin_id, ship_id) REFERENCES ship_cabin(id, ship_id),
    FOREIGN KEY (ship_area_id, ship_id) REFERENCES ship_area(id, ship_id),
    CHECK (ends_at > starts_at),
    CHECK (
        (scope_type = 'SHIP'  AND ship_cabin_id IS NULL     AND ship_area_id IS NULL) OR
        (scope_type = 'CABIN' AND ship_cabin_id IS NOT NULL AND ship_area_id IS NULL) OR
        (scope_type = 'AREA'  AND ship_cabin_id IS NULL     AND ship_area_id IS NOT NULL)
    ),
    CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL))
);
CREATE INDEX fleet_maintenance_by_ship ON fleet_maintenance_block(ship_id, status, starts_at, ends_at);
CREATE INDEX fleet_maintenance_by_cabin ON fleet_maintenance_block(ship_cabin_id, status, starts_at, ends_at)
    WHERE ship_cabin_id IS NOT NULL;
CREATE INDEX fleet_maintenance_by_area ON fleet_maintenance_block(ship_area_id, status, starts_at, ends_at)
    WHERE ship_area_id IS NOT NULL;

CREATE TRIGGER serialize_fleet_maintenance_writes BEFORE INSERT OR UPDATE OR DELETE ON fleet_maintenance_block
    FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();
CREATE TRIGGER fleet_maintenance_revision BEFORE UPDATE ON fleet_maintenance_block
    FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();

CREATE OR REPLACE FUNCTION casms_core.guard_fleet_maintenance_block() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    -- Consistent lock ordering with V12 cruise schedule lock
    PERFORM pg_advisory_xact_lock(hashtextextended('casms-cruise-ship-schedule:' || NEW.ship_id::text, 0));

    IF NOT casms_core.manages_ship(NEW.updated_by, NEW.ship_id) THEN
        RAISE EXCEPTION 'Maintenance block requires the assigned SHIP_MANAGER' USING ERRCODE = '23514';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM casms_core.ship WHERE id = NEW.ship_id AND status <> 'DECOMMISSIONED') THEN
        RAISE EXCEPTION 'Cannot schedule maintenance on a decommissioned ship' USING ERRCODE = '23514';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'SCHEDULED' OR NEW.created_by <> NEW.updated_by THEN
            RAISE EXCEPTION 'Maintenance block must start SCHEDULED by the same actor' USING ERRCODE = '23514';
        END IF;
    ELSE
        IF ROW(NEW.id, NEW.ship_id, NEW.scope_type, NEW.ship_cabin_id, NEW.ship_area_id,
               NEW.starts_at, NEW.ends_at, NEW.reason, NEW.created_by, NEW.created_at)
           IS DISTINCT FROM ROW(OLD.id, OLD.ship_id, OLD.scope_type, OLD.ship_cabin_id, OLD.ship_area_id,
               OLD.starts_at, OLD.ends_at, OLD.reason, OLD.created_by, OLD.created_at) THEN
            RAISE EXCEPTION 'Maintenance block schedule and identity are immutable' USING ERRCODE = '23514';
        END IF;
        IF OLD.status = 'CANCELLED' THEN
            RAISE EXCEPTION 'Cancelled maintenance block cannot be reactivated' USING ERRCODE = '23514';
        END IF;
        IF NEW.status = 'CANCELLED' AND NEW.cancelled_by IS DISTINCT FROM NEW.updated_by THEN
            RAISE EXCEPTION 'Cancellation actor mismatch' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.scope_type = 'SHIP' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise c
            WHERE c.ship_id = NEW.ship_id
              AND c.status IN ('PENDING_APPROVAL','APPROVED','IN_PROGRESS')
              AND tstzrange(c.departure_at, c.return_at, '[)') && tstzrange(NEW.starts_at, NEW.ends_at, '[)')
        ) THEN
            RAISE EXCEPTION 'MAINTENANCE_OVERLAPS_COMMITTED_CRUISE' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.scope_type = 'CABIN' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise_cabin cc
            JOIN casms_core.cruise c ON c.id = cc.cruise_id
            WHERE cc.ship_cabin_id = NEW.ship_cabin_id
              AND c.status IN ('APPROVED','IN_PROGRESS')
              AND tstzrange(c.departure_at, c.return_at, '[)') && tstzrange(NEW.starts_at, NEW.ends_at, '[)')
        ) THEN
            RAISE EXCEPTION 'CABIN_MAINTENANCE_OVERLAPS_COMMITTED_CRUISE' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.scope_type = 'AREA' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.offering_window ow
            JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
            JOIN casms_core.offering_placement op ON op.id = co.placement_id
            JOIN casms_core.cruise c ON c.id = ow.cruise_id
            WHERE op.ship_area_id = NEW.ship_area_id
              AND c.status IN ('APPROVED','IN_PROGRESS')
              AND tstzrange(ow.starts_at, ow.ends_at, '[)') && tstzrange(NEW.starts_at, NEW.ends_at, '[)')
        ) THEN
            RAISE EXCEPTION 'AREA_MAINTENANCE_OVERLAPS_COMMITTED_CRUISE' USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER fleet_maintenance_block_guard BEFORE INSERT OR UPDATE ON fleet_maintenance_block
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_fleet_maintenance_block();

GRANT SELECT, INSERT, UPDATE ON fleet_maintenance_block TO casms_be01a_runtime;

-- 7. Strengthen ship decommission & operating capacity reduction against committed cruises & maintenance
CREATE OR REPLACE FUNCTION casms_core.guard_ship_committed_dependencies() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'DECOMMISSIONED' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise
            WHERE ship_id = NEW.id AND status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS')
        ) THEN
            RAISE EXCEPTION 'Cannot decommission ship with draft, pending, approved, or in-progress cruises' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (
            SELECT 1 FROM casms_core.fleet_maintenance_block
            WHERE ship_id = NEW.id AND status = 'SCHEDULED'
        ) THEN
            RAISE EXCEPTION 'Cancel scheduled maintenance blocks before decommissioning ship' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.operating_capacity < OLD.operating_capacity THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('casms-cruise-ship-schedule:' || NEW.id::text, 0));
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise
            WHERE ship_id = NEW.id
              AND status IN ('APPROVED','IN_PROGRESS')
              AND max_passengers > NEW.operating_capacity
        ) THEN
            RAISE EXCEPTION 'SHIP_CAPACITY_BELOW_COMMITTED_CRUISE' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER ship_committed_dependencies_guard BEFORE UPDATE ON ship
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_committed_dependencies();

-- 8. Strengthen area inactivation & capacity reduction against committed cruise offering windows
CREATE OR REPLACE FUNCTION casms_core.guard_area_committed_dependencies() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'INACTIVE' AND OLD.status = 'ACTIVE' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.offering_window ow
            JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
            JOIN casms_core.offering_placement op ON op.id = co.placement_id
            JOIN casms_core.cruise c ON c.id = ow.cruise_id
            WHERE op.ship_area_id = NEW.id
              AND c.status IN ('APPROVED','IN_PROGRESS')
        ) THEN
            RAISE EXCEPTION 'AREA_IN_USE_BY_COMMITTED_CRUISE' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.operating_capacity IS NOT NULL
       AND (OLD.operating_capacity IS NULL OR NEW.operating_capacity < OLD.operating_capacity) THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.offering_window ow
            JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
            JOIN casms_core.offering_placement op ON op.id = co.placement_id
            JOIN casms_core.cruise c ON c.id = ow.cruise_id
            WHERE op.ship_area_id = NEW.id
              AND c.status IN ('APPROVED','IN_PROGRESS')
              AND ow.capacity > NEW.operating_capacity
        ) THEN
            RAISE EXCEPTION 'AREA_CAPACITY_BELOW_COMMITTED_WINDOW' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER area_committed_dependencies_guard BEFORE UPDATE ON ship_area
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_area_committed_dependencies();

-- 9. Update guard_cruise_schedule_and_freeze to also block overlapping SHIP maintenance blocks
--    under the exact same ship schedule advisory lock (closes concurrent maintenance vs approval race)
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_schedule_and_freeze() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED')
           AND NEW.status IN ('DRAFT', 'PENDING_APPROVAL') THEN
            RAISE EXCEPTION 'Cannot downgrade committed or cancelled cruise status' USING ERRCODE = '23514';
        END IF;
        IF OLD.status = 'CANCELLED' AND NEW.status <> 'CANCELLED' THEN
            RAISE EXCEPTION 'Cancelled cruise status is terminal' USING ERRCODE = '23514';
        END IF;
        IF OLD.status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED') THEN
            IF ROW(NEW.ship_id, NEW.model_version_id, NEW.departure_at, NEW.return_at,
                   NEW.max_passengers, NEW.scope_country, NEW.template_id,
                   NEW.submitted_by, NEW.approved_by, NEW.approved_at)
               IS DISTINCT FROM
               ROW(OLD.ship_id, OLD.model_version_id, OLD.departure_at, OLD.return_at,
                   OLD.max_passengers, OLD.scope_country, OLD.template_id,
                   OLD.submitted_by, OLD.approved_by, OLD.approved_at) THEN
                RAISE EXCEPTION 'Approved cruise commercial and schedule fields are frozen' USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;

    IF NEW.status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS') THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('casms-cruise-ship-schedule:' || NEW.ship_id::text, 0));
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise c
            WHERE c.ship_id = NEW.ship_id AND c.id <> NEW.id
              AND c.status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
              AND tstzrange(c.departure_at, c.return_at, '[)') && tstzrange(NEW.departure_at, NEW.return_at, '[)')
        ) THEN
            RAISE EXCEPTION 'Overlapping committed cruise schedule on the same ship' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (
            SELECT 1 FROM casms_core.fleet_maintenance_block m
            WHERE m.ship_id = NEW.ship_id
              AND m.scope_type = 'SHIP'
              AND m.status = 'SCHEDULED'
              AND tstzrange(m.starts_at, m.ends_at, '[)') && tstzrange(NEW.departure_at, NEW.return_at, '[)')
        ) THEN
            RAISE EXCEPTION 'Committed cruise overlaps scheduled ship maintenance' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
