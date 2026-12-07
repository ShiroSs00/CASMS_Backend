-- Additive V56/V206 schema support for:
-- 1) Per-assignment area & POS terminal placement (enables 2 suppliers for the same Service on 2 areas/POS)
-- 2) Explicit contract flag for whether menu goods COGS are included in service offering price
-- 3) POS reversal kind (REFUND_ONLY vs PHYSICAL_RETURN) so refunding consumed goods never falsely restores stock

ALTER TABLE public."CruiseSupplyAssignment"
    ADD COLUMN IF NOT EXISTS area_id uuid REFERENCES public."ShipModelObject"(ship_model_object_id),
    ADD COLUMN IF NOT EXISTS terminal_id uuid REFERENCES public."PosTerminal"(terminal_id);

CREATE INDEX IF NOT EXISTS cruise_supply_assignment_placement_idx
    ON public."CruiseSupplyAssignment"(cruise_id, area_id, terminal_id)
    WHERE area_id IS NOT NULL OR terminal_id IS NOT NULL;

ALTER TABLE public."SupplierContractOffering"
    ADD COLUMN IF NOT EXISTS menu_goods_included_in_contract boolean NOT NULL DEFAULT false;

ALTER TABLE public."PosSale"
    ADD COLUMN IF NOT EXISTS reversal_kind varchar(20) CHECK (reversal_kind IN ('REFUND_ONLY', 'PHYSICAL_RETURN')),
    ADD COLUMN IF NOT EXISTS restock_on_reversal boolean NOT NULL DEFAULT false;
