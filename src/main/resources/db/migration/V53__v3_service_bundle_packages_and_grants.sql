-- V3: Independent service+activity bundle packages, vouchers, snapshots, and shared benefit grants.
ALTER TABLE public."TourPackage"
    ADD COLUMN IF NOT EXISTS commercial_model varchar(30) NOT NULL DEFAULT 'LEGACY',
    ADD COLUMN IF NOT EXISTS max_sale_quantity integer,
    ADD COLUMN IF NOT EXISTS commercial_revision bigint NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS voucher_type varchar(20) NOT NULL DEFAULT 'NONE',
    ADD COLUMN IF NOT EXISTS voucher_value numeric(19,4) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS voucher_code varchar(64),
    ADD COLUMN IF NOT EXISTS voucher_max_discount numeric(19,4),
    ADD COLUMN IF NOT EXISTS voucher_valid_from timestamptz,
    ADD COLUMN IF NOT EXISTS voucher_valid_to timestamptz;

ALTER TABLE public."TourPackage"
    ALTER COLUMN cabin_selection_policy DROP NOT NULL;

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'tour_package_commercial_model_check') THEN
        ALTER TABLE public."TourPackage"
            ADD CONSTRAINT tour_package_commercial_model_check CHECK (commercial_model IN ('LEGACY','SERVICE_BUNDLE'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'tour_package_voucher_check') THEN
        ALTER TABLE public."TourPackage"
            ADD CONSTRAINT tour_package_voucher_check CHECK (
                voucher_type IN ('NONE','PERCENT','FIXED')
                AND voucher_value >= 0
                AND (voucher_type <> 'PERCENT' OR (voucher_value > 0 AND voucher_value <= 100))
                AND (voucher_max_discount IS NULL OR voucher_max_discount >= 0)
                AND (max_sale_quantity IS NULL OR max_sale_quantity > 0)
            );
    END IF;
END $$;

ALTER TABLE public."TourPackageService"
    ADD COLUMN IF NOT EXISTS source_schedule_id uuid REFERENCES public."ServiceSchedule"(service_schedule_id);

ALTER TABLE public."BookingPassengerPackage"
    ADD COLUMN IF NOT EXISTS commercial_revision bigint,
    ADD COLUMN IF NOT EXISTS gross_price numeric(19,4),
    ADD COLUMN IF NOT EXISTS discount_amount numeric(19,4),
    ADD COLUMN IF NOT EXISTS voucher_code varchar(64),
    ADD COLUMN IF NOT EXISTS snapshot_payload jsonb;

CREATE TABLE IF NOT EXISTS public."BookingServicePackageSnapshot" (
    booking_passenger_id uuid PRIMARY KEY REFERENCES public."BookingPassenger"(booking_passenger_id),
    booking_id uuid NOT NULL REFERENCES public."Booking"(booking_id),
    tour_package_id uuid NOT NULL REFERENCES public."TourPackage"(tour_package_id),
    commercial_revision bigint NOT NULL CHECK (commercial_revision > 0),
    package_code varchar(100) NOT NULL,
    package_name varchar(255) NOT NULL,
    currency varchar(3) NOT NULL,
    gross_amount numeric(19,4) NOT NULL CHECK (gross_amount >= 0),
    discount_amount numeric(19,4) NOT NULL CHECK (discount_amount >= 0),
    net_amount numeric(19,4) NOT NULL CHECK (net_amount >= 0),
    voucher_snapshot jsonb,
    component_snapshot jsonb NOT NULL,
    purchased_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public."BookingFareBenefitSnapshot"
    ADD COLUMN IF NOT EXISTS legacy_fare_passenger_id uuid REFERENCES public."BookingFareSnapshot"(booking_passenger_id),
    ADD COLUMN IF NOT EXISTS service_package_passenger_id uuid REFERENCES public."BookingServicePackageSnapshot"(booking_passenger_id),
    ADD COLUMN IF NOT EXISTS component_key varchar(160);

UPDATE public."BookingFareBenefitSnapshot"
SET legacy_fare_passenger_id = booking_passenger_id
WHERE legacy_fare_passenger_id IS NULL AND service_package_passenger_id IS NULL;

ALTER TABLE public."BookingFareBenefitSnapshot"
    ALTER COLUMN source_benefit_id DROP NOT NULL;

DO $$
DECLARE
    fk_name text;
BEGIN
    SELECT c.conname INTO fk_name
    FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_class ft ON ft.oid = c.confrelid
    WHERE t.relname = 'BookingFareBenefitSnapshot'
      AND c.contype = 'f'
      AND ft.relname = 'BookingFareSnapshot'
      AND pg_get_constraintdef(c.oid) LIKE '%(booking_passenger_id)%';
    IF fk_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE public."BookingFareBenefitSnapshot" DROP CONSTRAINT %I', fk_name);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'booking_benefit_snapshot_passenger_fk') THEN
        ALTER TABLE public."BookingFareBenefitSnapshot"
            ADD CONSTRAINT booking_benefit_snapshot_passenger_fk
            FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'booking_benefit_snapshot_parent_xor_check') THEN
        ALTER TABLE public."BookingFareBenefitSnapshot"
            ADD CONSTRAINT booking_benefit_snapshot_parent_xor_check CHECK (
                (legacy_fare_passenger_id IS NOT NULL AND service_package_passenger_id IS NULL
                    AND legacy_fare_passenger_id = booking_passenger_id AND source_benefit_id IS NOT NULL)
                OR
                (service_package_passenger_id IS NOT NULL AND legacy_fare_passenger_id IS NULL
                    AND service_package_passenger_id = booking_passenger_id AND component_key IS NOT NULL)
            );
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_benefit_snapshot_v3_component
    ON public."BookingFareBenefitSnapshot"(service_package_passenger_id, component_key)
    WHERE service_package_passenger_id IS NOT NULL;
