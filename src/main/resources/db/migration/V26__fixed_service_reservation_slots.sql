-- Fixed reservation slots use existing ServiceSchedule rows.
-- Only generated rows are excluded from legacy staffing work windows.
ALTER TABLE public."ServiceSchedule"
    ADD COLUMN operational_window_id uuid
    REFERENCES public."CruiseServiceOperationalWindow"(operational_window_id);

CREATE UNIQUE INDEX uq_service_schedule_operational_window_start
    ON public."ServiceSchedule" (operational_window_id, starts_at)
    WHERE operational_window_id IS NOT NULL;

CREATE OR REPLACE VIEW public."CruiseStaffWorkWindow" AS
 SELECT "ServiceSchedule".cruise_id,
    'SERVICE'::text AS kind,
    "ServiceSchedule".service_id AS resource_id,
    "ServiceSchedule".service_schedule_id AS window_id,
    "ServiceSchedule".service_id AS definition_id,
    "Service".service_name AS name,
    "ServiceSchedule".starts_at,
    "ServiceSchedule".ends_at
   FROM (public."ServiceSchedule"
     JOIN public."Service" USING (service_id))
  WHERE "ServiceSchedule".operational_window_id IS NULL
    AND (("ServiceSchedule".status)::text <> 'CANCELLED'::text)
UNION ALL
 SELECT ow.cruise_id,
    'SERVICE'::text AS kind,
    ow.service_id AS resource_id,
    ow.operational_window_id AS window_id,
    ow.service_id AS definition_id,
    s.service_name AS name,
    ow.starts_at,
    ow.ends_at
   FROM (public."CruiseServiceOperationalWindow" ow
     JOIN public."Service" s USING (service_id))
  WHERE ((ow.status)::text = 'ACTIVE'::text)
UNION ALL
 SELECT "OnboardActivity".cruise_id,
    'ONBOARD'::text AS kind,
    "OnboardActivity".onboard_activity_id AS resource_id,
    "OnboardActivity".onboard_activity_id AS window_id,
    COALESCE("OnboardActivity".source_activity_id, "OnboardActivity".onboard_activity_id) AS definition_id,
    "OnboardActivity".activity_name AS name,
    "OnboardActivity".start_time AS starts_at,
    "OnboardActivity".end_time AS ends_at
   FROM public."OnboardActivity"
  WHERE ((NOT "OnboardActivity".catalog_entry) AND ("OnboardActivity".status <> 'CANCELLED'::public."OnboardActivity_status") AND ("OnboardActivity".start_time IS NOT NULL) AND ("OnboardActivity".end_time IS NOT NULL))
UNION ALL
 SELECT i.cruise_id,
    'SHORE'::text AS kind,
    e.shore_excursion_id AS resource_id,
    e.shore_excursion_id AS window_id,
    COALESCE(e.source_excursion_id, e.shore_excursion_id) AS definition_id,
    e.excursion_name AS name,
    e.start_time AS starts_at,
    e.planned_return_time AS ends_at
   FROM ((public."ShoreExcursion" e
     JOIN public."CruiseStop" s USING (cruise_stop_id))
     JOIN public."Itinerary" i USING (itinerary_id))
  WHERE ((e.status <> 'CANCELLED'::public."ShoreExcursion_status") AND (e.start_time IS NOT NULL) AND (e.planned_return_time IS NOT NULL));

CREATE OR REPLACE VIEW public."CruiseStaffDutyWindow" AS
 SELECT d.duty_id,
    cs.user_id,
    w.cruise_id,
    w.kind,
    w.resource_id,
    w.window_id,
    w.definition_id,
    w.name,
    w.starts_at,
    w.ends_at
   FROM ((((public."CruiseStaffDuty" d
     JOIN public."CruiseStaff" cs USING (cruise_staff_id))
     JOIN public."Cruise" c ON ((c.cruise_id = cs.cruise_id)))
     JOIN public."User" u ON ((u.user_id = cs.user_id)))
     JOIN public."CruiseStaffWorkWindow" w ON ((
         (w.cruise_id = cs.cruise_id)
         AND (
             ((w.kind = 'SERVICE'::text) AND (
                 (d.operational_window_id IS NOT NULL AND w.window_id = d.operational_window_id)
                 OR (d.operational_window_id IS NULL AND w.resource_id = d.service_id)
             ))
             OR ((w.kind = 'ONBOARD'::text) AND (w.resource_id = d.onboard_activity_id))
             OR ((w.kind = 'SHORE'::text) AND (w.resource_id = d.shore_excursion_id))
         )
     )))
  WHERE ((d.ended_at IS NULL) AND ((cs.status)::text = 'ACTIVE'::text) AND (u.status = 'ACTIVE'::public."User_status") AND (c.status <> ALL (ARRAY['COMPLETED'::public."Cruise_status", 'CANCELLED'::public."Cruise_status"])));
