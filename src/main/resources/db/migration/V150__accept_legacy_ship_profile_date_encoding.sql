-- Hibernate previously encoded LocalDate as [year,month,day]. Normalize real dates
-- only when the profile is replaced or the vessel enters READY. No invented values
-- and no rewrite of untouched legacy records.
CREATE FUNCTION casms_normalize_ship_profile_dates() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE field text; value jsonb; normalized date;
BEGIN
    IF NEW.ship_type_id IS NULL OR NEW.operational_profile IS NULL THEN RETURN NEW; END IF;
    IF TG_OP='UPDATE' AND NEW.operational_profile IS NOT DISTINCT FROM OLD.operational_profile
        AND NOT (NEW.status='READY' AND OLD.status<>'READY') THEN RETURN NEW; END IF;
    FOREACH field IN ARRAY ARRAY['deliveryDate','classificationDate','classificationExpiryDate'] LOOP
        value := NEW.operational_profile->field;
        IF jsonb_typeof(value)='array' THEN
            BEGIN
                IF jsonb_array_length(value)<>3 OR (value->>0)!~'^[0-9]{1,4}$'
                    OR (value->>1)!~'^[0-9]{1,2}$' OR (value->>2)!~'^[0-9]{1,2}$' THEN
                    RAISE EXCEPTION 'Invalid legacy date';
                END IF;
                normalized := make_date((value->>0)::integer,(value->>1)::integer,(value->>2)::integer);
                NEW.operational_profile := jsonb_set(NEW.operational_profile,ARRAY[field],to_jsonb(to_char(normalized,'YYYY-MM-DD')));
            EXCEPTION WHEN OTHERS THEN
                RAISE EXCEPTION 'Invalid operational profile date: %',field
                    USING ERRCODE='23514',CONSTRAINT='ck_ship_operational_profile';
            END;
        END IF;
    END LOOP;
    RETURN NEW;
END $$;
-- PostgreSQL executes same-kind triggers alphabetically: dates precedes profile validation.
CREATE TRIGGER trg_ship_operational_dates BEFORE INSERT OR UPDATE ON "Ship"
    FOR EACH ROW EXECUTE FUNCTION casms_normalize_ship_profile_dates();
