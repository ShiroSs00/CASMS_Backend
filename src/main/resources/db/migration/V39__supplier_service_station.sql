-- Fixed station per offering/ship; reuse the existing area and POS identities, not a new physical terminal inventory.
CREATE TABLE IF NOT EXISTS public."SupplierServiceStation" (
 station_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
 offering_id uuid NOT NULL REFERENCES public."SupplierContractOffering"(offering_id),
 ship_id uuid NOT NULL REFERENCES public."Ship"(ship_id),
 area_id uuid NOT NULL REFERENCES public."ShipModelObject"(ship_model_object_id),
 terminal_id uuid NOT NULL REFERENCES public."PosTerminal"(terminal_id),
 active boolean NOT NULL DEFAULT true, revision bigint NOT NULL DEFAULT 1 CHECK(revision>0),
 created_by uuid REFERENCES public."User"(user_id), created_at timestamptz NOT NULL DEFAULT now(),
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS supplier_station_active_v3_uq ON public."SupplierServiceStation"(offering_id,ship_id) WHERE active;
