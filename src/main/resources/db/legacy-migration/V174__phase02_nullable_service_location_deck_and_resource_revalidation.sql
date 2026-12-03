-- Phase 02 (SPEC_108 R004-R008, R041, R077, R079, R086):
-- Synchronized legacy-migration counterpart to db/migration/V24.
-- 1. Allow ASM service location proposals without a suggested deck (deck_id nullable).
-- 2. Allow WITHDRAWN status on CruiseServiceLocationRequest to preserve proposal history & revision.
-- 3. Update CruiseAvailablePackageService view so nullable/overridden suggested decks never hide confirmed placements.
-- 4. Add non-destructive revalidation flags on ServiceSchedule when ship placement/resource changes (without cancelling bookings).

ALTER TABLE public."CruiseServiceLocationRequest"
    ALTER COLUMN deck_id DROP NOT NULL;

ALTER TABLE public."CruiseServiceLocationRequest"
    DROP CONSTRAINT IF EXISTS "CruiseServiceLocationRequest_status_check";

ALTER TABLE public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_status_check"
    CHECK (status::text = ANY (ARRAY[
        'PENDING'::character varying,
        'CONFIRMED'::character varying,
        'RETURNED'::character varying,
        'WITHDRAWN'::character varying
    ]::text[]));

CREATE OR REPLACE VIEW public."CruiseAvailablePackageService" AS
SELECT DISTINCT c.cruise_id,
    s.service_id
FROM public."Cruise" c
    JOIN public."Deck" d USING (ship_id)
    JOIN public."DeckServiceAssignment" a USING (deck_id)
    JOIN public."Service" s USING (service_id)
    LEFT JOIN public."CruiseServiceLocationRequest" r
        ON r.cruise_id = c.cruise_id AND r.service_id = s.service_id
WHERE s.status = 'ACTIVE'::public."Service_status"
  AND (r.service_id IS NULL OR r.status::text IN ('CONFIRMED', 'WITHDRAWN'));

CREATE OR REPLACE VIEW public."StaffingPlannedOnboardService" AS
SELECT DISTINCT planned.cruise_id,
    s.service_id,
    s.service_name
FROM (
    SELECT w.cruise_id, w.service_id
    FROM public."ServiceSchedule" w
    WHERE w.cruise_id IS NOT NULL
      AND w.cruise_stop_id IS NULL
      AND w.status::text <> 'CANCELLED'::text
    UNION
    SELECT cps.cruise_id, cps.service_id
    FROM public."CruisePlannedService" cps
    UNION
    SELECT r.cruise_id, r.service_id
    FROM public."CruiseServiceLocationRequest" r
    WHERE r.status::text IN ('PENDING', 'CONFIRMED')
) planned
JOIN public."Service" s USING (service_id)
WHERE s.status = 'ACTIVE'::public."Service_status";

ALTER TABLE public."ServiceSchedule"
    ADD COLUMN IF NOT EXISTS needs_revalidation boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS revalidation_reason text;
