-- Phase 05: stable fulfillment units and explicit no-show consumption.
ALTER TYPE public."ServiceRequest_status" ADD VALUE IF NOT EXISTS 'NO_SHOW';
ALTER TABLE public."ServiceRequest"
    ADD COLUMN fulfillment_unit_code_snapshot varchar(30),
    ADD COLUMN no_show_at timestamptz;

-- Prefer the purchased immutable benefit, then recorded usage, then legacy catalogue fallback.
UPDATE public."ServiceRequest" r
SET fulfillment_unit_code_snapshot = coalesce(
    (SELECT b.service_unit_code FROM public."BookingFareBenefitSnapshot" b
      WHERE b.snapshot_benefit_id=r.fare_benefit_snapshot_id),
    (SELECT u.unit_code_snapshot FROM public."ServiceUsage" u
      WHERE u.service_request_id=r.service_request_id AND u.unit_code_snapshot IS NOT NULL
      ORDER BY u.used_at, u.service_usage_id LIMIT 1),
    s.unit_code)
FROM public."Service" s WHERE s.service_id=r.service_id;

CREATE INDEX service_request_schedule_roster_idx
    ON public."ServiceRequest" (service_schedule_id, request_time, service_request_id);
