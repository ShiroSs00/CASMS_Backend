ALTER TABLE public."CruiseSupplyAssignment"
    ADD COLUMN service_schedule_id uuid REFERENCES public."ServiceSchedule"(service_schedule_id) ON DELETE SET NULL,
    ADD COLUMN engagement_type_snapshot varchar(20) CHECK (engagement_type_snapshot IN ('LONG_TERM','SHORT_TERM')),
    ADD COLUMN station_id uuid REFERENCES public."SupplierServiceStation"(station_id),
    ADD COLUMN unit_snapshot varchar(30),
    ADD COLUMN cost_component_snapshot varchar(20) CHECK (cost_component_snapshot IN ('ALL_IN','DIRECT_NON_LABOR'));

CREATE UNIQUE INDEX cruise_supply_schedule_active_v3_uq
    ON public."CruiseSupplyAssignment"(service_schedule_id)
    WHERE service_schedule_id IS NOT NULL AND status<>'CANCELLED';
