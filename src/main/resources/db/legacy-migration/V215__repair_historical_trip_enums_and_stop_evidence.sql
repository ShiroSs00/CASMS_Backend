-- HF-02 / HF-03 / HF-04: Forward data repair for historical Trip canonical enums
-- and CruiseStop.port_window_evidence canonical PortWindowContract.Check JSON shape.
-- Safe, idempotent, preserves all trip_id, trip_code, cruise_id and foreign keys.

-- 1. Repair Trip.duration_group: SHORT_2D1N -> SHORT only when duration_days (1..2) & duration_nights (0..1) match
UPDATE public."Trip"
SET duration_group = 'SHORT',
    updated_at = NOW()
WHERE duration_group = 'SHORT_2D1N'
  AND duration_days BETWEEN 1 AND 2
  AND duration_nights BETWEEN 0 AND 1;

-- 2. Repair Trip.trip_type on historical synthetic trips: COASTAL -> ROUND_TRIP or ONE_WAY by actual stop ports
UPDATE public."Trip" t
SET trip_type = CASE
        WHEN COALESCE((
            SELECT s1.port_id = s3.port_id
            FROM public."TripScheduleVersion" v
            JOIN public."TripPlanStop" s1 ON s1.version_id = v.version_id AND s1.stop_order = 1
            JOIN public."TripPlanStop" s3 ON s3.version_id = v.version_id
                AND s3.stop_order = (SELECT MAX(sm.stop_order) FROM public."TripPlanStop" sm WHERE sm.version_id = v.version_id)
            WHERE v.trip_id = t.trip_id
            ORDER BY v.version_number DESC
            LIMIT 1
        ), true) THEN 'ROUND_TRIP'
        ELSE 'ONE_WAY'
    END,
    updated_at = NOW()
WHERE t.trip_type = 'COASTAL'
  AND t.trip_code LIKE 'SIM26-TR-%';

-- 3. Repair Trip.status on historical synthetic trips: PUBLISHED -> READY (canonical TripStatus)
UPDATE public."Trip"
SET status = 'READY',
    updated_at = NOW()
WHERE status = 'PUBLISHED'
  AND trip_code LIKE 'SIM26-TR-%';

-- 4. Repair CruiseStop.port_window_evidence non-canonical objects ({code, source, portCode, purpose})
--    into canonical PortWindowContract.Check JSON array shape so Hibernate/Jackson deserializes cleanly.
UPDATE public."CruiseStop" s
SET port_window_evidence = jsonb_build_array(
    jsonb_build_object(
        'portId', s.port_id,
        'movementType', CASE WHEN s.stop_order = 1 THEN 'DEPARTURE' ELSE 'ARRIVAL' END,
        'status', 'PASS',
        'code', 'PORT_WINDOW_CONFIRMED',
        'message', 'Cửa sổ cảng mô phỏng lịch sử ' || COALESCE(p.port_code, ''),
        'evaluatedLocalDateTime', to_char(s.planned_arrival AT TIME ZONE COALESCE(NULLIF(p.time_zone_id, ''), 'Asia/Ho_Chi_Minh'), 'YYYY-MM-DD"T"HH24:MI:SS'),
        'portTimeZoneId', COALESCE(NULLIF(p.time_zone_id, ''), 'Asia/Ho_Chi_Minh'),
        'matchedWindowId', NULL,
        'matchedRevision', NULL,
        'sourceReference', 'SYNTHETIC_HISTORICAL_RECONSTRUCTION:CASMS-HIST-2026-06-11-LIVE-RECONSTRUCTION-V1',
        'closureId', NULL,
        'closureRevision', NULL,
        'evaluatedAt', to_char(NOW() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
        'stayEvidence', '[]'::jsonb
    )
)
FROM public."Port" p
WHERE p.port_id = s.port_id
  AND s.port_window_evidence IS NOT NULL
  AND jsonb_typeof(s.port_window_evidence) = 'array'
  AND EXISTS (
      SELECT 1
      FROM jsonb_array_elements(s.port_window_evidence) el
      WHERE el ? 'purpose' OR el ? 'portCode' OR el ? 'source'
  );

-- 5. Fail-closed verification and canonical CHECK constraint on Trip.duration_group
DO $$
DECLARE
    v_invalid_duration int;
BEGIN
    SELECT COUNT(*) INTO v_invalid_duration
    FROM public."Trip"
    WHERE duration_group IS NOT NULL
      AND duration_group NOT IN ('SHORT', 'LONG');

    IF v_invalid_duration > 0 THEN
        RAISE EXCEPTION 'MIGRATION_BLOCKED: % Trip rows still have non-canonical duration_group values', v_invalid_duration;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public."Trip"'::regclass
          AND conname = 'chk_trip_duration_group_canonical'
    ) THEN
        ALTER TABLE public."Trip"
            ADD CONSTRAINT chk_trip_duration_group_canonical
            CHECK (duration_group IS NULL OR duration_group IN ('SHORT', 'LONG'));
    END IF;
END $$;
