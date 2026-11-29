-- Preserve legacy nulls. New finalizations/materializations require an explicit plan.
ALTER TABLE "TripPlanStop"
    ADD COLUMN disembarkation_day_number integer,
    ADD COLUMN disembarkation_start_time time,
    ADD COLUMN disembarkation_minutes integer,
    ADD CONSTRAINT ck_template_disembarkation CHECK (
        (disembarkation_day_number IS NULL AND disembarkation_start_time IS NULL AND disembarkation_minutes IS NULL)
        OR (is_disembarkation AND disembarkation_day_number IS NOT NULL AND disembarkation_day_number > 0
            AND disembarkation_start_time IS NOT NULL AND disembarkation_minutes IS NOT NULL AND disembarkation_minutes > 0
            AND ((disembarkation_day_number - 1)::bigint * 86400 + extract(epoch FROM disembarkation_start_time))
                >= ((arrival_day_number - 1)::bigint * 86400 + extract(epoch FROM planned_arrival_time))
            AND ((disembarkation_day_number - 1)::bigint * 86400 + extract(epoch FROM disembarkation_start_time) + disembarkation_minutes::bigint * 60)
                <= ((departure_day_number - 1)::bigint * 86400 + extract(epoch FROM planned_departure_time))));
