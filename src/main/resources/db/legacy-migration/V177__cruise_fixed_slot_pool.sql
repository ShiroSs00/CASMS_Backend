-- A single explicitly verified booking pool per cruise.
CREATE TABLE public."CruiseFixedSlotPool" (
    cruise_id uuid PRIMARY KEY REFERENCES public."Cruise"(cruise_id),
    capacity integer NOT NULL CHECK (capacity > 0)
);

ALTER TABLE public."ServiceSchedule"
    ADD COLUMN pool_allocated boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT chk_fixed_slot_pool_allocation
        CHECK (NOT pool_allocated OR (cruise_id IS NOT NULL AND operational_window_id IS NOT NULL));
