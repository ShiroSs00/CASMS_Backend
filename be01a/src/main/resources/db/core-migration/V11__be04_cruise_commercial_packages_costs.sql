SET LOCAL search_path = casms_core, pg_catalog;

-- BE04-B/C/D: Cruise manager (ASM), rental workforce teams (2 roles, no personal roster),
-- cruise offerings & windows, service packages, estimated/actual costs, and T-3 ship inspection scaffold.

CREATE TABLE cruise_manager (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    manager_user_id uuid NOT NULL REFERENCES app_user(id),
    assigned_by uuid NOT NULL REFERENCES app_user(id),
    assigned_at timestamptz NOT NULL DEFAULT now(),
    active boolean NOT NULL DEFAULT true
);
CREATE UNIQUE INDEX one_active_cruise_manager ON cruise_manager(cruise_id) WHERE active;

CREATE TABLE cruise_team (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    team_role varchar(32) NOT NULL CHECK (team_role IN ('SHIP_CREW','HOUSEKEEPING_CREW')),
    supplier_id uuid NOT NULL REFERENCES supplier(id),
    supplier_team_id uuid NOT NULL REFERENCES supplier_team(id),
    contract_id uuid NOT NULL REFERENCES supplier_contract(id),
    headcount_info integer NOT NULL CHECK (headcount_info > 0),
    billable_days integer NOT NULL CHECK (billable_days > 0),
    day_rate_vnd bigint NOT NULL CHECK (day_rate_vnd > 0),
    total_cost_vnd bigint NOT NULL CHECK (total_cost_vnd = billable_days * day_rate_vnd),
    valid_from date NOT NULL,
    valid_to date NOT NULL CHECK (valid_to >= valid_from),
    frozen boolean NOT NULL DEFAULT false,
    assigned_by uuid NOT NULL REFERENCES app_user(id),
    assigned_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_id, team_role)
);

CREATE TABLE cruise_offering (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    offering_id uuid NOT NULL REFERENCES offering(id),
    placement_id uuid REFERENCES offering_placement(id),
    source_kind varchar(24) NOT NULL CHECK (source_kind IN ('COMMERCIAL','SHIP_INCLUDED')),
    supplier_id uuid REFERENCES supplier(id),
    contract_id uuid REFERENCES supplier_contract(id),
    rate_id uuid REFERENCES contract_offering(id),
    menu_id uuid REFERENCES supplier_menu(id),
    offering_name varchar(200) NOT NULL CHECK (btrim(offering_name) <> ''),
    price_per_passenger_vnd bigint NOT NULL CHECK (price_per_passenger_vnd >= 0),
    commission_rate numeric(6,5) NOT NULL CHECK (commission_rate >= 0 AND commission_rate <= 1),
    frozen boolean NOT NULL DEFAULT false,
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_id, offering_id),
    CHECK (source_kind <> 'SHIP_INCLUDED' OR (supplier_id IS NULL AND contract_id IS NULL AND rate_id IS NULL
        AND price_per_passenger_vnd = 0 AND commission_rate = 0))
);
CREATE INDEX cruise_offering_by_cruise ON cruise_offering(cruise_id);

CREATE TABLE offering_window (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cruise_offering_id uuid NOT NULL REFERENCES cruise_offering(id),
    cruise_port_id uuid REFERENCES cruise_port(id),
    seq integer NOT NULL CHECK (seq >= 1),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    capacity integer NOT NULL CHECK (capacity > 0),
    UNIQUE (cruise_offering_id, seq)
);
CREATE INDEX offering_window_by_cruise ON offering_window(cruise_id, starts_at, ends_at);

CREATE TABLE service_package (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    code varchar(60) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    unit_price_vnd bigint NOT NULL CHECK (unit_price_vnd >= 0),
    commission_unit_vnd bigint NOT NULL CHECK (commission_unit_vnd >= 0),
    supplier_payable_unit_vnd bigint NOT NULL CHECK (supplier_payable_unit_vnd = unit_price_vnd - commission_unit_vnd),
    status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','RETIRED')),
    frozen boolean NOT NULL DEFAULT false,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_id, code)
);

CREATE TABLE service_package_offering (
    package_id uuid NOT NULL REFERENCES service_package(id),
    cruise_offering_id uuid NOT NULL REFERENCES cruise_offering(id),
    PRIMARY KEY (package_id, cruise_offering_id)
);

CREATE TABLE cruise_cost (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    cost_group varchar(24) NOT NULL CHECK (cost_group IN ('MANAGEMENT','OPERATION')),
    cost_type varchar(32) NOT NULL CHECK (cost_type IN ('SHIP_CREW_RENTAL','HOUSEKEEPING_RENTAL','FUEL','SHIP_PORT_FEE','OTHER')),
    description varchar(300) NOT NULL CHECK (btrim(description) <> ''),
    estimated_vnd bigint NOT NULL CHECK (estimated_vnd >= 0),
    actual_vnd bigint CHECK (actual_vnd IS NULL OR actual_vnd >= 0),
    derived_source varchar(40),
    created_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((cost_group = 'MANAGEMENT' AND cost_type IN ('SHIP_CREW_RENTAL','HOUSEKEEPING_RENTAL'))
        OR (cost_group = 'OPERATION' AND cost_type IN ('FUEL','SHIP_PORT_FEE','OTHER')))
);
CREATE INDEX cruise_cost_by_cruise ON cruise_cost(cruise_id, cost_group);

CREATE TABLE ship_inspection (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL UNIQUE REFERENCES cruise(id),
    ship_id uuid NOT NULL REFERENCES ship(id),
    status varchar(24) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','IN_PROGRESS','READY','FAILED')),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ship_inspection_item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    inspection_id uuid NOT NULL REFERENCES ship_inspection(id),
    item_code varchar(60) NOT NULL CHECK (item_code ~ '^[A-Z0-9][A-Z0-9_.-]{0,59}$'),
    label varchar(200) NOT NULL CHECK (btrim(label) <> ''),
    mandatory boolean NOT NULL DEFAULT true,
    passed boolean NOT NULL DEFAULT false,
    evidence_note varchar(500),
    checked_by uuid REFERENCES app_user(id),
    checked_at timestamptz,
    UNIQUE (inspection_id, item_code)
);

CREATE TRIGGER service_package_revision BEFORE UPDATE ON service_package
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();

GRANT SELECT, INSERT, UPDATE, DELETE
    ON cruise_manager, cruise_team, cruise_offering, offering_window,
       service_package, service_package_offering, cruise_cost,
       ship_inspection, ship_inspection_item
    TO casms_be01a_runtime;
