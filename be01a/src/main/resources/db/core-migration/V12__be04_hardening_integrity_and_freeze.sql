SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V12: BE04 Hardening — Composite Relationship Integrity, Post-Approval Freeze,
-- Concurrent Schedule Serialization, and Shared Offering Voyage Capacity
-- ============================================================================

-- 1. Supporting unique superkeys for composite FKs (H04-01)
ALTER TABLE ship_cabin
    ADD CONSTRAINT ship_cabin_ship_type_ref UNIQUE (id, ship_id, cabin_type_id);

ALTER TABLE cruise
    ADD CONSTRAINT cruise_ship_ref UNIQUE (id, ship_id);

ALTER TABLE cruise_port
    ADD CONSTRAINT cruise_port_cruise_ref UNIQUE (id, cruise_id);

ALTER TABLE cruise_offering
    ADD COLUMN offering_capacity_limit integer CHECK (offering_capacity_limit IS NULL OR offering_capacity_limit > 0),
    ADD CONSTRAINT cruise_offering_cruise_ref UNIQUE (id, cruise_id);

ALTER TABLE service_package
    ADD CONSTRAINT service_package_cruise_ref UNIQUE (id, cruise_id);

ALTER TABLE supplier_team
    ADD CONSTRAINT supplier_team_full_ref UNIQUE (id, supplier_id, contract_id, team_type);

ALTER TABLE contract_offering
    ADD CONSTRAINT contract_offering_full_ref UNIQUE (id, contract_id, supplier_id, offering_id);

-- 2. H04-01 #1, #2, #3: cruise_cabin MUST belong to cruise's ship & match ship_cabin's cabin_type_id
ALTER TABLE cruise_cabin ADD COLUMN ship_id uuid;
UPDATE cruise_cabin cc SET ship_id = c.ship_id FROM cruise c WHERE c.id = cc.cruise_id;
ALTER TABLE cruise_cabin
    ALTER COLUMN ship_id SET NOT NULL,
    ADD CONSTRAINT cruise_cabin_cruise_ship_fk
        FOREIGN KEY (cruise_id, ship_id) REFERENCES cruise(id, ship_id),
    ADD CONSTRAINT cruise_cabin_ship_cabin_type_fk
        FOREIGN KEY (ship_cabin_id, ship_id, cabin_type_id) REFERENCES ship_cabin(id, ship_id, cabin_type_id);

-- 3. H04-01 #4: service_package_offering MUST belong to same cruise as service_package & cruise_offering
ALTER TABLE service_package_offering ADD COLUMN cruise_id uuid;
UPDATE service_package_offering spo SET cruise_id = sp.cruise_id FROM service_package sp WHERE sp.id = spo.package_id;
ALTER TABLE service_package_offering
    ALTER COLUMN cruise_id SET NOT NULL,
    ADD CONSTRAINT spo_package_cruise_fk
        FOREIGN KEY (package_id, cruise_id) REFERENCES service_package(id, cruise_id),
    ADD CONSTRAINT spo_offering_cruise_fk
        FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES cruise_offering(id, cruise_id);

-- 4. H04-01 #5 & #6: offering_window MUST belong to same cruise as cruise_offering & cruise_port
ALTER TABLE offering_window
    ADD CONSTRAINT offering_window_offering_cruise_fk
        FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES cruise_offering(id, cruise_id),
    ADD CONSTRAINT offering_window_port_cruise_fk
        FOREIGN KEY (cruise_port_id, cruise_id) REFERENCES cruise_port(id, cruise_id);

-- 5. H04-01 #7: commercial cruise_offering MUST match supplier, contract, offering, rate & menu
ALTER TABLE cruise_offering
    ADD CONSTRAINT cruise_offering_rate_full_fk
        FOREIGN KEY (rate_id, contract_id, supplier_id, offering_id)
        REFERENCES contract_offering(id, contract_id, supplier_id, offering_id),
    ADD CONSTRAINT cruise_offering_menu_supplier_fk
        FOREIGN KEY (menu_id, supplier_id)
        REFERENCES supplier_menu(id, supplier_id);

CREATE FUNCTION guard_cruise_offering_integrity() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_ship_id uuid;
BEGIN
    SELECT ship_id INTO v_ship_id FROM cruise WHERE id = NEW.cruise_id;
    IF NEW.placement_id IS NOT NULL THEN
        IF NOT EXISTS (
            SELECT 1 FROM offering_placement op
            WHERE op.id = NEW.placement_id
              AND op.offering_id = NEW.offering_id
              AND (op.ship_id IS NULL OR op.ship_id = v_ship_id)
        ) THEN
            RAISE EXCEPTION 'Offering placement does not match cruise ship and offering' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.menu_id IS NOT NULL THEN
        IF NOT EXISTS (
            SELECT 1 FROM supplier_menu m
            WHERE m.id = NEW.menu_id
              AND m.offering_id = NEW.offering_id
              AND m.supplier_id = NEW.supplier_id
        ) THEN
            RAISE EXCEPTION 'Supplier menu does not match offering and supplier' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF NEW.source_kind = 'COMMERCIAL' THEN
        IF NOT EXISTS (
            SELECT 1 FROM contract_offering co
            WHERE co.id = NEW.rate_id
              AND co.status IN ('APPROVED', 'RETIRED')
        ) THEN
            RAISE EXCEPTION 'Commercial cruise offering requires an approved contract rate' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER cruise_offering_integrity_guard
    BEFORE INSERT OR UPDATE ON cruise_offering
    FOR EACH ROW EXECUTE FUNCTION guard_cruise_offering_integrity();

