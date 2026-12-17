-- ============================================================================
-- B40: CASMS Clean Core Consolidated Flyway Baseline (Equivalent to V1-V40)
-- Generated cleanly from disposable PostgreSQL 17 after applying V1-V40.
-- Contains complete casms_core schema, constraints, indexes, triggers,
-- functions, grants, default ACLs, and mandatory reference data (zero fixtures).
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

DO $$
BEGIN
    IF current_database() !~ '^casms_be01a_[a-z0-9_]{1,48}$' THEN
        RAISE EXCEPTION 'BE01A requires a dedicated casms_be01a_* PostgreSQL database (got: %)', current_database();
    END IF;
END $$;

--
-- PostgreSQL database dump
--



SET statement_timeout = 0;
SET lock_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: casms_core; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA casms_core;


--
-- Name: active_supplier_actor(uuid, uuid); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.active_supplier_actor(actor uuid, tenant uuid) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
    SELECT EXISTS (
        SELECT 1 FROM casms_core.app_user u
        JOIN casms_core.supplier_account a ON a.user_id = u.id
        JOIN casms_core.supplier s ON s.id = a.supplier_id
        WHERE u.id = actor AND u.role = 'SUPPLIER' AND u.status = 'ACTIVE'
            AND a.supplier_id = tenant AND s.status = 'ACTIVE')
$$;


--
-- Name: actor_has_role(uuid, text); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.actor_has_role(actor uuid, required_role text) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
    SELECT EXISTS (SELECT 1 FROM casms_core.app_user
        WHERE id = actor AND status = 'ACTIVE' AND role = required_role)
$$;


