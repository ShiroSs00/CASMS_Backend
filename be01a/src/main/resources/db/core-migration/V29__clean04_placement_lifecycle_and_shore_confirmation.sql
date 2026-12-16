-- ============================================================================
-- CLEAN-04: Offering Placement Lifecycle (status + revision) & Trip-Specific Shore Confirmation (D04)
-- Preserves V1-V28 byte-for-byte. Zero changes to existing migrations.
-- ============================================================================

SET search_path TO casms_core, public;

-- 1. CLEAN04-05: Offering Placement lifecycle (ACTIVE/RETIRED + revision + safe delete grant)
ALTER TABLE casms_core.offering_placement
    ADD COLUMN status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'RETIRED')),
    ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);

DROP INDEX IF EXISTS casms_core.one_onboard_placement_per_area;
CREATE UNIQUE INDEX one_onboard_placement_per_area
    ON casms_core.offering_placement(ship_id, offering_id, ship_area_id)
    WHERE ship_id IS NOT NULL AND status = 'ACTIVE';

CREATE TRIGGER offering_placement_revision
    BEFORE UPDATE ON casms_core.offering_placement
    FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();

-- Update guard_offering_placement to permit ASM lifecycle updates (operating_conditions, status ACTIVE->RETIRED)
-- while keeping placement identity (id, offering_id, ship_id, ship_area_id, destination_id, created_by, created_at) strictly immutable!
CREATE OR REPLACE FUNCTION casms_core.guard_offering_placement() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE offer casms_core.offering%ROWTYPE;
BEGIN
    SELECT * INTO offer FROM casms_core.offering WHERE id = NEW.offering_id;
    IF NOT FOUND OR (TG_OP = 'INSERT' AND offer.status = 'RETIRED') THEN
        RAISE EXCEPTION 'Unavailable placement offering' USING ERRCODE = '23514';
    END IF;
    IF (TG_OP = 'INSERT' AND NEW.updated_by <> NEW.created_by) OR (TG_OP = 'UPDATE' AND (
        ROW(OLD.id, OLD.offering_id, OLD.ship_id, OLD.ship_area_id, OLD.created_by, OLD.created_at)
            IS DISTINCT FROM ROW(NEW.id, NEW.offering_id, NEW.ship_id, NEW.ship_area_id, NEW.created_by, NEW.created_at)
        OR (OLD.destination_id IS NULL AND NEW.destination_id IS NOT NULL)
        OR (OLD.destination_id IS NOT NULL AND NEW.destination_id IS NULL)
        OR (OLD.status = 'RETIRED' AND NEW.status <> 'RETIRED'))) THEN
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
        IF offer.location_type <> 'ONBOARD' OR NOT casms_core.actor_has_role(NEW.updated_by, 'ACTIVITY_SERVICE_MANAGER') THEN
            RAISE EXCEPTION 'ACTIVITY_AREA_MODEL_MISMATCH' USING ERRCODE = '23514';
        END IF;
        IF NEW.status = 'ACTIVE' AND NOT EXISTS (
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

GRANT DELETE ON casms_core.offering_placement TO casms_be01a_runtime;

-- 2. CLEAN04-06 (D04): Trip-specific shore supplier confirmation (scoped to cruise + stop + offering + interval)
CREATE TABLE casms_core.shore_trip_confirmation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES casms_core.cruise(id),
    cruise_port_id uuid NOT NULL,
    offering_id uuid NOT NULL REFERENCES casms_core.offering(id),
    supplier_id uuid NOT NULL REFERENCES casms_core.supplier(id),
    confirmed_starts_at timestamptz NOT NULL,
    confirmed_ends_at timestamptz NOT NULL CHECK (confirmed_ends_at > confirmed_starts_at),
    confirmed_capacity integer NOT NULL CHECK (confirmed_capacity > 0),
    status varchar(16) NOT NULL DEFAULT 'CONFIRMED' CHECK (status IN ('CONFIRMED', 'REVOKED')),
    source_reference varchar(500),
    confirmed_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    confirmed_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (cruise_port_id, cruise_id) REFERENCES casms_core.cruise_port(id, cruise_id),
    UNIQUE (cruise_id, cruise_port_id, offering_id, confirmed_starts_at, confirmed_ends_at)
);

CREATE INDEX shore_trip_confirmation_by_cruise ON casms_core.shore_trip_confirmation(cruise_id, offering_id);

GRANT SELECT, INSERT, UPDATE ON casms_core.shore_trip_confirmation TO casms_be01a_runtime;
