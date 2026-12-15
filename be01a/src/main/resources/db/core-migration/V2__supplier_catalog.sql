SET LOCAL search_path = casms_core, pg_catalog;

-- Forward migration from the executable IAM checkpoint.
ALTER TABLE supplier
    ADD COLUMN code varchar(60),
    ADD COLUMN kind varchar(24) NOT NULL DEFAULT 'SERVICE_ACTIVITY',
    ADD COLUMN contact_name varchar(200),
    ADD COLUMN contact_email varchar(254),
    ADD COLUMN contact_phone varchar(50),
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN created_by uuid REFERENCES app_user(id),
    ADD COLUMN updated_by uuid REFERENCES app_user(id),
    ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);
ALTER TABLE supplier DROP CONSTRAINT supplier_status_check;
SET CONSTRAINTS ALL IMMEDIATE;
UPDATE supplier SET code = upper(replace(id::text, '-', '')),
    status = CASE WHEN status = 'DISABLED' THEN 'INACTIVE' ELSE status END;
ALTER TABLE supplier ALTER COLUMN code SET NOT NULL,
    ADD CONSTRAINT supplier_code_format CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    ADD CONSTRAINT supplier_code_unique UNIQUE (code),
    ADD CONSTRAINT supplier_kind_check CHECK (kind IN ('SERVICE_ACTIVITY', 'CREW')),
    ADD CONSTRAINT supplier_status_check CHECK (status IN ('DRAFT', 'ACTIVE', 'INACTIVE'));

CREATE FUNCTION fill_supplier_code() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    -- Existing IAM SQL fixtures can insert the original minimal row shape.
    IF NEW.code IS NULL THEN
        NEW.code := upper(replace(NEW.id::text, '-', ''));
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER supplier_insert_code BEFORE INSERT ON supplier
    FOR EACH ROW EXECUTE FUNCTION fill_supplier_code();

ALTER TABLE supplier_account
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);
CREATE FUNCTION update_supplier_account_revision() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    NEW.created_at := OLD.created_at;
    NEW.updated_at := now();
    NEW.revision := OLD.revision + 1;
    RETURN NEW;
END;
$$;
CREATE TRIGGER supplier_account_revision BEFORE UPDATE ON supplier_account
    FOR EACH ROW EXECUTE FUNCTION update_supplier_account_revision();

CREATE TABLE supplier_capability (
    supplier_id uuid NOT NULL REFERENCES supplier(id),
    capability varchar(30) NOT NULL CHECK (capability IN ('ONBOARD_SERVICE', 'ONBOARD_ACTIVITY',
        'SHORE_ACTIVITY', 'SHIP_CREW', 'HOUSEKEEPING_CREW')),
    PRIMARY KEY (supplier_id, capability)
);

