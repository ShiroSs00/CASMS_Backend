-- CASMS Forward Migration: Trip Planning Ownership & Historical Template Reusability Metadata
-- Paired native V68 / legacy V218 (identical business semantics, additive after V67/V217).
-- Preserves Trip.created_by_user_id, frozen TripScheduleVersion V1, Cruise.source_version_id, and all historical records.

-- 1. Add explicit nullable planning ownership FK on Trip (falls back to created_by_user_id when NULL)
ALTER TABLE public."Trip"
    ADD COLUMN IF NOT EXISTS planning_owner_user_id UUID REFERENCES public."User"(user_id);

CREATE INDEX IF NOT EXISTS idx_trip_planning_owner_user_id
    ON public."Trip"(planning_owner_user_id)
    WHERE planning_owner_user_id IS NOT NULL;

-- 2. Backfill planning_owner_user_id ONLY on exact 12 manifest historical Trip records where the linked
--    COMPLETED Cruise has an unambiguous ACTIVE CRUISE_MANAGER preparation_coordinator_id.
WITH manifest_pairs AS (
    SELECT 'SIM26-TR-26H-' || lpad(n::text, 2, '0') AS trip_code,
           'HIST-26H-' || lpad(n::text, 2, '0') AS cruise_code
    FROM generate_series(1, 12) n
),
resolved_owners AS (
    SELECT t.trip_id,
           MIN(c.preparation_coordinator_id::text)::uuid AS owner_user_id
    FROM manifest_pairs mp
    JOIN public."Trip" t ON t.trip_code = mp.trip_code
    JOIN public."Cruise" c ON c.cruise_code = mp.cruise_code
         AND c.source_trip_id = t.trip_id
         AND c.status::text = 'COMPLETED'
    JOIN public."TripScheduleVersion" v ON v.version_id = c.source_version_id
         AND v.trip_id = t.trip_id
    JOIN public."User" u ON u.user_id = c.preparation_coordinator_id
         AND u.status::text = 'ACTIVE'
    JOIN public."UserRole" ur ON ur.user_id = u.user_id
         AND ur.role::text = 'CRUISE_MANAGER'
    WHERE t.planning_owner_user_id IS NULL
      AND c.preparation_coordinator_id IS NOT NULL
    GROUP BY t.trip_id
    HAVING COUNT(DISTINCT c.preparation_coordinator_id) = 1
)
UPDATE public."Trip" t
SET planning_owner_user_id = ro.owner_user_id,
    updated_at = NOW()
FROM resolved_owners ro
WHERE t.trip_id = ro.trip_id
  AND t.planning_owner_user_id IS NULL;

-- 3. Backfill verified domestic_regions (strictly from Port.domestic_region of the trip's actual stops)
--    and departure window ONLY on exact 12 manifest historical Trip records where currently NULL.
WITH manifest_trips AS (
    SELECT t.trip_id,
           (
               SELECT jsonb_agg(DISTINCT p.domestic_region ORDER BY p.domestic_region)::text
               FROM public."TripScheduleVersion" v
               JOIN public."TripPlanStop" s ON s.version_id = v.version_id
               JOIN public."Port" p ON p.port_id = s.port_id
               WHERE v.trip_id = t.trip_id
                 AND v.version_number = 1
                 AND p.domestic_region IS NOT NULL
                 AND btrim(p.domestic_region) <> ''
           ) AS verified_regions,
           EXISTS (
               SELECT 1
               FROM public."TripScheduleVersion" v
               JOIN public."TripPlanStop" s ON s.version_id = v.version_id
               WHERE v.trip_id = t.trip_id
                 AND v.version_number = 1
                 AND s.stop_order = 1
                 AND s.planned_departure_time = TIME '10:00:00'
           ) AS has_10am_departure
    FROM public."Trip" t
    WHERE t.trip_code IN (
        SELECT 'SIM26-TR-26H-' || lpad(n::text, 2, '0') FROM generate_series(1, 12) n
    )
)
UPDATE public."Trip" t
SET domestic_regions = CASE
        WHEN (t.domestic_regions IS NULL OR btrim(t.domestic_regions) = '') AND mt.verified_regions IS NOT NULL
            THEN mt.verified_regions
        ELSE t.domestic_regions
    END,
    earliest_departure = CASE
        WHEN t.earliest_departure IS NULL AND t.latest_departure IS NULL AND mt.has_10am_departure
            THEN TIME '09:00:00'
        ELSE t.earliest_departure
    END,
    latest_departure = CASE
        WHEN t.earliest_departure IS NULL AND t.latest_departure IS NULL AND mt.has_10am_departure
            THEN TIME '11:00:00'
        ELSE t.latest_departure
    END,
    updated_at = NOW()
FROM manifest_trips mt
WHERE t.trip_id = mt.trip_id
  AND (
      ((t.domestic_regions IS NULL OR btrim(t.domestic_regions) = '') AND mt.verified_regions IS NOT NULL)
      OR (t.earliest_departure IS NULL AND t.latest_departure IS NULL AND mt.has_10am_departure)
  );
