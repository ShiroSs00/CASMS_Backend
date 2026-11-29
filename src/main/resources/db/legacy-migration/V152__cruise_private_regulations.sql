-- Existing regulations remain shared and all previous assignments/history are preserved.
ALTER TABLE "OperationalRegulation" ADD COLUMN owning_cruise_id uuid REFERENCES "Cruise"(cruise_id);
ALTER TABLE "OperationalRegulation" ADD CONSTRAINT ck_private_regulation_scope CHECK (owning_cruise_id IS NULL OR scope='CRUISE');
CREATE INDEX ix_private_regulation_cruise ON "OperationalRegulation"(owning_cruise_id) WHERE owning_cruise_id IS NOT NULL;
CREATE FUNCTION casms_guard_private_regulation_assignment() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE owner_id uuid;
BEGIN
    SELECT owning_cruise_id INTO owner_id FROM "OperationalRegulation" WHERE regulation_id=NEW.regulation_id FOR SHARE;
    IF owner_id IS NOT NULL AND owner_id<>NEW.cruise_id THEN
        RAISE EXCEPTION 'Private regulation belongs to another cruise' USING ERRCODE='23514',CONSTRAINT='ck_private_regulation_owner';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_private_regulation_owner BEFORE INSERT OR UPDATE ON "CruiseRegulation"
    FOR EACH ROW EXECUTE FUNCTION casms_guard_private_regulation_assignment();
