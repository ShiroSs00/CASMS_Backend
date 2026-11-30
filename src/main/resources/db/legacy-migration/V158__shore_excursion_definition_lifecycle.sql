-- Separate reusable shore-tour definitions from scheduled occurrences without moving legacy rows.
ALTER TABLE public."ShoreExcursion"
    ADD COLUMN description varchar(2000),
    ADD COLUMN estimated_duration_minutes integer,
    ADD COLUMN definition_status varchar(20) NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE public."ShoreExcursion"
    ALTER COLUMN meeting_point DROP NOT NULL;

ALTER TABLE public."ShoreExcursion"
    ADD CONSTRAINT shore_excursion_definition_status_check
        CHECK (definition_status IN ('DRAFT','ACTIVE','INACTIVE','ARCHIVED')),
    ADD CONSTRAINT shore_excursion_estimated_duration_check
        CHECK (estimated_duration_minutes IS NULL OR estimated_duration_minutes > 0),
    ADD CONSTRAINT shore_excursion_scheduled_meeting_point_check
        CHECK (cruise_stop_id IS NULL OR meeting_point IS NOT NULL);

UPDATE public."ShoreExcursion" e
SET estimated_duration_minutes=t.duration_minutes
FROM public."ShoreExcursionScheduleTemplate" t
WHERE t.shore_excursion_id=e.shore_excursion_id
  AND e.cruise_stop_id IS NULL
  AND e.estimated_duration_minutes IS NULL;

UPDATE public."ShoreExcursion"
SET meeting_point=NULL
WHERE cruise_stop_id IS NULL
  AND btrim(meeting_point)='Chưa xác nhận điểm tập trung';

UPDATE public."ShoreExcursion"
SET definition_status='DRAFT'
WHERE cruise_stop_id IS NULL AND destination_id IS NULL;

UPDATE public."ShoreExcursion"
SET definition_status='DRAFT'
WHERE cruise_stop_id IS NOT NULL;

CREATE INDEX ix_shore_excursion_definition_filters
    ON public."ShoreExcursion" (definition_status, destination_id, supplier_id, excursion_name)
    WHERE cruise_stop_id IS NULL;