CREATE TABLE supplier_contract (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id uuid NOT NULL REFERENCES supplier(id),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    valid_from date NOT NULL,
    valid_to date NOT NULL,
    signed_on date,
    document_ref text,
    terms text,
    status varchar(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','ACTIVE','EXPIRED','TERMINATED')),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    submitted_by uuid REFERENCES app_user(id),
    submitted_at timestamptz,
    approved_by uuid REFERENCES app_user(id),
    approved_at timestamptz,
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    UNIQUE (id, supplier_id),
    UNIQUE (supplier_id, code),
    CHECK (valid_to > (valid_from + interval '3 months')::date),
    CHECK ((submitted_by IS NULL) = (submitted_at IS NULL)),
    CHECK ((approved_by IS NULL) = (approved_at IS NULL)),
    CHECK (status = 'DRAFT' OR (submitted_by IS NOT NULL AND approved_by IS NOT NULL
        AND created_by <> approved_by AND submitted_by <> approved_by AND signed_on IS NOT NULL
        AND nullif(btrim(document_ref), '') IS NOT NULL AND nullif(btrim(terms), '') IS NOT NULL))
);

CREATE TABLE offering (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id uuid REFERENCES supplier(id),
    source_type varchar(20) NOT NULL CHECK (source_type IN ('SUPPLIER','SHIP_INCLUDED')),
    kind varchar(16) NOT NULL CHECK (kind IN ('SERVICE','ACTIVITY')),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    description text,
    location_type varchar(16) NOT NULL CHECK (location_type IN ('ONBOARD','ONSHORE')),
    capacity integer CHECK (capacity > 0),
    duration_minutes integer CHECK (duration_minutes > 0),
    requires_reservation boolean NOT NULL,
    status varchar(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','ACTIVE','RETIRED')),
    created_by uuid NOT NULL REFERENCES app_user(id),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    UNIQUE (id, supplier_id),
    UNIQUE NULLS NOT DISTINCT (supplier_id, code),
    CHECK ((source_type = 'SUPPLIER' AND supplier_id IS NOT NULL)
        OR (source_type = 'SHIP_INCLUDED' AND supplier_id IS NULL AND kind = 'ACTIVITY' AND location_type = 'ONBOARD')),
    CHECK (location_type <> 'ONSHORE' OR (kind = 'ACTIVITY' AND status <> 'ACTIVE'))
);

CREATE TABLE contract_offering (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    contract_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    price_vnd numeric(19,0) NOT NULL CHECK (price_vnd >= 0 AND price_vnd <> 'NaN'::numeric),
    commission_rate numeric(7,6) NOT NULL CHECK (commission_rate BETWEEN 0 AND 1),
    effective_from date NOT NULL,
    effective_to date NOT NULL,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    status varchar(16) NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED','APPROVED','REJECTED','RETIRED')),
    proposed_by uuid NOT NULL REFERENCES app_user(id),
    proposed_at timestamptz NOT NULL DEFAULT now(),
    approved_by uuid REFERENCES app_user(id),
    approved_at timestamptz,
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (contract_id, supplier_id) REFERENCES supplier_contract(id, supplier_id),
    FOREIGN KEY (offering_id, supplier_id) REFERENCES offering(id, supplier_id),
    CHECK (effective_from <= effective_to),
    CHECK ((approved_by IS NULL) = (approved_at IS NULL)),
    CHECK (status NOT IN ('APPROVED','RETIRED') OR (approved_at IS NOT NULL AND approved_by <> proposed_by))
);
CREATE INDEX contract_offering_contract_scope ON contract_offering(supplier_id, contract_id, id);
CREATE INDEX contract_offering_approved_dates ON contract_offering(offering_id, effective_from, effective_to)
    WHERE status IN ('APPROVED','RETIRED');

CREATE TABLE product (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id uuid NOT NULL REFERENCES supplier(id),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    description text,
    unit varchar(60) NOT NULL CHECK (btrim(unit) <> ''),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE')),
    created_by uuid NOT NULL REFERENCES app_user(id),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    UNIQUE (id, supplier_id),
    UNIQUE (supplier_id, code)
);

CREATE TABLE supplier_menu (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id uuid NOT NULL,
    offering_id uuid NOT NULL,
    version integer NOT NULL CHECK (version > 0),
    status varchar(16) NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','ACTIVE','RETIRED')),
    effective_from date NOT NULL,
    effective_to date NOT NULL,
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    published_by uuid REFERENCES app_user(id),
    published_at timestamptz,
    retired_by uuid REFERENCES app_user(id),
    retired_at timestamptz,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    UNIQUE (id, supplier_id),
    UNIQUE (offering_id, version),
    FOREIGN KEY (offering_id, supplier_id) REFERENCES offering(id, supplier_id),
    CHECK (effective_from <= effective_to),
    CHECK ((published_by IS NULL) = (published_at IS NULL)),
    CHECK ((retired_by IS NULL) = (retired_at IS NULL)),
    CHECK (status = 'DRAFT' OR published_by IS NOT NULL),
    CHECK ((status = 'RETIRED') = (retired_by IS NOT NULL))
);
CREATE INDEX supplier_menu_tenant ON supplier_menu(supplier_id, offering_id, id);
CREATE UNIQUE INDEX supplier_menu_one_active ON supplier_menu(offering_id) WHERE status = 'ACTIVE';

CREATE TABLE supplier_menu_item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    menu_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    product_id uuid NOT NULL,
    display_name varchar(200) NOT NULL CHECK (btrim(display_name) <> ''),
    portion_description text,
    sort_order integer NOT NULL CHECK (sort_order >= 0),
    enabled boolean NOT NULL,
    FOREIGN KEY (menu_id, supplier_id) REFERENCES supplier_menu(id, supplier_id),
    FOREIGN KEY (product_id, supplier_id) REFERENCES product(id, supplier_id),
    UNIQUE (menu_id, product_id)
);
CREATE INDEX supplier_menu_item_product ON supplier_menu_item(product_id, supplier_id);

CREATE TABLE supplier_team (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    supplier_id uuid NOT NULL,
    contract_id uuid NOT NULL,
    previous_team_id uuid,
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    team_type varchar(30) NOT NULL CHECK (team_type IN ('SHIP_CREW','HOUSEKEEPING_CREW')),
    headcount integer NOT NULL CHECK (headcount > 0),
    contact_name varchar(200),
    price_per_day_vnd numeric(19,0) NOT NULL CHECK (price_per_day_vnd >= 0 AND price_per_day_vnd <> 'NaN'::numeric),
    status varchar(16) NOT NULL DEFAULT 'PROPOSED' CHECK (status IN ('PROPOSED','APPROVED','RETIRED')),
    version integer NOT NULL CHECK (version > 0),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    proposed_by uuid NOT NULL REFERENCES app_user(id),
    proposed_at timestamptz NOT NULL DEFAULT now(),
    approved_by uuid REFERENCES app_user(id),
    approved_at timestamptz,
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (contract_id, supplier_id) REFERENCES supplier_contract(id, supplier_id),
    UNIQUE (id, supplier_id, code, team_type),
    UNIQUE (supplier_id, code, version),
    FOREIGN KEY (previous_team_id, supplier_id, code, team_type) REFERENCES supplier_team(id, supplier_id, code, team_type),
    CHECK ((previous_team_id IS NULL) = (version = 1)),
    CHECK ((approved_by IS NULL) = (approved_at IS NULL)),
    CHECK (status = 'PROPOSED' OR (approved_by IS NOT NULL AND approved_by <> proposed_by))
);
CREATE UNIQUE INDEX supplier_team_one_approved ON supplier_team(supplier_id, code) WHERE status = 'APPROVED';

GRANT SELECT, INSERT, UPDATE ON supplier_contract, offering, contract_offering, product, supplier_menu,
    supplier_team TO casms_be01a_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON supplier_menu_item TO casms_be01a_runtime;
GRANT SELECT, INSERT, DELETE ON supplier_capability TO casms_be01a_runtime;

