SET LOCAL search_path = casms_core, pg_catalog;

CREATE FUNCTION catalog_business_date() RETURNS date
LANGUAGE sql VOLATILE SET search_path = pg_catalog, casms_core AS $$
    SELECT (clock_timestamp() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
$$;

CREATE FUNCTION guard_contract_calendar() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF ((OLD.submitted_at IS NULL AND NEW.submitted_at IS NOT NULL)
            OR (OLD.status <> 'ACTIVE' AND NEW.status = 'ACTIVE'))
        AND NEW.valid_to < casms_core.catalog_business_date() THEN
        RAISE EXCEPTION 'Expired contract cannot be submitted or approved' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER contract_calendar BEFORE UPDATE ON supplier_contract
    FOR EACH ROW EXECUTE FUNCTION guard_contract_calendar();

CREATE FUNCTION guard_rate_calendar() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER rate_calendar BEFORE INSERT OR UPDATE ON contract_offering
    FOR EACH ROW EXECUTE FUNCTION guard_rate_calendar();

CREATE FUNCTION guard_team_calendar() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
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
CREATE TRIGGER team_calendar BEFORE INSERT OR UPDATE ON supplier_team
    FOR EACH ROW EXECUTE FUNCTION guard_team_calendar();

CREATE FUNCTION guard_menu_calendar() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF NEW.status = 'ACTIVE' AND OLD.status <> 'ACTIVE'
        AND casms_core.catalog_business_date() NOT BETWEEN NEW.effective_from AND NEW.effective_to THEN
        RAISE EXCEPTION 'Menu cannot be published outside its effective range' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER menu_calendar BEFORE UPDATE ON supplier_menu
    FOR EACH ROW EXECUTE FUNCTION guard_menu_calendar();

