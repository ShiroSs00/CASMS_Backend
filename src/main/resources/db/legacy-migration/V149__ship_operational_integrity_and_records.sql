-- Preserve incomplete legacy ships. Enforce the new contract when a typed ship is
-- created, its profile changes, or it is explicitly returned to READY.
CREATE FUNCTION casms_validate_ship_operational_profile() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p jsonb; field text; today date := (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Ho_Chi_Minh')::date;
BEGIN
    IF NEW.ship_type_id IS NULL THEN RETURN NEW; END IF;
    IF TG_OP = 'UPDATE' AND NEW.operational_profile IS NOT DISTINCT FROM OLD.operational_profile
       AND NOT (NEW.status = 'READY' AND OLD.status <> 'READY') THEN RETURN NEW; END IF;
    p := NEW.operational_profile;
    FOREACH field IN ARRAY ARRAY['deliveryDate','imoNumber','registrationCountry','registrationNumber',
        'classificationSociety','classificationDate','classificationExpiryDate'] LOOP
        IF p IS NULL OR jsonb_typeof(p->field) IS DISTINCT FROM 'string' OR length(btrim(p->>field)) = 0 THEN
            RAISE EXCEPTION 'Required operational profile field: %', field
                USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
        END IF;
    END LOOP;
    IF (p->>'imoNumber') !~ '^[0-9]{7}$' OR (p->>'registrationCountry') !~ '^[A-Z]{2}$'
       OR length(p->>'registrationNumber') > 50 OR length(p->>'classificationSociety') NOT BETWEEN 2 AND 150 THEN
        RAISE EXCEPTION 'Invalid ship identity' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    IF (SELECT sum(substr(p->>'imoNumber', i, 1)::int * (8-i)) % 10 FROM generate_series(1,6) i)
       <> substr(p->>'imoNumber',7,1)::int THEN
        RAISE EXCEPTION 'Invalid IMO checksum' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    FOREACH field IN ARRAY ARRAY['deliveryDate','classificationDate','classificationExpiryDate'] LOOP
        IF (p->>field) !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' THEN
            RAISE EXCEPTION 'Invalid profile date: %', field USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
        END IF;
    END LOOP;
    IF (p->>'deliveryDate')::date > today OR (p->>'classificationDate')::date > today
       OR (p->>'classificationExpiryDate')::date <= (p->>'classificationDate')::date
       OR (p->>'classificationExpiryDate')::date < (p->>'deliveryDate')::date THEN
        RAISE EXCEPTION 'Invalid classification dates' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    IF NEW.status = 'READY' AND (TG_OP = 'INSERT' OR OLD.status <> 'READY')
       AND (p->>'classificationExpiryDate')::date < today THEN
        RAISE EXCEPTION 'Expired classification cannot enter READY' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_ship_operational_profile BEFORE INSERT OR UPDATE ON "Ship"
    FOR EACH ROW EXECUTE FUNCTION casms_validate_ship_operational_profile();

CREATE TABLE ship_operational_profile_history (
    history_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ship_id uuid NOT NULL REFERENCES "Ship"(ship_id),
    previous_profile jsonb,
    profile jsonb,
    changed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    changed_by uuid REFERENCES "User"(user_id) ON DELETE SET NULL
);
CREATE INDEX idx_ship_profile_history ON ship_operational_profile_history(ship_id, history_id DESC);
CREATE FUNCTION casms_record_ship_profile_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.operational_profile IS DISTINCT FROM OLD.operational_profile THEN
        INSERT INTO ship_operational_profile_history(ship_id,previous_profile,profile,changed_by)
        VALUES(NEW.ship_id,OLD.operational_profile,NEW.operational_profile,
            nullif(current_setting('casms.ship_profile_actor',true),'')::uuid);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_ship_profile_history AFTER UPDATE ON "Ship"
    FOR EACH ROW EXECUTE FUNCTION casms_record_ship_profile_history();

CREATE TABLE ship_maintenance_record (
    record_id uuid PRIMARY KEY,
    ship_id uuid NOT NULL REFERENCES "Ship"(ship_id),
    work varchar(200) NOT NULL CHECK(length(btrim(work)) > 0),
    performed_on date NOT NULL,
    result varchar(2000) NOT NULL CHECK(length(btrim(result)) > 0),
    notes varchar(4000),
    document_references jsonb NOT NULL DEFAULT '[]' CHECK(jsonb_typeof(document_references)='array'),
    recorded_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    recorded_by uuid NOT NULL REFERENCES "User"(user_id)
);
CREATE INDEX idx_ship_maintenance_record ON ship_maintenance_record(ship_id, recorded_at DESC);
