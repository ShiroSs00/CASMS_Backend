-- WF-S08-R01: real activation provenance, separate from historical approval evidence.
ALTER TABLE public."ShipWorkforceRequirement"
    ADD COLUMN activated_by uuid REFERENCES public."User"(user_id),
    ADD COLUMN activated_at timestamptz;
-- Existing ACTIVE rows without provenance remain unverified; no timestamp inference/backfill.
