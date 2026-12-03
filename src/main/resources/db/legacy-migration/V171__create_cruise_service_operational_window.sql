-- FLOW-04 (OQ-09 Option B — PO APPROVED 2026-12-02):
-- Create separate CruiseServiceOperationalWindow persistence model.
-- Keeps ServiceSchedule dedicated to Reservation Slots.
-- Does NOT require physical location, area_object_id, or POS relationships.
-- Does NOT modify V1..V19 or migrate Reservation Slot data.

CREATE TABLE IF NOT EXISTS public."CruiseServiceOperationalWindow" (
    operational_window_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_id uuid NOT NULL
        REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE,
    service_id uuid NOT NULL
        REFERENCES public."Service"(service_id),
    cruise_stop_id uuid NULL
        REFERENCES public."CruiseStop"(cruise_stop_id),
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    required_staff_count integer NOT NULL DEFAULT 1,
    status varchar(20) NOT NULL DEFAULT 'ACTIVE',
    notes text NULL,
    created_by uuid NULL
        REFERENCES public."User"(user_id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT chk_csow_time_order CHECK (ends_at > starts_at),
    CONSTRAINT chk_csow_required_staff_positive CHECK (required_staff_count >= 1),
    CONSTRAINT chk_csow_status CHECK (status IN ('ACTIVE', 'CANCELLED'))
);

CREATE INDEX IF NOT EXISTS idx_csow_cruise_service_start
    ON public."CruiseServiceOperationalWindow" (cruise_id, service_id, starts_at);

CREATE INDEX IF NOT EXISTS idx_csow_cruise_window
    ON public."CruiseServiceOperationalWindow" (cruise_id, starts_at, ends_at);

CREATE INDEX IF NOT EXISTS idx_csow_service
    ON public."CruiseServiceOperationalWindow" (service_id);
