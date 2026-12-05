ALTER TABLE public."ServiceSchedule"
    ADD COLUMN proposed_sale_amount numeric(19,4),
    ADD COLUMN proposed_sale_currency varchar(3),
    ADD COLUMN proposed_sale_reason varchar(1000),
    ADD CONSTRAINT service_schedule_proposed_sale_price_check CHECK (
        (proposed_sale_amount IS NULL AND proposed_sale_currency IS NULL AND proposed_sale_reason IS NULL)
        OR (proposed_sale_amount IS NOT NULL AND proposed_sale_amount >= 0
            AND proposed_sale_currency IS NOT NULL AND proposed_sale_currency ~ '^[A-Z]{3}$'
            AND proposed_sale_reason IS NOT NULL AND btrim(proposed_sale_reason) <> '')
    );
