SET LOCAL search_path = casms_core, pg_catalog;

-- Use the IAM write lock for all catalog changes. Direct SQL uses the same order
-- as service writes, including when two contracts compete for one offering.
DO $$
DECLARE relation_name text;
BEGIN
    FOREACH relation_name IN ARRAY ARRAY['supplier_capability','supplier_contract','offering','contract_offering',
        'product','supplier_menu','supplier_menu_item','supplier_team'] LOOP
        EXECUTE format('CREATE TRIGGER catalog_serialize BEFORE INSERT OR UPDATE OR DELETE ON casms_core.%I
            FOR EACH STATEMENT EXECUTE FUNCTION casms_core.serialize_identity_writes()', relation_name);
    END LOOP;
END;
$$;

CREATE FUNCTION actor_has_role(actor uuid, required_role text) RETURNS boolean
LANGUAGE sql STABLE SET search_path = pg_catalog, casms_core AS $$
    SELECT EXISTS (SELECT 1 FROM casms_core.app_user
        WHERE id = actor AND status = 'ACTIVE' AND role = required_role)
$$;

CREATE FUNCTION active_supplier_actor(actor uuid, tenant uuid) RETURNS boolean
LANGUAGE sql STABLE SET search_path = pg_catalog, casms_core AS $$
    SELECT EXISTS (
        SELECT 1 FROM casms_core.app_user u
        JOIN casms_core.supplier_account a ON a.user_id = u.id
        JOIN casms_core.supplier s ON s.id = a.supplier_id
        WHERE u.id = actor AND u.role = 'SUPPLIER' AND u.status = 'ACTIVE'
            AND a.supplier_id = tenant AND s.status = 'ACTIVE')
$$;

CREATE FUNCTION offering_capability(offering_kind text, location_type text) RETURNS text
LANGUAGE sql IMMUTABLE SET search_path = pg_catalog, casms_core AS $$
    SELECT CASE WHEN location_type = 'ONSHORE' THEN 'SHORE_ACTIVITY'
                WHEN offering_kind = 'SERVICE' THEN 'ONBOARD_SERVICE' ELSE 'ONBOARD_ACTIVITY' END
$$;

CREATE FUNCTION guard_supplier_change() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER supplier_catalog_guard BEFORE UPDATE OR DELETE ON supplier
    FOR EACH ROW EXECUTE FUNCTION guard_supplier_change();

CREATE FUNCTION guard_capability() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER capability_guard BEFORE INSERT OR UPDATE OR DELETE ON supplier_capability
    FOR EACH ROW EXECUTE FUNCTION guard_capability();

CREATE FUNCTION guard_contract() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
        IF OLD.submitted_at IS NULL OR NOT casms_core.actor_has_role(NEW.approved_by, 'OPERATIONS_MANAGER')
            OR NEW.updated_by <> NEW.approved_by OR NEW.valid_to < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
            OR NOT EXISTS (SELECT 1 FROM casms_core.supplier s WHERE s.id = NEW.supplier_id AND s.status = 'ACTIVE') THEN
            RAISE EXCEPTION 'Invalid contract approval' USING ERRCODE = '23514';
        END IF;
    ELSIF NEW.status IS DISTINCT FROM OLD.status AND NOT (
        OLD.status = 'ACTIVE' AND NEW.status IN ('EXPIRED','TERMINATED')
        AND casms_core.actor_has_role(NEW.updated_by, 'OPERATIONS_MANAGER')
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
CREATE TRIGGER contract_guard BEFORE INSERT OR UPDATE ON supplier_contract
    FOR EACH ROW EXECUTE FUNCTION guard_contract();

CREATE FUNCTION guard_offering() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER offering_guard BEFORE INSERT OR UPDATE ON offering
    FOR EACH ROW EXECUTE FUNCTION guard_offering();

CREATE FUNCTION guard_rate() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'ACTIVITY_SERVICE_MANAGER') THEN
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
CREATE TRIGGER rate_guard BEFORE INSERT OR UPDATE ON contract_offering
    FOR EACH ROW EXECUTE FUNCTION guard_rate();

CREATE FUNCTION guard_product() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER product_guard BEFORE INSERT OR UPDATE ON product
    FOR EACH ROW EXECUTE FUNCTION guard_product();

CREATE FUNCTION guard_menu() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER menu_guard BEFORE INSERT OR UPDATE ON supplier_menu
    FOR EACH ROW EXECUTE FUNCTION guard_menu();

CREATE FUNCTION guard_menu_item() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER menu_item_guard BEFORE INSERT OR UPDATE OR DELETE ON supplier_menu_item
    FOR EACH ROW EXECUTE FUNCTION guard_menu_item();

CREATE FUNCTION guard_team() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'OPERATIONS_MANAGER')
        OR NOT ((OLD.status = 'PROPOSED' AND NEW.status = 'APPROVED')
            OR (OLD.status = 'APPROVED' AND NEW.status = 'RETIRED')) THEN
        RAISE EXCEPTION 'Invalid team transition; revise by successor' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'APPROVED' AND (NEW.approved_by IS DISTINCT FROM NEW.updated_by OR NEW.approved_by = NEW.proposed_by
        OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c WHERE c.id = NEW.contract_id
            AND c.supplier_id = NEW.supplier_id AND c.status = 'ACTIVE'
            AND c.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)) THEN
        RAISE EXCEPTION 'Team approval requires eligible contract and independent OPS' USING ERRCODE = '23514';
    END IF;
    IF NEW.status = 'RETIRED' AND ROW(NEW.approved_by, NEW.approved_at)
        IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Team approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER team_guard BEFORE INSERT OR UPDATE ON supplier_team
    FOR EACH ROW EXECUTE FUNCTION guard_team();

CREATE TABLE catalog_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    resource_type text NOT NULL,
    resource_id uuid NOT NULL,
    actor_id uuid REFERENCES app_user(id),
    old_status text,
    new_status text NOT NULL,
    revision bigint NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT now()
);

CREATE FUNCTION catalog_revision() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    NEW.revision := OLD.revision + 1;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

CREATE FUNCTION catalog_audit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, casms_core AS $$
BEGIN
    INSERT INTO casms_core.catalog_event(resource_type, resource_id, actor_id, old_status, new_status, revision)
        VALUES (TG_TABLE_NAME, NEW.id, NEW.updated_by, CASE WHEN TG_OP = 'UPDATE' THEN OLD.status END,
            NEW.status, NEW.revision);
    RETURN NULL;
END;
$$;
REVOKE ALL ON FUNCTION catalog_audit() FROM PUBLIC;

DO $$
DECLARE relation_name text;
BEGIN
    FOREACH relation_name IN ARRAY ARRAY['supplier','supplier_contract','offering','contract_offering',
        'product','supplier_menu','supplier_team'] LOOP
        EXECUTE format('CREATE TRIGGER catalog_version BEFORE UPDATE ON casms_core.%I
            FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_revision()', relation_name);
        EXECUTE format('CREATE TRIGGER catalog_audit AFTER INSERT OR UPDATE ON casms_core.%I
            FOR EACH ROW EXECUTE FUNCTION casms_core.catalog_audit()', relation_name);
    END LOOP;
END;
$$;

