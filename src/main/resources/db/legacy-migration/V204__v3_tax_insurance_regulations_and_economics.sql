-- V3: Charge tax snapshot fields, BookingContract regulation version snapshot, and V3 room/package economics assumptions.
ALTER TABLE public."Charge"
    ADD COLUMN IF NOT EXISTS tax_code varchar(64),
    ADD COLUMN IF NOT EXISTS tax_rate_snapshot numeric(10,6),
    ADD COLUMN IF NOT EXISTS tax_included_snapshot boolean,
    ADD COLUMN IF NOT EXISTS tax_basis_snapshot varchar(30),
    ADD COLUMN IF NOT EXISTS price_approval_revision bigint;

ALTER TABLE public."BookingContract"
    ADD COLUMN IF NOT EXISTS regulation_snapshot jsonb;

ALTER TABLE public."CruiseEconomicsAssumption"
    ADD COLUMN IF NOT EXISTS forecast_rooms_by_type jsonb,
    ADD COLUMN IF NOT EXISTS forecast_package_count integer CHECK (forecast_package_count IS NULL OR forecast_package_count >= 0),
    ADD COLUMN IF NOT EXISTS forecast_package_net_vnd numeric(19,0) CHECK (forecast_package_net_vnd IS NULL OR forecast_package_net_vnd >= 0),
    ADD COLUMN IF NOT EXISTS forecast_avg_occupancy numeric(5,2) CHECK (forecast_avg_occupancy IS NULL OR (forecast_avg_occupancy > 0 AND forecast_avg_occupancy <= 2));
