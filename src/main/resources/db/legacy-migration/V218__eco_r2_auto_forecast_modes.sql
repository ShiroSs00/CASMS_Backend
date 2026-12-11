-- ECO-R2-BE-01: Per-group automatic recommendation and manual override modes for cruise economics.
-- Additive migration: preserves all existing saved manual values and revisions.

ALTER TABLE public."CruiseEconomicsAssumption"
    ADD COLUMN IF NOT EXISTS room_mix_mode varchar(20) NOT NULL DEFAULT 'AUTO'
        CHECK (room_mix_mode IN ('AUTO', 'MANUAL', 'LEGACY_UNSPECIFIED')),
    ADD COLUMN IF NOT EXISTS package_forecast_mode varchar(20) NOT NULL DEFAULT 'AUTO'
        CHECK (package_forecast_mode IN ('AUTO', 'MANUAL', 'LEGACY_UNSPECIFIED')),
    ADD COLUMN IF NOT EXISTS min_passengers_mode varchar(20) NOT NULL DEFAULT 'AUTO'
        CHECK (min_passengers_mode IN ('AUTO', 'MANUAL', 'LEGACY_UNSPECIFIED')),
    ADD COLUMN IF NOT EXISTS forecast_package_id uuid
        REFERENCES public."TourPackage"(tour_package_id);

-- Preserve pre-existing user-entered assumptions as MANUAL; never downgrade saved values to AUTO.
UPDATE public."CruiseEconomicsAssumption"
SET room_mix_mode = 'MANUAL'
WHERE forecast_rooms_by_type IS NOT NULL
  AND room_mix_mode = 'AUTO';

UPDATE public."CruiseEconomicsAssumption"
SET package_forecast_mode = 'MANUAL'
WHERE (forecast_package_count IS NOT NULL OR forecast_package_net_vnd IS NOT NULL)
  AND package_forecast_mode = 'AUTO';

UPDATE public."CruiseEconomicsAssumption"
SET min_passengers_mode = 'MANUAL'
WHERE minimum_operational_passengers IS NOT NULL
  AND min_passengers_mode = 'AUTO';

ALTER TABLE public."Cruise"
    ADD COLUMN IF NOT EXISTS operating_budget_mode varchar(20) NOT NULL DEFAULT 'AUTO'
        CHECK (operating_budget_mode IN ('AUTO', 'MANUAL', 'LEGACY_UNSPECIFIED')),
    ADD COLUMN IF NOT EXISTS operating_budget_contingency_pct numeric(5,2) NOT NULL DEFAULT 0
        CHECK (operating_budget_contingency_pct >= 0 AND operating_budget_contingency_pct <= 100);

-- Preserve pre-existing saved operating budgets as MANUAL.
UPDATE public."Cruise"
SET operating_budget_mode = 'MANUAL'
WHERE operating_budget_vnd IS NOT NULL
  AND operating_budget_mode = 'AUTO';