--
-- Name: bump_account_version(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.bump_account_version() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF (NEW.role, NEW.status, NEW.password_hash) IS DISTINCT FROM
       (OLD.role, OLD.status, OLD.password_hash) THEN
        NEW.auth_version := OLD.auth_version + 1;
    ELSE
        NEW.auth_version := greatest(OLD.auth_version, NEW.auth_version);
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: bump_cruise_aggregate_revision(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.bump_cruise_aggregate_revision() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_cruise_id uuid;
    v_tx_key text;
BEGIN
    IF TG_OP = 'DELETE' THEN
        v_cruise_id := OLD.cruise_id;
    ELSE
        v_cruise_id := NEW.cruise_id;
    END IF;

    IF v_cruise_id IS NOT NULL THEN
        v_tx_key := 'casms.rev_bumped_' || replace(v_cruise_id::text, '-', '');
        IF coalesce(current_setting(v_tx_key, true), '') <> '1' THEN
            PERFORM set_config(v_tx_key, '1', true);
            -- cruise_revision BEFORE UPDATE trigger automatically increments revision := OLD.revision + 1
            UPDATE casms_core.cruise
               SET updated_at = now()
             WHERE id = v_cruise_id
               AND status = 'DRAFT';
        END IF;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: catalog_audit(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.catalog_audit() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    INSERT INTO casms_core.catalog_event(resource_type, resource_id, actor_id, old_status, new_status, revision)
        VALUES (TG_TABLE_NAME, NEW.id, NEW.updated_by, CASE WHEN TG_OP = 'UPDATE' THEN OLD.status END,
            NEW.status, NEW.revision);
    RETURN NULL;
END;
$$;


--
-- Name: catalog_business_date(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.catalog_business_date() RETURNS date
    LANGUAGE sql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
    SELECT (clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
$$;


--
-- Name: catalog_revision(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.catalog_revision() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    NEW.revision := OLD.revision + 1;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;


--
-- Name: check_device_active_placement(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.check_device_active_placement() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: check_model_complete(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.check_model_complete() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.status = 'ACTIVE' AND NOT EXISTS (
        SELECT 1 FROM casms_core.ship_model_version WHERE model_id = NEW.id AND status = 'ACTIVE') THEN
        RAISE EXCEPTION 'Active model requires an imported version' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: check_ship_manager_at_commit(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.check_ship_manager_at_commit() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: check_supplier_account_lifecycle(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.check_supplier_account_lifecycle() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM casms_core.app_user u
        LEFT JOIN casms_core.supplier_account a ON a.user_id = u.id
        LEFT JOIN casms_core.supplier s ON s.id = a.supplier_id
        WHERE (a.user_id IS NOT NULL AND u.role <> 'SUPPLIER')
           OR (u.role = 'SUPPLIER' AND u.status = 'ACTIVE'
               AND s.status IS DISTINCT FROM 'ACTIVE')
    ) THEN
        RAISE EXCEPTION 'Invalid supplier account lifecycle' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: check_team_supersession_at_commit(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.check_team_supersession_at_commit() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise_team ct
            JOIN casms_core.cruise c ON c.id = ct.cruise_id
            WHERE ct.supplier_team_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
        ) AND NOT EXISTS (
            SELECT 1 FROM casms_core.supplier_team succ
            WHERE succ.previous_team_id = OLD.id AND succ.status = 'APPROVED'
        ) THEN
            RAISE EXCEPTION 'Cannot retire crew package referenced by an APPROVED or IN_PROGRESS cruise without an APPROVED successor'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: fill_supplier_code(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.fill_supplier_code() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    -- Existing IAM SQL fixtures can insert the original minimal row shape.
    IF NEW.code IS NULL THEN
        NEW.code := upper(replace(NEW.id::text, '-', ''));
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: forbid_cruise_role_assignment_delete(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.forbid_cruise_role_assignment_delete() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    RAISE EXCEPTION 'Cruise role assignment history cannot be hard-deleted'
        USING ERRCODE = '23514';
END;
$$;


--
-- Name: grant_fleet_capability(uuid, uuid, text); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.grant_fleet_capability(p_actor uuid, p_target uuid, p_capability text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_app_user_lifecycle_safety(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_app_user_lifecycle_safety() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'User accounts cannot be hard-deleted'
            USING ERRCODE = '23514';
    END IF;

    -- Last active ADMIN protection
    IF OLD.role = 'ADMIN' AND OLD.status = 'ACTIVE'
       AND (NEW.role IS DISTINCT FROM 'ADMIN' OR NEW.status IS DISTINCT FROM 'ACTIVE') THEN
        IF NOT EXISTS (
            SELECT 1 FROM casms_core.app_user
            WHERE role = 'ADMIN' AND status = 'ACTIVE' AND id <> OLD.id
        ) THEN
            RAISE EXCEPTION 'Cannot disable or demote the last active ADMIN account'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- Operational dependency protection on disable or incompatible role change
    IF (NEW.status = 'DISABLED' AND OLD.status IS DISTINCT FROM 'DISABLED')
       OR (NEW.role IS DISTINCT FROM OLD.role) THEN
        IF (NEW.status = 'DISABLED' OR NEW.role IS DISTINCT FROM 'SHIP_MANAGER')
           AND EXISTS (
               SELECT 1 FROM casms_core.ship_manager_assignment
               WHERE manager_user_id = OLD.id AND assignment_status = 'ACTIVE'
           ) THEN
            RAISE EXCEPTION 'Active ship manager assignment blocks account lifecycle change'
                USING ERRCODE = '23514';
        END IF;

        IF EXISTS (
            SELECT 1
            FROM casms_core.cruise_manager cm
            JOIN casms_core.cruise c ON c.id = cm.cruise_id
            WHERE cm.manager_user_id = OLD.id
              AND cm.active = true
              AND c.status NOT IN ('COMPLETED', 'CANCELLED')
              AND (NEW.status = 'DISABLED' OR cm.assignment_type IS DISTINCT FROM NEW.role)
        ) THEN
            RAISE EXCEPTION 'Active cruise role assignment blocks account lifecycle change'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;


--
-- Name: guard_approved_cruise_child_freeze(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_approved_cruise_child_freeze() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_old_frozen boolean := false;
    v_new_frozen boolean := false;
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        SELECT (status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED')
                OR (status = 'CANCELLED' AND approved_at IS NOT NULL))
          INTO v_old_frozen
        FROM cruise WHERE id = OLD.cruise_id;
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        SELECT (status IN ('APPROVED', 'IN_PROGRESS', 'COMPLETED')
                OR (status = 'CANCELLED' AND approved_at IS NOT NULL))
          INTO v_new_frozen
        FROM cruise WHERE id = NEW.cruise_id;
    END IF;

    -- Block moving any child row away from or into a frozen cruise!
    IF TG_OP = 'UPDATE' AND OLD.cruise_id <> NEW.cruise_id AND (v_old_frozen OR v_new_frozen) THEN
        RAISE EXCEPTION 'Cannot reassign cruise_id on frozen cruise snapshot table %', TG_TABLE_NAME USING ERRCODE = '23514';
    END IF;

    IF v_old_frozen OR v_new_frozen THEN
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

    IF TG_OP = 'UPDATE' AND TG_TABLE_NAME IN ('cruise_cabin_price', 'cruise_team', 'cruise_offering', 'service_package') THEN
        IF OLD.frozen AND NOT NEW.frozen THEN
            RAISE EXCEPTION 'Cannot reset frozen flag on %', TG_TABLE_NAME USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;


--
-- Name: guard_area_committed_dependencies(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_area_committed_dependencies() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_area_deactivation_pos(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_area_deactivation_pos() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.status = 'INACTIVE' AND EXISTS (
        SELECT 1 FROM casms_core.pos_placement WHERE ship_area_id = NEW.id AND released_at IS NULL) THEN
        RAISE EXCEPTION 'Release current POS placement before disabling an area' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_be05_append_only(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_be05_append_only() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    RAISE EXCEPTION 'Table % is immutable/append-only', TG_TABLE_NAME USING ERRCODE = '23514';
END;
$$;


--
-- Name: guard_booking_room_snapshot_immutable(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_booking_room_snapshot_immutable() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'booking_room cannot be deleted' USING ERRCODE = '23514';
    END IF;
    IF ROW(NEW.booking_id, NEW.cruise_id, NEW.cruise_cabin_id, NEW.cabin_type_id,
           NEW.cabin_code_snapshot, NEW.cabin_type_name_snapshot,
           NEW.min_occupancy_snapshot, NEW.max_occupancy_snapshot, NEW.room_price_snapshot_vnd)
       IS DISTINCT FROM
       ROW(OLD.booking_id, OLD.cruise_id, OLD.cruise_cabin_id, OLD.cabin_type_id,
           OLD.cabin_code_snapshot, OLD.cabin_type_name_snapshot,
           OLD.min_occupancy_snapshot, OLD.max_occupancy_snapshot, OLD.room_price_snapshot_vnd) THEN
        RAISE EXCEPTION 'booking_room snapshot fields are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_capability(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_capability() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF EXISTS (SELECT 1 FROM casms_core.supplier s WHERE s.id = OLD.supplier_id AND s.status = 'ACTIVE')
            AND NOT EXISTS (SELECT 1 FROM casms_core.supplier_capability c
                WHERE c.supplier_id = OLD.supplier_id AND c.capability <> OLD.capability) THEN
            RAISE EXCEPTION 'Active supplier must retain a capability' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (SELECT 1 FROM casms_core.offering o
                WHERE o.supplier_id = OLD.supplier_id AND o.status <> 'RETIRED'
                    AND casms_core.offering_capability(o.kind, o.location_type) = OLD.capability
            UNION ALL SELECT 1 FROM casms_core.supplier_team t
                WHERE t.supplier_id = OLD.supplier_id AND t.status <> 'RETIRED' AND t.team_type = OLD.capability) THEN
            RAISE EXCEPTION 'Supplier capability is in use' USING ERRCODE = '23514';
        END IF;
        RETURN OLD;
    END IF;
    IF TG_OP = 'UPDATE' OR NOT EXISTS (
        SELECT 1 FROM casms_core.supplier s WHERE s.id = NEW.supplier_id
        AND ((s.kind = 'CREW' AND NEW.capability IN ('SHIP_CREW','HOUSEKEEPING_CREW'))
          OR (s.kind = 'SERVICE_ACTIVITY' AND NEW.capability IN ('ONBOARD_SERVICE','ONBOARD_ACTIVITY','SHORE_ACTIVITY')))) THEN
        RAISE EXCEPTION 'Incompatible supplier capability' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_committed_cruise_catalog_dependency(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_committed_cruise_catalog_dependency() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_TABLE_NAME = 'supplier_contract' THEN
        IF NEW.status = 'TERMINATED' AND OLD.status IS DISTINCT FROM 'TERMINATED' THEN
            IF EXISTS (
                SELECT 1 FROM casms_core.cruise_team ct
                JOIN casms_core.cruise c ON c.id = ct.cruise_id
                WHERE ct.contract_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) OR EXISTS (
                SELECT 1 FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.contract_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot terminate contract referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSIF TG_TABLE_NAME = 'contract_offering' THEN
        IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
            IF EXISTS (
                SELECT 1 FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.rate_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot retire commercial rate referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    ELSIF TG_TABLE_NAME = 'offering' THEN
        IF NEW.status = 'RETIRED' AND OLD.status IS DISTINCT FROM 'RETIRED' THEN
            IF EXISTS (
                SELECT 1 FROM casms_core.cruise_offering co
                JOIN casms_core.cruise c ON c.id = co.cruise_id
                WHERE co.offering_id = OLD.id AND c.status IN ('APPROVED', 'IN_PROGRESS')
            ) THEN
                RAISE EXCEPTION 'Cannot retire offering referenced by an APPROVED or IN_PROGRESS cruise'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_contract(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_contract() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' OR NEW.approved_by IS NOT NULL OR NEW.submitted_by IS NOT NULL
            OR NOT casms_core.actor_has_role(NEW.created_by, 'ACTIVITY_SERVICE_MANAGER') THEN
            RAISE EXCEPTION 'Contract starts as an ASM draft' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.id <> OLD.id OR NEW.supplier_id <> OLD.supplier_id OR NEW.code <> OLD.code
        OR NEW.created_by <> OLD.created_by OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Contract identity cannot change' USING ERRCODE = '23514';
    END IF;
    IF (OLD.submitted_at IS NOT NULL OR OLD.status <> 'DRAFT' OR EXISTS (
            SELECT 1 FROM casms_core.contract_offering r WHERE r.contract_id = OLD.id))
        AND ROW(NEW.valid_from, NEW.valid_to, NEW.signed_on, NEW.document_ref, NEW.terms)
            IS DISTINCT FROM ROW(OLD.valid_from, OLD.valid_to, OLD.signed_on, OLD.document_ref, OLD.terms) THEN
        RAISE EXCEPTION 'Submitted or referenced contract terms cannot change' USING ERRCODE = '23514';
    END IF;
    IF OLD.submitted_at IS NOT NULL AND ROW(NEW.submitted_by, NEW.submitted_at)
            IS DISTINCT FROM ROW(OLD.submitted_by, OLD.submitted_at) THEN
        RAISE EXCEPTION 'Submission audit cannot change' USING ERRCODE = '23514';
    END IF;
    IF OLD.submitted_at IS NULL AND NEW.submitted_at IS NOT NULL
        AND (NEW.status <> 'DRAFT' OR NOT casms_core.actor_has_role(NEW.submitted_by, 'ACTIVITY_SERVICE_MANAGER')
            OR NEW.signed_on IS NULL OR nullif(btrim(NEW.document_ref), '') IS NULL OR nullif(btrim(NEW.terms), '') IS NULL) THEN
        RAISE EXCEPTION 'Signed contract is required for submission' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'ACTIVE' AND OLD.status = 'DRAFT' THEN
        IF OLD.submitted_at IS NULL OR NOT casms_core.actor_has_role(NEW.approved_by, 'FINANCE_OFFICER')
            OR NEW.updated_by <> NEW.approved_by OR NEW.valid_to < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
            OR NOT EXISTS (SELECT 1 FROM casms_core.supplier s WHERE s.id = NEW.supplier_id AND s.status = 'ACTIVE') THEN
            RAISE EXCEPTION 'Invalid contract approval' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.status IS DISTINCT FROM OLD.status AND NOT (
        OLD.status = 'ACTIVE' AND NEW.status IN ('EXPIRED','TERMINATED')
        AND casms_core.actor_has_role(NEW.updated_by, 'FINANCE_OFFICER')
        AND (NEW.status <> 'EXPIRED' OR NEW.valid_to < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)) THEN
        RAISE EXCEPTION 'Invalid contract transition' USING ERRCODE = '23514';
    END IF;
    IF NOT (NEW.status = 'ACTIVE' AND OLD.status = 'DRAFT')
        AND ROW(NEW.approved_by, NEW.approved_at) IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_contract_calendar(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_contract_calendar() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF ((OLD.submitted_at IS NULL AND NEW.submitted_at IS NOT NULL)
            OR (OLD.status <> 'ACTIVE' AND NEW.status = 'ACTIVE'))
        AND NEW.valid_to < casms_core.catalog_business_date() THEN
        RAISE EXCEPTION 'Expired contract cannot be submitted or approved' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_cabin_price_freeze(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_cabin_price_freeze() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_cruise_cancel_paid_bookings(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_cancel_paid_bookings() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status <> 'CANCELLED' AND NEW.status = 'CANCELLED' THEN
        IF EXISTS (
            SELECT 1 FROM booking b
            WHERE b.cruise_id = NEW.id AND b.booking_status = 'CONFIRMED'
        ) THEN
            RAISE EXCEPTION 'Cannot cancel cruise directly while confirmed paid bookings exist' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_cost_history_append_only(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_cost_history_append_only() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    RAISE EXCEPTION 'Cruise cost verification history is append-only and immutable'
        USING ERRCODE = '23514';
END;
$$;


--
-- Name: guard_cruise_cost_verification(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_cost_verification() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.verification_status = 'VERIFIED' THEN
            RAISE EXCEPTION 'Verified actual cruise cost is immutable'
                USING ERRCODE = '23514';
        END IF;
        IF NEW.verification_status = 'VERIFIED' AND OLD.verification_status IS DISTINCT FROM 'VERIFIED' THEN
            IF NEW.verified_by IS NULL OR NOT casms_core.actor_has_role(NEW.verified_by, 'FINANCE_OFFICER') THEN
                RAISE EXCEPTION 'Only active FINANCE_OFFICER can verify actual cruise costs'
                    USING ERRCODE = '23514';
            END IF;
            IF NEW.submitted_by IS NOT NULL AND NEW.verified_by = NEW.submitted_by THEN
                RAISE EXCEPTION 'Submitter cannot self-verify actual cruise cost'
                    USING ERRCODE = '23514';
            END IF;
            IF NEW.actual_vnd IS NULL THEN
                RAISE EXCEPTION 'Cannot verify cruise cost without actual_vnd'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
        IF NEW.verification_status = 'RETURNED' AND OLD.verification_status IS DISTINCT FROM 'RETURNED' THEN
            IF NEW.verified_by IS NULL OR NOT casms_core.actor_has_role(NEW.verified_by, 'FINANCE_OFFICER') THEN
                RAISE EXCEPTION 'Only active FINANCE_OFFICER can return actual cruise costs'
                    USING ERRCODE = '23514';
            END IF;
            IF NEW.return_reason IS NULL OR btrim(NEW.return_reason) = '' THEN
                RAISE EXCEPTION 'Returning actual cruise cost requires non-blank return_reason'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_leg_route_endpoints(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_leg_route_endpoints() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_route route_leg_version%ROWTYPE;
BEGIN
    IF NEW.route_leg_version_id IS NOT NULL THEN
        SELECT * INTO v_route FROM route_leg_version WHERE id = NEW.route_leg_version_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Route leg version not found' USING ERRCODE = '23503';
        END IF;
        IF v_route.origin_port_id <> NEW.from_port_id OR v_route.destination_port_id <> NEW.to_port_id THEN
            RAISE EXCEPTION 'Cruise leg route_leg_version endpoints do not match stop ports' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_maker_checker(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_maker_checker() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT casms_core.actor_has_role(NEW.created_by, 'CRUISE_MANAGER') THEN
            RAISE EXCEPTION 'Cruise creation requires active CRUISE_MANAGER role'
                USING ERRCODE = '23514';
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.status = 'PENDING_APPROVAL' AND OLD.status IS DISTINCT FROM 'PENDING_APPROVAL' THEN
            IF NEW.submitted_by IS NULL
               OR NOT casms_core.actor_has_role(NEW.submitted_by, 'CRUISE_MANAGER') THEN
                RAISE EXCEPTION 'Cruise submission requires active CRUISE_MANAGER role'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
        IF NEW.status = 'APPROVED' AND OLD.status IS DISTINCT FROM 'APPROVED' THEN
            IF NEW.approved_by IS NULL
               OR NOT casms_core.actor_has_role(NEW.approved_by, 'OPERATIONS_MANAGER')
               OR (NEW.submitted_by IS NOT NULL AND NEW.approved_by = NEW.submitted_by) THEN
                RAISE EXCEPTION 'Cruise approval requires distinct active OPERATIONS_MANAGER role'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_offering_integrity(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_offering_integrity() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_cruise_role_assignment(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_role_assignment() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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
        ELSIF NEW.assignment_type = 'ACTIVITY_SERVICE_MANAGER' THEN
            IF NOT (
                casms_core.actor_has_role(NEW.assigned_by, 'CRUISE_MANAGER')
                AND EXISTS (
                    SELECT 1 FROM casms_core.cruise_manager owner
                    WHERE owner.cruise_id = NEW.cruise_id
                      AND owner.manager_user_id = NEW.assigned_by
                      AND owner.assignment_type = 'CRUISE_MANAGER'
                      AND owner.active = true
                )
            ) THEN
                RAISE EXCEPTION 'Only the assigned CRUISE_MANAGER can assign ACTIVITY_SERVICE_MANAGER'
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
            IF NOT (
                casms_core.actor_has_role(NEW.revoked_by, 'OPERATIONS_MANAGER')
                OR casms_core.actor_has_role(NEW.revoked_by, 'ADMIN')
                OR (OLD.assignment_type = 'ACTIVITY_SERVICE_MANAGER'
                    AND casms_core.actor_has_role(NEW.revoked_by, 'CRUISE_MANAGER')
                    AND EXISTS (
                        SELECT 1 FROM casms_core.cruise_manager owner
                        WHERE owner.cruise_id = OLD.cruise_id
                          AND owner.manager_user_id = NEW.revoked_by
                          AND owner.assignment_type = 'CRUISE_MANAGER'
                          AND owner.active = true
                    ))
            ) THEN
                RAISE EXCEPTION 'Unauthorized actor revoking cruise role assignment'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_schedule_and_freeze(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_schedule_and_freeze() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_cruise_template_immutability(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_template_immutability() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF (OLD.template_id IS NOT NULL AND OLD.template_id IS DISTINCT FROM NEW.template_id)
        OR (OLD.template_version_id IS NOT NULL AND OLD.template_version_id IS DISTINCT FROM NEW.template_version_id) THEN
        RAISE EXCEPTION 'Cruise template_id and template_version_id are immutable after binding'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_cruise_template_version_immutability(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_cruise_template_version_immutability() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF OLD.status = 'ACTIVE' AND (
        ROW(NEW.template_id, NEW.version, NEW.duration_days, NEW.duration_nights,
            NEW.stops_json, NEW.legs_json, NEW.standard_regulation_ids, NEW.source_reference)
        IS DISTINCT FROM
        ROW(OLD.template_id, OLD.version, OLD.duration_days, OLD.duration_nights,
            OLD.stops_json, OLD.legs_json, OLD.standard_regulation_ids, OLD.source_reference)
        OR NEW.status = 'DRAFT'
    ) THEN
        RAISE EXCEPTION 'Active cruise template version is immutable; create a new version instead' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_entitlement_source_and_immutability(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_entitlement_source_and_immutability() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_source_kind varchar(24);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Entitlement records cannot be deleted' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF ROW(NEW.booking_id, NEW.booking_passenger_id, NEW.cruise_id, NEW.cruise_offering_id,
               NEW.entitlement_source, NEW.valid_from, NEW.valid_to)
           IS DISTINCT FROM
           ROW(OLD.booking_id, OLD.booking_passenger_id, OLD.cruise_id, OLD.cruise_offering_id,
               OLD.entitlement_source, OLD.valid_from, OLD.valid_to) THEN
            RAISE EXCEPTION 'Entitlement identity and scope are immutable' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    SELECT source_kind INTO v_source_kind FROM cruise_offering WHERE id = NEW.cruise_offering_id AND cruise_id = NEW.cruise_id;
    IF NEW.entitlement_source = 'SERVICE_PACKAGE' AND v_source_kind <> 'COMMERCIAL' THEN
        RAISE EXCEPTION 'SERVICE_PACKAGE entitlement requires a COMMERCIAL offering' USING ERRCODE = '23514';
    END IF;
    IF NEW.entitlement_source = 'SHIP_INCLUDED' AND v_source_kind <> 'SHIP_INCLUDED' THEN
        RAISE EXCEPTION 'SHIP_INCLUDED entitlement requires a SHIP_INCLUDED offering' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_fleet_maintenance_block(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_fleet_maintenance_block() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_geography_writer(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_geography_writer() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NOT casms_core.actor_has_role(NEW.created_by, 'OPERATIONS_MANAGER') THEN
        RAISE EXCEPTION 'Only OPS can provision canonical geography' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_immutable_model_asset(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_immutable_model_asset() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    RAISE EXCEPTION 'Verified ship model binary assets are immutable' USING ERRCODE = '23514';
END;
$$;


--
-- Name: guard_manager_assignment(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_manager_assignment() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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
            OR NOT casms_core.actor_has_role(NEW.manager_user_id, 'SHIP_MANAGER')
            OR (action = 'SHIP_MANAGER_ASSIGN' AND NEW.assigned_by IS DISTINCT FROM NEW.manager_user_id) THEN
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


--
-- Name: guard_menu(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_menu() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE today date := (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date;
BEGIN
    IF NOT casms_core.active_supplier_actor(NEW.updated_by, NEW.supplier_id) THEN
        RAISE EXCEPTION 'Menu write is restricted to its active supplier' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' OR NEW.published_by IS NOT NULL OR NEW.created_by <> NEW.updated_by
            OR NOT EXISTS (SELECT 1 FROM casms_core.offering o WHERE o.id = NEW.offering_id
                AND o.supplier_id = NEW.supplier_id AND o.status <> 'RETIRED') THEN
            RAISE EXCEPTION 'Invalid menu draft' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.id, NEW.supplier_id, NEW.offering_id, NEW.version, NEW.created_by, NEW.created_at)
            IS DISTINCT FROM ROW(OLD.id, OLD.supplier_id, OLD.offering_id, OLD.version, OLD.created_by, OLD.created_at)
        OR OLD.status = 'RETIRED'
        OR (OLD.status = 'ACTIVE' AND (
            NEW.status <> 'RETIRED' OR ROW(NEW.name, NEW.effective_from, NEW.effective_to, NEW.published_by, NEW.published_at)
                IS DISTINCT FROM ROW(OLD.name, OLD.effective_from, OLD.effective_to, OLD.published_by, OLD.published_at)))
        OR (OLD.status = 'DRAFT' AND NEW.status NOT IN ('DRAFT','ACTIVE')) THEN
        RAISE EXCEPTION 'Published menu history is immutable' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'DRAFT' AND NEW.published_by IS NOT NULL THEN
        RAISE EXCEPTION 'Unpublished menu cannot have approval audit' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'RETIRED' AND NEW.retired_by IS DISTINCT FROM NEW.updated_by THEN
        RAISE EXCEPTION 'Invalid menu retirement audit' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'ACTIVE' AND (
        NEW.published_by IS DISTINCT FROM NEW.updated_by OR today NOT BETWEEN NEW.effective_from AND NEW.effective_to
        OR NOT EXISTS (SELECT 1 FROM casms_core.offering o
            JOIN casms_core.contract_offering r ON r.offering_id = o.id AND r.supplier_id = o.supplier_id
            JOIN casms_core.supplier_contract c ON c.id = r.contract_id AND c.supplier_id = r.supplier_id
            WHERE o.id = NEW.offering_id AND o.supplier_id = NEW.supplier_id AND o.status = 'ACTIVE'
              AND r.status = 'APPROVED' AND c.status = 'ACTIVE'
              AND NEW.effective_from >= r.effective_from AND NEW.effective_to <= r.effective_to
              AND NEW.effective_from >= c.valid_from AND NEW.effective_to <= c.valid_to)
        OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_menu_item i WHERE i.menu_id = NEW.id AND i.enabled)
        OR EXISTS (SELECT 1 FROM casms_core.supplier_menu_item i
            JOIN casms_core.product p ON p.id = i.product_id AND p.supplier_id = i.supplier_id
            WHERE i.menu_id = NEW.id AND p.status <> 'ACTIVE')) THEN
        RAISE EXCEPTION 'Menu requires current approved dates, an active offering and active products' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_menu_calendar(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_menu_calendar() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.status = 'ACTIVE' AND OLD.status <> 'ACTIVE'
        AND casms_core.catalog_business_date() NOT BETWEEN NEW.effective_from AND NEW.effective_to THEN
        RAISE EXCEPTION 'Menu cannot be published outside its effective range' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_menu_item(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_menu_item() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND ROW(NEW.id, NEW.menu_id, NEW.supplier_id)
        IS DISTINCT FROM ROW(OLD.id, OLD.menu_id, OLD.supplier_id) THEN
        RAISE EXCEPTION 'Menu item identity and tenant cannot change' USING ERRCODE = '23514';
    END IF;
    IF TG_OP <> 'INSERT' AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier_menu WHERE id = OLD.menu_id AND status = 'DRAFT') THEN
        RAISE EXCEPTION 'Published menu items are immutable' USING ERRCODE = '23514';
    END IF;
    IF TG_OP <> 'DELETE' AND (
        NOT EXISTS (SELECT 1 FROM casms_core.supplier_menu WHERE id = NEW.menu_id AND status = 'DRAFT')
        OR NOT EXISTS (SELECT 1 FROM casms_core.product
            WHERE id = NEW.product_id AND supplier_id = NEW.supplier_id AND status = 'ACTIVE')) THEN
        RAISE EXCEPTION 'Item requires a draft menu and an active tenant product' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_model_provision(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_model_provision() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NOT casms_core.has_fleet_capability(NEW.created_by, 'FLEET_MODEL_PROVISION') THEN
        RAISE EXCEPTION 'Fleet model provisioning capability required' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_model_structure(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_model_structure() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_model_update(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_model_update() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_model_version(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_model_version() RETURNS trigger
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


--
-- Name: guard_offering(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_offering() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND (ROW(NEW.id, NEW.supplier_id, NEW.source_type, NEW.code, NEW.created_by, NEW.created_at)
            IS DISTINCT FROM ROW(OLD.id, OLD.supplier_id, OLD.source_type, OLD.code, OLD.created_by, OLD.created_at)
        OR OLD.status = 'RETIRED' OR (OLD.status = 'ACTIVE' AND NEW.status NOT IN ('ACTIVE','RETIRED'))
        OR (OLD.status = 'ACTIVE' AND ROW(NEW.kind, NEW.name, NEW.description, NEW.location_type, NEW.capacity,
              NEW.duration_minutes, NEW.requires_reservation) IS DISTINCT FROM ROW(OLD.kind, OLD.name,
              OLD.description, OLD.location_type, OLD.capacity, OLD.duration_minutes, OLD.requires_reservation))) THEN
        RAISE EXCEPTION 'Offering identity and published fields are immutable' USING ERRCODE = '23514';
    END IF;
    IF NOT ((NEW.source_type = 'SHIP_INCLUDED' AND casms_core.actor_has_role(NEW.updated_by, 'ACTIVITY_SERVICE_MANAGER'))
        OR (NEW.source_type = 'SUPPLIER' AND casms_core.active_supplier_actor(NEW.updated_by, NEW.supplier_id)))
        OR (TG_OP = 'INSERT' AND (NEW.status <> 'DRAFT' OR NEW.created_by <> NEW.updated_by)) THEN
        RAISE EXCEPTION 'Offering write requires the eligible owner' USING ERRCODE = '23514';
    END IF;
    IF NEW.status <> 'RETIRED' AND NEW.source_type = 'SUPPLIER' AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier s JOIN casms_core.supplier_capability c ON c.supplier_id = s.id
        WHERE s.id = NEW.supplier_id AND s.status = 'ACTIVE' AND s.kind = 'SERVICE_ACTIVITY'
            AND c.capability = casms_core.offering_capability(NEW.kind, NEW.location_type)) THEN
        RAISE EXCEPTION 'Offering supplier or capability is ineligible' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'RETIRED' AND EXISTS (
        SELECT 1 FROM casms_core.supplier_menu m WHERE m.offering_id = NEW.id AND m.status = 'ACTIVE') THEN
        RAISE EXCEPTION 'Retire the active menu first' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_offering_placement(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_offering_placement() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_offering_window_shore_integrity(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_offering_window_shore_integrity() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_location_type varchar(16);
    v_offering_id uuid;
    v_dest_port_id uuid;
    v_stop cruise_port%ROWTYPE;
BEGIN
    SELECT o.location_type, o.id
      INTO v_location_type, v_offering_id
    FROM cruise_offering co
    JOIN offering o ON o.id = co.offering_id
    WHERE co.id = NEW.cruise_offering_id;

    IF v_location_type = 'ONSHORE' THEN
        IF NEW.cruise_port_id IS NULL THEN
            RAISE EXCEPTION 'ONSHORE offering window requires a valid cruise_port_id' USING ERRCODE = '23514';
        END IF;

        SELECT * INTO v_stop FROM cruise_port WHERE id = NEW.cruise_port_id AND cruise_id = NEW.cruise_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Cruise port does not belong to cruise' USING ERRCODE = '23514';
        END IF;

        IF NOT v_stop.shore_access_applicable THEN
            RAISE EXCEPTION 'Selected stop does not allow shore access' USING ERRCODE = '23514';
        END IF;

        SELECT d.port_id INTO v_dest_port_id
        FROM offering_placement op
        JOIN destination d ON d.id = op.destination_id
        WHERE op.offering_id = v_offering_id AND op.destination_id IS NOT NULL
        LIMIT 1;

        IF v_dest_port_id IS NULL OR v_dest_port_id <> v_stop.port_id THEN
            RAISE EXCEPTION 'ONSHORE tour destination port does not match cruise stop port' USING ERRCODE = '23514';
        END IF;

        IF v_stop.earliest_disembark_at IS NOT NULL AND NEW.starts_at < v_stop.earliest_disembark_at THEN
            RAISE EXCEPTION 'ONSHORE offering window starts before earliest_disembark_at' USING ERRCODE = '23514';
        END IF;
        IF v_stop.all_aboard_deadline_at IS NOT NULL AND NEW.ends_at > v_stop.all_aboard_deadline_at THEN
            RAISE EXCEPTION 'ONSHORE offering window ends after all_aboard_deadline_at' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_passenger_account_link_role(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_passenger_account_link_role() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_role varchar(32);
BEGIN
    IF NEW.linked_user_id IS NOT NULL THEN
        SELECT role INTO v_role FROM casms_core.app_user WHERE id = NEW.linked_user_id;
        IF v_role IS DISTINCT FROM 'PASSENGER' THEN
            RAISE EXCEPTION 'Only PASSENGER accounts may be linked to booking_passenger'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_port_update(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_port_update() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.updated_by IS NULL OR NOT casms_core.actor_has_role(NEW.updated_by, 'OPERATIONS_MANAGER') THEN
        RAISE EXCEPTION 'Only OPS can update canonical port metadata' USING ERRCODE = '23514';
    END IF;
    IF NEW.id <> OLD.id OR NEW.code <> OLD.code OR NEW.country_code <> OLD.country_code THEN
        RAISE EXCEPTION 'Port immutable identity cannot change' USING ERRCODE = '23514';
    END IF;
    NEW.revision := OLD.revision + 1;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;


--
-- Name: guard_pos_device(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_pos_device() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_pos_placement(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_pos_placement() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_product(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_product() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND ROW(NEW.id, NEW.supplier_id, NEW.code, NEW.created_by, NEW.created_at)
            IS DISTINCT FROM ROW(OLD.id, OLD.supplier_id, OLD.code, OLD.created_by, OLD.created_at) THEN
        RAISE EXCEPTION 'Product identity cannot change' USING ERRCODE = '23514';
    END IF;
    IF NOT casms_core.active_supplier_actor(NEW.updated_by, NEW.supplier_id)
        OR (TG_OP = 'INSERT' AND NEW.created_by <> NEW.updated_by)
        OR NOT EXISTS (SELECT 1 FROM casms_core.supplier WHERE id = NEW.supplier_id AND kind = 'SERVICE_ACTIVITY') THEN
        RAISE EXCEPTION 'Product write is restricted to its active service supplier' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_rate(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_rate() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c
        WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id
            AND NEW.effective_from >= c.valid_from AND NEW.effective_to <= c.valid_to) THEN
        RAISE EXCEPTION 'Rate is outside contract dates' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PROPOSED' OR NEW.approved_by IS NOT NULL
            OR NOT casms_core.active_supplier_actor(NEW.proposed_by, NEW.supplier_id) THEN
            RAISE EXCEPTION 'Rate must be proposed by this supplier' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.price_vnd,
           NEW.commission_rate, NEW.effective_from, NEW.effective_to, NEW.proposed_by, NEW.proposed_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
           OLD.commission_rate, OLD.effective_from, OLD.effective_to, OLD.proposed_by, OLD.proposed_at) THEN
        RAISE EXCEPTION 'Rate content is immutable; propose a successor' USING ERRCODE = '23514';
    END IF;
    IF NOT ((OLD.status = 'PROPOSED' AND NEW.status IN ('APPROVED','REJECTED'))
        OR (OLD.status = 'APPROVED' AND NEW.status = 'RETIRED'))
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'FINANCE_OFFICER') THEN
        RAISE EXCEPTION 'Invalid rate transition' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'APPROVED' THEN
        IF NEW.approved_by IS DISTINCT FROM NEW.updated_by OR NEW.approved_by = NEW.proposed_by
          OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c, casms_core.offering o, casms_core.supplier s
             WHERE c.id = NEW.contract_id AND o.id = NEW.offering_id AND s.id = NEW.supplier_id
             AND c.status = 'ACTIVE' AND c.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
             AND NEW.effective_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
             AND o.status = 'ACTIVE' AND s.status = 'ACTIVE')
          OR EXISTS (SELECT 1 FROM casms_core.contract_offering r
             WHERE r.offering_id = NEW.offering_id AND r.id <> NEW.id AND r.status IN ('APPROVED','RETIRED')
                AND daterange(r.effective_from, r.effective_to, '[]') && daterange(NEW.effective_from, NEW.effective_to, '[]')) THEN
            RAISE EXCEPTION 'Rate is ineligible or overlaps an approved rate' USING ERRCODE = '23514';
        END IF;
    ELSIF ROW(NEW.approved_by, NEW.approved_at) IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Rate approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_rate_calendar(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_rate_calendar() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE today date := casms_core.catalog_business_date();
BEGIN
    IF (TG_OP = 'INSERT' OR NEW.status = 'APPROVED') AND (
        NEW.effective_to < today OR NOT EXISTS (
            SELECT 1 FROM casms_core.supplier_contract c
            WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id AND c.valid_to >= today
                AND (c.status = 'ACTIVE' OR (TG_OP = 'INSERT' AND c.status = 'DRAFT')))) THEN
        RAISE EXCEPTION 'Expired or unavailable contract cannot accept a commercial rate' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_route_leg_version_integrity(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_route_leg_version_integrity() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NOT casms_core.actor_has_role(NEW.created_by, 'OPERATIONS_MANAGER') THEN
            RAISE EXCEPTION 'Only OPS can provision route leg versions' USING ERRCODE = '23514';
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF OLD.status = 'CONFIRMED' THEN
            IF ROW(NEW.origin_port_id, NEW.destination_port_id, NEW.ship_model_version_id, NEW.ship_id,
                   NEW.version, NEW.confirmed_travel_minutes, NEW.planning_buffer_minutes,
                   NEW.distance_nautical_miles, NEW.effective_from, NEW.effective_to,
                   NEW.source_reference, NEW.confirmed_by_external, NEW.confirmed_at)
               IS DISTINCT FROM
               ROW(OLD.origin_port_id, OLD.destination_port_id, OLD.ship_model_version_id, OLD.ship_id,
                   OLD.version, OLD.confirmed_travel_minutes, OLD.planning_buffer_minutes,
                   OLD.distance_nautical_miles, OLD.effective_from, OLD.effective_to,
                   OLD.source_reference, OLD.confirmed_by_external, OLD.confirmed_at) THEN
                RAISE EXCEPTION 'Confirmed route leg version is immutable; create a new version instead' USING ERRCODE = '23514';
            END IF;
            IF NEW.status = 'DRAFT' THEN
                RAISE EXCEPTION 'Cannot downgrade confirmed route leg version to DRAFT' USING ERRCODE = '23514';
            END IF;
        ELSIF OLD.status = 'RETIRED' AND NEW.status <> 'RETIRED' THEN
            RAISE EXCEPTION 'Retired route leg version cannot be reactivated' USING ERRCODE = '23514';
        END IF;
        NEW.revision := OLD.revision + 1;
    END IF;

    -- Prevent ambiguous overlapping CONFIRMED route versions for the exact same directional scope
    IF NEW.status = 'CONFIRMED' THEN
        IF EXISTS (
            SELECT 1 FROM route_leg_version r
            WHERE r.id <> NEW.id
              AND r.status = 'CONFIRMED'
              AND r.origin_port_id = NEW.origin_port_id
              AND r.destination_port_id = NEW.destination_port_id
              AND r.ship_model_version_id IS NOT DISTINCT FROM NEW.ship_model_version_id
              AND r.ship_id IS NOT DISTINCT FROM NEW.ship_id
              AND r.effective_from <= NEW.effective_to
              AND r.effective_to >= NEW.effective_from
        ) THEN
            RAISE EXCEPTION 'Overlapping CONFIRMED route leg version exists for same scope and effective window' USING ERRCODE = '23514';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;


--
-- Name: guard_settlement_line_and_payment_append_only(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_settlement_line_and_payment_append_only() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    RAISE EXCEPTION 'Settlement lines and payment evidence are append-only and immutable'
        USING ERRCODE = '23514';
END;
$$;


--
-- Name: guard_settlement_payment_bounds(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_settlement_payment_bounds() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    v_status varchar(24);
    v_approved bigint;
    v_paid bigint;
BEGIN
    SELECT status, approved_amount_vnd
      INTO v_status, v_approved
      FROM casms_core.supplier_settlement
     WHERE id = NEW.settlement_id
       FOR UPDATE;
    IF NOT FOUND OR v_status <> 'FINALIZED' THEN
        RAISE EXCEPTION 'Payments can only be recorded against a FINALIZED supplier settlement'
            USING ERRCODE = '23514';
    END IF;
    SELECT coalesce(sum(amount_vnd), 0)
      INTO v_paid
      FROM casms_core.supplier_settlement_payment
     WHERE settlement_id = NEW.settlement_id;
    IF v_paid + NEW.amount_vnd > v_approved THEN
        RAISE EXCEPTION 'Cumulative settlement payments (%) exceed approved obligation (%)',
            v_paid + NEW.amount_vnd, v_approved
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_ship(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_ship() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_ship_area(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_ship_area() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_ship_cabin(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_ship_cabin() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_ship_committed_dependencies(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_ship_committed_dependencies() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_ship_decommission_cruise(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_ship_decommission_cruise() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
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


--
-- Name: guard_ship_decommission_pos(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_ship_decommission_pos() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.status = 'DECOMMISSIONED' AND EXISTS (
        SELECT 1 FROM casms_core.pos_device WHERE ship_id = NEW.id AND status <> 'RETIRED') THEN
        RAISE EXCEPTION 'Retire ship POS devices before decommissioning' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_shore_activation(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_shore_activation() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.location_type = 'ONSHORE' AND NEW.status = 'ACTIVE' AND NOT EXISTS (
        SELECT 1 FROM casms_core.offering_placement
        WHERE offering_id = NEW.id AND destination_id IS NOT NULL) THEN
        RAISE EXCEPTION 'Shore activation requires a validated destination' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_supplier_change(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_supplier_change() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Supplier history cannot be deleted' USING ERRCODE = '23514';
    END IF;
    IF NEW.id <> OLD.id OR NEW.code <> OLD.code OR NEW.created_by IS DISTINCT FROM OLD.created_by
        OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'Supplier identity cannot change' USING ERRCODE = '23514';
    END IF;
    IF NEW.kind <> OLD.kind AND EXISTS (
        SELECT 1 FROM casms_core.supplier_capability WHERE supplier_id = OLD.id
        UNION ALL SELECT 1 FROM casms_core.offering WHERE supplier_id = OLD.id
        UNION ALL SELECT 1 FROM casms_core.supplier_team WHERE supplier_id = OLD.id) THEN
        RAISE EXCEPTION 'Supplier kind is in use' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'ACTIVE' AND OLD.status <> 'ACTIVE' AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier_capability WHERE supplier_id = OLD.id) THEN
        RAISE EXCEPTION 'Supplier activation requires a capability' USING ERRCODE = '23514';
    END IF;
    IF NEW.status <> 'ACTIVE' AND OLD.status = 'ACTIVE' AND EXISTS (
        SELECT 1 FROM casms_core.offering WHERE supplier_id = OLD.id AND status = 'ACTIVE'
        UNION ALL SELECT 1 FROM casms_core.supplier_contract WHERE supplier_id = OLD.id AND status = 'ACTIVE'
            AND valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
        UNION ALL SELECT 1 FROM casms_core.supplier_team WHERE supplier_id = OLD.id AND status = 'APPROVED') THEN
        RAISE EXCEPTION 'Retire current supplier business resources first' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_supplier_settlement_immutability(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_supplier_settlement_immutability() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Supplier settlement records cannot be hard-deleted' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF OLD.status IN ('FINALIZED', 'PAID') THEN
            IF ROW(NEW.settlement_code, NEW.cruise_id, NEW.supplier_id, NEW.settlement_type,
                   NEW.gross_amount_vnd, NEW.commission_amount_vnd, NEW.payable_amount_vnd,
                   NEW.adjustment_amount_vnd, NEW.approved_amount_vnd,
                   NEW.finalized_by, NEW.finalized_at)
               IS DISTINCT FROM
               ROW(OLD.settlement_code, OLD.cruise_id, OLD.supplier_id, OLD.settlement_type,
                   OLD.gross_amount_vnd, OLD.commission_amount_vnd, OLD.payable_amount_vnd,
                   OLD.adjustment_amount_vnd, OLD.approved_amount_vnd,
                   OLD.finalized_by, OLD.finalized_at) THEN
                RAISE EXCEPTION 'Finalized supplier settlement monetary snapshot and approved amount are immutable'
                    USING ERRCODE = '23514';
            END IF;
            IF OLD.status = 'PAID' AND NEW.status <> 'PAID' THEN
                RAISE EXCEPTION 'PAID supplier settlement cannot revert status'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_team(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_team() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NEW.status <> 'RETIRED' AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier s JOIN casms_core.supplier_capability c ON c.supplier_id = s.id
        WHERE s.id = NEW.supplier_id AND s.status = 'ACTIVE' AND s.kind = 'CREW' AND c.capability = NEW.team_type) THEN
        RAISE EXCEPTION 'Team requires an eligible crew supplier' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PROPOSED' OR NEW.approved_by IS NOT NULL OR NEW.proposed_by <> NEW.updated_by
            OR NOT (casms_core.active_supplier_actor(NEW.proposed_by, NEW.supplier_id)
                OR casms_core.actor_has_role(NEW.proposed_by, 'ACTIVITY_SERVICE_MANAGER'))
            OR (NEW.previous_team_id IS NOT NULL AND NOT EXISTS (
                SELECT 1 FROM casms_core.supplier_team t WHERE t.id = NEW.previous_team_id AND t.status IN ('APPROVED','RETIRED')
                    AND t.version + 1 = NEW.version)) THEN
            RAISE EXCEPTION 'Invalid team proposal or version' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF ROW(NEW.id, NEW.supplier_id, NEW.contract_id, NEW.previous_team_id, NEW.code, NEW.name, NEW.team_type,
           NEW.headcount, NEW.contact_name, NEW.price_per_day_vnd, NEW.version, NEW.proposed_by, NEW.proposed_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.supplier_id, OLD.contract_id, OLD.previous_team_id, OLD.code, OLD.name,
           OLD.team_type, OLD.headcount, OLD.contact_name, OLD.price_per_day_vnd, OLD.version, OLD.proposed_by, OLD.proposed_at)
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'ACTIVITY_SERVICE_MANAGER')
        OR NOT ((OLD.status = 'PROPOSED' AND NEW.status = 'APPROVED')
            OR (OLD.status = 'APPROVED' AND NEW.status = 'RETIRED')) THEN
        RAISE EXCEPTION 'Invalid team transition; revise by successor' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'APPROVED' AND (NEW.approved_by IS DISTINCT FROM NEW.updated_by
        OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c WHERE c.id = NEW.contract_id
            AND c.supplier_id = NEW.supplier_id AND c.status = 'ACTIVE'
            AND c.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)) THEN
        RAISE EXCEPTION 'Team approval requires eligible contract and active ASM' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'RETIRED' AND ROW(NEW.approved_by, NEW.approved_at)
        IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Team approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: guard_team_calendar(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.guard_team_calendar() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE today date := casms_core.catalog_business_date();
BEGIN
    IF (TG_OP = 'INSERT' OR NEW.status = 'APPROVED') AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier_contract c
        WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id AND c.valid_to >= today
            AND (c.status = 'ACTIVE' OR (TG_OP = 'INSERT' AND c.status = 'DRAFT'))
            AND (TG_OP = 'INSERT' OR NEW.previous_team_id IS NULL OR c.valid_from <= today)) THEN
        RAISE EXCEPTION 'Team contract is unavailable, expired, or has a future successor start' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'INSERT' AND NEW.previous_team_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM casms_core.supplier_team predecessor
        WHERE predecessor.id = NEW.previous_team_id AND predecessor.supplier_id = NEW.supplier_id
            AND predecessor.code = NEW.code AND predecessor.team_type = NEW.team_type
            AND predecessor.status IN ('APPROVED', 'RETIRED') AND predecessor.version + 1 = NEW.version
            AND NOT EXISTS (SELECT 1 FROM casms_core.supplier_team successor
                WHERE successor.supplier_id = predecessor.supplier_id AND successor.code = predecessor.code
                    AND successor.version > predecessor.version)) THEN
        RAISE EXCEPTION 'Team successor must reference the latest eligible predecessor' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: has_fleet_capability(uuid, text); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.has_fleet_capability(actor uuid, action text) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
    SELECT CASE
        WHEN action IN ('FLEET_MODEL_PROVISION', 'FLEET_MODEL_VERSION') THEN
            casms_core.actor_has_role(actor, 'ADMIN')
        WHEN action IN ('SHIP_PROVISION', 'SHIP_MANAGER_ASSIGN') THEN
            casms_core.actor_has_role(actor, 'SHIP_MANAGER')
        WHEN action IN ('SHIP_MANAGER_REASSIGN', 'SHIP_DECOMMISSION') THEN
            casms_core.actor_has_role(actor, 'OPERATIONS_MANAGER') AND EXISTS (
                SELECT 1 FROM casms_core.fleet_capability
                WHERE user_id = actor AND capability = action
            )
        ELSE false
    END
$$;


--
-- Name: invalidate_binding_sessions(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.invalidate_binding_sessions() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        UPDATE casms_core.app_user SET auth_version = auth_version + 1 WHERE id = OLD.user_id;
    END IF;
    IF TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NEW.user_id <> OLD.user_id) THEN
        UPDATE casms_core.app_user SET auth_version = auth_version + 1 WHERE id = NEW.user_id;
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: invalidate_supplier_sessions(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.invalidate_supplier_sessions() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    UPDATE casms_core.app_user u SET auth_version = auth_version + 1
    FROM casms_core.supplier_account a WHERE a.supplier_id = NEW.id AND a.user_id = u.id;
    RETURN NULL;
END;
$$;


--
-- Name: manages_ship(uuid, uuid); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.manages_ship(actor uuid, requested_ship uuid) RETURNS boolean
    LANGUAGE sql STABLE
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
    SELECT casms_core.actor_has_role(actor, 'SHIP_MANAGER') AND EXISTS (
        SELECT 1 FROM casms_core.ship_manager_assignment
        WHERE ship_id = requested_ship AND manager_user_id = actor AND assignment_status = 'ACTIVE')
$$;


--
-- Name: offering_capability(text, text); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.offering_capability(offering_kind text, location_type text) RETURNS text
    LANGUAGE sql IMMUTABLE
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
    SELECT CASE WHEN location_type = 'ONSHORE' THEN 'SHORE_ACTIVITY'
                WHEN offering_kind = 'SERVICE' THEN 'ONBOARD_SERVICE' ELSE 'ONBOARD_ACTIVITY' END
$$;


--
-- Name: revoke_fleet_capability(uuid, uuid, text); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.revoke_fleet_capability(p_actor uuid, p_target uuid, p_capability text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF NOT casms_core.actor_has_role(p_actor, 'ADMIN') THEN
        RAISE EXCEPTION 'Only ADMIN can revoke fleet capabilities' USING ERRCODE = '23514';
    END IF;
    DELETE FROM casms_core.fleet_capability
    WHERE user_id = p_target AND capability = p_capability;
END;
$$;


--
-- Name: serialize_identity_writes(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.serialize_identity_writes() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    UPDATE casms_core.identity_write_lock SET revision = revision + 1 WHERE id = 1;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Missing IAM serialization state';
    END IF;
    RETURN NULL;
END;
$$;


--
-- Name: update_supplier_account_revision(); Type: FUNCTION; Schema: casms_core; Owner: -
--

CREATE FUNCTION casms_core.update_supplier_account_revision() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    NEW.created_at := OLD.created_at;
    NEW.updated_at := now();
    NEW.revision := OLD.revision + 1;
    RETURN NEW;
END;
$$;




--
-- Name: activity_attendance; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.activity_attendance (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    client_event_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    entitlement_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    offering_window_id uuid NOT NULL,
    location_context character varying(16) NOT NULL,
    cruise_port_id uuid,
    attendance_status character varying(24) DEFAULT 'ATTENDED'::character varying NOT NULL,
    actor_user_id uuid NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    snapshot_id uuid,
    payload_fingerprint character varying(64),
    CONSTRAINT activity_attendance_attendance_status_check CHECK (((attendance_status)::text = ANY ((ARRAY['ATTENDED'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT activity_attendance_location_context_check CHECK (((location_context)::text = ANY ((ARRAY['ONBOARD'::character varying, 'ONSHORE'::character varying])::text[])))
);


--
-- Name: actual_stop_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.actual_stop_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_port_id uuid NOT NULL,
    event_type character varying(32) NOT NULL,
    actual_at timestamp with time zone NOT NULL,
    deviates_from_plan boolean DEFAULT false NOT NULL,
    operational_note character varying(1000),
    recorded_by uuid NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT actual_stop_event_event_type_check CHECK (((event_type)::text = ANY ((ARRAY['ACTUAL_ARRIVAL'::character varying, 'ACTUAL_DISEMBARK'::character varying, 'ACTUAL_RETURN_TO_SHIP'::character varying, 'ACTUAL_DEPARTURE'::character varying])::text[])))
);


--
-- Name: app_user; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.app_user (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    username character varying(100) NOT NULL,
    password_hash character varying(255),
    role character varying(32) NOT NULL,
    status character varying(16) NOT NULL,
    auth_version bigint DEFAULT 0 NOT NULL,
    normalized_phone character varying(24),
    phone_verified boolean DEFAULT false NOT NULL,
    phone_verified_at timestamp with time zone,
    CONSTRAINT app_user_auth_version_check CHECK ((auth_version >= 0)),
    CONSTRAINT app_user_check CHECK ((((status)::text <> 'ACTIVE'::text) OR (password_hash IS NOT NULL))),
    CONSTRAINT app_user_normalized_phone_check CHECK (((normalized_phone IS NULL) OR ((normalized_phone)::text ~ '^\+[1-9][0-9]{7,14}$'::text))),
    CONSTRAINT app_user_role_check CHECK (((role)::text = ANY ((ARRAY['ADMIN'::character varying, 'CRUISE_MANAGER'::character varying, 'OPERATIONS_MANAGER'::character varying, 'ACTIVITY_SERVICE_MANAGER'::character varying, 'SHIP_MANAGER'::character varying, 'STAFF_MANAGER'::character varying, 'FINANCE_OFFICER'::character varying, 'SUPPLIER'::character varying, 'PASSENGER'::character varying])::text[]))),
    CONSTRAINT app_user_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACTIVE'::character varying, 'DISABLED'::character varying])::text[]))),
    CONSTRAINT app_user_username_check CHECK ((((username)::text = btrim((username)::text)) AND ((username)::text <> ''::text)))
);


--
-- Name: booking; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_code character varying(40) NOT NULL,
    cruise_id uuid NOT NULL,
    booker_user_id uuid NOT NULL,
    service_package_id uuid NOT NULL,
    booking_status character varying(24) DEFAULT 'PENDING_PAYMENT'::character varying NOT NULL,
    payment_status character varying(24) DEFAULT 'UNPAID'::character varying NOT NULL,
    passenger_count integer NOT NULL,
    room_total_vnd bigint NOT NULL,
    package_total_vnd bigint NOT NULL,
    total_amount_vnd bigint NOT NULL,
    currency character varying(3) DEFAULT 'VND'::character varying NOT NULL,
    hold_expires_at timestamp with time zone NOT NULL,
    payment_reference character varying(64) NOT NULL,
    idempotency_key character varying(120),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    confirmed_at timestamp with time zone,
    cancelled_at timestamp with time zone,
    revision bigint DEFAULT 0 NOT NULL,
    request_fingerprint character varying(64),
    booker_contact_email character varying(254),
    CONSTRAINT booking_booking_code_check CHECK (((booking_code)::text ~ '^[A-Z0-9][A-Z0-9_-]{3,39}$'::text)),
    CONSTRAINT booking_booking_status_check CHECK (((booking_status)::text = ANY ((ARRAY['PENDING_PAYMENT'::character varying, 'CONFIRMED'::character varying, 'EXPIRED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT booking_check CHECK ((total_amount_vnd = (room_total_vnd + package_total_vnd))),
    CONSTRAINT booking_currency_check CHECK (((currency)::text = 'VND'::text)),
    CONSTRAINT booking_package_total_vnd_check CHECK ((package_total_vnd >= 0)),
    CONSTRAINT booking_passenger_count_check CHECK ((passenger_count > 0)),
    CONSTRAINT booking_payment_status_check CHECK (((payment_status)::text = ANY ((ARRAY['UNPAID'::character varying, 'PAID'::character varying, 'EXCEPTION'::character varying, 'REFUND_REQUIRED'::character varying])::text[]))),
    CONSTRAINT booking_revision_check CHECK ((revision >= 0)),
    CONSTRAINT booking_room_total_vnd_check CHECK ((room_total_vnd > 0))
);


--
-- Name: booking_audit_log; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking_audit_log (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    actor_user_id uuid,
    event_type character varying(48) NOT NULL,
    from_status character varying(24),
    to_status character varying(24),
    detail character varying(500),
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: booking_offering_snapshot; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking_offering_snapshot (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    rate_id uuid NOT NULL,
    offering_name_snapshot character varying(200) NOT NULL,
    unit_price_vnd bigint NOT NULL,
    commission_rate numeric(6,5) NOT NULL,
    commission_unit_vnd bigint NOT NULL,
    supplier_payable_unit_vnd bigint NOT NULL,
    allocated_passengers integer NOT NULL,
    gross_total_vnd bigint NOT NULL,
    commission_total_vnd bigint NOT NULL,
    supplier_payable_total_vnd bigint NOT NULL,
    CONSTRAINT booking_offering_snapshot_allocated_passengers_check CHECK ((allocated_passengers > 0)),
    CONSTRAINT booking_offering_snapshot_check CHECK ((supplier_payable_unit_vnd = (unit_price_vnd - commission_unit_vnd))),
    CONSTRAINT booking_offering_snapshot_check1 CHECK ((gross_total_vnd = (unit_price_vnd * allocated_passengers))),
    CONSTRAINT booking_offering_snapshot_check2 CHECK ((commission_total_vnd = (commission_unit_vnd * allocated_passengers))),
    CONSTRAINT booking_offering_snapshot_check3 CHECK ((supplier_payable_total_vnd = (supplier_payable_unit_vnd * allocated_passengers))),
    CONSTRAINT booking_offering_snapshot_commission_rate_check CHECK (((commission_rate >= (0)::numeric) AND (commission_rate <= (1)::numeric))),
    CONSTRAINT booking_offering_snapshot_commission_unit_vnd_check CHECK ((commission_unit_vnd >= 0)),
    CONSTRAINT booking_offering_snapshot_unit_price_vnd_check CHECK ((unit_price_vnd >= 0))
);


--
-- Name: booking_package_snapshot; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking_package_snapshot (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    service_package_id uuid NOT NULL,
    package_code_snapshot character varying(60) NOT NULL,
    package_name_snapshot character varying(200) NOT NULL,
    unit_price_snapshot_vnd bigint NOT NULL,
    commission_unit_snapshot_vnd bigint NOT NULL,
    supplier_payable_unit_snapshot_vnd bigint NOT NULL,
    passenger_count integer NOT NULL,
    package_total_vnd bigint NOT NULL,
    CONSTRAINT booking_package_snapshot_check CHECK ((supplier_payable_unit_snapshot_vnd = (unit_price_snapshot_vnd - commission_unit_snapshot_vnd))),
    CONSTRAINT booking_package_snapshot_check1 CHECK ((package_total_vnd = (unit_price_snapshot_vnd * passenger_count))),
    CONSTRAINT booking_package_snapshot_commission_unit_snapshot_vnd_check CHECK ((commission_unit_snapshot_vnd >= 0)),
    CONSTRAINT booking_package_snapshot_passenger_count_check CHECK ((passenger_count > 0)),
    CONSTRAINT booking_package_snapshot_unit_price_snapshot_vnd_check CHECK ((unit_price_snapshot_vnd >= 0))
);


--
-- Name: booking_passenger; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking_passenger (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    booking_room_id uuid NOT NULL,
    full_name character varying(200) NOT NULL,
    date_of_birth date NOT NULL,
    nationality character varying(2) NOT NULL,
    identity_document_type character varying(32),
    identity_document_number character varying(80),
    contact_phone character varying(40),
    passenger_status character varying(24) DEFAULT 'RESERVED'::character varying NOT NULL,
    checkin_status character varying(24) DEFAULT 'NOT_CHECKED_IN'::character varying NOT NULL,
    CONSTRAINT booking_passenger_checkin_status_check CHECK (((checkin_status)::text = ANY ((ARRAY['NOT_CHECKED_IN'::character varying, 'CHECKED_IN'::character varying])::text[]))),
    CONSTRAINT booking_passenger_full_name_check CHECK ((btrim((full_name)::text) <> ''::text)),
    CONSTRAINT booking_passenger_nationality_check CHECK (((nationality)::text ~ '^[A-Z]{2}$'::text)),
    CONSTRAINT booking_passenger_passenger_status_check CHECK (((passenger_status)::text = ANY ((ARRAY['RESERVED'::character varying, 'CONFIRMED'::character varying, 'CANCELLED'::character varying])::text[])))
);


--
-- Name: booking_passenger_account_link; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking_passenger_account_link (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    linked_user_id uuid,
    managed_by_booker_id uuid,
    normalized_phone_snapshot character varying(24),
    link_kind character varying(24) NOT NULL,
    link_status character varying(24) NOT NULL,
    provisioning_status character varying(24) NOT NULL,
    provenance character varying(40) NOT NULL,
    conflict_reason character varying(400),
    verified_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT booking_passenger_account_link_check CHECK ((((link_kind)::text <> 'MANAGED_COMPANION'::text) OR ((linked_user_id IS NULL) AND (managed_by_booker_id IS NOT NULL)))),
    CONSTRAINT booking_passenger_account_link_link_kind_check CHECK (((link_kind)::text = ANY ((ARRAY['BOOKER_SELF'::character varying, 'AUTO_PROVISIONED'::character varying, 'EXISTING_ACCOUNT'::character varying, 'MANAGED_COMPANION'::character varying, 'UNLINKED_ADULT'::character varying, 'CLAIMED_HISTORICAL'::character varying])::text[]))),
    CONSTRAINT booking_passenger_account_link_link_status_check CHECK (((link_status)::text = ANY ((ARRAY['PENDING_VERIFICATION'::character varying, 'ACTIVE'::character varying, 'IDENTITY_CONFLICT'::character varying, 'REVOKED'::character varying])::text[]))),
    CONSTRAINT booking_passenger_account_link_provisioning_status_check CHECK (((provisioning_status)::text = ANY ((ARRAY['PENDING'::character varying, 'PROVISIONED'::character varying, 'ALREADY_EXISTS'::character varying, 'MANAGED_COMPANION'::character varying, 'VERIFICATION_REQUIRED'::character varying, 'IDENTITY_CONFLICT'::character varying, 'FAILED_RETRYABLE'::character varying])::text[]))),
    CONSTRAINT booking_passenger_account_link_user_check CHECK ((((link_kind)::text = ANY ((ARRAY['MANAGED_COMPANION'::character varying, 'UNLINKED_ADULT'::character varying])::text[])) OR ((link_status)::text = 'IDENTITY_CONFLICT'::text) OR (linked_user_id IS NOT NULL)))
);


--
-- Name: booking_room; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.booking_room (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_cabin_id uuid NOT NULL,
    cabin_type_id uuid NOT NULL,
    cabin_code_snapshot character varying(60) NOT NULL,
    cabin_type_name_snapshot character varying(200) NOT NULL,
    min_occupancy_snapshot integer NOT NULL,
    max_occupancy_snapshot integer NOT NULL,
    room_price_snapshot_vnd bigint NOT NULL,
    allocation_status character varying(16) DEFAULT 'HELD'::character varying NOT NULL,
    CONSTRAINT booking_room_allocation_status_check CHECK (((allocation_status)::text = ANY ((ARRAY['HELD'::character varying, 'CONFIRMED'::character varying, 'RELEASED'::character varying])::text[]))),
    CONSTRAINT booking_room_check CHECK ((max_occupancy_snapshot >= min_occupancy_snapshot)),
    CONSTRAINT booking_room_min_occupancy_snapshot_check CHECK ((min_occupancy_snapshot >= 1)),
    CONSTRAINT booking_room_room_price_snapshot_vnd_check CHECK ((room_price_snapshot_vnd > 0))
);


--
-- Name: cabin_type; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cabin_type (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    min_occupancy integer NOT NULL,
    max_occupancy integer NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cabin_type_check CHECK ((max_occupancy >= min_occupancy)),
    CONSTRAINT cabin_type_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT cabin_type_min_occupancy_check CHECK ((min_occupancy >= 1)),
    CONSTRAINT cabin_type_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT cabin_type_revision_check CHECK ((revision >= 0)),
    CONSTRAINT cabin_type_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);


--
-- Name: catalog_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.catalog_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    resource_type text NOT NULL,
    resource_id uuid NOT NULL,
    actor_id uuid,
    old_status text,
    new_status text NOT NULL,
    revision bigint NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: contract_offering; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.contract_offering (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    contract_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    price_vnd numeric(19,0) NOT NULL,
    commission_rate numeric(7,6) NOT NULL,
    effective_from date NOT NULL,
    effective_to date NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    status character varying(16) DEFAULT 'PROPOSED'::character varying NOT NULL,
    proposed_by uuid NOT NULL,
    proposed_at timestamp with time zone DEFAULT now() NOT NULL,
    approved_by uuid,
    approved_at timestamp with time zone,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT contract_offering_check CHECK ((effective_from <= effective_to)),
    CONSTRAINT contract_offering_check1 CHECK (((approved_by IS NULL) = (approved_at IS NULL))),
    CONSTRAINT contract_offering_check2 CHECK ((((status)::text <> ALL ((ARRAY['APPROVED'::character varying, 'RETIRED'::character varying])::text[])) OR ((approved_at IS NOT NULL) AND (approved_by <> proposed_by)))),
    CONSTRAINT contract_offering_commission_rate_check CHECK (((commission_rate >= (0)::numeric) AND (commission_rate <= (1)::numeric))),
    CONSTRAINT contract_offering_price_vnd_check CHECK (((price_vnd >= (0)::numeric) AND (price_vnd <> 'NaN'::numeric))),
    CONSTRAINT contract_offering_revision_check CHECK ((revision >= 0)),
    CONSTRAINT contract_offering_status_check CHECK (((status)::text = ANY ((ARRAY['PROPOSED'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: cruise; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    title character varying(200) NOT NULL,
    ship_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    template_id uuid,
    template_snapshot jsonb,
    departure_at timestamp with time zone NOT NULL,
    return_at timestamp with time zone NOT NULL,
    sale_open_at timestamp with time zone NOT NULL,
    sale_close_at timestamp with time zone NOT NULL,
    scope_country character varying(2) NOT NULL,
    max_passengers integer NOT NULL,
    status character varying(24) DEFAULT 'DRAFT'::character varying NOT NULL,
    sale_control character varying(16) DEFAULT 'NOT_OPEN'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    approved_by uuid,
    approved_at timestamp with time zone,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    template_version_id uuid,
    actual_departure_at timestamp with time zone,
    actual_return_at timestamp with time zone,
    started_by uuid,
    completed_by uuid,
    CONSTRAINT cruise_actual_times_check CHECK (((actual_return_at IS NULL) OR ((actual_departure_at IS NOT NULL) AND (actual_return_at >= actual_departure_at)))),
    CONSTRAINT cruise_check CHECK ((return_at > departure_at)),
    CONSTRAINT cruise_check1 CHECK (((sale_close_at > sale_open_at) AND (sale_close_at <= departure_at))),
    CONSTRAINT cruise_check2 CHECK (((approved_by IS NULL) OR (submitted_by IS NULL) OR (approved_by <> submitted_by))),
    CONSTRAINT cruise_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT cruise_max_passengers_check CHECK ((max_passengers > 0)),
    CONSTRAINT cruise_revision_check CHECK ((revision >= 0)),
    CONSTRAINT cruise_sale_control_check CHECK (((sale_control)::text = ANY ((ARRAY['NOT_OPEN'::character varying, 'OPEN'::character varying, 'SUSPENDED'::character varying, 'CLOSED'::character varying])::text[]))),
    CONSTRAINT cruise_scope_country_check CHECK (((scope_country)::text ~ '^[A-Z]{2}$'::text)),
    CONSTRAINT cruise_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING_APPROVAL'::character varying, 'APPROVED'::character varying, 'IN_PROGRESS'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT cruise_title_check CHECK ((btrim((title)::text) <> ''::text))
);


--
-- Name: cruise_cabin; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_cabin (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    ship_cabin_id uuid NOT NULL,
    cabin_type_id uuid NOT NULL,
    cabin_code character varying(60) NOT NULL,
    min_occupancy integer NOT NULL,
    max_occupancy integer NOT NULL,
    room_price_vnd bigint,
    status character varying(16) DEFAULT 'PLANNED'::character varying NOT NULL,
    ship_id uuid NOT NULL,
    CONSTRAINT cruise_cabin_check CHECK ((max_occupancy >= min_occupancy)),
    CONSTRAINT cruise_cabin_min_occupancy_check CHECK ((min_occupancy >= 1)),
    CONSTRAINT cruise_cabin_room_price_vnd_check CHECK (((room_price_vnd IS NULL) OR (room_price_vnd > 0))),
    CONSTRAINT cruise_cabin_status_check CHECK (((status)::text = ANY ((ARRAY['PLANNED'::character varying, 'FROZEN'::character varying, 'RELEASED'::character varying])::text[])))
);


--
-- Name: cruise_cabin_price; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_cabin_price (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cabin_type_id uuid NOT NULL,
    room_price_vnd bigint NOT NULL,
    frozen boolean DEFAULT false NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_cabin_price_revision_check CHECK ((revision >= 0)),
    CONSTRAINT cruise_cabin_price_room_price_vnd_check CHECK ((room_price_vnd > 0))
);


--
-- Name: cruise_cost; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_cost (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cost_group character varying(24) NOT NULL,
    cost_type character varying(32) NOT NULL,
    description character varying(300) NOT NULL,
    estimated_vnd bigint NOT NULL,
    actual_vnd bigint,
    derived_source character varying(40),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    verification_status character varying(24) DEFAULT 'MISSING'::character varying NOT NULL,
    evidence_ref character varying(500),
    submitted_by uuid,
    submitted_at timestamp with time zone,
    verified_by uuid,
    verified_at timestamp with time zone,
    return_reason character varying(500),
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT cruise_cost_actual_vnd_check CHECK (((actual_vnd IS NULL) OR (actual_vnd >= 0))),
    CONSTRAINT cruise_cost_check CHECK (((((cost_group)::text = 'MANAGEMENT'::text) AND ((cost_type)::text = ANY ((ARRAY['SHIP_CREW_RENTAL'::character varying, 'HOUSEKEEPING_RENTAL'::character varying])::text[]))) OR (((cost_group)::text = 'OPERATION'::text) AND ((cost_type)::text = ANY ((ARRAY['FUEL'::character varying, 'SHIP_PORT_FEE'::character varying, 'OTHER'::character varying])::text[]))))),
    CONSTRAINT cruise_cost_cost_group_check CHECK (((cost_group)::text = ANY ((ARRAY['MANAGEMENT'::character varying, 'OPERATION'::character varying])::text[]))),
    CONSTRAINT cruise_cost_cost_type_check CHECK (((cost_type)::text = ANY ((ARRAY['SHIP_CREW_RENTAL'::character varying, 'HOUSEKEEPING_RENTAL'::character varying, 'FUEL'::character varying, 'SHIP_PORT_FEE'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT cruise_cost_description_check CHECK ((btrim((description)::text) <> ''::text)),
    CONSTRAINT cruise_cost_estimated_vnd_check CHECK ((estimated_vnd >= 0)),
    CONSTRAINT cruise_cost_revision_check CHECK ((revision >= 0)),
    CONSTRAINT cruise_cost_verification_status_check CHECK (((verification_status)::text = ANY ((ARRAY['MISSING'::character varying, 'SUBMITTED'::character varying, 'VERIFIED'::character varying, 'RETURNED'::character varying])::text[])))
);


--
-- Name: cruise_cost_history; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_cost_history (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_cost_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    action character varying(32) NOT NULL,
    previous_actual_vnd bigint,
    new_actual_vnd bigint,
    previous_status character varying(24),
    new_status character varying(24) NOT NULL,
    evidence_ref character varying(500),
    note character varying(500),
    actor_user_id uuid NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_cost_history_action_check CHECK (((action)::text = ANY ((ARRAY['ACTUAL_SUBMITTED'::character varying, 'VERIFIED'::character varying, 'RETURNED'::character varying, 'ADJUSTED'::character varying])::text[])))
);


--
-- Name: cruise_leg; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_leg (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    seq integer NOT NULL,
    from_stop_id uuid NOT NULL,
    to_stop_id uuid NOT NULL,
    from_port_id uuid NOT NULL,
    to_port_id uuid NOT NULL,
    route_leg_version_id uuid,
    confirmed_duration_minutes_snapshot integer,
    buffer_minutes_snapshot integer,
    provenance_snapshot character varying(500),
    planned_departure_at timestamp with time zone NOT NULL,
    planned_arrival_at timestamp with time zone NOT NULL,
    route_status_snapshot character varying(24),
    route_effective_from_snapshot date,
    route_effective_to_snapshot date,
    route_ship_id_snapshot uuid,
    route_model_version_id_snapshot uuid,
    CONSTRAINT cruise_leg_buffer_minutes_snapshot_check CHECK (((buffer_minutes_snapshot IS NULL) OR (buffer_minutes_snapshot >= 0))),
    CONSTRAINT cruise_leg_check CHECK ((planned_arrival_at > planned_departure_at)),
    CONSTRAINT cruise_leg_check1 CHECK ((from_stop_id <> to_stop_id)),
    CONSTRAINT cruise_leg_confirmed_duration_minutes_snapshot_check CHECK (((confirmed_duration_minutes_snapshot IS NULL) OR (confirmed_duration_minutes_snapshot > 0))),
    CONSTRAINT cruise_leg_seq_check CHECK ((seq > 0))
);


--
-- Name: cruise_lifecycle_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_lifecycle_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    event_type character varying(24) NOT NULL,
    from_status character varying(24) NOT NULL,
    to_status character varying(24) NOT NULL,
    actor_user_id uuid NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    note character varying(400),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_lifecycle_event_event_type_check CHECK (((event_type)::text = ANY ((ARRAY['START'::character varying, 'COMPLETE'::character varying])::text[])))
);


--
-- Name: cruise_manager; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_manager (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    manager_user_id uuid NOT NULL,
    assigned_by uuid NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    active boolean DEFAULT true NOT NULL,
    assignment_type character varying(32) DEFAULT 'ACTIVITY_SERVICE_MANAGER'::character varying NOT NULL,
    revoked_at timestamp with time zone,
    revoked_by uuid,
    CONSTRAINT cruise_manager_assignment_type_check CHECK (((assignment_type)::text = ANY ((ARRAY['CRUISE_MANAGER'::character varying, 'ACTIVITY_SERVICE_MANAGER'::character varying, 'STAFF_MANAGER'::character varying])::text[])))
);


--
-- Name: cruise_offering; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_offering (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    placement_id uuid,
    source_kind character varying(24) NOT NULL,
    supplier_id uuid,
    contract_id uuid,
    rate_id uuid,
    menu_id uuid,
    offering_name character varying(200) NOT NULL,
    price_per_passenger_vnd bigint NOT NULL,
    commission_rate numeric(6,5) NOT NULL,
    frozen boolean DEFAULT false NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    offering_capacity_limit integer,
    shore_terms_snapshot jsonb,
    coverage_mode character varying(24) DEFAULT 'FULL_VOYAGE'::character varying NOT NULL,
    benefit_category_snapshot character varying(24),
    description_snapshot text,
    location_summary_snapshot character varying(300),
    usage_conditions_snapshot character varying(2000),
    benefit_snapshot_provenance character varying(24),
    ship_area_id_snapshot uuid,
    model_area_id_snapshot uuid,
    deck_code_snapshot character varying(60),
    availability_mode_snapshot character varying(32),
    availability_timezone_snapshot character varying(64),
    availability_windows_snapshot jsonb,
    availability_summary_snapshot character varying(1000),
    CONSTRAINT cruise_offering_availability_mode_snapshot_check CHECK (((availability_mode_snapshot IS NULL) OR ((availability_mode_snapshot)::text = ANY ((ARRAY['UNCONFIGURED'::character varying, 'FIXED_DAILY_WINDOWS'::character varying, 'UNRESTRICTED_DAILY'::character varying, 'PROGRAM_DETERMINED'::character varying])::text[])))),
    CONSTRAINT cruise_offering_benefit_category_snapshot_check CHECK (((benefit_category_snapshot IS NULL) OR ((benefit_category_snapshot)::text = ANY ((ARRAY['ONBOARD_SERVICE'::character varying, 'ONBOARD_ACTIVITY'::character varying, 'SHORE_ACTIVITY'::character varying, 'SHIP_INCLUDED'::character varying])::text[])))),
    CONSTRAINT cruise_offering_benefit_snapshot_provenance_check CHECK (((benefit_snapshot_provenance IS NULL) OR ((benefit_snapshot_provenance)::text = ANY ((ARRAY['APPROVAL_FREEZE'::character varying, 'V32_BACKFILL'::character varying])::text[])))),
    CONSTRAINT cruise_offering_check CHECK ((((source_kind)::text <> 'SHIP_INCLUDED'::text) OR ((supplier_id IS NULL) AND (contract_id IS NULL) AND (rate_id IS NULL) AND (price_per_passenger_vnd = 0) AND (commission_rate = (0)::numeric)))),
    CONSTRAINT cruise_offering_commission_rate_check CHECK (((commission_rate >= (0)::numeric) AND (commission_rate <= (1)::numeric))),
    CONSTRAINT cruise_offering_coverage_mode_check CHECK (((coverage_mode)::text = ANY ((ARRAY['FULL_VOYAGE'::character varying, 'SCHEDULED_WINDOWS'::character varying])::text[]))),
    CONSTRAINT cruise_offering_offering_capacity_limit_check CHECK (((offering_capacity_limit IS NULL) OR (offering_capacity_limit > 0))),
    CONSTRAINT cruise_offering_offering_name_check CHECK ((btrim((offering_name)::text) <> ''::text)),
    CONSTRAINT cruise_offering_price_per_passenger_vnd_check CHECK ((price_per_passenger_vnd >= 0)),
    CONSTRAINT cruise_offering_source_kind_check CHECK (((source_kind)::text = ANY ((ARRAY['COMMERCIAL'::character varying, 'SHIP_INCLUDED'::character varying])::text[])))
);


--
-- Name: cruise_port; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_port (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    seq integer NOT NULL,
    port_id uuid NOT NULL,
    country_code character varying(2) NOT NULL,
    arrival_at timestamp with time zone NOT NULL,
    departure_at timestamp with time zone NOT NULL,
    ship_port_fee_vnd bigint NOT NULL,
    earliest_disembark_at timestamp with time zone,
    all_aboard_deadline_at timestamp with time zone,
    shore_access_applicable boolean DEFAULT true NOT NULL,
    disembark_prep_minutes integer,
    all_aboard_buffer_minutes integer,
    timing_source_ref character varying(300),
    CONSTRAINT cruise_port_all_aboard_before_dep_chk CHECK (((all_aboard_deadline_at IS NULL) OR (all_aboard_deadline_at <= departure_at))),
    CONSTRAINT cruise_port_all_aboard_buffer_minutes_check CHECK (((all_aboard_buffer_minutes IS NULL) OR (all_aboard_buffer_minutes >= 0))),
    CONSTRAINT cruise_port_check CHECK ((departure_at >= arrival_at)),
    CONSTRAINT cruise_port_country_code_check CHECK (((country_code)::text ~ '^[A-Z]{2}$'::text)),
    CONSTRAINT cruise_port_disembark_after_arrival_chk CHECK (((earliest_disembark_at IS NULL) OR (earliest_disembark_at >= arrival_at))),
    CONSTRAINT cruise_port_disembark_prep_minutes_check CHECK (((disembark_prep_minutes IS NULL) OR (disembark_prep_minutes >= 0))),
    CONSTRAINT cruise_port_seq_check CHECK ((seq >= 1)),
    CONSTRAINT cruise_port_ship_port_fee_vnd_check CHECK ((ship_port_fee_vnd >= 0)),
    CONSTRAINT cruise_port_shore_window_order_chk CHECK (((earliest_disembark_at IS NULL) OR (all_aboard_deadline_at IS NULL) OR (earliest_disembark_at <= all_aboard_deadline_at)))
);


--
-- Name: cruise_regulation; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_regulation (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    regulation_id uuid NOT NULL,
    regulation_code character varying(60) NOT NULL,
    regulation_version integer NOT NULL,
    scope_kind character varying(16) NOT NULL,
    title character varying(200) NOT NULL,
    body text NOT NULL,
    CONSTRAINT cruise_regulation_regulation_version_check CHECK ((regulation_version >= 1)),
    CONSTRAINT cruise_regulation_scope_kind_check CHECK (((scope_kind)::text = ANY ((ARRAY['COMMON'::character varying, 'SPECIFIC'::character varying])::text[])))
);


--
-- Name: cruise_review_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_review_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    decision character varying(16) NOT NULL,
    actor_user_id uuid NOT NULL,
    reviewed_revision bigint NOT NULL,
    reason character varying(1000),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_review_event_check CHECK ((((decision)::text <> 'RETURNED'::text) OR (NULLIF(btrim((reason)::text), ''::text) IS NOT NULL))),
    CONSTRAINT cruise_review_event_decision_check CHECK (((decision)::text = ANY ((ARRAY['SUBMITTED'::character varying, 'APPROVED'::character varying, 'RETURNED'::character varying])::text[]))),
    CONSTRAINT cruise_review_event_reviewed_revision_check CHECK ((reviewed_revision >= 0))
);


--
-- Name: cruise_sync_audit_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_sync_audit_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    event_type character varying(32) NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_user_id uuid,
    device_id uuid,
    source_id uuid,
    review_id uuid,
    detail_json jsonb,
    note character varying(500),
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_sync_audit_event_actor_type_check CHECK (((actor_type)::text = ANY ((ARRAY['DEVICE'::character varying, 'HUMAN'::character varying, 'SYSTEM'::character varying])::text[]))),
    CONSTRAINT cruise_sync_audit_event_event_type_check CHECK (((event_type)::text = ANY ((ARRAY['INVENTORY_FROZEN'::character varying, 'ZERO_SOURCES_VERIFIED'::character varying, 'SOURCE_ACKNOWLEDGED'::character varying, 'SOURCE_INVALIDATED'::character varying, 'SOURCE_DIAGNOSTIC'::character varying, 'REVIEW_RESOLVED'::character varying, 'SYNC_CLOSED'::character varying, 'SYNC_REOPENED'::character varying])::text[])))
);


--
-- Name: cruise_sync_source; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_sync_source (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    source_type character varying(16) NOT NULL,
    device_id uuid,
    actor_user_id uuid,
    latest_session_id uuid,
    latest_snapshot_id uuid,
    source_status character varying(24) DEFAULT 'EXPECTED'::character varying NOT NULL,
    declared_event_count integer,
    declared_event_ids jsonb,
    manifest_checksum character varying(64),
    acknowledged_at timestamp with time zone,
    diagnostic_note character varying(500),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    origin_kind character varying(24) DEFAULT 'SESSION_REGISTERED'::character varying NOT NULL,
    preparation_placement_id uuid,
    CONSTRAINT cruise_sync_source_check CHECK (((((source_type)::text = 'DEVICE'::text) AND (device_id IS NOT NULL) AND (actor_user_id IS NULL)) OR (((source_type)::text = 'HUMAN'::text) AND (actor_user_id IS NOT NULL) AND (device_id IS NULL)))),
    CONSTRAINT cruise_sync_source_declared_event_count_check CHECK (((declared_event_count IS NULL) OR (declared_event_count >= 0))),
    CONSTRAINT cruise_sync_source_origin_kind_check CHECK (((origin_kind)::text = ANY ((ARRAY['PREPARATION_FROZEN'::character varying, 'SESSION_REGISTERED'::character varying])::text[]))),
    CONSTRAINT cruise_sync_source_source_status_check CHECK (((source_status)::text = ANY ((ARRAY['EXPECTED'::character varying, 'UPLOADING'::character varying, 'RECONCILED'::character varying, 'MISSING_DIAGNOSTIC'::character varying])::text[]))),
    CONSTRAINT cruise_sync_source_source_type_check CHECK (((source_type)::text = ANY ((ARRAY['DEVICE'::character varying, 'HUMAN'::character varying])::text[])))
);


--
-- Name: cruise_sync_state; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_sync_state (
    cruise_id uuid NOT NULL,
    sync_status character varying(24) DEFAULT 'NOT_STARTED'::character varying NOT NULL,
    closed_at timestamp with time zone,
    closed_by uuid,
    closure_note character varying(500),
    reopened_at timestamp with time zone,
    reopened_by uuid,
    reopen_reason character varying(500),
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    source_inventory_status character varying(32) DEFAULT 'FROZEN'::character varying NOT NULL,
    inventory_frozen_at timestamp with time zone,
    inventory_frozen_by uuid,
    inventory_note character varying(500),
    CONSTRAINT cruise_sync_state_source_inventory_status_check CHECK (((source_inventory_status)::text = ANY ((ARRAY['FROZEN'::character varying, 'VERIFIED_ZERO_SOURCES'::character varying, 'LEGACY_PRE_V36'::character varying, 'LEGACY_V35_SESSION_ONLY'::character varying])::text[]))),
    CONSTRAINT cruise_sync_state_sync_status_check CHECK (((sync_status)::text = ANY ((ARRAY['NOT_STARTED'::character varying, 'COLLECTING'::character varying, 'AWAITING_SYNC'::character varying, 'REVIEW_REQUIRED'::character varying, 'READY_TO_CLOSE'::character varying, 'CLOSED'::character varying])::text[])))
);


--
-- Name: cruise_team; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_team (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    team_role character varying(32) NOT NULL,
    supplier_id uuid NOT NULL,
    supplier_team_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    headcount_info integer NOT NULL,
    billable_days integer NOT NULL,
    day_rate_vnd bigint NOT NULL,
    total_cost_vnd bigint NOT NULL,
    valid_from date NOT NULL,
    valid_to date NOT NULL,
    frozen boolean DEFAULT false NOT NULL,
    assigned_by uuid NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_team_billable_days_check CHECK ((billable_days > 0)),
    CONSTRAINT cruise_team_check CHECK ((total_cost_vnd = (billable_days * day_rate_vnd))),
    CONSTRAINT cruise_team_check1 CHECK ((valid_to >= valid_from)),
    CONSTRAINT cruise_team_day_rate_vnd_check CHECK ((day_rate_vnd > 0)),
    CONSTRAINT cruise_team_headcount_info_check CHECK ((headcount_info > 0)),
    CONSTRAINT cruise_team_team_role_check CHECK (((team_role)::text = ANY ((ARRAY['SHIP_CREW'::character varying, 'HOUSEKEEPING_CREW'::character varying])::text[])))
);


--
-- Name: cruise_template; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_template (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    duration_days integer NOT NULL,
    itinerary_snapshot jsonb DEFAULT '[]'::jsonb NOT NULL,
    standard_regulation_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_template_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT cruise_template_duration_days_check CHECK (((duration_days >= 1) AND (duration_days <= 30))),
    CONSTRAINT cruise_template_itinerary_snapshot_check CHECK ((jsonb_typeof(itinerary_snapshot) = 'array'::text)),
    CONSTRAINT cruise_template_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT cruise_template_revision_check CHECK ((revision >= 0)),
    CONSTRAINT cruise_template_standard_regulation_ids_check CHECK ((jsonb_typeof(standard_regulation_ids) = 'array'::text)),
    CONSTRAINT cruise_template_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: cruise_template_version; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.cruise_template_version (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_id uuid NOT NULL,
    version integer NOT NULL,
    duration_days integer NOT NULL,
    duration_nights integer NOT NULL,
    stops_json jsonb NOT NULL,
    legs_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    standard_regulation_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    source_reference character varying(500),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cruise_template_version_check CHECK (((duration_nights >= 0) AND (duration_nights <= duration_days))),
    CONSTRAINT cruise_template_version_duration_days_check CHECK (((duration_days >= 1) AND (duration_days <= 30))),
    CONSTRAINT cruise_template_version_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT cruise_template_version_version_check CHECK ((version > 0))
);


--
-- Name: destination; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.destination (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    port_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    details character varying(2000),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT destination_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT destination_name_check CHECK ((btrim((name)::text) <> ''::text))
);


--
-- Name: email_notification_outbox; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.email_notification_outbox (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    dedupe_key character varying(120) NOT NULL,
    booking_id uuid,
    recipient_email character varying(254) NOT NULL,
    template_type character varying(48) NOT NULL,
    subject character varying(200) NOT NULL,
    sanitized_payload jsonb DEFAULT '{}'::jsonb NOT NULL,
    status character varying(24) DEFAULT 'PENDING'::character varying NOT NULL,
    retry_count integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    last_attempt_at timestamp with time zone,
    sent_at timestamp with time zone,
    last_error character varying(400),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT email_notification_outbox_retry_count_check CHECK ((retry_count >= 0)),
    CONSTRAINT email_notification_outbox_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SENT'::character varying, 'FAILED_RETRYABLE'::character varying, 'FAILED_PERMANENT'::character varying])::text[])))
);


--
-- Name: fleet_capability; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.fleet_capability (
    user_id uuid NOT NULL,
    capability character varying(32) NOT NULL,
    granted_at timestamp with time zone DEFAULT now() NOT NULL,
    granted_by uuid,
    CONSTRAINT fleet_capability_capability_check CHECK (((capability)::text = ANY ((ARRAY['FLEET_MODEL_PROVISION'::character varying, 'FLEET_MODEL_VERSION'::character varying, 'SHIP_PROVISION'::character varying, 'SHIP_MANAGER_ASSIGN'::character varying, 'SHIP_MANAGER_REASSIGN'::character varying, 'SHIP_DECOMMISSION'::character varying])::text[])))
);


--
-- Name: fleet_maintenance_block; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.fleet_maintenance_block (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    scope_type character varying(16) NOT NULL,
    ship_cabin_id uuid,
    ship_area_id uuid,
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    reason character varying(1000) NOT NULL,
    status character varying(16) DEFAULT 'SCHEDULED'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    cancelled_by uuid,
    cancelled_at timestamp with time zone,
    CONSTRAINT fleet_maintenance_block_check CHECK ((ends_at > starts_at)),
    CONSTRAINT fleet_maintenance_block_check1 CHECK (((((scope_type)::text = 'SHIP'::text) AND (ship_cabin_id IS NULL) AND (ship_area_id IS NULL)) OR (((scope_type)::text = 'CABIN'::text) AND (ship_cabin_id IS NOT NULL) AND (ship_area_id IS NULL)) OR (((scope_type)::text = 'AREA'::text) AND (ship_cabin_id IS NULL) AND (ship_area_id IS NOT NULL)))),
    CONSTRAINT fleet_maintenance_block_check2 CHECK ((((status)::text = 'CANCELLED'::text) = ((cancelled_at IS NOT NULL) AND (cancelled_by IS NOT NULL)))),
    CONSTRAINT fleet_maintenance_block_reason_check CHECK ((btrim((reason)::text) <> ''::text)),
    CONSTRAINT fleet_maintenance_block_revision_check CHECK ((revision >= 0)),
    CONSTRAINT fleet_maintenance_block_scope_type_check CHECK (((scope_type)::text = ANY ((ARRAY['SHIP'::character varying, 'CABIN'::character varying, 'AREA'::character varying])::text[]))),
    CONSTRAINT fleet_maintenance_block_status_check CHECK (((status)::text = ANY ((ARRAY['SCHEDULED'::character varying, 'CANCELLED'::character varying])::text[])))
);


--
-- Name: identity_verification_challenge; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.identity_verification_challenge (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    user_id uuid NOT NULL,
    purpose character varying(32) NOT NULL,
    target_ref_id uuid,
    channel character varying(16) NOT NULL,
    destination_masked character varying(120) NOT NULL,
    code_hash character varying(64) NOT NULL,
    attempt_count integer DEFAULT 0 NOT NULL,
    max_attempts integer DEFAULT 5 NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    verified_at timestamp with time zone,
    consumed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT identity_verification_challenge_attempt_count_check CHECK ((attempt_count >= 0)),
    CONSTRAINT identity_verification_challenge_channel_check CHECK (((channel)::text = ANY ((ARRAY['PHONE_OTP'::character varying, 'EMAIL_OTP'::character varying])::text[]))),
    CONSTRAINT identity_verification_challenge_max_attempts_check CHECK ((max_attempts >= 1)),
    CONSTRAINT identity_verification_challenge_purpose_check CHECK (((purpose)::text = ANY ((ARRAY['ACTIVATION_VERIFY'::character varying, 'BOOKING_CLAIM'::character varying, 'PASSWORD_RECOVERY'::character varying, 'EMAIL_VERIFY'::character varying])::text[]))),
    CONSTRAINT identity_verification_challenge_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'VERIFIED'::character varying, 'CONSUMED'::character varying, 'EXPIRED'::character varying, 'LOCKED'::character varying])::text[])))
);


--
-- Name: identity_write_lock; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.identity_write_lock (
    id integer NOT NULL,
    revision bigint NOT NULL,
    CONSTRAINT identity_write_lock_id_check CHECK ((id = 1))
);


--
-- Name: inspection_checklist_template; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.inspection_checklist_template (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    version integer NOT NULL,
    name character varying(200) NOT NULL,
    t3_policy character varying(32) DEFAULT 'HOURS_72'::character varying NOT NULL,
    t3_policy_confirmed boolean DEFAULT false NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    source_reference character varying(500),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT inspection_checklist_template_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT inspection_checklist_template_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT inspection_checklist_template_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT inspection_checklist_template_t3_policy_check CHECK (((t3_policy)::text = ANY ((ARRAY['CALENDAR_DAYS_3_VN'::character varying, 'HOURS_72'::character varying])::text[]))),
    CONSTRAINT inspection_checklist_template_version_check CHECK ((version > 0))
);


--
-- Name: inspection_checklist_template_item; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.inspection_checklist_template_item (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    template_id uuid NOT NULL,
    item_code character varying(60) NOT NULL,
    label character varying(200) NOT NULL,
    mandatory boolean DEFAULT true NOT NULL,
    seq integer NOT NULL,
    CONSTRAINT inspection_checklist_template_item_item_code_check CHECK (((item_code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT inspection_checklist_template_item_label_check CHECK ((btrim((label)::text) <> ''::text)),
    CONSTRAINT inspection_checklist_template_item_seq_check CHECK ((seq > 0))
);


--
-- Name: itinerary_change_audit; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.itinerary_change_audit (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    actor_id uuid NOT NULL,
    action_type character varying(48) NOT NULL,
    before_revision bigint NOT NULL,
    after_revision bigint NOT NULL,
    before_snapshot jsonb NOT NULL,
    after_snapshot jsonb NOT NULL,
    reason character varying(1000),
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: offering; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.offering (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    supplier_id uuid,
    source_type character varying(20) NOT NULL,
    kind character varying(16) NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    description text,
    location_type character varying(16) NOT NULL,
    capacity integer,
    duration_minutes integer,
    requires_reservation boolean NOT NULL,
    status character varying(16) DEFAULT 'DRAFT'::character varying NOT NULL,
    created_by uuid NOT NULL,
    updated_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT offering_capacity_check CHECK ((capacity > 0)),
    CONSTRAINT offering_check CHECK (((((source_type)::text = 'SUPPLIER'::text) AND (supplier_id IS NOT NULL)) OR (((source_type)::text = 'SHIP_INCLUDED'::text) AND (supplier_id IS NULL) AND ((kind)::text = 'ACTIVITY'::text) AND ((location_type)::text = 'ONBOARD'::text)))),
    CONSTRAINT offering_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT offering_duration_minutes_check CHECK ((duration_minutes > 0)),
    CONSTRAINT offering_kind_check CHECK (((kind)::text = ANY ((ARRAY['SERVICE'::character varying, 'ACTIVITY'::character varying])::text[]))),
    CONSTRAINT offering_location_type_check CHECK (((location_type)::text = ANY ((ARRAY['ONBOARD'::character varying, 'ONSHORE'::character varying])::text[]))),
    CONSTRAINT offering_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT offering_revision_check CHECK ((revision >= 0)),
    CONSTRAINT offering_source_type_check CHECK (((source_type)::text = ANY ((ARRAY['SUPPLIER'::character varying, 'SHIP_INCLUDED'::character varying])::text[]))),
    CONSTRAINT offering_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT shore_offering_requires_activity CHECK ((((location_type)::text <> 'ONSHORE'::text) OR ((kind)::text = 'ACTIVITY'::text)))
);


--
-- Name: offering_placement; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.offering_placement (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    offering_id uuid NOT NULL,
    ship_id uuid,
    ship_area_id uuid,
    destination_id uuid,
    operating_conditions character varying(2000),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    availability_mode character varying(32) DEFAULT 'UNCONFIGURED'::character varying NOT NULL,
    availability_timezone character varying(64) DEFAULT 'Asia/Ho_Chi_Minh'::character varying NOT NULL,
    availability_windows_json jsonb,
    availability_notes character varying(2000),
    CONSTRAINT offering_placement_availability_mode_check CHECK (((availability_mode)::text = ANY ((ARRAY['UNCONFIGURED'::character varying, 'FIXED_DAILY_WINDOWS'::character varying, 'UNRESTRICTED_DAILY'::character varying, 'PROGRAM_DETERMINED'::character varying])::text[]))),
    CONSTRAINT offering_placement_availability_windows_check CHECK (((((availability_mode)::text = 'FIXED_DAILY_WINDOWS'::text) AND (availability_windows_json IS NOT NULL) AND (jsonb_typeof(availability_windows_json) = 'array'::text) AND (jsonb_array_length(availability_windows_json) > 0)) OR (((availability_mode)::text <> 'FIXED_DAILY_WINDOWS'::text) AND (availability_windows_json IS NULL)))),
    CONSTRAINT offering_placement_check CHECK ((((ship_id IS NOT NULL) AND (ship_area_id IS NOT NULL) AND (destination_id IS NULL)) OR ((ship_id IS NULL) AND (ship_area_id IS NULL) AND (destination_id IS NOT NULL)))),
    CONSTRAINT offering_placement_revision_check CHECK ((revision >= 0)),
    CONSTRAINT offering_placement_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: offering_window; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.offering_window (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    cruise_port_id uuid,
    seq integer NOT NULL,
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    capacity integer NOT NULL,
    CONSTRAINT offering_window_capacity_check CHECK ((capacity > 0)),
    CONSTRAINT offering_window_check CHECK ((ends_at > starts_at)),
    CONSTRAINT offering_window_seq_check CHECK ((seq >= 1))
);


--
-- Name: offline_event_inbox; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.offline_event_inbox (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    client_event_id uuid NOT NULL,
    session_id uuid,
    cruise_id uuid NOT NULL,
    event_type character varying(32) NOT NULL,
    payload_fingerprint character varying(64) NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    status character varying(24) NOT NULL,
    note character varying(400),
    snapshot_id uuid,
    actor_type character varying(16),
    device_id uuid,
    actor_user_id uuid,
    reason_code character varying(64),
    domain_entity_id uuid,
    normalized_payload jsonb,
    is_legacy_v34 boolean DEFAULT false NOT NULL,
    resolution_status character varying(24),
    resolved_by uuid,
    resolved_at timestamp with time zone,
    resolution_note character varying(500),
    CONSTRAINT offline_event_inbox_event_type_check CHECK (((event_type)::text = ANY ((ARRAY['SERVICE_USAGE'::character varying, 'ACTIVITY_ATTENDANCE'::character varying, 'CHECK_IN'::character varying])::text[]))),
    CONSTRAINT offline_event_inbox_resolution_status_check CHECK (((resolution_status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED_REPROCESSED'::character varying, 'REJECTED_CLOSED'::character varying])::text[]))),
    CONSTRAINT offline_event_inbox_status_check CHECK (((status)::text = ANY ((ARRAY['ACCEPTED'::character varying, 'DUPLICATE'::character varying, 'REJECTED'::character varying, 'NEEDS_REVIEW'::character varying])::text[])))
);


--
-- Name: offline_operational_snapshot; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.offline_operational_snapshot (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    actor_type character varying(16) NOT NULL,
    device_id uuid,
    actor_user_id uuid,
    pos_placement_id uuid,
    snapshot_version bigint NOT NULL,
    payload_json jsonb NOT NULL,
    payload_checksum character varying(64) NOT NULL,
    server_signature character varying(512) NOT NULL,
    capture_valid_from timestamp with time zone NOT NULL,
    capture_valid_until timestamp with time zone NOT NULL,
    issued_at timestamp with time zone DEFAULT now() NOT NULL,
    canonical_payload text,
    signature_algorithm character varying(32) DEFAULT 'HMAC-SHA256'::character varying NOT NULL,
    signing_key_id character varying(64) DEFAULT 'legacy-v35-hmac'::character varying NOT NULL,
    CONSTRAINT offline_operational_snapshot_actor_type_check CHECK (((actor_type)::text = ANY ((ARRAY['DEVICE'::character varying, 'HUMAN'::character varying])::text[]))),
    CONSTRAINT offline_operational_snapshot_check CHECK ((capture_valid_until > capture_valid_from)),
    CONSTRAINT offline_operational_snapshot_check1 CHECK (((((actor_type)::text = 'DEVICE'::text) AND (device_id IS NOT NULL) AND (actor_user_id IS NULL)) OR (((actor_type)::text = 'HUMAN'::text) AND (actor_user_id IS NOT NULL) AND (device_id IS NULL)))),
    CONSTRAINT offline_operational_snapshot_snapshot_version_check CHECK ((snapshot_version >= 1))
);


--
-- Name: offline_session; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.offline_session (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    actor_type character varying(16) NOT NULL,
    actor_user_id uuid,
    device_id uuid,
    cruise_id uuid NOT NULL,
    session_token_hash character varying(64) NOT NULL,
    snapshot_version bigint DEFAULT 1 NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    issued_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    last_sync_at timestamp with time zone,
    snapshot_id uuid,
    capture_valid_from timestamp with time zone,
    capture_valid_until timestamp with time zone,
    upload_valid_until timestamp with time zone,
    revoked_at timestamp with time zone,
    revoked_reason character varying(200),
    CONSTRAINT offline_session_actor_type_check CHECK (((actor_type)::text = ANY ((ARRAY['HUMAN'::character varying, 'DEVICE'::character varying])::text[]))),
    CONSTRAINT offline_session_check CHECK ((expires_at > issued_at)),
    CONSTRAINT offline_session_check1 CHECK (((((actor_type)::text = 'HUMAN'::text) AND (actor_user_id IS NOT NULL) AND (device_id IS NULL)) OR (((actor_type)::text = 'DEVICE'::text) AND (device_id IS NOT NULL) AND (actor_user_id IS NULL)))),
    CONSTRAINT offline_session_snapshot_version_check CHECK ((snapshot_version >= 1)),
    CONSTRAINT offline_session_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'EXPIRED'::character varying])::text[])))
);


--
-- Name: passenger_checkin_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.passenger_checkin_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    action character varying(16) NOT NULL,
    source character varying(24) DEFAULT 'ONLINE'::character varying NOT NULL,
    actor_user_id uuid NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    note character varying(400),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT passenger_checkin_event_action_check CHECK (((action)::text = ANY ((ARRAY['CHECK_IN'::character varying, 'REVERSAL'::character varying])::text[]))),
    CONSTRAINT passenger_checkin_event_source_check CHECK (((source)::text = ANY ((ARRAY['ONLINE'::character varying, 'OFFLINE_SYNC'::character varying])::text[])))
);


--
-- Name: passenger_entitlement; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.passenger_entitlement (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    entitlement_source character varying(24) NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    valid_from timestamp with time zone NOT NULL,
    valid_to timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT entitlement_valid_window_check CHECK ((valid_to > valid_from)),
    CONSTRAINT passenger_entitlement_entitlement_source_check CHECK (((entitlement_source)::text = ANY ((ARRAY['SERVICE_PACKAGE'::character varying, 'SHIP_INCLUDED'::character varying])::text[]))),
    CONSTRAINT passenger_entitlement_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying])::text[])))
);


--
-- Name: passenger_profile; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.passenger_profile (
    user_id uuid NOT NULL,
    full_name character varying(200),
    date_of_birth date,
    nationality character varying(2),
    personal_email character varying(254),
    email_verified boolean DEFAULT false NOT NULL,
    email_verified_at timestamp with time zone,
    revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT passenger_profile_nationality_check CHECK (((nationality IS NULL) OR ((nationality)::text ~ '^[A-Z]{2}$'::text))),
    CONSTRAINT passenger_profile_revision_check CHECK ((revision >= 0))
);


--
-- Name: passenger_provisioning_task; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.passenger_provisioning_task (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    status character varying(24) DEFAULT 'PENDING'::character varying NOT NULL,
    attempt_count integer DEFAULT 0 NOT NULL,
    last_error character varying(400),
    last_attempt_at timestamp with time zone,
    completed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT passenger_provisioning_task_attempt_count_check CHECK ((attempt_count >= 0)),
    CONSTRAINT passenger_provisioning_task_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'COMPLETED'::character varying, 'FAILED_RETRYABLE'::character varying])::text[])))
);


--
-- Name: passenger_qr_credential; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.passenger_qr_credential (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    token_hash character varying(64) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    issued_by uuid NOT NULL,
    issued_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT passenger_qr_credential_check CHECK ((expires_at > issued_at)),
    CONSTRAINT passenger_qr_credential_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'ROTATED'::character varying])::text[])))
);


--
-- Name: payment_instruction; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.payment_instruction (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    booking_id uuid NOT NULL,
    provider character varying(24) DEFAULT 'SEPAY'::character varying NOT NULL,
    bank_name character varying(60) NOT NULL,
    account_number_masked character varying(40) NOT NULL,
    account_name character varying(120) NOT NULL,
    payment_reference character varying(64) NOT NULL,
    expected_amount_vnd bigint NOT NULL,
    currency character varying(3) DEFAULT 'VND'::character varying NOT NULL,
    qr_url text NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    status character varying(24) DEFAULT 'PENDING'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT payment_instruction_currency_check CHECK (((currency)::text = 'VND'::text)),
    CONSTRAINT payment_instruction_expected_amount_vnd_check CHECK ((expected_amount_vnd > 0)),
    CONSTRAINT payment_instruction_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'PAID'::character varying, 'EXPIRED'::character varying, 'CANCELLED'::character varying, 'EXCEPTION'::character varying])::text[])))
);


--
-- Name: payment_provider_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.payment_provider_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    provider character varying(24) DEFAULT 'SEPAY'::character varying NOT NULL,
    provider_event_id character varying(120) NOT NULL,
    bank_reference_code character varying(120),
    transfer_type character varying(16) NOT NULL,
    receiving_account character varying(40),
    currency character varying(8) DEFAULT 'VND'::character varying NOT NULL,
    amount_vnd bigint NOT NULL,
    extracted_reference character varying(64),
    content text,
    transaction_at timestamp with time zone,
    matched_booking_id uuid,
    processing_status character varying(32) NOT NULL,
    processing_note character varying(400),
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    payload_fingerprint character varying(64),
    CONSTRAINT payment_provider_event_processing_status_check CHECK (((processing_status)::text = ANY ((ARRAY['RECEIVED'::character varying, 'MATCHED_CONFIRMED'::character varying, 'DUPLICATE'::character varying, 'UNMATCHED'::character varying, 'AMOUNT_MISMATCH'::character varying, 'EXPIRED_OR_CANCELLED'::character varying, 'IGNORED_OUTGOING'::character varying])::text[])))
);


--
-- Name: payment_reconciliation; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.payment_reconciliation (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    provider_event_id uuid NOT NULL,
    booking_id uuid,
    exception_type character varying(32) NOT NULL,
    received_amount_vnd bigint NOT NULL,
    expected_amount_vnd bigint,
    refund_required boolean DEFAULT true NOT NULL,
    status character varying(24) DEFAULT 'OPEN'::character varying NOT NULL,
    resolution_note character varying(500),
    resolved_by uuid,
    resolved_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT payment_reconciliation_exception_type_check CHECK (((exception_type)::text = ANY ((ARRAY['UNMATCHED'::character varying, 'UNDERPAID'::character varying, 'OVERPAID'::character varying, 'LATE_AFTER_EXPIRY'::character varying, 'BOOKING_CANCELLED'::character varying, 'DUPLICATE_PAYMENT'::character varying, 'CRUISE_CANCELLED_PAID'::character varying])::text[]))),
    CONSTRAINT payment_reconciliation_received_amount_vnd_check CHECK ((received_amount_vnd >= 0)),
    CONSTRAINT payment_reconciliation_status_check CHECK (((status)::text = ANY ((ARRAY['OPEN'::character varying, 'RESOLVED'::character varying, 'REFUND_PENDING'::character varying])::text[])))
);


--
-- Name: port; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.port (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    country_code character varying(2) NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    point_kind character varying(24) DEFAULT 'PORT'::character varying NOT NULL,
    shore_access_confirmed boolean DEFAULT true NOT NULL,
    latitude numeric(9,6),
    longitude numeric(9,6),
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    source_reference character varying(500),
    confirmed_by_external character varying(200),
    confirmed_at timestamp with time zone,
    revision bigint DEFAULT 1 NOT NULL,
    updated_by uuid,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT port_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT port_coordinates_pair_and_nonzero_chk CHECK ((((latitude IS NULL) AND (longitude IS NULL)) OR ((latitude IS NOT NULL) AND (longitude IS NOT NULL) AND (NOT ((latitude = (0)::numeric) AND (longitude = (0)::numeric)))))),
    CONSTRAINT port_country_code_check CHECK (((country_code)::text ~ '^[A-Z]{2}$'::text)),
    CONSTRAINT port_latitude_check CHECK (((latitude IS NULL) OR ((latitude >= ('-90'::integer)::numeric) AND (latitude <= (90)::numeric)))),
    CONSTRAINT port_longitude_check CHECK (((longitude IS NULL) OR ((longitude >= ('-180'::integer)::numeric) AND (longitude <= (180)::numeric)))),
    CONSTRAINT port_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT port_point_kind_check CHECK (((point_kind)::text = ANY ((ARRAY['PORT'::character varying, 'ANCHORAGE'::character varying, 'WAYPOINT'::character varying])::text[]))),
    CONSTRAINT port_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT port_waypoint_no_shore_access_chk CHECK ((((point_kind)::text <> 'WAYPOINT'::text) OR (shore_access_confirmed = false)))
);


--
-- Name: pos_device; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.pos_device (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    serial_number character varying(60) NOT NULL,
    device_type character varying(60) NOT NULL,
    device_model character varying(200),
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT pos_device_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT pos_device_device_type_check CHECK (((device_type)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT pos_device_revision_check CHECK ((revision >= 0)),
    CONSTRAINT pos_device_serial_number_check CHECK (((serial_number)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT pos_device_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: pos_device_credential; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.pos_device_credential (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    secret_hash character varying(64) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    issued_by uuid NOT NULL,
    issued_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    CONSTRAINT pos_device_credential_check CHECK ((expires_at > issued_at)),
    CONSTRAINT pos_device_credential_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying, 'ROTATED'::character varying])::text[])))
);


--
-- Name: pos_device_offering_scope; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.pos_device_offering_scope (
    device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    assigned_by uuid NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: pos_placement; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.pos_placement (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    ship_area_id uuid NOT NULL,
    placed_at timestamp with time zone NOT NULL,
    placed_by uuid NOT NULL,
    released_at timestamp with time zone,
    released_by uuid,
    CONSTRAINT pos_placement_check CHECK (((released_at IS NULL) = (released_by IS NULL))),
    CONSTRAINT pos_placement_check1 CHECK (((released_at IS NULL) OR (released_at > placed_at)))
);


--
-- Name: product; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.product (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    supplier_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    description text,
    unit character varying(60) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_by uuid NOT NULL,
    updated_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT product_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT product_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT product_revision_check CHECK ((revision >= 0)),
    CONSTRAINT product_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[]))),
    CONSTRAINT product_unit_check CHECK ((btrim((unit)::text) <> ''::text))
);


--
-- Name: regulation; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.regulation (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    version integer DEFAULT 1 NOT NULL,
    scope_kind character varying(16) NOT NULL,
    title character varying(200) NOT NULL,
    body text NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT regulation_body_check CHECK ((btrim(body) <> ''::text)),
    CONSTRAINT regulation_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT regulation_revision_check CHECK ((revision >= 0)),
    CONSTRAINT regulation_scope_kind_check CHECK (((scope_kind)::text = ANY ((ARRAY['COMMON'::character varying, 'SPECIFIC'::character varying])::text[]))),
    CONSTRAINT regulation_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT regulation_title_check CHECK ((btrim((title)::text) <> ''::text)),
    CONSTRAINT regulation_version_check CHECK ((version >= 1))
);


--
-- Name: route_leg_version; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.route_leg_version (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    origin_port_id uuid NOT NULL,
    destination_port_id uuid NOT NULL,
    ship_model_version_id uuid,
    ship_id uuid,
    version integer NOT NULL,
    confirmed_travel_minutes integer NOT NULL,
    planning_buffer_minutes integer DEFAULT 0 NOT NULL,
    distance_nautical_miles numeric(8,2),
    effective_from date NOT NULL,
    effective_to date NOT NULL,
    status character varying(24) DEFAULT 'CONFIRMED'::character varying NOT NULL,
    source_reference character varying(500) NOT NULL,
    confirmed_by_external character varying(200) NOT NULL,
    confirmed_at timestamp with time zone NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    CONSTRAINT route_leg_version_check CHECK ((effective_to >= effective_from)),
    CONSTRAINT route_leg_version_check1 CHECK ((origin_port_id <> destination_port_id)),
    CONSTRAINT route_leg_version_confirmed_by_external_check CHECK ((btrim((confirmed_by_external)::text) <> ''::text)),
    CONSTRAINT route_leg_version_confirmed_travel_minutes_check CHECK ((confirmed_travel_minutes > 0)),
    CONSTRAINT route_leg_version_distance_nautical_miles_check CHECK (((distance_nautical_miles IS NULL) OR (distance_nautical_miles > (0)::numeric))),
    CONSTRAINT route_leg_version_planning_buffer_minutes_check CHECK ((planning_buffer_minutes >= 0)),
    CONSTRAINT route_leg_version_source_reference_check CHECK ((btrim((source_reference)::text) <> ''::text)),
    CONSTRAINT route_leg_version_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'CONFIRMED'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT route_leg_version_version_check CHECK ((version > 0))
);


--
-- Name: service_package; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.service_package (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    unit_price_vnd bigint NOT NULL,
    commission_unit_vnd bigint NOT NULL,
    supplier_payable_unit_vnd bigint NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    frozen boolean DEFAULT false NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT service_package_check CHECK ((supplier_payable_unit_vnd = (unit_price_vnd - commission_unit_vnd))),
    CONSTRAINT service_package_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT service_package_commission_unit_vnd_check CHECK ((commission_unit_vnd >= 0)),
    CONSTRAINT service_package_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT service_package_revision_check CHECK ((revision >= 0)),
    CONSTRAINT service_package_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT service_package_unit_price_vnd_check CHECK ((unit_price_vnd >= 0))
);


--
-- Name: service_package_offering; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.service_package_offering (
    package_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    cruise_id uuid NOT NULL
);


--
-- Name: service_usage_event; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.service_usage_event (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    client_event_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    entitlement_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    supplier_id uuid,
    menu_id uuid,
    device_id uuid NOT NULL,
    pos_placement_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    sync_status character varying(24) DEFAULT 'ONLINE'::character varying NOT NULL,
    reversed boolean DEFAULT false NOT NULL,
    snapshot_id uuid,
    payload_fingerprint character varying(64),
    CONSTRAINT service_usage_event_sync_status_check CHECK (((sync_status)::text = ANY ((ARRAY['ONLINE'::character varying, 'OFFLINE_SYNCED'::character varying, 'NEEDS_REVIEW'::character varying])::text[])))
);


--
-- Name: service_usage_item; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.service_usage_item (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    usage_event_id uuid NOT NULL,
    product_id uuid NOT NULL,
    quantity integer NOT NULL,
    CONSTRAINT service_usage_item_quantity_check CHECK ((quantity > 0))
);


--
-- Name: service_usage_reversal; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.service_usage_reversal (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    usage_event_id uuid NOT NULL,
    client_reversal_id uuid NOT NULL,
    reason character varying(400) NOT NULL,
    actor_user_id uuid,
    device_id uuid,
    reversed_at timestamp with time zone DEFAULT now() NOT NULL,
    payload_fingerprint character varying(64),
    CONSTRAINT service_usage_reversal_check CHECK (((actor_user_id IS NOT NULL) OR (device_id IS NOT NULL))),
    CONSTRAINT service_usage_reversal_reason_check CHECK ((btrim((reason)::text) <> ''::text))
);


--
-- Name: ship; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    model_version_id uuid NOT NULL,
    registration_number character varying(60) NOT NULL,
    registration_country character varying(2) NOT NULL,
    operating_capacity integer NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    decommission_reason character varying(1000),
    cruising_speed_knots numeric(6,2),
    cruising_speed_source character varying(200),
    CONSTRAINT ship_check CHECK ((((status)::text = 'DECOMMISSIONED'::text) = (decommission_reason IS NOT NULL))),
    CONSTRAINT ship_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_cruising_speed_knots_check CHECK (((cruising_speed_knots IS NULL) OR ((cruising_speed_knots > (0)::numeric) AND (cruising_speed_knots <= (60)::numeric)))),
    CONSTRAINT ship_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT ship_operating_capacity_check CHECK ((operating_capacity > 0)),
    CONSTRAINT ship_registration_country_check CHECK (((registration_country)::text ~ '^[A-Z]{2}$'::text)),
    CONSTRAINT ship_registration_number_check CHECK (((registration_number)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_revision_check CHECK ((revision >= 0)),
    CONSTRAINT ship_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying, 'MAINTENANCE'::character varying, 'DECOMMISSIONED'::character varying])::text[])))
);


--
-- Name: ship_area; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_area (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    model_area_id uuid NOT NULL,
    operating_capacity integer,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    exclusive_occupancy boolean DEFAULT true NOT NULL,
    CONSTRAINT ship_area_operating_capacity_check CHECK ((operating_capacity > 0)),
    CONSTRAINT ship_area_revision_check CHECK ((revision >= 0)),
    CONSTRAINT ship_area_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);


--
-- Name: ship_cabin; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_cabin (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    model_version_id uuid NOT NULL,
    deck_code character varying(60) NOT NULL,
    cabin_type_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    model_cabin_code character varying(60),
    CONSTRAINT ship_cabin_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_cabin_revision_check CHECK ((revision >= 0)),
    CONSTRAINT ship_cabin_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying, 'MAINTENANCE'::character varying])::text[])))
);


--
-- Name: ship_inspection; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_inspection (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    status character varying(24) DEFAULT 'PENDING'::character varying NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    checklist_template_id uuid,
    t3_policy character varying(32) DEFAULT 'HOURS_72'::character varying NOT NULL,
    CONSTRAINT ship_inspection_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'IN_PROGRESS'::character varying, 'READY'::character varying, 'FAILED'::character varying])::text[]))),
    CONSTRAINT ship_inspection_t3_policy_check CHECK (((t3_policy)::text = ANY ((ARRAY['CALENDAR_DAYS_3_VN'::character varying, 'HOURS_72'::character varying])::text[])))
);


--
-- Name: ship_inspection_item; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_inspection_item (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    inspection_id uuid NOT NULL,
    item_code character varying(60) NOT NULL,
    label character varying(200) NOT NULL,
    mandatory boolean DEFAULT true NOT NULL,
    passed boolean DEFAULT false NOT NULL,
    evidence_note character varying(500),
    checked_by uuid,
    checked_at timestamp with time zone,
    from_standard_template boolean DEFAULT false NOT NULL,
    CONSTRAINT ship_inspection_item_item_code_check CHECK (((item_code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_inspection_item_label_check CHECK ((btrim((label)::text) <> ''::text))
);


--
-- Name: ship_manager_assignment; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_manager_assignment (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    manager_user_id uuid NOT NULL,
    assigned_by uuid NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    effective_from timestamp with time zone NOT NULL,
    effective_to timestamp with time zone,
    assignment_status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    reason character varying(1000) NOT NULL,
    ended_by uuid,
    CONSTRAINT ship_manager_assignment_assignment_status_check CHECK (((assignment_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'CLOSED'::character varying])::text[]))),
    CONSTRAINT ship_manager_assignment_check CHECK (((effective_to IS NULL) = ((assignment_status)::text = 'ACTIVE'::text))),
    CONSTRAINT ship_manager_assignment_check1 CHECK (((effective_to IS NULL) = (ended_by IS NULL))),
    CONSTRAINT ship_manager_assignment_check2 CHECK (((effective_to IS NULL) OR (effective_to > effective_from))),
    CONSTRAINT ship_manager_assignment_reason_check CHECK ((btrim((reason)::text) <> ''::text))
);


--
-- Name: ship_model; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ship_model_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_model_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT ship_model_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: ship_model_area; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model_area (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    model_version_id uuid NOT NULL,
    deck_code character varying(60) NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    area_type character varying(24) NOT NULL,
    capacity integer,
    geometry jsonb NOT NULL,
    parent_area_id uuid,
    CONSTRAINT ship_model_area_area_type_check CHECK (((area_type)::text = ANY ((ARRAY['SERVICE'::character varying, 'ACTIVITY_SPACE'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ship_model_area_capacity_check CHECK ((capacity > 0)),
    CONSTRAINT ship_model_area_check CHECK ((parent_area_id IS DISTINCT FROM id)),
    CONSTRAINT ship_model_area_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_model_area_geometry_check CHECK (((jsonb_typeof(geometry) = 'object'::text) AND (NOT (jsonb_typeof((geometry -> 'worldMatrix'::text)) IS DISTINCT FROM 'array'::text)) AND (jsonb_array_length((geometry -> 'worldMatrix'::text)) = 16))),
    CONSTRAINT ship_model_area_name_check CHECK ((btrim((name)::text) <> ''::text))
);


--
-- Name: ship_model_asset_blob; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model_asset_blob (
    sha256 character varying(64) NOT NULL,
    mime_type character varying(100) NOT NULL,
    byte_length bigint NOT NULL,
    content bytea NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ship_model_asset_blob_check CHECK (((byte_length > 0) AND (byte_length = octet_length(content)))),
    CONSTRAINT ship_model_asset_blob_mime_type_check CHECK (((mime_type)::text = 'model/gltf-binary'::text)),
    CONSTRAINT ship_model_asset_blob_sha256_check CHECK (((sha256)::text ~ '^[0-9a-f]{64}$'::text))
);


--
-- Name: ship_model_cabin; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model_cabin (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    model_version_id uuid NOT NULL,
    deck_code character varying(60) NOT NULL,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    geometry jsonb NOT NULL,
    CONSTRAINT ship_model_cabin_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_model_cabin_geometry_check CHECK (((jsonb_typeof(geometry) = 'object'::text) AND (NOT (jsonb_typeof((geometry -> 'worldMatrix'::text)) IS DISTINCT FROM 'array'::text)) AND (jsonb_array_length((geometry -> 'worldMatrix'::text)) = 16))),
    CONSTRAINT ship_model_cabin_name_check CHECK ((btrim((name)::text) <> ''::text))
);


--
-- Name: ship_model_deck; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model_deck (
    model_version_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    ordinal integer NOT NULL,
    name character varying(200) NOT NULL,
    CONSTRAINT ship_model_deck_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT ship_model_deck_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT ship_model_deck_ordinal_check CHECK ((ordinal >= 0))
);


--
-- Name: ship_model_version; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model_version (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    model_id uuid NOT NULL,
    version integer NOT NULL,
    status character varying(16) DEFAULT 'IMPORTING'::character varying NOT NULL,
    manifest_schema_version integer NOT NULL,
    manifest_sha256 character varying(64) NOT NULL,
    manifest jsonb NOT NULL,
    manufacturer character varying(200),
    length_m numeric(12,3) NOT NULL,
    beam_m numeric(12,3) NOT NULL,
    gross_tonnage numeric(12,3),
    capacity integer NOT NULL,
    coordinate_system character varying(30) NOT NULL,
    coordinate_unit character varying(30) NOT NULL,
    model_units_per_meter numeric(16,6) NOT NULL,
    asset_reference character varying(200),
    asset_sha256 character varying(64),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ship_model_version_asset_sha256_check CHECK (((asset_sha256)::text ~ '^[a-f0-9]{64}$'::text)),
    CONSTRAINT ship_model_version_capacity_check CHECK ((capacity > 0)),
    CONSTRAINT ship_model_version_check CHECK (((beam_m >= 0.001) AND (beam_m <= length_m))),
    CONSTRAINT ship_model_version_check1 CHECK (((asset_reference IS NULL) = (asset_sha256 IS NULL))),
    CONSTRAINT ship_model_version_coordinate_system_check CHECK (((coordinate_system)::text = 'MODEL_LOCAL'::text)),
    CONSTRAINT ship_model_version_coordinate_unit_check CHECK ((btrim((coordinate_unit)::text) <> ''::text)),
    CONSTRAINT ship_model_version_gross_tonnage_check CHECK (((gross_tonnage >= 0.001) AND (gross_tonnage <= 999999999.999))),
    CONSTRAINT ship_model_version_length_m_check CHECK (((length_m >= 0.001) AND (length_m <= 999999999.999))),
    CONSTRAINT ship_model_version_manifest_check CHECK ((jsonb_typeof(manifest) = 'object'::text)),
    CONSTRAINT ship_model_version_manifest_schema_version_check CHECK ((manifest_schema_version = 1)),
    CONSTRAINT ship_model_version_manifest_sha256_check CHECK (((manifest_sha256)::text ~ '^[a-f0-9]{64}$'::text)),
    CONSTRAINT ship_model_version_model_units_per_meter_check CHECK (((model_units_per_meter >= 0.000001) AND (model_units_per_meter <= 9999999999.999999))),
    CONSTRAINT ship_model_version_status_check CHECK (((status)::text = ANY ((ARRAY['IMPORTING'::character varying, 'ACTIVE'::character varying])::text[]))),
    CONSTRAINT ship_model_version_version_check CHECK ((version > 0))
);


--
-- Name: ship_model_version_asset; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.ship_model_version_asset (
    model_version_id uuid NOT NULL,
    asset_reference character varying(200) NOT NULL,
    asset_sha256 character varying(64) NOT NULL,
    scene_node_count integer NOT NULL,
    verified_by uuid NOT NULL,
    verified_at timestamp with time zone DEFAULT now() NOT NULL,
    passenger_safe boolean DEFAULT false NOT NULL,
    CONSTRAINT ship_model_version_asset_asset_reference_check CHECK ((btrim((asset_reference)::text) <> ''::text)),
    CONSTRAINT ship_model_version_asset_scene_node_count_check CHECK ((scene_node_count > 0))
);


--
-- Name: shore_offering_terms; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.shore_offering_terms (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    offering_id uuid NOT NULL,
    duration_basis character varying(24) NOT NULL,
    outbound_transfer_minutes integer,
    activity_duration_minutes integer,
    return_transfer_minutes integer,
    tour_buffer_minutes integer DEFAULT 0 NOT NULL,
    total_duration_minutes integer,
    availability_windows_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    confirmed_capacity integer,
    effective_from date,
    effective_to date,
    source_reference character varying(500),
    confirmed_by_external character varying(200),
    confirmed_at timestamp with time zone,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    trip_specific_confirmed boolean DEFAULT false NOT NULL,
    CONSTRAINT shore_offering_terms_activity_duration_minutes_check CHECK (((activity_duration_minutes IS NULL) OR (activity_duration_minutes > 0))),
    CONSTRAINT shore_offering_terms_check CHECK (((effective_from IS NULL) OR (effective_to IS NULL) OR (effective_to >= effective_from))),
    CONSTRAINT shore_offering_terms_check1 CHECK (((((duration_basis)::text = 'TOTAL_INCLUSIVE'::text) AND (total_duration_minutes IS NOT NULL)) OR (((duration_basis)::text = 'COMPONENT_BASED'::text) AND (outbound_transfer_minutes IS NOT NULL) AND (activity_duration_minutes IS NOT NULL) AND (return_transfer_minutes IS NOT NULL)))),
    CONSTRAINT shore_offering_terms_confirmed_capacity_check CHECK (((confirmed_capacity IS NULL) OR (confirmed_capacity > 0))),
    CONSTRAINT shore_offering_terms_duration_basis_check CHECK (((duration_basis)::text = ANY ((ARRAY['TOTAL_INCLUSIVE'::character varying, 'COMPONENT_BASED'::character varying])::text[]))),
    CONSTRAINT shore_offering_terms_outbound_transfer_minutes_check CHECK (((outbound_transfer_minutes IS NULL) OR (outbound_transfer_minutes >= 0))),
    CONSTRAINT shore_offering_terms_return_transfer_minutes_check CHECK (((return_transfer_minutes IS NULL) OR (return_transfer_minutes >= 0))),
    CONSTRAINT shore_offering_terms_total_duration_minutes_check CHECK (((total_duration_minutes IS NULL) OR (total_duration_minutes > 0))),
    CONSTRAINT shore_offering_terms_tour_buffer_minutes_check CHECK ((tour_buffer_minutes >= 0))
);


--
-- Name: shore_trip_confirmation; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.shore_trip_confirmation (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_port_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    confirmed_starts_at timestamp with time zone NOT NULL,
    confirmed_ends_at timestamp with time zone NOT NULL,
    confirmed_capacity integer NOT NULL,
    status character varying(16) DEFAULT 'CONFIRMED'::character varying NOT NULL,
    source_reference character varying(500),
    confirmed_by uuid NOT NULL,
    confirmed_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT shore_trip_confirmation_check CHECK ((confirmed_ends_at > confirmed_starts_at)),
    CONSTRAINT shore_trip_confirmation_confirmed_capacity_check CHECK ((confirmed_capacity > 0)),
    CONSTRAINT shore_trip_confirmation_status_check CHECK (((status)::text = ANY ((ARRAY['CONFIRMED'::character varying, 'REVOKED'::character varying])::text[])))
);


--
-- Name: supplier; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    name character varying(200) NOT NULL,
    status character varying(16) NOT NULL,
    code character varying(60) NOT NULL,
    kind character varying(24) DEFAULT 'SERVICE_ACTIVITY'::character varying NOT NULL,
    contact_name character varying(200),
    contact_email character varying(254),
    contact_phone character varying(50),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT supplier_code_format CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT supplier_kind_check CHECK (((kind)::text = ANY ((ARRAY['SERVICE_ACTIVITY'::character varying, 'CREW'::character varying])::text[]))),
    CONSTRAINT supplier_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT supplier_revision_check CHECK ((revision >= 0)),
    CONSTRAINT supplier_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);


--
-- Name: supplier_account; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_account (
    user_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT supplier_account_revision_check CHECK ((revision >= 0))
);


--
-- Name: supplier_capability; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_capability (
    supplier_id uuid NOT NULL,
    capability character varying(30) NOT NULL,
    CONSTRAINT supplier_capability_capability_check CHECK (((capability)::text = ANY ((ARRAY['ONBOARD_SERVICE'::character varying, 'ONBOARD_ACTIVITY'::character varying, 'SHORE_ACTIVITY'::character varying, 'SHIP_CREW'::character varying, 'HOUSEKEEPING_CREW'::character varying])::text[])))
);


--
-- Name: supplier_contract; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_contract (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    supplier_id uuid NOT NULL,
    code character varying(60) NOT NULL,
    valid_from date NOT NULL,
    valid_to date NOT NULL,
    signed_on date,
    document_ref text,
    terms text,
    status character varying(16) DEFAULT 'DRAFT'::character varying NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    approved_by uuid,
    approved_at timestamp with time zone,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT supplier_contract_check CHECK ((valid_to > ((valid_from + '3 mons'::interval))::date)),
    CONSTRAINT supplier_contract_check1 CHECK (((submitted_by IS NULL) = (submitted_at IS NULL))),
    CONSTRAINT supplier_contract_check2 CHECK (((approved_by IS NULL) = (approved_at IS NULL))),
    CONSTRAINT supplier_contract_check3 CHECK ((((status)::text = 'DRAFT'::text) OR ((submitted_by IS NOT NULL) AND (approved_by IS NOT NULL) AND (created_by <> approved_by) AND (submitted_by <> approved_by) AND (signed_on IS NOT NULL) AND (NULLIF(btrim(document_ref), ''::text) IS NOT NULL) AND (NULLIF(btrim(terms), ''::text) IS NOT NULL)))),
    CONSTRAINT supplier_contract_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT supplier_contract_revision_check CHECK ((revision >= 0)),
    CONSTRAINT supplier_contract_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'EXPIRED'::character varying, 'TERMINATED'::character varying])::text[])))
);


--
-- Name: supplier_menu; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_menu (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    supplier_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    version integer NOT NULL,
    status character varying(16) DEFAULT 'DRAFT'::character varying NOT NULL,
    effective_from date NOT NULL,
    effective_to date NOT NULL,
    name character varying(200) NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    published_by uuid,
    published_at timestamp with time zone,
    retired_by uuid,
    retired_at timestamp with time zone,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT supplier_menu_check CHECK ((effective_from <= effective_to)),
    CONSTRAINT supplier_menu_check1 CHECK (((published_by IS NULL) = (published_at IS NULL))),
    CONSTRAINT supplier_menu_check2 CHECK (((retired_by IS NULL) = (retired_at IS NULL))),
    CONSTRAINT supplier_menu_check3 CHECK ((((status)::text = 'DRAFT'::text) OR (published_by IS NOT NULL))),
    CONSTRAINT supplier_menu_check4 CHECK ((((status)::text = 'RETIRED'::text) = (retired_by IS NOT NULL))),
    CONSTRAINT supplier_menu_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT supplier_menu_revision_check CHECK ((revision >= 0)),
    CONSTRAINT supplier_menu_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT supplier_menu_version_check CHECK ((version > 0))
);


--
-- Name: supplier_menu_item; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_menu_item (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    menu_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    product_id uuid NOT NULL,
    display_name character varying(200) NOT NULL,
    portion_description text,
    sort_order integer NOT NULL,
    enabled boolean NOT NULL,
    CONSTRAINT supplier_menu_item_display_name_check CHECK ((btrim((display_name)::text) <> ''::text)),
    CONSTRAINT supplier_menu_item_sort_order_check CHECK ((sort_order >= 0))
);


--
-- Name: supplier_settlement; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_settlement (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    settlement_code character varying(64) NOT NULL,
    cruise_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    settlement_type character varying(24) NOT NULL,
    status character varying(24) DEFAULT 'DRAFT'::character varying NOT NULL,
    gross_amount_vnd bigint NOT NULL,
    commission_amount_vnd bigint NOT NULL,
    payable_amount_vnd bigint NOT NULL,
    adjustment_amount_vnd bigint DEFAULT 0 NOT NULL,
    approved_amount_vnd bigint NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    finalized_by uuid,
    finalized_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT supplier_settlement_approved_amount_vnd_check CHECK ((approved_amount_vnd >= 0)),
    CONSTRAINT supplier_settlement_check CHECK ((((settlement_type)::text <> 'COMMERCIAL'::text) OR (gross_amount_vnd = (commission_amount_vnd + payable_amount_vnd)))),
    CONSTRAINT supplier_settlement_check1 CHECK ((((settlement_type)::text <> 'CREW_RENTAL'::text) OR (commission_amount_vnd = 0))),
    CONSTRAINT supplier_settlement_check2 CHECK ((approved_amount_vnd = (payable_amount_vnd + adjustment_amount_vnd))),
    CONSTRAINT supplier_settlement_commission_amount_vnd_check CHECK ((commission_amount_vnd >= 0)),
    CONSTRAINT supplier_settlement_gross_amount_vnd_check CHECK ((gross_amount_vnd >= 0)),
    CONSTRAINT supplier_settlement_payable_amount_vnd_check CHECK ((payable_amount_vnd >= 0)),
    CONSTRAINT supplier_settlement_revision_check CHECK ((revision >= 0)),
    CONSTRAINT supplier_settlement_settlement_code_check CHECK ((btrim((settlement_code)::text) <> ''::text)),
    CONSTRAINT supplier_settlement_settlement_type_check CHECK (((settlement_type)::text = ANY ((ARRAY['COMMERCIAL'::character varying, 'CREW_RENTAL'::character varying])::text[]))),
    CONSTRAINT supplier_settlement_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'READY_FOR_REVIEW'::character varying, 'FINALIZED'::character varying, 'PAID'::character varying])::text[])))
);


--
-- Name: supplier_settlement_line; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_settlement_line (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    settlement_id uuid NOT NULL,
    source_type character varying(32) NOT NULL,
    source_ref_id uuid,
    description character varying(300) NOT NULL,
    gross_vnd bigint DEFAULT 0 NOT NULL,
    commission_vnd bigint DEFAULT 0 NOT NULL,
    payable_vnd bigint NOT NULL,
    adjustment_reason character varying(500),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT supplier_settlement_line_check CHECK ((((source_type)::text <> 'ADJUSTMENT'::text) OR ((adjustment_reason IS NOT NULL) AND (btrim((adjustment_reason)::text) <> ''::text)))),
    CONSTRAINT supplier_settlement_line_description_check CHECK ((btrim((description)::text) <> ''::text)),
    CONSTRAINT supplier_settlement_line_source_type_check CHECK (((source_type)::text = ANY ((ARRAY['BOOKING_OFFERING_SNAPSHOT'::character varying, 'CRUISE_TEAM_COST'::character varying, 'ADJUSTMENT'::character varying])::text[])))
);


--
-- Name: supplier_settlement_payment; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_settlement_payment (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    settlement_id uuid NOT NULL,
    client_payment_id uuid NOT NULL,
    amount_vnd bigint NOT NULL,
    payment_date date NOT NULL,
    evidence_ref character varying(500) NOT NULL,
    note character varying(500),
    recorded_by uuid NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT supplier_settlement_payment_amount_vnd_check CHECK ((amount_vnd > 0)),
    CONSTRAINT supplier_settlement_payment_evidence_ref_check CHECK ((btrim((evidence_ref)::text) <> ''::text))
);


--
-- Name: supplier_team; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.supplier_team (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    supplier_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    previous_team_id uuid,
    code character varying(60) NOT NULL,
    name character varying(200) NOT NULL,
    team_type character varying(30) NOT NULL,
    headcount integer NOT NULL,
    contact_name character varying(200),
    price_per_day_vnd numeric(19,0) NOT NULL,
    status character varying(16) DEFAULT 'PROPOSED'::character varying NOT NULL,
    version integer NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    proposed_by uuid NOT NULL,
    proposed_at timestamp with time zone DEFAULT now() NOT NULL,
    approved_by uuid,
    approved_at timestamp with time zone,
    updated_by uuid NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT supplier_team_approval_actor_check CHECK ((((status)::text = 'PROPOSED'::text) OR (approved_by IS NOT NULL))),
    CONSTRAINT supplier_team_check CHECK (((previous_team_id IS NULL) = (version = 1))),
    CONSTRAINT supplier_team_check1 CHECK (((approved_by IS NULL) = (approved_at IS NULL))),
    CONSTRAINT supplier_team_code_check CHECK (((code)::text ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'::text)),
    CONSTRAINT supplier_team_headcount_check CHECK ((headcount > 0)),
    CONSTRAINT supplier_team_name_check CHECK ((btrim((name)::text) <> ''::text)),
    CONSTRAINT supplier_team_price_per_day_vnd_check CHECK (((price_per_day_vnd >= (0)::numeric) AND (price_per_day_vnd <> 'NaN'::numeric))),
    CONSTRAINT supplier_team_revision_check CHECK ((revision >= 0)),
    CONSTRAINT supplier_team_status_check CHECK (((status)::text = ANY ((ARRAY['PROPOSED'::character varying, 'APPROVED'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT supplier_team_team_type_check CHECK (((team_type)::text = ANY ((ARRAY['SHIP_CREW'::character varying, 'HOUSEKEEPING_CREW'::character varying])::text[]))),
    CONSTRAINT supplier_team_version_check CHECK ((version > 0))
);


--
-- Name: user_invite; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.user_invite (
    token_hash character varying(64) NOT NULL,
    user_id uuid NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    invite_purpose character varying(32) DEFAULT 'ADMIN_INVITE'::character varying NOT NULL,
    CONSTRAINT user_invite_invite_purpose_check CHECK (((invite_purpose)::text = ANY ((ARRAY['ADMIN_INVITE'::character varying, 'PASSENGER_AUTO_PROVISION'::character varying])::text[])))
);


--
-- Name: verified_bank_transaction; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.verified_bank_transaction (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    provider_event_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    bank_reference_code character varying(120),
    amount_vnd bigint NOT NULL,
    currency character varying(3) DEFAULT 'VND'::character varying NOT NULL,
    verified_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT verified_bank_transaction_amount_vnd_check CHECK ((amount_vnd > 0)),
    CONSTRAINT verified_bank_transaction_currency_check CHECK (((currency)::text = 'VND'::text))
);


--
-- Name: weather_alert; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.weather_alert (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_port_id uuid,
    cruise_leg_id uuid,
    weather_reference_id uuid,
    weather_bulletin_id uuid,
    dedup_key character varying(200) NOT NULL,
    cruise_schedule_revision bigint NOT NULL,
    source_classification character varying(24) NOT NULL,
    provider_source character varying(120) NOT NULL,
    hazard_type character varying(48) NOT NULL,
    review_priority character varying(24) NOT NULL,
    official_severity character varying(32),
    coverage_scope character varying(24) NOT NULL,
    availability_status character varying(24) NOT NULL,
    affected_starts_at timestamp with time zone NOT NULL,
    affected_ends_at timestamp with time zone NOT NULL,
    forecast_valid_at timestamp with time zone,
    forecast_issued_at timestamp with time zone,
    fetched_at timestamp with time zone DEFAULT now() NOT NULL,
    values_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    units_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    reason character varying(1000) NOT NULL,
    alert_status character varying(24) DEFAULT 'OPEN'::character varying NOT NULL,
    material_update_count integer DEFAULT 0 NOT NULL,
    acknowledged_by uuid,
    acknowledged_at timestamp with time zone,
    acknowledgement_note character varying(1000),
    linked_review_id uuid,
    email_delivery_status character varying(32) DEFAULT 'NOT_CONFIGURED'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT weather_alert_alert_status_check CHECK (((alert_status)::text = ANY ((ARRAY['OPEN'::character varying, 'ACKNOWLEDGED'::character varying, 'REVIEW_REQUIRED'::character varying, 'SUPERSEDED'::character varying, 'RETRACTED'::character varying])::text[]))),
    CONSTRAINT weather_alert_availability_status_check CHECK (((availability_status)::text = ANY ((ARRAY['AVAILABLE'::character varying, 'STALE'::character varying, 'UNAVAILABLE'::character varying, 'OUTSIDE_HORIZON'::character varying])::text[]))),
    CONSTRAINT weather_alert_check CHECK ((affected_ends_at >= affected_starts_at)),
    CONSTRAINT weather_alert_coverage_scope_check CHECK (((coverage_scope)::text = ANY ((ARRAY['PORT_ONLY'::character varying, 'PORT_AND_VERIFIED_LEG'::character varying, 'REGION_BULLETIN'::character varying])::text[]))),
    CONSTRAINT weather_alert_cruise_schedule_revision_check CHECK ((cruise_schedule_revision > 0)),
    CONSTRAINT weather_alert_dedup_key_check CHECK ((btrim((dedup_key)::text) <> ''::text)),
    CONSTRAINT weather_alert_email_delivery_status_check CHECK (((email_delivery_status)::text = ANY ((ARRAY['NOT_CONFIGURED'::character varying, 'SENT'::character varying, 'FAILED'::character varying, 'SKIPPED'::character varying])::text[]))),
    CONSTRAINT weather_alert_hazard_type_check CHECK ((btrim((hazard_type)::text) <> ''::text)),
    CONSTRAINT weather_alert_material_update_count_check CHECK ((material_update_count >= 0)),
    CONSTRAINT weather_alert_provider_source_check CHECK ((btrim((provider_source)::text) <> ''::text)),
    CONSTRAINT weather_alert_reason_check CHECK ((btrim((reason)::text) <> ''::text)),
    CONSTRAINT weather_alert_review_priority_check CHECK (((review_priority)::text = ANY ((ARRAY['INFO'::character varying, 'LOW'::character varying, 'MEDIUM'::character varying, 'HIGH'::character varying, 'CRITICAL'::character varying])::text[]))),
    CONSTRAINT weather_alert_source_classification_check CHECK (((source_classification)::text = ANY ((ARRAY['MODEL_FORECAST'::character varying, 'OFFICIAL_BULLETIN'::character varying])::text[])))
);


--
-- Name: weather_bulletin; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.weather_bulletin (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    external_event_id character varying(120) NOT NULL,
    bulletin_version integer DEFAULT 1 NOT NULL,
    issuer character varying(200) NOT NULL,
    source_url character varying(500),
    source_reference character varying(500) NOT NULL,
    ingestion_mode character varying(32) DEFAULT 'MANUAL_INGESTION'::character varying NOT NULL,
    hazard_type character varying(48) NOT NULL,
    official_severity character varying(32) NOT NULL,
    region_code character varying(64) NOT NULL,
    affected_port_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    title character varying(300) NOT NULL,
    summary character varying(2000) NOT NULL,
    issued_at timestamp with time zone,
    effective_from timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    status character varying(24) DEFAULT 'ACTIVE'::character varying NOT NULL,
    retracted_at timestamp with time zone,
    retraction_reason character varying(500),
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT weather_bulletin_bulletin_version_check CHECK ((bulletin_version > 0)),
    CONSTRAINT weather_bulletin_check CHECK ((expires_at > effective_from)),
    CONSTRAINT weather_bulletin_external_event_id_check CHECK ((btrim((external_event_id)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_hazard_type_check CHECK ((btrim((hazard_type)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_ingestion_mode_check CHECK (((ingestion_mode)::text = ANY ((ARRAY['MANUAL_INGESTION'::character varying, 'VERIFIED_FEED'::character varying])::text[]))),
    CONSTRAINT weather_bulletin_issuer_check CHECK ((btrim((issuer)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_official_severity_check CHECK ((btrim((official_severity)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_region_code_check CHECK ((btrim((region_code)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_source_reference_check CHECK ((btrim((source_reference)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'SUPERSEDED'::character varying, 'RETRACTED'::character varying, 'EXPIRED'::character varying])::text[]))),
    CONSTRAINT weather_bulletin_summary_check CHECK ((btrim((summary)::text) <> ''::text)),
    CONSTRAINT weather_bulletin_title_check CHECK ((btrim((title)::text) <> ''::text))
);


--
-- Name: weather_reference; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.weather_reference (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_port_id uuid,
    cruise_leg_id uuid,
    provider_source character varying(120) NOT NULL,
    location_label character varying(200) NOT NULL,
    latitude numeric(9,6),
    longitude numeric(9,6),
    forecast_valid_at timestamp with time zone NOT NULL,
    forecast_issued_at timestamp with time zone,
    fetched_at timestamp with time zone DEFAULT now() NOT NULL,
    values_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    units_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    availability_status character varying(24) NOT NULL,
    source_warning character varying(1000),
    created_by uuid,
    source_origin character varying(24) DEFAULT 'MANUAL_USER'::character varying NOT NULL,
    source_classification character varying(24) DEFAULT 'MODEL_FORECAST'::character varying NOT NULL,
    coverage_scope character varying(24) DEFAULT 'PORT_ONLY'::character varying NOT NULL,
    cruise_schedule_revision bigint,
    CONSTRAINT weather_ref_actor_origin_chk CHECK (((((source_origin)::text = 'SYSTEM_JOB'::text) AND (created_by IS NULL)) OR (((source_origin)::text <> 'SYSTEM_JOB'::text) AND (created_by IS NOT NULL)))),
    CONSTRAINT weather_reference_availability_status_check CHECK (((availability_status)::text = ANY ((ARRAY['AVAILABLE'::character varying, 'STALE'::character varying, 'UNAVAILABLE'::character varying, 'OUTSIDE_HORIZON'::character varying])::text[]))),
    CONSTRAINT weather_reference_coverage_scope_check CHECK (((coverage_scope)::text = ANY ((ARRAY['PORT_ONLY'::character varying, 'PORT_AND_VERIFIED_LEG'::character varying, 'REGION_BULLETIN'::character varying])::text[]))),
    CONSTRAINT weather_reference_source_classification_check CHECK (((source_classification)::text = ANY ((ARRAY['MODEL_FORECAST'::character varying, 'OFFICIAL_BULLETIN'::character varying])::text[]))),
    CONSTRAINT weather_reference_source_origin_check CHECK (((source_origin)::text = ANY ((ARRAY['MANUAL_USER'::character varying, 'SYSTEM_JOB'::character varying, 'OFFICIAL_MANUAL_INGEST'::character varying])::text[])))
);


--
-- Name: weather_review; Type: TABLE; Schema: casms_core; Owner: -
--

CREATE TABLE casms_core.weather_review (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_port_id uuid,
    cruise_leg_id uuid,
    offering_window_id uuid,
    weather_reference_id uuid,
    observed_impact character varying(1000) NOT NULL,
    review_status character varying(24) DEFAULT 'REVIEWED'::character varying NOT NULL,
    decision character varying(120) NOT NULL,
    reason character varying(1000) NOT NULL,
    actor_id uuid NOT NULL,
    actor_role character varying(32) NOT NULL,
    reviewed_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT weather_review_decision_check CHECK ((btrim((decision)::text) <> ''::text)),
    CONSTRAINT weather_review_observed_impact_check CHECK ((btrim((observed_impact)::text) <> ''::text)),
    CONSTRAINT weather_review_reason_check CHECK ((btrim((reason)::text) <> ''::text)),
    CONSTRAINT weather_review_review_status_check CHECK (((review_status)::text = ANY ((ARRAY['PENDING_REVIEW'::character varying, 'REVIEWED'::character varying, 'NEEDS_RE_REVIEW'::character varying])::text[])))
);


--
-- Data for Name: activity_attendance; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: actual_stop_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: app_user; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking_audit_log; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking_offering_snapshot; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking_package_snapshot; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking_passenger; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking_passenger_account_link; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: booking_room; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cabin_type; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: catalog_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: contract_offering; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_cabin; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_cabin_price; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_cost; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_cost_history; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_leg; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_lifecycle_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_manager; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_offering; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_port; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_regulation; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_review_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_sync_audit_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_sync_source; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_sync_state; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_team; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_template; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: cruise_template_version; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: destination; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: email_notification_outbox; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: fleet_capability; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: fleet_maintenance_block; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: identity_verification_challenge; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: identity_write_lock; Type: TABLE DATA; Schema: casms_core; Owner: -
--

INSERT INTO casms_core.identity_write_lock VALUES (1, 2);


--
-- Data for Name: inspection_checklist_template; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: inspection_checklist_template_item; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: itinerary_change_audit; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: offering; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: offering_placement; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: offering_window; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: offline_event_inbox; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: offline_operational_snapshot; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: offline_session; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: passenger_checkin_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: passenger_entitlement; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: passenger_profile; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: passenger_provisioning_task; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: passenger_qr_credential; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: payment_instruction; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: payment_provider_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: payment_reconciliation; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: port; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: pos_device; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: pos_device_credential; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: pos_device_offering_scope; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: pos_placement; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: product; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: regulation; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: route_leg_version; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: service_package; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: service_package_offering; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: service_usage_event; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: service_usage_item; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: service_usage_reversal; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_area; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_cabin; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_inspection; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_inspection_item; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_manager_assignment; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model_area; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model_asset_blob; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model_cabin; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model_deck; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model_version; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: ship_model_version_asset; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: shore_offering_terms; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: shore_trip_confirmation; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_account; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_capability; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_contract; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_menu; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_menu_item; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_settlement; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_settlement_line; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_settlement_payment; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: supplier_team; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: user_invite; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: verified_bank_transaction; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: weather_alert; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: weather_bulletin; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: weather_reference; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Data for Name: weather_review; Type: TABLE DATA; Schema: casms_core; Owner: -
--



--
-- Name: activity_attendance activity_attendance_booking_passenger_id_offering_window_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_booking_passenger_id_offering_window_id_key UNIQUE (booking_passenger_id, offering_window_id);


--
-- Name: activity_attendance activity_attendance_client_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_client_event_id_key UNIQUE (client_event_id);


--
-- Name: activity_attendance activity_attendance_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_pkey PRIMARY KEY (id);


--
-- Name: actual_stop_event actual_stop_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.actual_stop_event
    ADD CONSTRAINT actual_stop_event_pkey PRIMARY KEY (id);


--
-- Name: app_user app_user_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.app_user
    ADD CONSTRAINT app_user_pkey PRIMARY KEY (id);


--
-- Name: booking_audit_log booking_audit_log_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_audit_log
    ADD CONSTRAINT booking_audit_log_pkey PRIMARY KEY (id);


--
-- Name: booking booking_booking_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_booking_code_key UNIQUE (booking_code);


--
-- Name: booking booking_cruise_pkg_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_cruise_pkg_ref UNIQUE (id, cruise_id, service_package_id);


--
-- Name: booking booking_id_cruise_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_id_cruise_id_key UNIQUE (id, cruise_id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_booking_id_cruise_offering_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_booking_id_cruise_offering_id_key UNIQUE (booking_id, cruise_offering_id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_pkey PRIMARY KEY (id);


--
-- Name: booking_package_snapshot booking_package_snapshot_booking_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_package_snapshot
    ADD CONSTRAINT booking_package_snapshot_booking_id_key UNIQUE (booking_id);


--
-- Name: booking_package_snapshot booking_package_snapshot_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_package_snapshot
    ADD CONSTRAINT booking_package_snapshot_pkey PRIMARY KEY (id);


--
-- Name: booking_passenger_account_link booking_passenger_account_link_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger_account_link
    ADD CONSTRAINT booking_passenger_account_link_pkey PRIMARY KEY (id);


--
-- Name: booking_passenger booking_passenger_id_booking_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger
    ADD CONSTRAINT booking_passenger_id_booking_id_key UNIQUE (id, booking_id);


--
-- Name: booking_passenger booking_passenger_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger
    ADD CONSTRAINT booking_passenger_pkey PRIMARY KEY (id);


--
-- Name: booking booking_payment_reference_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_payment_reference_key UNIQUE (payment_reference);


--
-- Name: booking booking_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_pkey PRIMARY KEY (id);


--
-- Name: booking_room booking_room_booking_id_cruise_cabin_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_booking_id_cruise_cabin_id_key UNIQUE (booking_id, cruise_cabin_id);


--
-- Name: booking_room booking_room_id_booking_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_id_booking_id_key UNIQUE (id, booking_id);


--
-- Name: booking_room booking_room_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_pkey PRIMARY KEY (id);


--
-- Name: cabin_type cabin_type_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cabin_type
    ADD CONSTRAINT cabin_type_code_key UNIQUE (code);


--
-- Name: cabin_type cabin_type_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cabin_type
    ADD CONSTRAINT cabin_type_pkey PRIMARY KEY (id);


--
-- Name: catalog_event catalog_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.catalog_event
    ADD CONSTRAINT catalog_event_pkey PRIMARY KEY (id);


--
-- Name: contract_offering contract_offering_full_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_full_ref UNIQUE (id, contract_id, supplier_id, offering_id);


--
-- Name: contract_offering contract_offering_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_pkey PRIMARY KEY (id);


--
-- Name: cruise_cabin cruise_cabin_cruise_id_ship_cabin_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_cruise_id_ship_cabin_id_key UNIQUE (cruise_id, ship_cabin_id);


--
-- Name: cruise_cabin cruise_cabin_id_cruise_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_id_cruise_id_key UNIQUE (id, cruise_id);


--
-- Name: cruise_cabin cruise_cabin_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_pkey PRIMARY KEY (id);


--
-- Name: cruise_cabin_price cruise_cabin_price_cruise_id_cabin_type_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin_price
    ADD CONSTRAINT cruise_cabin_price_cruise_id_cabin_type_id_key UNIQUE (cruise_id, cabin_type_id);


--
-- Name: cruise_cabin_price cruise_cabin_price_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin_price
    ADD CONSTRAINT cruise_cabin_price_pkey PRIMARY KEY (id);


--
-- Name: cruise_cabin cruise_cabin_type_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_type_ref UNIQUE (id, cruise_id, cabin_type_id);


--
-- Name: cruise cruise_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_code_key UNIQUE (code);


--
-- Name: cruise_cost_history cruise_cost_history_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost_history
    ADD CONSTRAINT cruise_cost_history_pkey PRIMARY KEY (id);


--
-- Name: cruise_cost cruise_cost_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost
    ADD CONSTRAINT cruise_cost_pkey PRIMARY KEY (id);


--
-- Name: cruise_leg cruise_leg_cruise_id_seq_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_leg
    ADD CONSTRAINT cruise_leg_cruise_id_seq_key UNIQUE (cruise_id, seq);


--
-- Name: cruise_leg cruise_leg_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_leg
    ADD CONSTRAINT cruise_leg_pkey PRIMARY KEY (id);


--
-- Name: cruise_lifecycle_event cruise_lifecycle_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_lifecycle_event
    ADD CONSTRAINT cruise_lifecycle_event_pkey PRIMARY KEY (id);


--
-- Name: cruise_manager cruise_manager_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_manager
    ADD CONSTRAINT cruise_manager_pkey PRIMARY KEY (id);


--
-- Name: cruise_offering cruise_offering_commercial_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_commercial_ref UNIQUE (id, cruise_id, supplier_id, contract_id, rate_id);


--
-- Name: cruise_offering cruise_offering_cruise_id_offering_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_cruise_id_offering_id_key UNIQUE (cruise_id, offering_id);


--
-- Name: cruise_offering cruise_offering_cruise_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_cruise_ref UNIQUE (id, cruise_id);


--
-- Name: cruise_offering cruise_offering_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_pkey PRIMARY KEY (id);


--
-- Name: cruise cruise_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_pkey PRIMARY KEY (id);


--
-- Name: cruise_port cruise_port_cruise_id_seq_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_port
    ADD CONSTRAINT cruise_port_cruise_id_seq_key UNIQUE (cruise_id, seq);


--
-- Name: cruise_port cruise_port_cruise_port_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_port
    ADD CONSTRAINT cruise_port_cruise_port_ref UNIQUE (id, cruise_id, port_id);


--
-- Name: cruise_port cruise_port_cruise_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_port
    ADD CONSTRAINT cruise_port_cruise_ref UNIQUE (id, cruise_id);


--
-- Name: cruise_port cruise_port_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_port
    ADD CONSTRAINT cruise_port_pkey PRIMARY KEY (id);


--
-- Name: cruise_regulation cruise_regulation_cruise_id_regulation_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_regulation
    ADD CONSTRAINT cruise_regulation_cruise_id_regulation_id_key UNIQUE (cruise_id, regulation_id);


--
-- Name: cruise_regulation cruise_regulation_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_regulation
    ADD CONSTRAINT cruise_regulation_pkey PRIMARY KEY (id);


--
-- Name: cruise_review_event cruise_review_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_review_event
    ADD CONSTRAINT cruise_review_event_pkey PRIMARY KEY (id);


--
-- Name: cruise cruise_ship_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_ship_ref UNIQUE (id, ship_id);


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_audit_event
    ADD CONSTRAINT cruise_sync_audit_event_pkey PRIMARY KEY (id);


--
-- Name: cruise_sync_source cruise_sync_source_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_pkey PRIMARY KEY (id);


--
-- Name: cruise_sync_state cruise_sync_state_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_state
    ADD CONSTRAINT cruise_sync_state_pkey PRIMARY KEY (cruise_id);


--
-- Name: cruise_team cruise_team_cruise_id_team_role_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_cruise_id_team_role_key UNIQUE (cruise_id, team_role);


--
-- Name: cruise_team cruise_team_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_pkey PRIMARY KEY (id);


--
-- Name: cruise_template cruise_template_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template
    ADD CONSTRAINT cruise_template_code_key UNIQUE (code);


--
-- Name: cruise_template cruise_template_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template
    ADD CONSTRAINT cruise_template_pkey PRIMARY KEY (id);


--
-- Name: cruise_template_version cruise_template_version_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template_version
    ADD CONSTRAINT cruise_template_version_pkey PRIMARY KEY (id);


--
-- Name: cruise_template_version cruise_template_version_template_id_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template_version
    ADD CONSTRAINT cruise_template_version_template_id_version_key UNIQUE (template_id, version);


--
-- Name: cruise_template_version cruise_template_version_template_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template_version
    ADD CONSTRAINT cruise_template_version_template_ref UNIQUE (id, template_id);


--
-- Name: destination destination_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.destination
    ADD CONSTRAINT destination_pkey PRIMARY KEY (id);


--
-- Name: destination destination_port_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.destination
    ADD CONSTRAINT destination_port_id_code_key UNIQUE (port_id, code);


--
-- Name: email_notification_outbox email_notification_outbox_dedupe_key_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.email_notification_outbox
    ADD CONSTRAINT email_notification_outbox_dedupe_key_key UNIQUE (dedupe_key);


--
-- Name: email_notification_outbox email_notification_outbox_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.email_notification_outbox
    ADD CONSTRAINT email_notification_outbox_pkey PRIMARY KEY (id);


--
-- Name: fleet_capability fleet_capability_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_capability
    ADD CONSTRAINT fleet_capability_pkey PRIMARY KEY (user_id, capability);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_pkey PRIMARY KEY (id);


--
-- Name: identity_verification_challenge identity_verification_challenge_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.identity_verification_challenge
    ADD CONSTRAINT identity_verification_challenge_pkey PRIMARY KEY (id);


--
-- Name: identity_write_lock identity_write_lock_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.identity_write_lock
    ADD CONSTRAINT identity_write_lock_pkey PRIMARY KEY (id);


--
-- Name: inspection_checklist_template inspection_checklist_template_code_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.inspection_checklist_template
    ADD CONSTRAINT inspection_checklist_template_code_version_key UNIQUE (code, version);


--
-- Name: inspection_checklist_template_item inspection_checklist_template_item_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.inspection_checklist_template_item
    ADD CONSTRAINT inspection_checklist_template_item_pkey PRIMARY KEY (id);


--
-- Name: inspection_checklist_template_item inspection_checklist_template_item_template_id_item_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.inspection_checklist_template_item
    ADD CONSTRAINT inspection_checklist_template_item_template_id_item_code_key UNIQUE (template_id, item_code);


--
-- Name: inspection_checklist_template inspection_checklist_template_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.inspection_checklist_template
    ADD CONSTRAINT inspection_checklist_template_pkey PRIMARY KEY (id);


--
-- Name: itinerary_change_audit itinerary_change_audit_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.itinerary_change_audit
    ADD CONSTRAINT itinerary_change_audit_pkey PRIMARY KEY (id);


--
-- Name: offering offering_id_supplier_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering
    ADD CONSTRAINT offering_id_supplier_id_key UNIQUE (id, supplier_id);


--
-- Name: offering offering_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering
    ADD CONSTRAINT offering_pkey PRIMARY KEY (id);


--
-- Name: offering_placement offering_placement_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_pkey PRIMARY KEY (id);


--
-- Name: offering offering_supplier_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering
    ADD CONSTRAINT offering_supplier_id_code_key UNIQUE NULLS NOT DISTINCT (supplier_id, code);


--
-- Name: offering_window offering_window_cruise_offering_id_seq_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_cruise_offering_id_seq_key UNIQUE (cruise_offering_id, seq);


--
-- Name: offering_window offering_window_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_pkey PRIMARY KEY (id);


--
-- Name: offline_event_inbox offline_event_inbox_client_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_client_event_id_key UNIQUE (client_event_id);


--
-- Name: offline_event_inbox offline_event_inbox_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_pkey PRIMARY KEY (id);


--
-- Name: offline_operational_snapshot offline_operational_snapshot_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_operational_snapshot
    ADD CONSTRAINT offline_operational_snapshot_pkey PRIMARY KEY (id);


--
-- Name: offline_session offline_session_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_session
    ADD CONSTRAINT offline_session_pkey PRIMARY KEY (id);


--
-- Name: offline_session offline_session_session_token_hash_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_session
    ADD CONSTRAINT offline_session_session_token_hash_key UNIQUE (session_token_hash);


--
-- Name: passenger_checkin_event passenger_checkin_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_checkin_event
    ADD CONSTRAINT passenger_checkin_event_pkey PRIMARY KEY (id);


--
-- Name: passenger_entitlement passenger_entitlement_booking_passenger_id_cruise_offering__key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_entitlement
    ADD CONSTRAINT passenger_entitlement_booking_passenger_id_cruise_offering__key UNIQUE (booking_passenger_id, cruise_offering_id);


--
-- Name: passenger_entitlement passenger_entitlement_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_entitlement
    ADD CONSTRAINT passenger_entitlement_pkey PRIMARY KEY (id);


--
-- Name: passenger_profile passenger_profile_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_profile
    ADD CONSTRAINT passenger_profile_pkey PRIMARY KEY (user_id);


--
-- Name: passenger_provisioning_task passenger_provisioning_task_booking_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_provisioning_task
    ADD CONSTRAINT passenger_provisioning_task_booking_id_key UNIQUE (booking_id);


--
-- Name: passenger_provisioning_task passenger_provisioning_task_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_provisioning_task
    ADD CONSTRAINT passenger_provisioning_task_pkey PRIMARY KEY (id);


--
-- Name: passenger_qr_credential passenger_qr_credential_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_qr_credential
    ADD CONSTRAINT passenger_qr_credential_pkey PRIMARY KEY (id);


--
-- Name: passenger_qr_credential passenger_qr_credential_token_hash_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_qr_credential
    ADD CONSTRAINT passenger_qr_credential_token_hash_key UNIQUE (token_hash);


--
-- Name: payment_instruction payment_instruction_booking_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_instruction
    ADD CONSTRAINT payment_instruction_booking_id_key UNIQUE (booking_id);


--
-- Name: payment_instruction payment_instruction_payment_reference_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_instruction
    ADD CONSTRAINT payment_instruction_payment_reference_key UNIQUE (payment_reference);


--
-- Name: payment_instruction payment_instruction_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_instruction
    ADD CONSTRAINT payment_instruction_pkey PRIMARY KEY (id);


--
-- Name: payment_provider_event payment_provider_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_provider_event
    ADD CONSTRAINT payment_provider_event_pkey PRIMARY KEY (id);


--
-- Name: payment_provider_event payment_provider_event_provider_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_provider_event
    ADD CONSTRAINT payment_provider_event_provider_event_id_key UNIQUE (provider_event_id);


--
-- Name: payment_reconciliation payment_reconciliation_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_reconciliation
    ADD CONSTRAINT payment_reconciliation_pkey PRIMARY KEY (id);


--
-- Name: payment_reconciliation payment_reconciliation_provider_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_reconciliation
    ADD CONSTRAINT payment_reconciliation_provider_event_id_key UNIQUE (provider_event_id);


--
-- Name: port port_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.port
    ADD CONSTRAINT port_code_key UNIQUE (code);


--
-- Name: port port_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.port
    ADD CONSTRAINT port_pkey PRIMARY KEY (id);


--
-- Name: pos_device pos_device_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_code_key UNIQUE (code);


--
-- Name: pos_device_credential pos_device_credential_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_credential
    ADD CONSTRAINT pos_device_credential_pkey PRIMARY KEY (id);


--
-- Name: pos_device_credential pos_device_credential_secret_hash_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_credential
    ADD CONSTRAINT pos_device_credential_secret_hash_key UNIQUE (secret_hash);


--
-- Name: pos_device pos_device_id_ship_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_id_ship_id_key UNIQUE (id, ship_id);


--
-- Name: pos_device_offering_scope pos_device_offering_scope_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_offering_scope
    ADD CONSTRAINT pos_device_offering_scope_pkey PRIMARY KEY (device_id, offering_id);


--
-- Name: pos_device pos_device_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_pkey PRIMARY KEY (id);


--
-- Name: pos_device pos_device_serial_number_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_serial_number_key UNIQUE (serial_number);


--
-- Name: pos_device pos_device_ship_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_ship_ref UNIQUE (id, ship_id);


--
-- Name: pos_placement pos_placement_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_placement
    ADD CONSTRAINT pos_placement_pkey PRIMARY KEY (id);


--
-- Name: pos_placement pos_placement_ref_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_placement
    ADD CONSTRAINT pos_placement_ref_key UNIQUE (id, device_id, ship_id);


--
-- Name: product product_id_supplier_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.product
    ADD CONSTRAINT product_id_supplier_id_key UNIQUE (id, supplier_id);


--
-- Name: product product_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.product
    ADD CONSTRAINT product_pkey PRIMARY KEY (id);


--
-- Name: product product_supplier_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.product
    ADD CONSTRAINT product_supplier_id_code_key UNIQUE (supplier_id, code);


--
-- Name: regulation regulation_code_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.regulation
    ADD CONSTRAINT regulation_code_version_key UNIQUE (code, version);


--
-- Name: regulation regulation_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.regulation
    ADD CONSTRAINT regulation_pkey PRIMARY KEY (id);


--
-- Name: route_leg_version route_leg_version_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.route_leg_version
    ADD CONSTRAINT route_leg_version_pkey PRIMARY KEY (id);


--
-- Name: service_package service_package_cruise_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package
    ADD CONSTRAINT service_package_cruise_id_code_key UNIQUE (cruise_id, code);


--
-- Name: service_package service_package_cruise_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package
    ADD CONSTRAINT service_package_cruise_ref UNIQUE (id, cruise_id);


--
-- Name: service_package_offering service_package_offering_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package_offering
    ADD CONSTRAINT service_package_offering_pkey PRIMARY KEY (package_id, cruise_offering_id);


--
-- Name: service_package service_package_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package
    ADD CONSTRAINT service_package_pkey PRIMARY KEY (id);


--
-- Name: service_usage_event service_usage_event_client_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_client_event_id_key UNIQUE (client_event_id);


--
-- Name: service_usage_event service_usage_event_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_pkey PRIMARY KEY (id);


--
-- Name: service_usage_item service_usage_item_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_item
    ADD CONSTRAINT service_usage_item_pkey PRIMARY KEY (id);


--
-- Name: service_usage_item service_usage_item_usage_event_id_product_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_item
    ADD CONSTRAINT service_usage_item_usage_event_id_product_id_key UNIQUE (usage_event_id, product_id);


--
-- Name: service_usage_reversal service_usage_reversal_client_reversal_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_reversal
    ADD CONSTRAINT service_usage_reversal_client_reversal_id_key UNIQUE (client_reversal_id);


--
-- Name: service_usage_reversal service_usage_reversal_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_reversal
    ADD CONSTRAINT service_usage_reversal_pkey PRIMARY KEY (id);


--
-- Name: service_usage_reversal service_usage_reversal_usage_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_reversal
    ADD CONSTRAINT service_usage_reversal_usage_event_id_key UNIQUE (usage_event_id);


--
-- Name: ship_area ship_area_id_ship_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_area
    ADD CONSTRAINT ship_area_id_ship_id_key UNIQUE (id, ship_id);


--
-- Name: ship_area ship_area_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_area
    ADD CONSTRAINT ship_area_pkey PRIMARY KEY (id);


--
-- Name: ship_area ship_area_ship_id_model_area_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_area
    ADD CONSTRAINT ship_area_ship_id_model_area_id_key UNIQUE (ship_id, model_area_id);


--
-- Name: ship_cabin ship_cabin_id_ship_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_id_ship_id_key UNIQUE (id, ship_id);


--
-- Name: ship_cabin ship_cabin_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_pkey PRIMARY KEY (id);


--
-- Name: ship_cabin ship_cabin_ship_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_ship_id_code_key UNIQUE (ship_id, code);


--
-- Name: ship_cabin ship_cabin_ship_type_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_ship_type_ref UNIQUE (id, ship_id, cabin_type_id);


--
-- Name: ship ship_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_code_key UNIQUE (code);


--
-- Name: ship ship_id_model_version_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_id_model_version_id_key UNIQUE (id, model_version_id);


--
-- Name: ship_inspection ship_inspection_cruise_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_cruise_id_key UNIQUE (cruise_id);


--
-- Name: ship_inspection_item ship_inspection_item_inspection_id_item_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection_item
    ADD CONSTRAINT ship_inspection_item_inspection_id_item_code_key UNIQUE (inspection_id, item_code);


--
-- Name: ship_inspection_item ship_inspection_item_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection_item
    ADD CONSTRAINT ship_inspection_item_pkey PRIMARY KEY (id);


--
-- Name: ship_inspection ship_inspection_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_pkey PRIMARY KEY (id);


--
-- Name: ship_manager_assignment ship_manager_assignment_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_manager_assignment
    ADD CONSTRAINT ship_manager_assignment_pkey PRIMARY KEY (id);


--
-- Name: ship_model_area ship_model_area_id_model_version_id_deck_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_id_model_version_id_deck_code_key UNIQUE (id, model_version_id, deck_code);


--
-- Name: ship_model_area ship_model_area_id_model_version_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_id_model_version_id_key UNIQUE (id, model_version_id);


--
-- Name: ship_model_area ship_model_area_model_version_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_model_version_id_code_key UNIQUE (model_version_id, code);


--
-- Name: ship_model_area ship_model_area_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_pkey PRIMARY KEY (id);


--
-- Name: ship_model_asset_blob ship_model_asset_blob_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_asset_blob
    ADD CONSTRAINT ship_model_asset_blob_pkey PRIMARY KEY (sha256);


--
-- Name: ship_model_cabin ship_model_cabin_model_version_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_cabin
    ADD CONSTRAINT ship_model_cabin_model_version_id_code_key UNIQUE (model_version_id, code);


--
-- Name: ship_model_cabin ship_model_cabin_model_version_id_deck_code_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_cabin
    ADD CONSTRAINT ship_model_cabin_model_version_id_deck_code_code_key UNIQUE (model_version_id, deck_code, code);


--
-- Name: ship_model_cabin ship_model_cabin_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_cabin
    ADD CONSTRAINT ship_model_cabin_pkey PRIMARY KEY (id);


--
-- Name: ship_model ship_model_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model
    ADD CONSTRAINT ship_model_code_key UNIQUE (code);


--
-- Name: ship_model_deck ship_model_deck_model_version_id_ordinal_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_deck
    ADD CONSTRAINT ship_model_deck_model_version_id_ordinal_key UNIQUE (model_version_id, ordinal);


--
-- Name: ship_model_deck ship_model_deck_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_deck
    ADD CONSTRAINT ship_model_deck_pkey PRIMARY KEY (model_version_id, code);


--
-- Name: ship_model ship_model_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model
    ADD CONSTRAINT ship_model_pkey PRIMARY KEY (id);


--
-- Name: ship_model_version_asset ship_model_version_asset_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version_asset
    ADD CONSTRAINT ship_model_version_asset_pkey PRIMARY KEY (model_version_id);


--
-- Name: ship_model_version ship_model_version_model_id_manifest_sha256_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version
    ADD CONSTRAINT ship_model_version_model_id_manifest_sha256_key UNIQUE (model_id, manifest_sha256);


--
-- Name: ship_model_version ship_model_version_model_id_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version
    ADD CONSTRAINT ship_model_version_model_id_version_key UNIQUE (model_id, version);


--
-- Name: ship_model_version ship_model_version_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version
    ADD CONSTRAINT ship_model_version_pkey PRIMARY KEY (id);


--
-- Name: ship ship_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_pkey PRIMARY KEY (id);


--
-- Name: ship ship_registration_country_registration_number_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_registration_country_registration_number_key UNIQUE (registration_country, registration_number);


--
-- Name: shore_offering_terms shore_offering_terms_offering_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_offering_terms
    ADD CONSTRAINT shore_offering_terms_offering_id_key UNIQUE (offering_id);


--
-- Name: shore_offering_terms shore_offering_terms_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_offering_terms
    ADD CONSTRAINT shore_offering_terms_pkey PRIMARY KEY (id);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_cruise_id_cruise_port_id_offering_i_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_cruise_id_cruise_port_id_offering_i_key UNIQUE (cruise_id, cruise_port_id, offering_id, confirmed_starts_at, confirmed_ends_at);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_pkey PRIMARY KEY (id);


--
-- Name: supplier_account supplier_account_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_account
    ADD CONSTRAINT supplier_account_pkey PRIMARY KEY (user_id);


--
-- Name: supplier_capability supplier_capability_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_capability
    ADD CONSTRAINT supplier_capability_pkey PRIMARY KEY (supplier_id, capability);


--
-- Name: supplier supplier_code_unique; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier
    ADD CONSTRAINT supplier_code_unique UNIQUE (code);


--
-- Name: supplier_contract supplier_contract_id_supplier_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_id_supplier_id_key UNIQUE (id, supplier_id);


--
-- Name: supplier_contract supplier_contract_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_pkey PRIMARY KEY (id);


--
-- Name: supplier_contract supplier_contract_supplier_id_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_supplier_id_code_key UNIQUE (supplier_id, code);


--
-- Name: supplier_menu supplier_menu_id_supplier_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_id_supplier_id_key UNIQUE (id, supplier_id);


--
-- Name: supplier_menu_item supplier_menu_item_menu_id_product_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu_item
    ADD CONSTRAINT supplier_menu_item_menu_id_product_id_key UNIQUE (menu_id, product_id);


--
-- Name: supplier_menu_item supplier_menu_item_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu_item
    ADD CONSTRAINT supplier_menu_item_pkey PRIMARY KEY (id);


--
-- Name: supplier_menu supplier_menu_offering_id_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_offering_id_version_key UNIQUE (offering_id, version);


--
-- Name: supplier_menu supplier_menu_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_pkey PRIMARY KEY (id);


--
-- Name: supplier supplier_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier
    ADD CONSTRAINT supplier_pkey PRIMARY KEY (id);


--
-- Name: supplier_settlement supplier_settlement_cruise_id_supplier_id_settlement_type_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_cruise_id_supplier_id_settlement_type_key UNIQUE (cruise_id, supplier_id, settlement_type);


--
-- Name: supplier_settlement_line supplier_settlement_line_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_line
    ADD CONSTRAINT supplier_settlement_line_pkey PRIMARY KEY (id);


--
-- Name: supplier_settlement_payment supplier_settlement_payment_client_payment_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_payment
    ADD CONSTRAINT supplier_settlement_payment_client_payment_id_key UNIQUE (client_payment_id);


--
-- Name: supplier_settlement_payment supplier_settlement_payment_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_payment
    ADD CONSTRAINT supplier_settlement_payment_pkey PRIMARY KEY (id);


--
-- Name: supplier_settlement supplier_settlement_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_pkey PRIMARY KEY (id);


--
-- Name: supplier_settlement supplier_settlement_settlement_code_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_settlement_code_key UNIQUE (settlement_code);


--
-- Name: supplier_team supplier_team_full_ref; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_full_ref UNIQUE (id, supplier_id, contract_id, team_type);


--
-- Name: supplier_team supplier_team_id_supplier_id_code_team_type_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_id_supplier_id_code_team_type_key UNIQUE (id, supplier_id, code, team_type);


--
-- Name: supplier_team supplier_team_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_pkey PRIMARY KEY (id);


--
-- Name: supplier_team supplier_team_supplier_id_code_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_supplier_id_code_version_key UNIQUE (supplier_id, code, version);


--
-- Name: user_invite user_invite_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.user_invite
    ADD CONSTRAINT user_invite_pkey PRIMARY KEY (token_hash);


--
-- Name: verified_bank_transaction verified_bank_transaction_booking_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.verified_bank_transaction
    ADD CONSTRAINT verified_bank_transaction_booking_id_key UNIQUE (booking_id);


--
-- Name: verified_bank_transaction verified_bank_transaction_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.verified_bank_transaction
    ADD CONSTRAINT verified_bank_transaction_pkey PRIMARY KEY (id);


--
-- Name: verified_bank_transaction verified_bank_transaction_provider_event_id_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.verified_bank_transaction
    ADD CONSTRAINT verified_bank_transaction_provider_event_id_key UNIQUE (provider_event_id);


--
-- Name: weather_alert weather_alert_cruise_id_dedup_key_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_cruise_id_dedup_key_key UNIQUE (cruise_id, dedup_key);


--
-- Name: weather_alert weather_alert_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_pkey PRIMARY KEY (id);


--
-- Name: weather_bulletin weather_bulletin_external_event_id_bulletin_version_key; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_bulletin
    ADD CONSTRAINT weather_bulletin_external_event_id_bulletin_version_key UNIQUE (external_event_id, bulletin_version);


--
-- Name: weather_bulletin weather_bulletin_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_bulletin
    ADD CONSTRAINT weather_bulletin_pkey PRIMARY KEY (id);


--
-- Name: weather_reference weather_reference_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_reference
    ADD CONSTRAINT weather_reference_pkey PRIMARY KEY (id);


--
-- Name: weather_review weather_review_pkey; Type: CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_pkey PRIMARY KEY (id);


--
-- Name: activity_attendance_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX activity_attendance_by_cruise ON casms_core.activity_attendance USING btree (cruise_id, cruise_offering_id);


--
-- Name: booking_audit_by_booking; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_audit_by_booking ON casms_core.booking_audit_log USING btree (booking_id, created_at);


--
-- Name: booking_booker_idempotency_unique; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX booking_booker_idempotency_unique ON casms_core.booking USING btree (booker_user_id, idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: booking_by_booker; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_by_booker ON casms_core.booking USING btree (booker_user_id, created_at DESC);


--
-- Name: booking_by_cruise_status; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_by_cruise_status ON casms_core.booking USING btree (cruise_id, booking_status);


--
-- Name: booking_offering_by_supplier_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_offering_by_supplier_cruise ON casms_core.booking_offering_snapshot USING btree (supplier_id, cruise_id);


--
-- Name: booking_passenger_by_booking; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_passenger_by_booking ON casms_core.booking_passenger USING btree (booking_id);


--
-- Name: booking_pending_expiry; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_pending_expiry ON casms_core.booking USING btree (hold_expires_at) WHERE ((booking_status)::text = 'PENDING_PAYMENT'::text);


--
-- Name: booking_room_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX booking_room_by_cruise ON casms_core.booking_room USING btree (cruise_id, allocation_status);


--
-- Name: booking_room_one_active_cabin; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX booking_room_one_active_cabin ON casms_core.booking_room USING btree (cruise_cabin_id) WHERE ((allocation_status)::text = ANY ((ARRAY['HELD'::character varying, 'CONFIRMED'::character varying])::text[]));


--
-- Name: contract_offering_approved_dates; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX contract_offering_approved_dates ON casms_core.contract_offering USING btree (offering_id, effective_from, effective_to) WHERE ((status)::text = ANY ((ARRAY['APPROVED'::character varying, 'RETIRED'::character varying])::text[]));


--
-- Name: contract_offering_contract_scope; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX contract_offering_contract_scope ON casms_core.contract_offering USING btree (supplier_id, contract_id, id);


--
-- Name: cruise_by_ship_schedule; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_by_ship_schedule ON casms_core.cruise USING btree (ship_id, departure_at, return_at);


--
-- Name: cruise_by_status; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_by_status ON casms_core.cruise USING btree (status, sale_control);


--
-- Name: cruise_cabin_by_cruise_type; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_cabin_by_cruise_type ON casms_core.cruise_cabin USING btree (cruise_id, cabin_type_id);


--
-- Name: cruise_cabin_price_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_cabin_price_by_cruise ON casms_core.cruise_cabin_price USING btree (cruise_id);


--
-- Name: cruise_cost_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_cost_by_cruise ON casms_core.cruise_cost USING btree (cruise_id, cost_group);


--
-- Name: cruise_lifecycle_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_lifecycle_by_cruise ON casms_core.cruise_lifecycle_event USING btree (cruise_id, created_at);


--
-- Name: cruise_offering_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_offering_by_cruise ON casms_core.cruise_offering USING btree (cruise_id);


--
-- Name: cruise_review_event_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX cruise_review_event_by_cruise ON casms_core.cruise_review_event USING btree (cruise_id, created_at DESC, id DESC);


--
-- Name: fleet_maintenance_by_area; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX fleet_maintenance_by_area ON casms_core.fleet_maintenance_block USING btree (ship_area_id, status, starts_at, ends_at) WHERE (ship_area_id IS NOT NULL);


--
-- Name: fleet_maintenance_by_cabin; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX fleet_maintenance_by_cabin ON casms_core.fleet_maintenance_block USING btree (ship_cabin_id, status, starts_at, ends_at) WHERE (ship_cabin_id IS NOT NULL);


--
-- Name: fleet_maintenance_by_ship; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX fleet_maintenance_by_ship ON casms_core.fleet_maintenance_block USING btree (ship_id, status, starts_at, ends_at);


--
-- Name: idx_actual_stop_event_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_actual_stop_event_cruise ON casms_core.actual_stop_event USING btree (cruise_id, actual_at);


--
-- Name: idx_cruise_cost_history_cost; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_cruise_cost_history_cost ON casms_core.cruise_cost_history USING btree (cruise_cost_id, occurred_at);


--
-- Name: idx_cruise_manager_user_type; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_cruise_manager_user_type ON casms_core.cruise_manager USING btree (manager_user_id, assignment_type) WHERE active;


--
-- Name: idx_cruise_offering_supplier_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_cruise_offering_supplier_cruise ON casms_core.cruise_offering USING btree (supplier_id, cruise_id) WHERE (supplier_id IS NOT NULL);


--
-- Name: idx_cruise_sync_audit_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_cruise_sync_audit_cruise ON casms_core.cruise_sync_audit_event USING btree (cruise_id, occurred_at DESC);


--
-- Name: idx_cruise_sync_source_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_cruise_sync_source_cruise ON casms_core.cruise_sync_source USING btree (cruise_id, source_status);


--
-- Name: idx_itinerary_audit_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_itinerary_audit_cruise ON casms_core.itinerary_change_audit USING btree (cruise_id, created_at DESC);


--
-- Name: idx_offline_inbox_cruise_review; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_offline_inbox_cruise_review ON casms_core.offline_event_inbox USING btree (cruise_id, status, resolution_status);


--
-- Name: idx_offline_snapshot_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_offline_snapshot_cruise ON casms_core.offline_operational_snapshot USING btree (cruise_id, issued_at DESC);


--
-- Name: idx_route_leg_lookup; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_route_leg_lookup ON casms_core.route_leg_version USING btree (origin_port_id, destination_port_id, status);


--
-- Name: idx_settlement_line_settlement; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_settlement_line_settlement ON casms_core.supplier_settlement_line USING btree (settlement_id);


--
-- Name: idx_settlement_payment_settlement; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_settlement_payment_settlement ON casms_core.supplier_settlement_payment USING btree (settlement_id, payment_date);


--
-- Name: idx_supplier_settlement_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_supplier_settlement_cruise ON casms_core.supplier_settlement USING btree (cruise_id);


--
-- Name: idx_supplier_settlement_supplier; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_supplier_settlement_supplier ON casms_core.supplier_settlement USING btree (supplier_id, status);


--
-- Name: idx_weather_alert_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_weather_alert_cruise ON casms_core.weather_alert USING btree (cruise_id, updated_at DESC);


--
-- Name: idx_weather_alert_inbox; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_weather_alert_inbox ON casms_core.weather_alert USING btree (alert_status, review_priority, affected_starts_at);


--
-- Name: idx_weather_bulletin_active; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_weather_bulletin_active ON casms_core.weather_bulletin USING btree (status, effective_from, expires_at);


--
-- Name: idx_weather_ref_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_weather_ref_cruise ON casms_core.weather_reference USING btree (cruise_id, fetched_at DESC);


--
-- Name: idx_weather_review_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX idx_weather_review_cruise ON casms_core.weather_review USING btree (cruise_id, reviewed_at DESC);


--
-- Name: ix_bpal_booking; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ix_bpal_booking ON casms_core.booking_passenger_account_link USING btree (booking_id);


--
-- Name: ix_bpal_linked_user; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ix_bpal_linked_user ON casms_core.booking_passenger_account_link USING btree (linked_user_id, link_status);


--
-- Name: ix_email_outbox_pending; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ix_email_outbox_pending ON casms_core.email_notification_outbox USING btree (status, next_attempt_at);


--
-- Name: ix_ivc_user_purpose; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ix_ivc_user_purpose ON casms_core.identity_verification_challenge USING btree (user_id, purpose, status);


--
-- Name: ix_supplier_account_supplier; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ix_supplier_account_supplier ON casms_core.supplier_account USING btree (supplier_id);


--
-- Name: ix_user_invite_user; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ix_user_invite_user ON casms_core.user_invite USING btree (user_id);


--
-- Name: offering_window_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX offering_window_by_cruise ON casms_core.offering_window USING btree (cruise_id, starts_at, ends_at);


--
-- Name: offline_inbox_by_cruise_status; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX offline_inbox_by_cruise_status ON casms_core.offline_event_inbox USING btree (cruise_id, status);


--
-- Name: one_active_cruise_role_assignment; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX one_active_cruise_role_assignment ON casms_core.cruise_manager USING btree (cruise_id, assignment_type) WHERE active;


--
-- Name: one_current_pos_placement; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX one_current_pos_placement ON casms_core.pos_placement USING btree (device_id) WHERE (released_at IS NULL);


--
-- Name: one_onboard_placement_per_area; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX one_onboard_placement_per_area ON casms_core.offering_placement USING btree (ship_id, offering_id, ship_area_id) WHERE ((ship_id IS NOT NULL) AND ((status)::text = 'ACTIVE'::text));


--
-- Name: one_shore_location_per_offering; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX one_shore_location_per_offering ON casms_core.offering_placement USING btree (offering_id) WHERE (destination_id IS NOT NULL);


--
-- Name: passenger_checkin_by_passenger; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX passenger_checkin_by_passenger ON casms_core.passenger_checkin_event USING btree (booking_passenger_id, created_at);


--
-- Name: passenger_entitlement_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX passenger_entitlement_by_cruise ON casms_core.passenger_entitlement USING btree (cruise_id, status);


--
-- Name: passenger_qr_one_active; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX passenger_qr_one_active ON casms_core.passenger_qr_credential USING btree (booking_passenger_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: payment_event_bank_ref_unique; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX payment_event_bank_ref_unique ON casms_core.payment_provider_event USING btree (bank_reference_code) WHERE (bank_reference_code IS NOT NULL);


--
-- Name: payment_event_by_booking; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX payment_event_by_booking ON casms_core.payment_provider_event USING btree (matched_booking_id);


--
-- Name: payment_recon_by_status; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX payment_recon_by_status ON casms_core.payment_reconciliation USING btree (status, created_at DESC);


--
-- Name: pos_device_cred_one_active; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX pos_device_cred_one_active ON casms_core.pos_device_credential USING btree (device_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: pos_devices_by_ship; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX pos_devices_by_ship ON casms_core.pos_device USING btree (ship_id, id);


--
-- Name: pos_placement_as_of_idx; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX pos_placement_as_of_idx ON casms_core.pos_placement USING btree (device_id, placed_at, released_at);


--
-- Name: pos_placement_history; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX pos_placement_history ON casms_core.pos_placement USING btree (device_id, placed_at);


--
-- Name: service_usage_by_cruise_offering; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX service_usage_by_cruise_offering ON casms_core.service_usage_event USING btree (cruise_id, cruise_offering_id, reversed);


--
-- Name: service_usage_by_passenger; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX service_usage_by_passenger ON casms_core.service_usage_event USING btree (booking_passenger_id, cruise_offering_id);


--
-- Name: ship_active_manager; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX ship_active_manager ON casms_core.ship_manager_assignment USING btree (ship_id) WHERE ((assignment_status)::text = 'ACTIVE'::text);


--
-- Name: ship_cabin_by_ship; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ship_cabin_by_ship ON casms_core.ship_cabin USING btree (ship_id, cabin_type_id);


--
-- Name: ship_cabin_unique_model_cabin; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX ship_cabin_unique_model_cabin ON casms_core.ship_cabin USING btree (ship_id, model_cabin_code) WHERE (model_cabin_code IS NOT NULL);


--
-- Name: ship_manager_history; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ship_manager_history ON casms_core.ship_manager_assignment USING btree (ship_id, effective_from);


--
-- Name: ship_manager_scope; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ship_manager_scope ON casms_core.ship_manager_assignment USING btree (manager_user_id, ship_id) WHERE ((assignment_status)::text = 'ACTIVE'::text);


--
-- Name: ship_model_cabin_by_version; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ship_model_cabin_by_version ON casms_core.ship_model_cabin USING btree (model_version_id, deck_code);


--
-- Name: ship_model_version_asset_by_sha; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX ship_model_version_asset_by_sha ON casms_core.ship_model_version_asset USING btree (asset_sha256);


--
-- Name: shore_trip_confirmation_by_cruise; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX shore_trip_confirmation_by_cruise ON casms_core.shore_trip_confirmation USING btree (cruise_id, offering_id);


--
-- Name: supplier_menu_item_product; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX supplier_menu_item_product ON casms_core.supplier_menu_item USING btree (product_id, supplier_id);


--
-- Name: supplier_menu_one_active; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX supplier_menu_one_active ON casms_core.supplier_menu USING btree (offering_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: supplier_menu_tenant; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE INDEX supplier_menu_tenant ON casms_core.supplier_menu USING btree (supplier_id, offering_id, id);


--
-- Name: supplier_team_one_approved; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX supplier_team_one_approved ON casms_core.supplier_team USING btree (supplier_id, code) WHERE ((status)::text = 'APPROVED'::text);


--
-- Name: uq_app_user_normalized_phone; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_app_user_normalized_phone ON casms_core.app_user USING btree (normalized_phone) WHERE (normalized_phone IS NOT NULL);


--
-- Name: uq_app_user_username_folded; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_app_user_username_folded ON casms_core.app_user USING btree (lower((username)::text));


--
-- Name: uq_booking_passenger_one_effective_link; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_booking_passenger_one_effective_link ON casms_core.booking_passenger_account_link USING btree (booking_passenger_id) WHERE ((link_status)::text = ANY ((ARRAY['PENDING_VERIFICATION'::character varying, 'ACTIVE'::character varying, 'IDENTITY_CONFLICT'::character varying])::text[]));


--
-- Name: uq_bpal_one_active_user_per_booking; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_bpal_one_active_user_per_booking ON casms_core.booking_passenger_account_link USING btree (booking_id, linked_user_id) WHERE ((linked_user_id IS NOT NULL) AND ((link_status)::text = 'ACTIVE'::text));


--
-- Name: uq_cruise_sync_source_device; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_cruise_sync_source_device ON casms_core.cruise_sync_source USING btree (cruise_id, device_id) WHERE (device_id IS NOT NULL);


--
-- Name: uq_cruise_sync_source_human; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_cruise_sync_source_human ON casms_core.cruise_sync_source USING btree (cruise_id, actor_user_id) WHERE (actor_user_id IS NOT NULL);


--
-- Name: uq_offline_snapshot_device_ver; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_offline_snapshot_device_ver ON casms_core.offline_operational_snapshot USING btree (cruise_id, device_id, snapshot_version) WHERE (device_id IS NOT NULL);


--
-- Name: uq_offline_snapshot_human_ver; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_offline_snapshot_human_ver ON casms_core.offline_operational_snapshot USING btree (cruise_id, actor_user_id, snapshot_version) WHERE (actor_user_id IS NOT NULL);


--
-- Name: uq_route_leg_scope_version; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_route_leg_scope_version ON casms_core.route_leg_version USING btree (origin_port_id, destination_port_id, COALESCE(ship_model_version_id, '00000000-0000-0000-0000-000000000000'::uuid), COALESCE(ship_id, '00000000-0000-0000-0000-000000000000'::uuid), version);


--
-- Name: uq_settlement_line_source; Type: INDEX; Schema: casms_core; Owner: -
--

CREATE UNIQUE INDEX uq_settlement_line_source ON casms_core.supplier_settlement_line USING btree (source_type, source_ref_id) WHERE (source_ref_id IS NOT NULL);


--
-- Name: app_user app_user_lifecycle_safety_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER app_user_lifecycle_safety_guard BEFORE DELETE OR UPDATE ON casms_core.app_user FOR EACH ROW EXECUTE FUNCTION casms_core.guard_app_user_lifecycle_safety();


--
-- Name: ship_area area_committed_dependencies_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER area_committed_dependencies_guard BEFORE UPDATE ON casms_core.ship_area FOR EACH ROW EXECUTE FUNCTION casms_core.guard_area_committed_dependencies();


--
-- Name: ship_area area_deactivation_pos_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER area_deactivation_pos_guard BEFORE UPDATE ON casms_core.ship_area FOR EACH ROW EXECUTE FUNCTION casms_core.guard_area_deactivation_pos();


--
-- Name: ship_manager_assignment assignment_manager_required; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER assignment_manager_required AFTER INSERT OR UPDATE ON casms_core.ship_manager_assignment DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_ship_manager_at_commit();


--
-- Name: booking_audit_log booking_audit_log_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER booking_audit_log_immutable BEFORE DELETE OR UPDATE ON casms_core.booking_audit_log FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: booking_offering_snapshot booking_offering_snapshot_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER booking_offering_snapshot_immutable BEFORE DELETE OR UPDATE ON casms_core.booking_offering_snapshot FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: booking_package_snapshot booking_package_snapshot_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER booking_package_snapshot_immutable BEFORE DELETE OR UPDATE ON casms_core.booking_package_snapshot FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: booking booking_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER booking_revision BEFORE UPDATE ON casms_core.booking FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: booking_room booking_room_snapshot_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER booking_room_snapshot_guard BEFORE DELETE OR UPDATE ON casms_core.booking_room FOR EACH ROW EXECUTE FUNCTION casms_core.guard_booking_room_snapshot_immutable();


--
-- Name: app_user bump_account_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER bump_account_version BEFORE UPDATE ON casms_core.app_user FOR EACH ROW EXECUTE FUNCTION casms_core.bump_account_version();


--
-- Name: cabin_type cabin_type_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cabin_type_revision BEFORE UPDATE ON casms_core.cabin_type FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: supplier_capability capability_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER capability_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_capability FOR EACH ROW EXECUTE FUNCTION casms_core.guard_capability();


--
-- Name: contract_offering catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.contract_offering FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: offering catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.offering FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: product catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.product FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: supplier catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.supplier FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: supplier_contract catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.supplier_contract FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: supplier_menu catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.supplier_menu FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: supplier_team catalog_audit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.supplier_team FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit();


--
-- Name: contract_offering catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.contract_offering FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: offering catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.offering FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: product catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.product FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: supplier_capability catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_capability FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: supplier_contract catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_contract FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: supplier_menu catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_menu FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: supplier_menu_item catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_menu_item FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: supplier_team catalog_serialize; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_serialize BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_team FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: contract_offering catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.contract_offering FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: offering catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.offering FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: product catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.product FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: supplier catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.supplier FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: supplier_contract catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.supplier_contract FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: supplier_menu catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.supplier_menu FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: supplier_team catalog_version; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.supplier_team FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: app_user check_account_lifecycle; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER check_account_lifecycle AFTER INSERT OR DELETE OR UPDATE ON casms_core.app_user DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_supplier_account_lifecycle();


--
-- Name: supplier_account check_binding_lifecycle; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER check_binding_lifecycle AFTER INSERT OR DELETE OR UPDATE ON casms_core.supplier_account DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_supplier_account_lifecycle();


--
-- Name: ship_model check_model_complete_at_commit; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER check_model_complete_at_commit AFTER INSERT OR UPDATE ON casms_core.ship_model DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_model_complete();


--
-- Name: supplier check_supplier_lifecycle; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER check_supplier_lifecycle AFTER DELETE OR UPDATE ON casms_core.supplier DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_supplier_account_lifecycle();


--
-- Name: supplier_contract contract_calendar; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER contract_calendar BEFORE UPDATE ON casms_core.supplier_contract FOR EACH ROW EXECUTE FUNCTION casms_core.guard_contract_calendar();


--
-- Name: supplier_contract contract_committed_cruise_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER contract_committed_cruise_guard BEFORE UPDATE ON casms_core.supplier_contract FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();


--
-- Name: supplier_contract contract_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER contract_guard BEFORE INSERT OR UPDATE ON casms_core.supplier_contract FOR EACH ROW EXECUTE FUNCTION casms_core.guard_contract();


--
-- Name: cruise_cabin cruise_cabin_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cabin_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_cabin FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_cabin cruise_cabin_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cabin_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_cabin FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_cabin_price cruise_cabin_price_approved_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cabin_price_approved_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_cabin_price FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_cabin_price cruise_cabin_price_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cabin_price_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_cabin_price FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_cabin_price cruise_cabin_price_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cabin_price_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_cabin_price FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_cabin_price_freeze();


--
-- Name: cruise_cabin_price cruise_cabin_price_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cabin_price_revision BEFORE UPDATE ON casms_core.cruise_cabin_price FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: cruise cruise_cancel_paid_bookings_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cancel_paid_bookings_guard BEFORE UPDATE ON casms_core.cruise FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_cancel_paid_bookings();


--
-- Name: cruise_cost cruise_cost_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cost_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_cost FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_cost cruise_cost_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cost_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_cost FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_cost_history cruise_cost_history_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cost_history_immutable BEFORE DELETE OR UPDATE ON casms_core.cruise_cost_history FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_cost_history_append_only();


--
-- Name: cruise_cost cruise_cost_verification_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_cost_verification_guard BEFORE UPDATE ON casms_core.cruise_cost FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_cost_verification();


--
-- Name: cruise_leg cruise_leg_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_leg_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_leg FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_leg cruise_leg_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_leg_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_leg FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_leg cruise_leg_route_endpoints_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_leg_route_endpoints_guard BEFORE INSERT OR UPDATE ON casms_core.cruise_leg FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_leg_route_endpoints();


--
-- Name: cruise_lifecycle_event cruise_lifecycle_append_only; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_lifecycle_append_only BEFORE DELETE OR UPDATE ON casms_core.cruise_lifecycle_event FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: cruise cruise_maker_checker_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_maker_checker_guard BEFORE INSERT OR UPDATE ON casms_core.cruise FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_maker_checker();


--
-- Name: cruise_manager cruise_manager_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_manager_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_manager FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_offering cruise_offering_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_offering_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_offering FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_offering cruise_offering_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_offering_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_offering cruise_offering_integrity_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_offering_integrity_guard BEFORE INSERT OR UPDATE ON casms_core.cruise_offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_offering_integrity();


--
-- Name: cruise_port cruise_port_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_port_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_port FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_port cruise_port_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_port_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_port FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_regulation cruise_regulation_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_regulation_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_regulation FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise_review_event cruise_review_event_append_only; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_review_event_append_only BEFORE DELETE OR UPDATE ON casms_core.cruise_review_event FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: cruise cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_revision BEFORE UPDATE ON casms_core.cruise FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: cruise_manager cruise_role_assignment_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_role_assignment_guard BEFORE INSERT OR UPDATE ON casms_core.cruise_manager FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_role_assignment();


--
-- Name: cruise_manager cruise_role_assignment_no_delete; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_role_assignment_no_delete BEFORE DELETE ON casms_core.cruise_manager FOR EACH ROW EXECUTE FUNCTION casms_core.forbid_cruise_role_assignment_delete();


--
-- Name: cruise cruise_schedule_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_schedule_guard BEFORE INSERT OR UPDATE ON casms_core.cruise FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_schedule_and_freeze();


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_sync_audit_event_immutable BEFORE DELETE OR UPDATE ON casms_core.cruise_sync_audit_event FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: cruise_team cruise_team_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_team_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.cruise_team FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: cruise_team cruise_team_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_team_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_team FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: cruise cruise_template_immutability_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_template_immutability_guard BEFORE UPDATE ON casms_core.cruise FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_template_immutability();


--
-- Name: cruise_template cruise_template_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_template_revision BEFORE UPDATE ON casms_core.cruise_template FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: cruise_template_version cruise_template_version_immutability_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER cruise_template_version_immutability_guard BEFORE UPDATE ON casms_core.cruise_template_version FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_template_version_immutability();


--
-- Name: destination destination_writer_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER destination_writer_guard BEFORE INSERT ON casms_core.destination FOR EACH ROW EXECUTE FUNCTION casms_core.guard_geography_writer();


--
-- Name: pos_device device_placement_status; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER device_placement_status AFTER INSERT OR UPDATE ON casms_core.pos_device DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_device_active_placement();


--
-- Name: fleet_maintenance_block fleet_maintenance_block_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER fleet_maintenance_block_guard BEFORE INSERT OR UPDATE ON casms_core.fleet_maintenance_block FOR EACH ROW EXECUTE FUNCTION casms_core.guard_fleet_maintenance_block();


--
-- Name: fleet_maintenance_block fleet_maintenance_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER fleet_maintenance_revision BEFORE UPDATE ON casms_core.fleet_maintenance_block FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: supplier_account invalidate_binding_sessions; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER invalidate_binding_sessions AFTER INSERT OR DELETE OR UPDATE ON casms_core.supplier_account FOR EACH ROW EXECUTE FUNCTION casms_core.invalidate_binding_sessions();


--
-- Name: supplier invalidate_supplier_sessions; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER invalidate_supplier_sessions AFTER UPDATE OF status ON casms_core.supplier FOR EACH ROW WHEN (((old.status)::text IS DISTINCT FROM (new.status)::text)) EXECUTE FUNCTION casms_core.invalidate_supplier_sessions();


--
-- Name: ship_manager_assignment manager_assignment_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER manager_assignment_guard BEFORE INSERT OR UPDATE ON casms_core.ship_manager_assignment FOR EACH ROW EXECUTE FUNCTION casms_core.guard_manager_assignment();


--
-- Name: supplier_menu menu_calendar; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER menu_calendar BEFORE UPDATE ON casms_core.supplier_menu FOR EACH ROW EXECUTE FUNCTION casms_core.guard_menu_calendar();


--
-- Name: supplier_menu menu_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER menu_guard BEFORE INSERT OR UPDATE ON casms_core.supplier_menu FOR EACH ROW EXECUTE FUNCTION casms_core.guard_menu();


--
-- Name: supplier_menu_item menu_item_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER menu_item_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_menu_item FOR EACH ROW EXECUTE FUNCTION casms_core.guard_menu_item();


--
-- Name: ship_model_area model_area_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER model_area_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_area FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_structure();


--
-- Name: ship_model_cabin model_cabin_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER model_cabin_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_cabin FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_structure();


--
-- Name: ship_model_deck model_deck_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER model_deck_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_deck FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_structure();


--
-- Name: ship_model model_provision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER model_provision BEFORE INSERT ON casms_core.ship_model FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_provision();


--
-- Name: ship_model model_update_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER model_update_guard BEFORE UPDATE ON casms_core.ship_model FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_update();


--
-- Name: ship_model_version model_version_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER model_version_guard BEFORE INSERT OR UPDATE ON casms_core.ship_model_version FOR EACH ROW EXECUTE FUNCTION casms_core.guard_model_version();


--
-- Name: offering offering_committed_cruise_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_committed_cruise_guard BEFORE UPDATE ON casms_core.offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();


--
-- Name: offering offering_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_guard BEFORE INSERT OR UPDATE ON casms_core.offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_offering();


--
-- Name: offering_placement offering_placement_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_placement_guard BEFORE INSERT OR UPDATE ON casms_core.offering_placement FOR EACH ROW EXECUTE FUNCTION casms_core.guard_offering_placement();


--
-- Name: offering_placement offering_placement_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_placement_revision BEFORE UPDATE ON casms_core.offering_placement FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: offering_window offering_window_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_window_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.offering_window FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: offering_window offering_window_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_window_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.offering_window FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: offering_window offering_window_shore_integrity_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offering_window_shore_integrity_guard BEFORE INSERT OR UPDATE ON casms_core.offering_window FOR EACH ROW EXECUTE FUNCTION casms_core.guard_offering_window_shore_integrity();


--
-- Name: offline_operational_snapshot offline_operational_snapshot_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER offline_operational_snapshot_immutable BEFORE DELETE OR UPDATE ON casms_core.offline_operational_snapshot FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: booking_passenger_account_link passenger_account_link_role_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER passenger_account_link_role_guard BEFORE INSERT OR UPDATE ON casms_core.booking_passenger_account_link FOR EACH ROW EXECUTE FUNCTION casms_core.guard_passenger_account_link_role();


--
-- Name: passenger_checkin_event passenger_checkin_append_only; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER passenger_checkin_append_only BEFORE DELETE OR UPDATE ON casms_core.passenger_checkin_event FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: passenger_entitlement passenger_entitlement_integrity_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER passenger_entitlement_integrity_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.passenger_entitlement FOR EACH ROW EXECUTE FUNCTION casms_core.guard_entitlement_source_and_immutability();


--
-- Name: passenger_profile passenger_profile_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER passenger_profile_revision BEFORE UPDATE ON casms_core.passenger_profile FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: payment_provider_event payment_provider_event_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER payment_provider_event_immutable BEFORE DELETE OR UPDATE ON casms_core.payment_provider_event FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: pos_placement placement_device_status; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER placement_device_status AFTER INSERT OR UPDATE ON casms_core.pos_placement DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_device_active_placement();


--
-- Name: port port_update_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER port_update_guard BEFORE UPDATE ON casms_core.port FOR EACH ROW EXECUTE FUNCTION casms_core.guard_port_update();


--
-- Name: port port_writer_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER port_writer_guard BEFORE INSERT ON casms_core.port FOR EACH ROW EXECUTE FUNCTION casms_core.guard_geography_writer();


--
-- Name: pos_device pos_device_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER pos_device_guard BEFORE INSERT OR UPDATE ON casms_core.pos_device FOR EACH ROW EXECUTE FUNCTION casms_core.guard_pos_device();


--
-- Name: pos_device pos_device_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER pos_device_revision BEFORE UPDATE ON casms_core.pos_device FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: pos_placement pos_placement_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER pos_placement_guard BEFORE INSERT OR UPDATE ON casms_core.pos_placement FOR EACH ROW EXECUTE FUNCTION casms_core.guard_pos_placement();


--
-- Name: product product_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER product_guard BEFORE INSERT OR UPDATE ON casms_core.product FOR EACH ROW EXECUTE FUNCTION casms_core.guard_product();


--
-- Name: contract_offering rate_calendar; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER rate_calendar BEFORE INSERT OR UPDATE ON casms_core.contract_offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_rate_calendar();


--
-- Name: contract_offering rate_committed_cruise_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER rate_committed_cruise_guard BEFORE UPDATE ON casms_core.contract_offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();


--
-- Name: contract_offering rate_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER rate_guard BEFORE INSERT OR UPDATE ON casms_core.contract_offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_rate();


--
-- Name: route_leg_version route_leg_version_integrity_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER route_leg_version_integrity_guard BEFORE INSERT OR UPDATE ON casms_core.route_leg_version FOR EACH ROW EXECUTE FUNCTION casms_core.guard_route_leg_version_integrity();


--
-- Name: supplier_account serialize_binding_write; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_binding_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier_account FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: cruise_manager serialize_cruise_manager_write; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_cruise_manager_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_manager FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: cruise_offering serialize_cruise_offering_write; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_cruise_offering_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_offering FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: cruise_team serialize_cruise_team_write; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_cruise_team_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.cruise_team FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: fleet_maintenance_block serialize_fleet_maintenance_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_maintenance_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.fleet_maintenance_block FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_model_cabin serialize_fleet_model_cabin_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_model_cabin_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_cabin FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: fleet_capability serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.fleet_capability FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_area serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_area FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_manager_assignment serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_manager_assignment FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_model serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_model_area serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_area FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_model_deck serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_deck FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_model_version serialize_fleet_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_fleet_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_model_version FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: destination serialize_location_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_location_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.destination FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: offering_placement serialize_location_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_location_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.offering_placement FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: port serialize_location_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_location_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.port FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: pos_device serialize_pos_device; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_pos_device BEFORE INSERT OR DELETE OR UPDATE ON casms_core.pos_device FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: pos_placement serialize_pos_placement; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_pos_placement BEFORE INSERT OR DELETE OR UPDATE ON casms_core.pos_placement FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: ship_cabin serialize_ship_cabin_writes; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_ship_cabin_writes BEFORE INSERT OR DELETE OR UPDATE ON casms_core.ship_cabin FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: supplier serialize_supplier_write; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_supplier_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.supplier FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: app_user serialize_user_write; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER serialize_user_write BEFORE INSERT OR DELETE OR UPDATE ON casms_core.app_user FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes();


--
-- Name: service_package service_package_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_package_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.service_package FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: service_package service_package_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_package_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.service_package FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: service_package_offering service_package_offering_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_package_offering_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.service_package_offering FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: service_package_offering service_package_offering_freeze_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_package_offering_freeze_guard BEFORE INSERT OR DELETE OR UPDATE ON casms_core.service_package_offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_approved_cruise_child_freeze();


--
-- Name: service_package service_package_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_package_revision BEFORE UPDATE ON casms_core.service_package FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: service_usage_item service_usage_item_append_only; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_usage_item_append_only BEFORE DELETE OR UPDATE ON casms_core.service_usage_item FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: service_usage_reversal service_usage_reversal_append_only; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER service_usage_reversal_append_only BEFORE DELETE OR UPDATE ON casms_core.service_usage_reversal FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: ship_area ship_area_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_area_guard BEFORE INSERT OR UPDATE ON casms_core.ship_area FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_area();


--
-- Name: ship_area ship_area_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_area_revision BEFORE UPDATE ON casms_core.ship_area FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: ship_cabin ship_cabin_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_cabin_guard BEFORE INSERT OR UPDATE ON casms_core.ship_cabin FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_cabin();


--
-- Name: ship_cabin ship_cabin_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_cabin_revision BEFORE UPDATE ON casms_core.ship_cabin FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: ship ship_committed_dependencies_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_committed_dependencies_guard BEFORE UPDATE ON casms_core.ship FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_committed_dependencies();


--
-- Name: ship ship_decommission_cruise_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_decommission_cruise_guard BEFORE UPDATE ON casms_core.ship FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_decommission_cruise();


--
-- Name: ship ship_decommission_pos_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_decommission_pos_guard BEFORE UPDATE ON casms_core.ship FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship_decommission_pos();


--
-- Name: ship ship_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_guard BEFORE INSERT OR UPDATE ON casms_core.ship FOR EACH ROW EXECUTE FUNCTION casms_core.guard_ship();


--
-- Name: ship ship_manager_required; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER ship_manager_required AFTER INSERT OR UPDATE ON casms_core.ship DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_ship_manager_at_commit();


--
-- Name: ship_model_asset_blob ship_model_asset_blob_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_model_asset_blob_immutable BEFORE DELETE OR UPDATE ON casms_core.ship_model_asset_blob FOR EACH ROW EXECUTE FUNCTION casms_core.guard_immutable_model_asset();


--
-- Name: ship_model_version_asset ship_model_version_asset_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_model_version_asset_immutable BEFORE DELETE OR UPDATE ON casms_core.ship_model_version_asset FOR EACH ROW EXECUTE FUNCTION casms_core.guard_immutable_model_asset();


--
-- Name: ship ship_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER ship_revision BEFORE UPDATE ON casms_core.ship FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision();


--
-- Name: offering shore_activation_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER shore_activation_guard BEFORE INSERT OR UPDATE ON casms_core.offering FOR EACH ROW EXECUTE FUNCTION casms_core.guard_shore_activation();


--
-- Name: shore_trip_confirmation shore_trip_confirmation_bump_cruise_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER shore_trip_confirmation_bump_cruise_revision AFTER INSERT OR DELETE OR UPDATE ON casms_core.shore_trip_confirmation FOR EACH ROW EXECUTE FUNCTION casms_core.bump_cruise_aggregate_revision();


--
-- Name: supplier_account supplier_account_revision; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_account_revision BEFORE UPDATE ON casms_core.supplier_account FOR EACH ROW EXECUTE FUNCTION casms_core.update_supplier_account_revision();


--
-- Name: supplier supplier_catalog_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_catalog_guard BEFORE DELETE OR UPDATE ON casms_core.supplier FOR EACH ROW EXECUTE FUNCTION casms_core.guard_supplier_change();


--
-- Name: supplier supplier_insert_code; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_insert_code BEFORE INSERT ON casms_core.supplier FOR EACH ROW EXECUTE FUNCTION casms_core.fill_supplier_code();


--
-- Name: supplier_settlement supplier_settlement_immutability_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_settlement_immutability_guard BEFORE DELETE OR UPDATE ON casms_core.supplier_settlement FOR EACH ROW EXECUTE FUNCTION casms_core.guard_supplier_settlement_immutability();


--
-- Name: supplier_settlement_line supplier_settlement_line_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_settlement_line_immutable BEFORE DELETE OR UPDATE ON casms_core.supplier_settlement_line FOR EACH ROW EXECUTE FUNCTION casms_core.guard_settlement_line_and_payment_append_only();


--
-- Name: supplier_settlement_payment supplier_settlement_payment_bounds_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_settlement_payment_bounds_guard BEFORE INSERT ON casms_core.supplier_settlement_payment FOR EACH ROW EXECUTE FUNCTION casms_core.guard_settlement_payment_bounds();


--
-- Name: supplier_settlement_payment supplier_settlement_payment_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER supplier_settlement_payment_immutable BEFORE DELETE OR UPDATE ON casms_core.supplier_settlement_payment FOR EACH ROW EXECUTE FUNCTION casms_core.guard_settlement_line_and_payment_append_only();


--
-- Name: supplier_team team_calendar; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER team_calendar BEFORE INSERT OR UPDATE ON casms_core.supplier_team FOR EACH ROW EXECUTE FUNCTION casms_core.guard_team_calendar();


--
-- Name: supplier_team team_committed_cruise_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER team_committed_cruise_guard BEFORE UPDATE ON casms_core.supplier_team FOR EACH ROW EXECUTE FUNCTION casms_core.guard_committed_cruise_catalog_dependency();


--
-- Name: supplier_team team_committed_cruise_supersession_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE CONSTRAINT TRIGGER team_committed_cruise_supersession_guard AFTER UPDATE ON casms_core.supplier_team DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION casms_core.check_team_supersession_at_commit();


--
-- Name: supplier_team team_guard; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER team_guard BEFORE INSERT OR UPDATE ON casms_core.supplier_team FOR EACH ROW EXECUTE FUNCTION casms_core.guard_team();


--
-- Name: verified_bank_transaction verified_bank_tx_immutable; Type: TRIGGER; Schema: casms_core; Owner: -
--

CREATE TRIGGER verified_bank_tx_immutable BEFORE DELETE OR UPDATE ON casms_core.verified_bank_transaction FOR EACH ROW EXECUTE FUNCTION casms_core.guard_be05_append_only();


--
-- Name: activity_attendance activity_attendance_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: activity_attendance activity_attendance_booking_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_booking_id_cruise_id_fkey FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: activity_attendance activity_attendance_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_booking_passenger_id_booking_id_fkey FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES casms_core.booking_passenger(id, booking_id);


--
-- Name: activity_attendance activity_attendance_cruise_offering_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_cruise_offering_id_cruise_id_fkey FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES casms_core.cruise_offering(id, cruise_id);


--
-- Name: activity_attendance activity_attendance_cruise_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_cruise_port_id_fkey FOREIGN KEY (cruise_port_id) REFERENCES casms_core.cruise_port(id);


--
-- Name: activity_attendance activity_attendance_entitlement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_entitlement_id_fkey FOREIGN KEY (entitlement_id) REFERENCES casms_core.passenger_entitlement(id);


--
-- Name: activity_attendance activity_attendance_offering_window_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_offering_window_id_fkey FOREIGN KEY (offering_window_id) REFERENCES casms_core.offering_window(id);


--
-- Name: activity_attendance activity_attendance_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.activity_attendance
    ADD CONSTRAINT activity_attendance_snapshot_id_fkey FOREIGN KEY (snapshot_id) REFERENCES casms_core.offline_operational_snapshot(id);


--
-- Name: actual_stop_event actual_stop_event_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.actual_stop_event
    ADD CONSTRAINT actual_stop_event_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: actual_stop_event actual_stop_event_port_cruise_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.actual_stop_event
    ADD CONSTRAINT actual_stop_event_port_cruise_fk FOREIGN KEY (cruise_port_id, cruise_id) REFERENCES casms_core.cruise_port(id, cruise_id);


--
-- Name: actual_stop_event actual_stop_event_recorded_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.actual_stop_event
    ADD CONSTRAINT actual_stop_event_recorded_by_fkey FOREIGN KEY (recorded_by) REFERENCES casms_core.app_user(id);


--
-- Name: booking_audit_log booking_audit_log_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_audit_log
    ADD CONSTRAINT booking_audit_log_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: booking_audit_log booking_audit_log_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_audit_log
    ADD CONSTRAINT booking_audit_log_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: booking booking_booker_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_booker_user_id_fkey FOREIGN KEY (booker_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: booking booking_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: booking_offering_snapshot booking_off_snap_commercial_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_off_snap_commercial_fk FOREIGN KEY (cruise_offering_id, cruise_id, supplier_id, contract_id, rate_id) REFERENCES casms_core.cruise_offering(id, cruise_id, supplier_id, contract_id, rate_id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_booking_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_booking_id_cruise_id_fkey FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_contract_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_contract_id_fkey FOREIGN KEY (contract_id) REFERENCES casms_core.supplier_contract(id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_cruise_offering_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_cruise_offering_id_cruise_id_fkey FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES casms_core.cruise_offering(id, cruise_id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_rate_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_rate_id_fkey FOREIGN KEY (rate_id) REFERENCES casms_core.contract_offering(id);


--
-- Name: booking_offering_snapshot booking_offering_snapshot_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_offering_snapshot
    ADD CONSTRAINT booking_offering_snapshot_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: booking_package_snapshot booking_package_snapshot_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_package_snapshot
    ADD CONSTRAINT booking_package_snapshot_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: booking_package_snapshot booking_package_snapshot_service_package_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_package_snapshot
    ADD CONSTRAINT booking_package_snapshot_service_package_id_cruise_id_fkey FOREIGN KEY (service_package_id, cruise_id) REFERENCES casms_core.service_package(id, cruise_id);


--
-- Name: booking_passenger_account_link booking_passenger_account_lin_booking_passenger_id_booking_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger_account_link
    ADD CONSTRAINT booking_passenger_account_lin_booking_passenger_id_booking_fkey FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES casms_core.booking_passenger(id, booking_id);


--
-- Name: booking_passenger_account_link booking_passenger_account_link_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger_account_link
    ADD CONSTRAINT booking_passenger_account_link_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: booking_passenger_account_link booking_passenger_account_link_linked_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger_account_link
    ADD CONSTRAINT booking_passenger_account_link_linked_user_id_fkey FOREIGN KEY (linked_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: booking_passenger_account_link booking_passenger_account_link_managed_by_booker_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger_account_link
    ADD CONSTRAINT booking_passenger_account_link_managed_by_booker_id_fkey FOREIGN KEY (managed_by_booker_id) REFERENCES casms_core.app_user(id);


--
-- Name: booking_passenger booking_passenger_booking_room_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_passenger
    ADD CONSTRAINT booking_passenger_booking_room_id_booking_id_fkey FOREIGN KEY (booking_room_id, booking_id) REFERENCES casms_core.booking_room(id, booking_id);


--
-- Name: booking_package_snapshot booking_pkg_snap_booking_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_package_snapshot
    ADD CONSTRAINT booking_pkg_snap_booking_fk FOREIGN KEY (booking_id, cruise_id, service_package_id) REFERENCES casms_core.booking(id, cruise_id, service_package_id);


--
-- Name: booking_room booking_room_booking_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_booking_id_cruise_id_fkey FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: booking_room booking_room_cabin_type_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_cabin_type_fk FOREIGN KEY (cruise_cabin_id, cruise_id, cabin_type_id) REFERENCES casms_core.cruise_cabin(id, cruise_id, cabin_type_id);


--
-- Name: booking_room booking_room_cabin_type_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_cabin_type_id_fkey FOREIGN KEY (cabin_type_id) REFERENCES casms_core.cabin_type(id);


--
-- Name: booking_room booking_room_cruise_cabin_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking_room
    ADD CONSTRAINT booking_room_cruise_cabin_id_cruise_id_fkey FOREIGN KEY (cruise_cabin_id, cruise_id) REFERENCES casms_core.cruise_cabin(id, cruise_id);


--
-- Name: booking booking_service_package_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.booking
    ADD CONSTRAINT booking_service_package_id_cruise_id_fkey FOREIGN KEY (service_package_id, cruise_id) REFERENCES casms_core.service_package(id, cruise_id);


--
-- Name: cabin_type cabin_type_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cabin_type
    ADD CONSTRAINT cabin_type_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: cabin_type cabin_type_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cabin_type
    ADD CONSTRAINT cabin_type_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: catalog_event catalog_event_actor_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.catalog_event
    ADD CONSTRAINT catalog_event_actor_id_fkey FOREIGN KEY (actor_id) REFERENCES casms_core.app_user(id);


--
-- Name: contract_offering contract_offering_approved_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_approved_by_fkey FOREIGN KEY (approved_by) REFERENCES casms_core.app_user(id);


--
-- Name: contract_offering contract_offering_contract_id_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_contract_id_supplier_id_fkey FOREIGN KEY (contract_id, supplier_id) REFERENCES casms_core.supplier_contract(id, supplier_id);


--
-- Name: contract_offering contract_offering_offering_id_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_offering_id_supplier_id_fkey FOREIGN KEY (offering_id, supplier_id) REFERENCES casms_core.offering(id, supplier_id);


--
-- Name: contract_offering contract_offering_proposed_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_proposed_by_fkey FOREIGN KEY (proposed_by) REFERENCES casms_core.app_user(id);


--
-- Name: contract_offering contract_offering_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.contract_offering
    ADD CONSTRAINT contract_offering_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise cruise_approved_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_approved_by_fkey FOREIGN KEY (approved_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_cabin cruise_cabin_cabin_type_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_cabin_type_id_fkey FOREIGN KEY (cabin_type_id) REFERENCES casms_core.cabin_type(id);


--
-- Name: cruise_cabin cruise_cabin_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_cabin cruise_cabin_cruise_ship_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_cruise_ship_fk FOREIGN KEY (cruise_id, ship_id) REFERENCES casms_core.cruise(id, ship_id);


--
-- Name: cruise_cabin_price cruise_cabin_price_cabin_type_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin_price
    ADD CONSTRAINT cruise_cabin_price_cabin_type_id_fkey FOREIGN KEY (cabin_type_id) REFERENCES casms_core.cabin_type(id);


--
-- Name: cruise_cabin_price cruise_cabin_price_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin_price
    ADD CONSTRAINT cruise_cabin_price_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_cabin_price cruise_cabin_price_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin_price
    ADD CONSTRAINT cruise_cabin_price_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_cabin cruise_cabin_ship_cabin_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_ship_cabin_id_fkey FOREIGN KEY (ship_cabin_id) REFERENCES casms_core.ship_cabin(id);


--
-- Name: cruise_cabin cruise_cabin_ship_cabin_type_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cabin
    ADD CONSTRAINT cruise_cabin_ship_cabin_type_fk FOREIGN KEY (ship_cabin_id, ship_id, cabin_type_id) REFERENCES casms_core.ship_cabin(id, ship_id, cabin_type_id);


--
-- Name: cruise cruise_completed_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_completed_by_fkey FOREIGN KEY (completed_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_cost cruise_cost_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost
    ADD CONSTRAINT cruise_cost_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_cost cruise_cost_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost
    ADD CONSTRAINT cruise_cost_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_cost_history cruise_cost_history_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost_history
    ADD CONSTRAINT cruise_cost_history_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_cost_history cruise_cost_history_cruise_cost_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost_history
    ADD CONSTRAINT cruise_cost_history_cruise_cost_id_fkey FOREIGN KEY (cruise_cost_id) REFERENCES casms_core.cruise_cost(id);


--
-- Name: cruise_cost_history cruise_cost_history_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost_history
    ADD CONSTRAINT cruise_cost_history_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_cost cruise_cost_submitted_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost
    ADD CONSTRAINT cruise_cost_submitted_by_fkey FOREIGN KEY (submitted_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_cost cruise_cost_verified_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_cost
    ADD CONSTRAINT cruise_cost_verified_by_fkey FOREIGN KEY (verified_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise cruise_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_leg cruise_leg_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_leg
    ADD CONSTRAINT cruise_leg_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_leg cruise_leg_from_stop_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_leg
    ADD CONSTRAINT cruise_leg_from_stop_fk FOREIGN KEY (from_stop_id, cruise_id, from_port_id) REFERENCES casms_core.cruise_port(id, cruise_id, port_id);


--
-- Name: cruise_leg cruise_leg_route_leg_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_leg
    ADD CONSTRAINT cruise_leg_route_leg_version_id_fkey FOREIGN KEY (route_leg_version_id) REFERENCES casms_core.route_leg_version(id);


--
-- Name: cruise_leg cruise_leg_to_stop_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_leg
    ADD CONSTRAINT cruise_leg_to_stop_fk FOREIGN KEY (to_stop_id, cruise_id, to_port_id) REFERENCES casms_core.cruise_port(id, cruise_id, port_id);


--
-- Name: cruise_lifecycle_event cruise_lifecycle_event_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_lifecycle_event
    ADD CONSTRAINT cruise_lifecycle_event_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_lifecycle_event cruise_lifecycle_event_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_lifecycle_event
    ADD CONSTRAINT cruise_lifecycle_event_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_manager cruise_manager_assigned_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_manager
    ADD CONSTRAINT cruise_manager_assigned_by_fkey FOREIGN KEY (assigned_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_manager cruise_manager_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_manager
    ADD CONSTRAINT cruise_manager_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_manager cruise_manager_manager_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_manager
    ADD CONSTRAINT cruise_manager_manager_user_id_fkey FOREIGN KEY (manager_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_manager cruise_manager_revoked_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_manager
    ADD CONSTRAINT cruise_manager_revoked_by_fkey FOREIGN KEY (revoked_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_offering cruise_offering_contract_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_contract_id_fkey FOREIGN KEY (contract_id) REFERENCES casms_core.supplier_contract(id);


--
-- Name: cruise_offering cruise_offering_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_offering cruise_offering_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_offering cruise_offering_menu_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_menu_id_fkey FOREIGN KEY (menu_id) REFERENCES casms_core.supplier_menu(id);


--
-- Name: cruise_offering cruise_offering_menu_supplier_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_menu_supplier_fk FOREIGN KEY (menu_id, supplier_id) REFERENCES casms_core.supplier_menu(id, supplier_id);


--
-- Name: cruise_offering cruise_offering_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_offering_id_fkey FOREIGN KEY (offering_id) REFERENCES casms_core.offering(id);


--
-- Name: cruise_offering cruise_offering_placement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_placement_id_fkey FOREIGN KEY (placement_id) REFERENCES casms_core.offering_placement(id);


--
-- Name: cruise_offering cruise_offering_rate_full_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_rate_full_fk FOREIGN KEY (rate_id, contract_id, supplier_id, offering_id) REFERENCES casms_core.contract_offering(id, contract_id, supplier_id, offering_id);


--
-- Name: cruise_offering cruise_offering_rate_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_rate_id_fkey FOREIGN KEY (rate_id) REFERENCES casms_core.contract_offering(id);


--
-- Name: cruise_offering cruise_offering_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_offering
    ADD CONSTRAINT cruise_offering_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: cruise_port cruise_port_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_port
    ADD CONSTRAINT cruise_port_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_port cruise_port_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_port
    ADD CONSTRAINT cruise_port_port_id_fkey FOREIGN KEY (port_id) REFERENCES casms_core.port(id);


--
-- Name: cruise_regulation cruise_regulation_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_regulation
    ADD CONSTRAINT cruise_regulation_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_regulation cruise_regulation_regulation_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_regulation
    ADD CONSTRAINT cruise_regulation_regulation_id_fkey FOREIGN KEY (regulation_id) REFERENCES casms_core.regulation(id);


--
-- Name: cruise_review_event cruise_review_event_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_review_event
    ADD CONSTRAINT cruise_review_event_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_review_event cruise_review_event_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_review_event
    ADD CONSTRAINT cruise_review_event_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise cruise_ship_id_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_ship_id_model_version_id_fkey FOREIGN KEY (ship_id, model_version_id) REFERENCES casms_core.ship(id, model_version_id);


--
-- Name: cruise cruise_started_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_started_by_fkey FOREIGN KEY (started_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise cruise_submitted_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_submitted_by_fkey FOREIGN KEY (submitted_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_audit_event
    ADD CONSTRAINT cruise_sync_audit_event_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_audit_event
    ADD CONSTRAINT cruise_sync_audit_event_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_device_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_audit_event
    ADD CONSTRAINT cruise_sync_audit_event_device_id_fkey FOREIGN KEY (device_id) REFERENCES casms_core.pos_device(id);


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_review_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_audit_event
    ADD CONSTRAINT cruise_sync_audit_event_review_id_fkey FOREIGN KEY (review_id) REFERENCES casms_core.offline_event_inbox(id);


--
-- Name: cruise_sync_audit_event cruise_sync_audit_event_source_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_audit_event
    ADD CONSTRAINT cruise_sync_audit_event_source_id_fkey FOREIGN KEY (source_id) REFERENCES casms_core.cruise_sync_source(id);


--
-- Name: cruise_sync_source cruise_sync_source_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_sync_source cruise_sync_source_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_sync_source cruise_sync_source_device_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_device_id_fkey FOREIGN KEY (device_id) REFERENCES casms_core.pos_device(id);


--
-- Name: cruise_sync_source cruise_sync_source_latest_session_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_latest_session_id_fkey FOREIGN KEY (latest_session_id) REFERENCES casms_core.offline_session(id);


--
-- Name: cruise_sync_source cruise_sync_source_latest_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_latest_snapshot_id_fkey FOREIGN KEY (latest_snapshot_id) REFERENCES casms_core.offline_operational_snapshot(id);


--
-- Name: cruise_sync_source cruise_sync_source_preparation_placement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_source
    ADD CONSTRAINT cruise_sync_source_preparation_placement_id_fkey FOREIGN KEY (preparation_placement_id) REFERENCES casms_core.pos_placement(id);


--
-- Name: cruise_sync_state cruise_sync_state_closed_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_state
    ADD CONSTRAINT cruise_sync_state_closed_by_fkey FOREIGN KEY (closed_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_sync_state cruise_sync_state_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_state
    ADD CONSTRAINT cruise_sync_state_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_sync_state cruise_sync_state_inventory_frozen_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_state
    ADD CONSTRAINT cruise_sync_state_inventory_frozen_by_fkey FOREIGN KEY (inventory_frozen_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_sync_state cruise_sync_state_reopened_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_sync_state
    ADD CONSTRAINT cruise_sync_state_reopened_by_fkey FOREIGN KEY (reopened_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_team cruise_team_assigned_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_assigned_by_fkey FOREIGN KEY (assigned_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_team cruise_team_contract_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_contract_id_fkey FOREIGN KEY (contract_id) REFERENCES casms_core.supplier_contract(id);


--
-- Name: cruise_team cruise_team_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: cruise_team cruise_team_supplier_full_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_supplier_full_fk FOREIGN KEY (supplier_team_id, supplier_id, contract_id, team_role) REFERENCES casms_core.supplier_team(id, supplier_id, contract_id, team_type);


--
-- Name: cruise_team cruise_team_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: cruise_team cruise_team_supplier_team_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_team
    ADD CONSTRAINT cruise_team_supplier_team_id_fkey FOREIGN KEY (supplier_team_id) REFERENCES casms_core.supplier_team(id);


--
-- Name: cruise_template cruise_template_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template
    ADD CONSTRAINT cruise_template_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise cruise_template_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_template_id_fkey FOREIGN KEY (template_id) REFERENCES casms_core.cruise_template(id);


--
-- Name: cruise_template cruise_template_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template
    ADD CONSTRAINT cruise_template_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise_template_version cruise_template_version_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template_version
    ADD CONSTRAINT cruise_template_version_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: cruise cruise_template_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_template_version_id_fkey FOREIGN KEY (template_version_id) REFERENCES casms_core.cruise_template_version(id);


--
-- Name: cruise cruise_template_version_same_template_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_template_version_same_template_fk FOREIGN KEY (template_version_id, template_id) REFERENCES casms_core.cruise_template_version(id, template_id);


--
-- Name: cruise_template_version cruise_template_version_template_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise_template_version
    ADD CONSTRAINT cruise_template_version_template_id_fkey FOREIGN KEY (template_id) REFERENCES casms_core.cruise_template(id);


--
-- Name: cruise cruise_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.cruise
    ADD CONSTRAINT cruise_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: destination destination_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.destination
    ADD CONSTRAINT destination_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: destination destination_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.destination
    ADD CONSTRAINT destination_port_id_fkey FOREIGN KEY (port_id) REFERENCES casms_core.port(id);


--
-- Name: email_notification_outbox email_notification_outbox_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.email_notification_outbox
    ADD CONSTRAINT email_notification_outbox_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: passenger_entitlement entitlement_booking_cruise_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_entitlement
    ADD CONSTRAINT entitlement_booking_cruise_fk FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: fleet_capability fleet_capability_granted_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_capability
    ADD CONSTRAINT fleet_capability_granted_by_fkey FOREIGN KEY (granted_by) REFERENCES casms_core.app_user(id);


--
-- Name: fleet_capability fleet_capability_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_capability
    ADD CONSTRAINT fleet_capability_user_id_fkey FOREIGN KEY (user_id) REFERENCES casms_core.app_user(id);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_cancelled_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_cancelled_by_fkey FOREIGN KEY (cancelled_by) REFERENCES casms_core.app_user(id);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_ship_area_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_ship_area_id_ship_id_fkey FOREIGN KEY (ship_area_id, ship_id) REFERENCES casms_core.ship_area(id, ship_id);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_ship_cabin_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_ship_cabin_id_ship_id_fkey FOREIGN KEY (ship_cabin_id, ship_id) REFERENCES casms_core.ship_cabin(id, ship_id);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: fleet_maintenance_block fleet_maintenance_block_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.fleet_maintenance_block
    ADD CONSTRAINT fleet_maintenance_block_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: identity_verification_challenge identity_verification_challenge_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.identity_verification_challenge
    ADD CONSTRAINT identity_verification_challenge_user_id_fkey FOREIGN KEY (user_id) REFERENCES casms_core.app_user(id);


--
-- Name: inspection_checklist_template inspection_checklist_template_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.inspection_checklist_template
    ADD CONSTRAINT inspection_checklist_template_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: inspection_checklist_template_item inspection_checklist_template_item_template_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.inspection_checklist_template_item
    ADD CONSTRAINT inspection_checklist_template_item_template_id_fkey FOREIGN KEY (template_id) REFERENCES casms_core.inspection_checklist_template(id);


--
-- Name: itinerary_change_audit itinerary_change_audit_actor_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.itinerary_change_audit
    ADD CONSTRAINT itinerary_change_audit_actor_id_fkey FOREIGN KEY (actor_id) REFERENCES casms_core.app_user(id);


--
-- Name: itinerary_change_audit itinerary_change_audit_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.itinerary_change_audit
    ADD CONSTRAINT itinerary_change_audit_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: offering offering_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering
    ADD CONSTRAINT offering_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: offering_placement offering_placement_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: offering_placement offering_placement_destination_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_destination_id_fkey FOREIGN KEY (destination_id) REFERENCES casms_core.destination(id);


--
-- Name: offering_placement offering_placement_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_offering_id_fkey FOREIGN KEY (offering_id) REFERENCES casms_core.offering(id);


--
-- Name: offering_placement offering_placement_ship_area_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_ship_area_id_ship_id_fkey FOREIGN KEY (ship_area_id, ship_id) REFERENCES casms_core.ship_area(id, ship_id);


--
-- Name: offering_placement offering_placement_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: offering_placement offering_placement_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_placement
    ADD CONSTRAINT offering_placement_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: offering offering_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering
    ADD CONSTRAINT offering_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: offering offering_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering
    ADD CONSTRAINT offering_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: offering_window offering_window_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: offering_window offering_window_cruise_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_cruise_offering_id_fkey FOREIGN KEY (cruise_offering_id) REFERENCES casms_core.cruise_offering(id);


--
-- Name: offering_window offering_window_cruise_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_cruise_port_id_fkey FOREIGN KEY (cruise_port_id) REFERENCES casms_core.cruise_port(id);


--
-- Name: offering_window offering_window_offering_cruise_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_offering_cruise_fk FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES casms_core.cruise_offering(id, cruise_id);


--
-- Name: offering_window offering_window_port_cruise_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offering_window
    ADD CONSTRAINT offering_window_port_cruise_fk FOREIGN KEY (cruise_port_id, cruise_id) REFERENCES casms_core.cruise_port(id, cruise_id);


--
-- Name: offline_event_inbox offline_event_inbox_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: offline_event_inbox offline_event_inbox_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: offline_event_inbox offline_event_inbox_device_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_device_id_fkey FOREIGN KEY (device_id) REFERENCES casms_core.pos_device(id);


--
-- Name: offline_event_inbox offline_event_inbox_resolved_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES casms_core.app_user(id);


--
-- Name: offline_event_inbox offline_event_inbox_session_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_session_id_fkey FOREIGN KEY (session_id) REFERENCES casms_core.offline_session(id);


--
-- Name: offline_event_inbox offline_event_inbox_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_event_inbox
    ADD CONSTRAINT offline_event_inbox_snapshot_id_fkey FOREIGN KEY (snapshot_id) REFERENCES casms_core.offline_operational_snapshot(id);


--
-- Name: offline_operational_snapshot offline_operational_snapshot_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_operational_snapshot
    ADD CONSTRAINT offline_operational_snapshot_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: offline_operational_snapshot offline_operational_snapshot_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_operational_snapshot
    ADD CONSTRAINT offline_operational_snapshot_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: offline_operational_snapshot offline_operational_snapshot_device_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_operational_snapshot
    ADD CONSTRAINT offline_operational_snapshot_device_id_fkey FOREIGN KEY (device_id) REFERENCES casms_core.pos_device(id);


--
-- Name: offline_operational_snapshot offline_operational_snapshot_pos_placement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_operational_snapshot
    ADD CONSTRAINT offline_operational_snapshot_pos_placement_id_fkey FOREIGN KEY (pos_placement_id) REFERENCES casms_core.pos_placement(id);


--
-- Name: offline_operational_snapshot offline_operational_snapshot_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_operational_snapshot
    ADD CONSTRAINT offline_operational_snapshot_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: offline_session offline_session_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_session
    ADD CONSTRAINT offline_session_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: offline_session offline_session_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_session
    ADD CONSTRAINT offline_session_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: offline_session offline_session_device_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_session
    ADD CONSTRAINT offline_session_device_id_fkey FOREIGN KEY (device_id) REFERENCES casms_core.pos_device(id);


--
-- Name: offline_session offline_session_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.offline_session
    ADD CONSTRAINT offline_session_snapshot_id_fkey FOREIGN KEY (snapshot_id) REFERENCES casms_core.offline_operational_snapshot(id);


--
-- Name: passenger_checkin_event passenger_checkin_event_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_checkin_event
    ADD CONSTRAINT passenger_checkin_event_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: passenger_checkin_event passenger_checkin_event_booking_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_checkin_event
    ADD CONSTRAINT passenger_checkin_event_booking_id_cruise_id_fkey FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: passenger_checkin_event passenger_checkin_event_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_checkin_event
    ADD CONSTRAINT passenger_checkin_event_booking_passenger_id_booking_id_fkey FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES casms_core.booking_passenger(id, booking_id);


--
-- Name: passenger_entitlement passenger_entitlement_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_entitlement
    ADD CONSTRAINT passenger_entitlement_booking_passenger_id_booking_id_fkey FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES casms_core.booking_passenger(id, booking_id);


--
-- Name: passenger_entitlement passenger_entitlement_cruise_offering_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_entitlement
    ADD CONSTRAINT passenger_entitlement_cruise_offering_id_cruise_id_fkey FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES casms_core.cruise_offering(id, cruise_id);


--
-- Name: passenger_profile passenger_profile_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_profile
    ADD CONSTRAINT passenger_profile_user_id_fkey FOREIGN KEY (user_id) REFERENCES casms_core.app_user(id);


--
-- Name: passenger_provisioning_task passenger_provisioning_task_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_provisioning_task
    ADD CONSTRAINT passenger_provisioning_task_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: passenger_qr_credential passenger_qr_credential_booking_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_qr_credential
    ADD CONSTRAINT passenger_qr_credential_booking_id_cruise_id_fkey FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: passenger_qr_credential passenger_qr_credential_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_qr_credential
    ADD CONSTRAINT passenger_qr_credential_booking_passenger_id_booking_id_fkey FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES casms_core.booking_passenger(id, booking_id);


--
-- Name: passenger_qr_credential passenger_qr_credential_issued_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.passenger_qr_credential
    ADD CONSTRAINT passenger_qr_credential_issued_by_fkey FOREIGN KEY (issued_by) REFERENCES casms_core.app_user(id);


--
-- Name: payment_instruction payment_instruction_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_instruction
    ADD CONSTRAINT payment_instruction_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: payment_provider_event payment_provider_event_matched_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_provider_event
    ADD CONSTRAINT payment_provider_event_matched_booking_id_fkey FOREIGN KEY (matched_booking_id) REFERENCES casms_core.booking(id);


--
-- Name: payment_reconciliation payment_reconciliation_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_reconciliation
    ADD CONSTRAINT payment_reconciliation_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: payment_reconciliation payment_reconciliation_provider_event_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_reconciliation
    ADD CONSTRAINT payment_reconciliation_provider_event_id_fkey FOREIGN KEY (provider_event_id) REFERENCES casms_core.payment_provider_event(id);


--
-- Name: payment_reconciliation payment_reconciliation_resolved_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.payment_reconciliation
    ADD CONSTRAINT payment_reconciliation_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES casms_core.app_user(id);


--
-- Name: port port_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.port
    ADD CONSTRAINT port_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: port port_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.port
    ADD CONSTRAINT port_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_device pos_device_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_device_credential pos_device_credential_device_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_credential
    ADD CONSTRAINT pos_device_credential_device_id_ship_id_fkey FOREIGN KEY (device_id, ship_id) REFERENCES casms_core.pos_device(id, ship_id);


--
-- Name: pos_device_credential pos_device_credential_issued_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_credential
    ADD CONSTRAINT pos_device_credential_issued_by_fkey FOREIGN KEY (issued_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_device_offering_scope pos_device_offering_scope_assigned_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_offering_scope
    ADD CONSTRAINT pos_device_offering_scope_assigned_by_fkey FOREIGN KEY (assigned_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_device_offering_scope pos_device_offering_scope_device_ship_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_offering_scope
    ADD CONSTRAINT pos_device_offering_scope_device_ship_fk FOREIGN KEY (device_id, ship_id) REFERENCES casms_core.pos_device(id, ship_id);


--
-- Name: pos_device_offering_scope pos_device_offering_scope_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device_offering_scope
    ADD CONSTRAINT pos_device_offering_scope_offering_id_fkey FOREIGN KEY (offering_id) REFERENCES casms_core.offering(id);


--
-- Name: pos_device pos_device_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: pos_device pos_device_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_device
    ADD CONSTRAINT pos_device_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_placement pos_placement_device_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_placement
    ADD CONSTRAINT pos_placement_device_id_ship_id_fkey FOREIGN KEY (device_id, ship_id) REFERENCES casms_core.pos_device(id, ship_id);


--
-- Name: pos_placement pos_placement_placed_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_placement
    ADD CONSTRAINT pos_placement_placed_by_fkey FOREIGN KEY (placed_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_placement pos_placement_released_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_placement
    ADD CONSTRAINT pos_placement_released_by_fkey FOREIGN KEY (released_by) REFERENCES casms_core.app_user(id);


--
-- Name: pos_placement pos_placement_ship_area_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.pos_placement
    ADD CONSTRAINT pos_placement_ship_area_id_ship_id_fkey FOREIGN KEY (ship_area_id, ship_id) REFERENCES casms_core.ship_area(id, ship_id);


--
-- Name: product product_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.product
    ADD CONSTRAINT product_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: product product_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.product
    ADD CONSTRAINT product_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: product product_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.product
    ADD CONSTRAINT product_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: regulation regulation_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.regulation
    ADD CONSTRAINT regulation_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: route_leg_version route_leg_version_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.route_leg_version
    ADD CONSTRAINT route_leg_version_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: route_leg_version route_leg_version_destination_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.route_leg_version
    ADD CONSTRAINT route_leg_version_destination_port_id_fkey FOREIGN KEY (destination_port_id) REFERENCES casms_core.port(id);


--
-- Name: route_leg_version route_leg_version_origin_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.route_leg_version
    ADD CONSTRAINT route_leg_version_origin_port_id_fkey FOREIGN KEY (origin_port_id) REFERENCES casms_core.port(id);


--
-- Name: route_leg_version route_leg_version_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.route_leg_version
    ADD CONSTRAINT route_leg_version_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: route_leg_version route_leg_version_ship_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.route_leg_version
    ADD CONSTRAINT route_leg_version_ship_model_version_id_fkey FOREIGN KEY (ship_model_version_id) REFERENCES casms_core.ship_model_version(id);


--
-- Name: service_package service_package_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package
    ADD CONSTRAINT service_package_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: service_package service_package_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package
    ADD CONSTRAINT service_package_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: service_package_offering service_package_offering_cruise_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package_offering
    ADD CONSTRAINT service_package_offering_cruise_offering_id_fkey FOREIGN KEY (cruise_offering_id) REFERENCES casms_core.cruise_offering(id);


--
-- Name: service_package_offering service_package_offering_package_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package_offering
    ADD CONSTRAINT service_package_offering_package_id_fkey FOREIGN KEY (package_id) REFERENCES casms_core.service_package(id);


--
-- Name: service_usage_event service_usage_event_booking_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_booking_id_cruise_id_fkey FOREIGN KEY (booking_id, cruise_id) REFERENCES casms_core.booking(id, cruise_id);


--
-- Name: service_usage_event service_usage_event_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_booking_passenger_id_booking_id_fkey FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES casms_core.booking_passenger(id, booking_id);


--
-- Name: service_usage_event service_usage_event_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: service_usage_event service_usage_event_cruise_offering_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_cruise_offering_id_cruise_id_fkey FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES casms_core.cruise_offering(id, cruise_id);


--
-- Name: service_usage_event service_usage_event_entitlement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_entitlement_id_fkey FOREIGN KEY (entitlement_id) REFERENCES casms_core.passenger_entitlement(id);


--
-- Name: service_usage_event service_usage_event_menu_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_menu_id_fkey FOREIGN KEY (menu_id) REFERENCES casms_core.supplier_menu(id);


--
-- Name: service_usage_event service_usage_event_pos_placement_id_device_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_pos_placement_id_device_id_ship_id_fkey FOREIGN KEY (pos_placement_id, device_id, ship_id) REFERENCES casms_core.pos_placement(id, device_id, ship_id);


--
-- Name: service_usage_event service_usage_event_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_snapshot_id_fkey FOREIGN KEY (snapshot_id) REFERENCES casms_core.offline_operational_snapshot(id);


--
-- Name: service_usage_event service_usage_event_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_event
    ADD CONSTRAINT service_usage_event_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: service_usage_item service_usage_item_product_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_item
    ADD CONSTRAINT service_usage_item_product_id_fkey FOREIGN KEY (product_id) REFERENCES casms_core.product(id);


--
-- Name: service_usage_item service_usage_item_usage_event_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_item
    ADD CONSTRAINT service_usage_item_usage_event_id_fkey FOREIGN KEY (usage_event_id) REFERENCES casms_core.service_usage_event(id);


--
-- Name: service_usage_reversal service_usage_reversal_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_reversal
    ADD CONSTRAINT service_usage_reversal_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: service_usage_reversal service_usage_reversal_device_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_reversal
    ADD CONSTRAINT service_usage_reversal_device_id_fkey FOREIGN KEY (device_id) REFERENCES casms_core.pos_device(id);


--
-- Name: service_usage_reversal service_usage_reversal_usage_event_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_usage_reversal
    ADD CONSTRAINT service_usage_reversal_usage_event_id_fkey FOREIGN KEY (usage_event_id) REFERENCES casms_core.service_usage_event(id);


--
-- Name: ship_area ship_area_model_area_id_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_area
    ADD CONSTRAINT ship_area_model_area_id_model_version_id_fkey FOREIGN KEY (model_area_id, model_version_id) REFERENCES casms_core.ship_model_area(id, model_version_id);


--
-- Name: ship_area ship_area_ship_id_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_area
    ADD CONSTRAINT ship_area_ship_id_model_version_id_fkey FOREIGN KEY (ship_id, model_version_id) REFERENCES casms_core.ship(id, model_version_id);


--
-- Name: ship_area ship_area_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_area
    ADD CONSTRAINT ship_area_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_cabin ship_cabin_cabin_type_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_cabin_type_id_fkey FOREIGN KEY (cabin_type_id) REFERENCES casms_core.cabin_type(id);


--
-- Name: ship_cabin ship_cabin_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_cabin ship_cabin_model_cabin_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_model_cabin_fk FOREIGN KEY (model_version_id, deck_code, model_cabin_code) REFERENCES casms_core.ship_model_cabin(model_version_id, deck_code, code);


--
-- Name: ship_cabin ship_cabin_model_version_id_deck_code_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_model_version_id_deck_code_fkey FOREIGN KEY (model_version_id, deck_code) REFERENCES casms_core.ship_model_deck(model_version_id, code);


--
-- Name: ship_cabin ship_cabin_ship_id_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_ship_id_model_version_id_fkey FOREIGN KEY (ship_id, model_version_id) REFERENCES casms_core.ship(id, model_version_id);


--
-- Name: ship_cabin ship_cabin_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_cabin
    ADD CONSTRAINT ship_cabin_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship ship_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_inspection ship_inspection_checklist_template_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_checklist_template_id_fkey FOREIGN KEY (checklist_template_id) REFERENCES casms_core.inspection_checklist_template(id);


--
-- Name: ship_inspection ship_inspection_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: ship_inspection ship_inspection_cruise_ship_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_cruise_ship_fk FOREIGN KEY (cruise_id, ship_id) REFERENCES casms_core.cruise(id, ship_id) ON UPDATE CASCADE;


--
-- Name: ship_inspection_item ship_inspection_item_checked_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection_item
    ADD CONSTRAINT ship_inspection_item_checked_by_fkey FOREIGN KEY (checked_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_inspection_item ship_inspection_item_inspection_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection_item
    ADD CONSTRAINT ship_inspection_item_inspection_id_fkey FOREIGN KEY (inspection_id) REFERENCES casms_core.ship_inspection(id);


--
-- Name: ship_inspection ship_inspection_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: ship_inspection ship_inspection_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_inspection
    ADD CONSTRAINT ship_inspection_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_manager_assignment ship_manager_assignment_assigned_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_manager_assignment
    ADD CONSTRAINT ship_manager_assignment_assigned_by_fkey FOREIGN KEY (assigned_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_manager_assignment ship_manager_assignment_ended_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_manager_assignment
    ADD CONSTRAINT ship_manager_assignment_ended_by_fkey FOREIGN KEY (ended_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_manager_assignment ship_manager_assignment_manager_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_manager_assignment
    ADD CONSTRAINT ship_manager_assignment_manager_user_id_fkey FOREIGN KEY (manager_user_id) REFERENCES casms_core.app_user(id);


--
-- Name: ship_manager_assignment ship_manager_assignment_ship_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_manager_assignment
    ADD CONSTRAINT ship_manager_assignment_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES casms_core.ship(id);


--
-- Name: ship_model_area ship_model_area_model_version_id_deck_code_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_model_version_id_deck_code_fkey FOREIGN KEY (model_version_id, deck_code) REFERENCES casms_core.ship_model_deck(model_version_id, code);


--
-- Name: ship_model_area ship_model_area_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_model_version_id_fkey FOREIGN KEY (model_version_id) REFERENCES casms_core.ship_model_version(id);


--
-- Name: ship_model_area ship_model_area_parent_area_id_model_version_id_deck_code_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_area
    ADD CONSTRAINT ship_model_area_parent_area_id_model_version_id_deck_code_fkey FOREIGN KEY (parent_area_id, model_version_id, deck_code) REFERENCES casms_core.ship_model_area(id, model_version_id, deck_code) DEFERRABLE INITIALLY DEFERRED;


--
-- Name: ship_model_asset_blob ship_model_asset_blob_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_asset_blob
    ADD CONSTRAINT ship_model_asset_blob_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_model_cabin ship_model_cabin_model_version_id_deck_code_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_cabin
    ADD CONSTRAINT ship_model_cabin_model_version_id_deck_code_fkey FOREIGN KEY (model_version_id, deck_code) REFERENCES casms_core.ship_model_deck(model_version_id, code);


--
-- Name: ship_model_cabin ship_model_cabin_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_cabin
    ADD CONSTRAINT ship_model_cabin_model_version_id_fkey FOREIGN KEY (model_version_id) REFERENCES casms_core.ship_model_version(id);


--
-- Name: ship_model ship_model_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model
    ADD CONSTRAINT ship_model_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_model_deck ship_model_deck_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_deck
    ADD CONSTRAINT ship_model_deck_model_version_id_fkey FOREIGN KEY (model_version_id) REFERENCES casms_core.ship_model_version(id);


--
-- Name: ship_model ship_model_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model
    ADD CONSTRAINT ship_model_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_model_version_asset ship_model_version_asset_asset_sha256_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version_asset
    ADD CONSTRAINT ship_model_version_asset_asset_sha256_fkey FOREIGN KEY (asset_sha256) REFERENCES casms_core.ship_model_asset_blob(sha256);


--
-- Name: ship_model_version_asset ship_model_version_asset_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version_asset
    ADD CONSTRAINT ship_model_version_asset_model_version_id_fkey FOREIGN KEY (model_version_id) REFERENCES casms_core.ship_model_version(id);


--
-- Name: ship_model_version_asset ship_model_version_asset_verified_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version_asset
    ADD CONSTRAINT ship_model_version_asset_verified_by_fkey FOREIGN KEY (verified_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship_model_version ship_model_version_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version
    ADD CONSTRAINT ship_model_version_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: ship ship_model_version_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_model_version_id_fkey FOREIGN KEY (model_version_id) REFERENCES casms_core.ship_model_version(id);


--
-- Name: ship_model_version ship_model_version_model_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship_model_version
    ADD CONSTRAINT ship_model_version_model_id_fkey FOREIGN KEY (model_id) REFERENCES casms_core.ship_model(id);


--
-- Name: ship ship_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.ship
    ADD CONSTRAINT ship_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: shore_offering_terms shore_offering_terms_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_offering_terms
    ADD CONSTRAINT shore_offering_terms_offering_id_fkey FOREIGN KEY (offering_id) REFERENCES casms_core.offering(id);


--
-- Name: shore_offering_terms shore_offering_terms_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_offering_terms
    ADD CONSTRAINT shore_offering_terms_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_confirmed_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_confirmed_by_fkey FOREIGN KEY (confirmed_by) REFERENCES casms_core.app_user(id);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_cruise_port_id_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_cruise_port_id_cruise_id_fkey FOREIGN KEY (cruise_port_id, cruise_id) REFERENCES casms_core.cruise_port(id, cruise_id);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_offering_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_offering_id_fkey FOREIGN KEY (offering_id) REFERENCES casms_core.offering(id);


--
-- Name: shore_trip_confirmation shore_trip_confirmation_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.shore_trip_confirmation
    ADD CONSTRAINT shore_trip_confirmation_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: service_package_offering spo_offering_cruise_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package_offering
    ADD CONSTRAINT spo_offering_cruise_fk FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES casms_core.cruise_offering(id, cruise_id);


--
-- Name: service_package_offering spo_package_cruise_fk; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.service_package_offering
    ADD CONSTRAINT spo_package_cruise_fk FOREIGN KEY (package_id, cruise_id) REFERENCES casms_core.service_package(id, cruise_id);


--
-- Name: supplier_account supplier_account_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_account
    ADD CONSTRAINT supplier_account_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: supplier_account supplier_account_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_account
    ADD CONSTRAINT supplier_account_user_id_fkey FOREIGN KEY (user_id) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_capability supplier_capability_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_capability
    ADD CONSTRAINT supplier_capability_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: supplier_contract supplier_contract_approved_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_approved_by_fkey FOREIGN KEY (approved_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_contract supplier_contract_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_contract supplier_contract_submitted_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_submitted_by_fkey FOREIGN KEY (submitted_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_contract supplier_contract_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: supplier_contract supplier_contract_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_contract
    ADD CONSTRAINT supplier_contract_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier supplier_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier
    ADD CONSTRAINT supplier_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_menu supplier_menu_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_menu_item supplier_menu_item_menu_id_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu_item
    ADD CONSTRAINT supplier_menu_item_menu_id_supplier_id_fkey FOREIGN KEY (menu_id, supplier_id) REFERENCES casms_core.supplier_menu(id, supplier_id);


--
-- Name: supplier_menu_item supplier_menu_item_product_id_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu_item
    ADD CONSTRAINT supplier_menu_item_product_id_supplier_id_fkey FOREIGN KEY (product_id, supplier_id) REFERENCES casms_core.product(id, supplier_id);


--
-- Name: supplier_menu supplier_menu_offering_id_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_offering_id_supplier_id_fkey FOREIGN KEY (offering_id, supplier_id) REFERENCES casms_core.offering(id, supplier_id);


--
-- Name: supplier_menu supplier_menu_published_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_published_by_fkey FOREIGN KEY (published_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_menu supplier_menu_retired_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_retired_by_fkey FOREIGN KEY (retired_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_menu supplier_menu_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_menu
    ADD CONSTRAINT supplier_menu_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_settlement supplier_settlement_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_settlement supplier_settlement_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: supplier_settlement supplier_settlement_finalized_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_finalized_by_fkey FOREIGN KEY (finalized_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_settlement_line supplier_settlement_line_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_line
    ADD CONSTRAINT supplier_settlement_line_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_settlement_line supplier_settlement_line_settlement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_line
    ADD CONSTRAINT supplier_settlement_line_settlement_id_fkey FOREIGN KEY (settlement_id) REFERENCES casms_core.supplier_settlement(id);


--
-- Name: supplier_settlement_payment supplier_settlement_payment_recorded_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_payment
    ADD CONSTRAINT supplier_settlement_payment_recorded_by_fkey FOREIGN KEY (recorded_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_settlement_payment supplier_settlement_payment_settlement_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement_payment
    ADD CONSTRAINT supplier_settlement_payment_settlement_id_fkey FOREIGN KEY (settlement_id) REFERENCES casms_core.supplier_settlement(id);


--
-- Name: supplier_settlement supplier_settlement_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_settlement
    ADD CONSTRAINT supplier_settlement_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES casms_core.supplier(id);


--
-- Name: supplier_team supplier_team_approved_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_approved_by_fkey FOREIGN KEY (approved_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_team supplier_team_contract_id_supplier_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_contract_id_supplier_id_fkey FOREIGN KEY (contract_id, supplier_id) REFERENCES casms_core.supplier_contract(id, supplier_id);


--
-- Name: supplier_team supplier_team_previous_team_id_supplier_id_code_team_type_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_previous_team_id_supplier_id_code_team_type_fkey FOREIGN KEY (previous_team_id, supplier_id, code, team_type) REFERENCES casms_core.supplier_team(id, supplier_id, code, team_type);


--
-- Name: supplier_team supplier_team_proposed_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_proposed_by_fkey FOREIGN KEY (proposed_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier_team supplier_team_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier_team
    ADD CONSTRAINT supplier_team_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: supplier supplier_updated_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.supplier
    ADD CONSTRAINT supplier_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES casms_core.app_user(id);


--
-- Name: user_invite user_invite_user_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.user_invite
    ADD CONSTRAINT user_invite_user_id_fkey FOREIGN KEY (user_id) REFERENCES casms_core.app_user(id);


--
-- Name: verified_bank_transaction verified_bank_transaction_booking_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.verified_bank_transaction
    ADD CONSTRAINT verified_bank_transaction_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES casms_core.booking(id);


--
-- Name: verified_bank_transaction verified_bank_transaction_provider_event_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.verified_bank_transaction
    ADD CONSTRAINT verified_bank_transaction_provider_event_id_fkey FOREIGN KEY (provider_event_id) REFERENCES casms_core.payment_provider_event(id);


--
-- Name: weather_alert weather_alert_acknowledged_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_acknowledged_by_fkey FOREIGN KEY (acknowledged_by) REFERENCES casms_core.app_user(id);


--
-- Name: weather_alert weather_alert_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: weather_alert weather_alert_cruise_leg_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_cruise_leg_id_fkey FOREIGN KEY (cruise_leg_id) REFERENCES casms_core.cruise_leg(id);


--
-- Name: weather_alert weather_alert_cruise_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_cruise_port_id_fkey FOREIGN KEY (cruise_port_id) REFERENCES casms_core.cruise_port(id);


--
-- Name: weather_alert weather_alert_linked_review_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_linked_review_id_fkey FOREIGN KEY (linked_review_id) REFERENCES casms_core.weather_review(id);


--
-- Name: weather_alert weather_alert_weather_bulletin_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_weather_bulletin_id_fkey FOREIGN KEY (weather_bulletin_id) REFERENCES casms_core.weather_bulletin(id);


--
-- Name: weather_alert weather_alert_weather_reference_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_alert
    ADD CONSTRAINT weather_alert_weather_reference_id_fkey FOREIGN KEY (weather_reference_id) REFERENCES casms_core.weather_reference(id);


--
-- Name: weather_bulletin weather_bulletin_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_bulletin
    ADD CONSTRAINT weather_bulletin_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: weather_reference weather_reference_created_by_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_reference
    ADD CONSTRAINT weather_reference_created_by_fkey FOREIGN KEY (created_by) REFERENCES casms_core.app_user(id);


--
-- Name: weather_reference weather_reference_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_reference
    ADD CONSTRAINT weather_reference_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: weather_reference weather_reference_cruise_leg_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_reference
    ADD CONSTRAINT weather_reference_cruise_leg_id_fkey FOREIGN KEY (cruise_leg_id) REFERENCES casms_core.cruise_leg(id);


--
-- Name: weather_reference weather_reference_cruise_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_reference
    ADD CONSTRAINT weather_reference_cruise_port_id_fkey FOREIGN KEY (cruise_port_id) REFERENCES casms_core.cruise_port(id);


--
-- Name: weather_review weather_review_actor_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_actor_id_fkey FOREIGN KEY (actor_id) REFERENCES casms_core.app_user(id);


--
-- Name: weather_review weather_review_cruise_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_cruise_id_fkey FOREIGN KEY (cruise_id) REFERENCES casms_core.cruise(id);


--
-- Name: weather_review weather_review_cruise_leg_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_cruise_leg_id_fkey FOREIGN KEY (cruise_leg_id) REFERENCES casms_core.cruise_leg(id);


--
-- Name: weather_review weather_review_cruise_port_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_cruise_port_id_fkey FOREIGN KEY (cruise_port_id) REFERENCES casms_core.cruise_port(id);


--
-- Name: weather_review weather_review_offering_window_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_offering_window_id_fkey FOREIGN KEY (offering_window_id) REFERENCES casms_core.offering_window(id);


--
-- Name: weather_review weather_review_weather_reference_id_fkey; Type: FK CONSTRAINT; Schema: casms_core; Owner: -
--

ALTER TABLE ONLY casms_core.weather_review
    ADD CONSTRAINT weather_review_weather_reference_id_fkey FOREIGN KEY (weather_reference_id) REFERENCES casms_core.weather_reference(id);


--
-- Name: SCHEMA casms_core; Type: ACL; Schema: -; Owner: -
--

GRANT USAGE ON SCHEMA casms_core TO casms_be01a_runtime;


--
-- Name: FUNCTION catalog_audit(); Type: ACL; Schema: casms_core; Owner: -
--

REVOKE ALL ON FUNCTION casms_core.catalog_audit() FROM PUBLIC;


--
-- Name: FUNCTION grant_fleet_capability(p_actor uuid, p_target uuid, p_capability text); Type: ACL; Schema: casms_core; Owner: -
--

REVOKE ALL ON FUNCTION casms_core.grant_fleet_capability(p_actor uuid, p_target uuid, p_capability text) FROM PUBLIC;
GRANT ALL ON FUNCTION casms_core.grant_fleet_capability(p_actor uuid, p_target uuid, p_capability text) TO casms_be01a_runtime;


--
-- Name: FUNCTION revoke_fleet_capability(p_actor uuid, p_target uuid, p_capability text); Type: ACL; Schema: casms_core; Owner: -
--

REVOKE ALL ON FUNCTION casms_core.revoke_fleet_capability(p_actor uuid, p_target uuid, p_capability text) FROM PUBLIC;
GRANT ALL ON FUNCTION casms_core.revoke_fleet_capability(p_actor uuid, p_target uuid, p_capability text) TO casms_be01a_runtime;


--
-- Name: FUNCTION serialize_identity_writes(); Type: ACL; Schema: casms_core; Owner: -
--

REVOKE ALL ON FUNCTION casms_core.serialize_identity_writes() FROM PUBLIC;


--
-- Name: TABLE activity_attendance; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.activity_attendance TO casms_be01a_runtime;


--
-- Name: TABLE actual_stop_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.actual_stop_event TO casms_be01a_runtime;


--
-- Name: TABLE app_user; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.app_user TO casms_be01a_runtime;


--
-- Name: TABLE booking; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.booking TO casms_be01a_runtime;


--
-- Name: TABLE booking_audit_log; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.booking_audit_log TO casms_be01a_runtime;


--
-- Name: TABLE booking_offering_snapshot; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.booking_offering_snapshot TO casms_be01a_runtime;


--
-- Name: TABLE booking_package_snapshot; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.booking_package_snapshot TO casms_be01a_runtime;


--
-- Name: TABLE booking_passenger; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.booking_passenger TO casms_be01a_runtime;


--
-- Name: TABLE booking_passenger_account_link; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.booking_passenger_account_link TO casms_be01a_runtime;


--
-- Name: TABLE booking_room; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.booking_room TO casms_be01a_runtime;


--
-- Name: TABLE cabin_type; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cabin_type TO casms_be01a_runtime;


--
-- Name: TABLE contract_offering; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.contract_offering TO casms_be01a_runtime;


--
-- Name: TABLE cruise; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise TO casms_be01a_runtime;


--
-- Name: TABLE cruise_cabin; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_cabin TO casms_be01a_runtime;


--
-- Name: TABLE cruise_cabin_price; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_cabin_price TO casms_be01a_runtime;


--
-- Name: TABLE cruise_cost; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_cost TO casms_be01a_runtime;


--
-- Name: TABLE cruise_cost_history; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.cruise_cost_history TO casms_be01a_runtime;


--
-- Name: TABLE cruise_leg; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_leg TO casms_be01a_runtime;


--
-- Name: TABLE cruise_lifecycle_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.cruise_lifecycle_event TO casms_be01a_runtime;


--
-- Name: TABLE cruise_manager; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_manager TO casms_be01a_runtime;


--
-- Name: TABLE cruise_offering; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_offering TO casms_be01a_runtime;


--
-- Name: TABLE cruise_port; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_port TO casms_be01a_runtime;


--
-- Name: TABLE cruise_regulation; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_regulation TO casms_be01a_runtime;


--
-- Name: TABLE cruise_review_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.cruise_review_event TO casms_be01a_runtime;


--
-- Name: TABLE cruise_sync_audit_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.cruise_sync_audit_event TO casms_be01a_runtime;


--
-- Name: TABLE cruise_sync_source; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.cruise_sync_source TO casms_be01a_runtime;


--
-- Name: TABLE cruise_sync_state; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.cruise_sync_state TO casms_be01a_runtime;


--
-- Name: TABLE cruise_team; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_team TO casms_be01a_runtime;


--
-- Name: TABLE cruise_template; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.cruise_template TO casms_be01a_runtime;


--
-- Name: TABLE cruise_template_version; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.cruise_template_version TO casms_be01a_runtime;


--
-- Name: TABLE destination; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.destination TO casms_be01a_runtime;


--
-- Name: TABLE email_notification_outbox; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.email_notification_outbox TO casms_be01a_runtime;


--
-- Name: TABLE fleet_capability; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT ON TABLE casms_core.fleet_capability TO casms_be01a_runtime;


--
-- Name: TABLE fleet_maintenance_block; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.fleet_maintenance_block TO casms_be01a_runtime;


--
-- Name: TABLE identity_verification_challenge; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.identity_verification_challenge TO casms_be01a_runtime;


--
-- Name: TABLE inspection_checklist_template; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.inspection_checklist_template TO casms_be01a_runtime;


--
-- Name: TABLE inspection_checklist_template_item; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.inspection_checklist_template_item TO casms_be01a_runtime;


--
-- Name: TABLE itinerary_change_audit; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.itinerary_change_audit TO casms_be01a_runtime;


--
-- Name: TABLE offering; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.offering TO casms_be01a_runtime;


--
-- Name: TABLE offering_placement; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.offering_placement TO casms_be01a_runtime;


--
-- Name: TABLE offering_window; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.offering_window TO casms_be01a_runtime;


--
-- Name: TABLE offline_event_inbox; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.offline_event_inbox TO casms_be01a_runtime;


--
-- Name: TABLE offline_operational_snapshot; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.offline_operational_snapshot TO casms_be01a_runtime;


--
-- Name: TABLE offline_session; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.offline_session TO casms_be01a_runtime;


--
-- Name: TABLE passenger_checkin_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.passenger_checkin_event TO casms_be01a_runtime;


--
-- Name: TABLE passenger_entitlement; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.passenger_entitlement TO casms_be01a_runtime;


--
-- Name: TABLE passenger_profile; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.passenger_profile TO casms_be01a_runtime;


--
-- Name: TABLE passenger_provisioning_task; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.passenger_provisioning_task TO casms_be01a_runtime;


--
-- Name: TABLE passenger_qr_credential; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.passenger_qr_credential TO casms_be01a_runtime;


--
-- Name: TABLE payment_instruction; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.payment_instruction TO casms_be01a_runtime;


--
-- Name: TABLE payment_provider_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.payment_provider_event TO casms_be01a_runtime;


--
-- Name: TABLE payment_reconciliation; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.payment_reconciliation TO casms_be01a_runtime;


--
-- Name: TABLE port; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.port TO casms_be01a_runtime;


--
-- Name: TABLE pos_device; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.pos_device TO casms_be01a_runtime;


--
-- Name: TABLE pos_device_credential; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.pos_device_credential TO casms_be01a_runtime;


--
-- Name: TABLE pos_device_offering_scope; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE ON TABLE casms_core.pos_device_offering_scope TO casms_be01a_runtime;


--
-- Name: TABLE pos_placement; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.pos_placement TO casms_be01a_runtime;


--
-- Name: TABLE product; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.product TO casms_be01a_runtime;


--
-- Name: TABLE regulation; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.regulation TO casms_be01a_runtime;


--
-- Name: TABLE route_leg_version; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.route_leg_version TO casms_be01a_runtime;


--
-- Name: TABLE service_package; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.service_package TO casms_be01a_runtime;


--
-- Name: TABLE service_package_offering; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.service_package_offering TO casms_be01a_runtime;


--
-- Name: TABLE service_usage_event; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.service_usage_event TO casms_be01a_runtime;


--
-- Name: TABLE service_usage_item; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.service_usage_item TO casms_be01a_runtime;


--
-- Name: TABLE service_usage_reversal; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.service_usage_reversal TO casms_be01a_runtime;


--
-- Name: TABLE ship; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.ship TO casms_be01a_runtime;


--
-- Name: TABLE ship_area; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.ship_area TO casms_be01a_runtime;


--
-- Name: TABLE ship_cabin; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.ship_cabin TO casms_be01a_runtime;


--
-- Name: TABLE ship_inspection; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.ship_inspection TO casms_be01a_runtime;


--
-- Name: TABLE ship_inspection_item; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.ship_inspection_item TO casms_be01a_runtime;


--
-- Name: TABLE ship_manager_assignment; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.ship_manager_assignment TO casms_be01a_runtime;


--
-- Name: TABLE ship_model; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.ship_model TO casms_be01a_runtime;


--
-- Name: TABLE ship_model_area; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.ship_model_area TO casms_be01a_runtime;


--
-- Name: TABLE ship_model_asset_blob; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.ship_model_asset_blob TO casms_be01a_runtime;


--
-- Name: TABLE ship_model_cabin; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.ship_model_cabin TO casms_be01a_runtime;


--
-- Name: TABLE ship_model_deck; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.ship_model_deck TO casms_be01a_runtime;


--
-- Name: TABLE ship_model_version; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.ship_model_version TO casms_be01a_runtime;


--
-- Name: TABLE ship_model_version_asset; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT ON TABLE casms_core.ship_model_version_asset TO casms_be01a_runtime;


--
-- Name: TABLE shore_offering_terms; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.shore_offering_terms TO casms_be01a_runtime;


--
-- Name: TABLE shore_trip_confirmation; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.shore_trip_confirmation TO casms_be01a_runtime;


--
-- Name: TABLE supplier; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.supplier TO casms_be01a_runtime;


--
-- Name: TABLE supplier_account; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.supplier_account TO casms_be01a_runtime;


--
-- Name: TABLE supplier_capability; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE ON TABLE casms_core.supplier_capability TO casms_be01a_runtime;


--
-- Name: TABLE supplier_contract; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.supplier_contract TO casms_be01a_runtime;


--
-- Name: TABLE supplier_menu; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.supplier_menu TO casms_be01a_runtime;


--
-- Name: TABLE supplier_menu_item; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.supplier_menu_item TO casms_be01a_runtime;


--
-- Name: TABLE supplier_settlement; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.supplier_settlement TO casms_be01a_runtime;


--
-- Name: TABLE supplier_settlement_line; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.supplier_settlement_line TO casms_be01a_runtime;


--
-- Name: TABLE supplier_settlement_payment; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.supplier_settlement_payment TO casms_be01a_runtime;


--
-- Name: TABLE supplier_team; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.supplier_team TO casms_be01a_runtime;


--
-- Name: TABLE user_invite; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE casms_core.user_invite TO casms_be01a_runtime;


--
-- Name: TABLE verified_bank_transaction; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.verified_bank_transaction TO casms_be01a_runtime;


--
-- Name: TABLE weather_alert; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.weather_alert TO casms_be01a_runtime;


--
-- Name: TABLE weather_bulletin; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.weather_bulletin TO casms_be01a_runtime;


--
-- Name: TABLE weather_reference; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.weather_reference TO casms_be01a_runtime;


--
-- Name: TABLE weather_review; Type: ACL; Schema: casms_core; Owner: -
--

GRANT SELECT,INSERT,UPDATE ON TABLE casms_core.weather_review TO casms_be01a_runtime;


--
-- PostgreSQL database dump complete
--



-- Preserve runtime read-only visibility of Flyway schema history (matching V1)
GRANT SELECT ON public.flyway_schema_history TO casms_be01a_runtime;
