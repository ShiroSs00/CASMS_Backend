-- V3: Internal guidance activity flag, activity POS placement, and schedule source link.
ALTER TABLE public."OnboardActivity"
    ADD COLUMN IF NOT EXISTS internal_guidance_allowed boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS internal_guidance_source boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS pos_terminal_id uuid REFERENCES public."PosTerminal"(terminal_id);

ALTER TABLE public."ServiceSchedule"
    ADD COLUMN IF NOT EXISTS source_schedule_id uuid REFERENCES public."ServiceSchedule"(service_schedule_id);