-- 6. H04-01 #8: cruise_team MUST match supplier, contract, approved team version & team_role
ALTER TABLE cruise_team
    ADD CONSTRAINT cruise_team_supplier_full_fk
        FOREIGN KEY (supplier_team_id, supplier_id, contract_id, team_role)
        REFERENCES supplier_team(id, supplier_id, contract_id, team_type);

-- 7. H04-01 #9: ship_inspection MUST belong to the cruise's exact ship
ALTER TABLE ship_inspection
    ADD CONSTRAINT ship_inspection_cruise_ship_fk
        FOREIGN KEY (cruise_id, ship_id) REFERENCES cruise(id, ship_id);

-- 8. H04-02 & H04-03: Harden cruise trigger — prevent status downgrade / freeze bypass
--    AND serialize concurrent ship schedule overlap checks via transaction-scoped advisory lock!
CREATE OR REPLACE FUNCTION guard_cruise_schedule_and_freeze() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        -- Prevent bypassing freeze by downgrading status or resetting approval metadata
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

    -- Serialize concurrent schedule commitments on the same ship (H04-03)
    IF NEW.status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS') THEN
        PERFORM pg_advisory_xact_lock(hashtextextended('casms-cruise-ship-schedule:' || NEW.ship_id::text, 0));
        IF EXISTS (
            SELECT 1 FROM cruise c
            WHERE c.ship_id = NEW.ship_id
              AND c.id <> NEW.id
              AND c.status IN ('PENDING_APPROVAL', 'APPROVED', 'IN_PROGRESS')
              AND c.departure_at < NEW.return_at
              AND c.return_at > NEW.departure_at
        ) THEN
            RAISE EXCEPTION 'Ship schedule overlaps another committed cruise' USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

-- 9. H04-02: Unified post-approval freeze guard across ALL 10 child commercial/planning tables
CREATE FUNCTION guard_approved_cruise_child_freeze() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_cruise_id uuid;
    v_status varchar(24);
BEGIN
    v_cruise_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.cruise_id ELSE NEW.cruise_id END;
    SELECT status INTO v_status FROM cruise WHERE id = v_cruise_id;

    IF v_status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED') THEN
        -- Allow operational actual_vnd updates on cruise_cost without touching approved estimated fields
        IF TG_TABLE_NAME = 'cruise_cost' AND TG_OP = 'UPDATE' THEN
            IF ROW(NEW.cruise_id, NEW.cost_group, NEW.cost_type, NEW.description, NEW.estimated_vnd, NEW.derived_source)
               IS NOT DISTINCT FROM
               ROW(OLD.cruise_id, OLD.cost_group, OLD.cost_type, OLD.description, OLD.estimated_vnd, OLD.derived_source) THEN
                RETURN NEW;
            END IF;
        END IF;
        -- Allow inventory status transitions on cruise_cabin while keeping snapshot fields immutable
        IF TG_TABLE_NAME = 'cruise_cabin' AND TG_OP = 'UPDATE' THEN
            IF ROW(NEW.cruise_id, NEW.ship_id, NEW.ship_cabin_id, NEW.cabin_type_id, NEW.cabin_code,
                   NEW.min_occupancy, NEW.max_occupancy, NEW.room_price_vnd)
               IS NOT DISTINCT FROM
               ROW(OLD.cruise_id, OLD.ship_id, OLD.ship_cabin_id, OLD.cabin_type_id, OLD.cabin_code,
                   OLD.min_occupancy, OLD.max_occupancy, OLD.room_price_vnd) THEN
                RETURN NEW;
            END IF;
        END IF;
        RAISE EXCEPTION 'Approved cruise snapshot table % is frozen', TG_TABLE_NAME USING ERRCODE = '23514';
    END IF;

    -- Prevent unfreezing a row once frozen=true (even if someone tries raw SQL)
    IF TG_OP = 'UPDATE' AND TG_TABLE_NAME IN ('cruise_cabin_price', 'cruise_team', 'cruise_offering', 'service_package') THEN
        IF OLD.frozen AND NOT NEW.frozen THEN
            RAISE EXCEPTION 'Cannot reset frozen flag on %', TG_TABLE_NAME USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;

CREATE TRIGGER cruise_cabin_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_cabin
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER cruise_cabin_price_approved_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_cabin_price
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER cruise_team_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_team
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER cruise_offering_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_offering
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER offering_window_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON offering_window
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER service_package_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON service_package
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER service_package_offering_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON service_package_offering
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER cruise_port_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_port
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER cruise_regulation_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_regulation
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
CREATE TRIGGER cruise_cost_freeze_guard BEFORE INSERT OR UPDATE OR DELETE ON cruise_cost
    FOR EACH ROW EXECUTE FUNCTION guard_approved_cruise_child_freeze();
