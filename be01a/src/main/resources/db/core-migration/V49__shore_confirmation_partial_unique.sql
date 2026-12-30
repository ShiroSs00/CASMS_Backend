-- V49: BE-G4-10 (partial unique index on shore_trip_confirmation for CONFIRMED rows only)
--      BE-G4-11 (allow CANCELLED decision in cruise_review_event so cancel() persists reason)

ALTER TABLE casms_core.shore_trip_confirmation
    DROP CONSTRAINT IF EXISTS shore_trip_confirmation_cruise_id_cruise_port_id_offering_i_key;

CREATE UNIQUE INDEX IF NOT EXISTS uq_shore_trip_confirmation_active_slot
    ON casms_core.shore_trip_confirmation (cruise_id, cruise_port_id, offering_id, confirmed_starts_at, confirmed_ends_at)
    WHERE status = 'CONFIRMED';

ALTER TABLE casms_core.cruise_review_event
    DROP CONSTRAINT IF EXISTS cruise_review_event_decision_check;

ALTER TABLE casms_core.cruise_review_event
    ADD CONSTRAINT cruise_review_event_decision_check
    CHECK (decision::text = ANY (ARRAY['SUBMITTED'::character varying, 'APPROVED'::character varying, 'RETURNED'::character varying, 'CANCELLED'::character varying]::text[]));
