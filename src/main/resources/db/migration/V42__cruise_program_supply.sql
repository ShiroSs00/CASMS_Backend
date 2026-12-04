CREATE UNIQUE INDEX cruise_supply_activity_active_v3_uq
    ON public."CruiseSupplyAssignment"(activity_id)
    WHERE activity_id IS NOT NULL AND unit_snapshot IS NOT NULL AND status<>'CANCELLED';

CREATE UNIQUE INDEX cruise_supply_excursion_active_v3_uq
    ON public."CruiseSupplyAssignment"(excursion_id)
    WHERE excursion_id IS NOT NULL AND unit_snapshot IS NOT NULL AND status<>'CANCELLED';
