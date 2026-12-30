-- V50: BE-02 Direct Commercial Rate Activation & Safe In-Place/Successor Edit Guards (UI-07)
-- Additive & transactional; preserves all existing LEGACY_APPROVAL rows, ownership (casms_be01a_ddl),
-- ACL parity, and historical snapshot immutability.

ALTER TABLE casms_core.contract_offering
    ADD COLUMN IF NOT EXISTS activation_mode character varying(24) NOT NULL DEFAULT 'LEGACY_APPROVAL',
    ADD COLUMN IF NOT EXISTS direct_activated_by uuid REFERENCES casms_core.app_user(id),
    ADD COLUMN IF NOT EXISTS direct_activated_at timestamp with time zone,
    ADD COLUMN IF NOT EXISTS predecessor_rate_id uuid REFERENCES casms_core.contract_offering(id);

ALTER TABLE casms_core.contract_offering
    DROP CONSTRAINT IF EXISTS contract_offering_activation_mode_check;

ALTER TABLE casms_core.contract_offering
    ADD CONSTRAINT contract_offering_activation_mode_check
    CHECK (activation_mode::text = ANY (ARRAY['LEGACY_APPROVAL'::character varying, 'DIRECT'::character varying]::text[]));

ALTER TABLE casms_core.contract_offering
    DROP CONSTRAINT IF EXISTS contract_offering_check2;

ALTER TABLE casms_core.contract_offering
    DROP CONSTRAINT IF EXISTS contract_offering_activation_provenance_check;

ALTER TABLE casms_core.contract_offering
    ADD CONSTRAINT contract_offering_activation_provenance_check
    CHECK (
        ((direct_activated_by IS NULL) = (direct_activated_at IS NULL))
        AND (
            (activation_mode = 'LEGACY_APPROVAL'
                AND direct_activated_by IS NULL
                AND ((status::text <> ALL (ARRAY['APPROVED'::character varying, 'RETIRED'::character varying]::text[]))
                     OR (approved_at IS NOT NULL AND approved_by <> proposed_by)))
            OR
            (activation_mode = 'DIRECT'
                AND approved_by IS NULL
                AND approved_at IS NULL
                AND status::text = ANY (ARRAY['APPROVED'::character varying, 'RETIRED'::character varying]::text[])
                AND direct_activated_by IS NOT NULL
                AND direct_activated_at IS NOT NULL
                AND direct_activated_by = proposed_by)
        )
    );

CREATE INDEX IF NOT EXISTS contract_offering_active_approved_dates
    ON casms_core.contract_offering (offering_id, effective_from, effective_to)
    WHERE status = 'APPROVED';

CREATE OR REPLACE FUNCTION casms_core.guard_rate() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    today date := casms_core.catalog_business_date();
BEGIN
    IF NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c
        WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id
            AND NEW.effective_from >= c.valid_from AND NEW.effective_to <= c.valid_to) THEN
        RAISE EXCEPTION 'Rate is outside contract dates' USING ERRCODE = '23514';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.activation_mode = 'DIRECT' THEN
            IF NEW.status <> 'APPROVED'
               OR NEW.approved_by IS NOT NULL
               OR NEW.approved_at IS NOT NULL
               OR NEW.direct_activated_by IS DISTINCT FROM NEW.proposed_by
               OR NEW.direct_activated_at IS NULL
               OR NEW.updated_by IS DISTINCT FROM NEW.proposed_by
               OR NOT casms_core.active_supplier_actor(NEW.proposed_by, NEW.supplier_id) THEN
                RAISE EXCEPTION 'Direct rate must be activated by an active actor of this supplier' USING ERRCODE = '23514';
            END IF;
            IF NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c, casms_core.offering o, casms_core.supplier s
                WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id
                  AND o.id = NEW.offering_id AND o.supplier_id = NEW.supplier_id
                  AND s.id = NEW.supplier_id
                  AND c.status = 'ACTIVE' AND c.valid_to >= today
                  AND NEW.effective_to >= today
                  AND o.status = 'ACTIVE' AND s.status = 'ACTIVE') THEN
                RAISE EXCEPTION 'Direct rate requires active supplier, active contract, active offering and unexpired dates' USING ERRCODE = '23514';
            END IF;
            IF EXISTS (SELECT 1 FROM casms_core.contract_offering r
                WHERE r.offering_id = NEW.offering_id AND r.id <> NEW.id AND r.status = 'APPROVED'
                  AND daterange(r.effective_from, r.effective_to, '[]') && daterange(NEW.effective_from, NEW.effective_to, '[]')) THEN
                RAISE EXCEPTION 'Rate is ineligible or overlaps an approved rate' USING ERRCODE = '23514';
            END IF;
            RETURN NEW;
        END IF;

        IF NEW.status <> 'PROPOSED' OR NEW.approved_by IS NOT NULL OR NEW.direct_activated_by IS NOT NULL
            OR NOT casms_core.active_supplier_actor(NEW.proposed_by, NEW.supplier_id) THEN
            RAISE EXCEPTION 'Rate must be proposed by this supplier' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.activation_mode IS DISTINCT FROM OLD.activation_mode THEN
        RAISE EXCEPTION 'Rate activation_mode is immutable' USING ERRCODE = '23514';
    END IF;

    -- Direct rate in-place edit: allowed ONLY while unreferenced by cruise_offering or booking_offering_snapshot
    IF OLD.activation_mode = 'DIRECT' AND OLD.status = 'APPROVED' AND NEW.status = 'APPROVED' THEN
        IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.proposed_by, NEW.proposed_at,
               NEW.direct_activated_by, NEW.direct_activated_at, NEW.approved_by, NEW.approved_at, NEW.predecessor_rate_id)
            IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.proposed_by, OLD.proposed_at,
               OLD.direct_activated_by, OLD.direct_activated_at, OLD.approved_by, OLD.approved_at, OLD.predecessor_rate_id) THEN
            RAISE EXCEPTION 'Rate identity and provenance fields are immutable' USING ERRCODE = '23514';
        END IF;
        IF NOT casms_core.active_supplier_actor(NEW.updated_by, OLD.supplier_id) THEN
            RAISE EXCEPTION 'Direct rate edit requires an active actor of this supplier' USING ERRCODE = '23514';
        END IF;
        IF EXISTS (SELECT 1 FROM casms_core.cruise_offering co WHERE co.rate_id = OLD.id)
           OR EXISTS (SELECT 1 FROM casms_core.booking_offering_snapshot bos WHERE bos.rate_id = OLD.id) THEN
            RAISE EXCEPTION 'Referenced rate content is immutable; create a successor rate' USING ERRCODE = '23514';
        END IF;
        IF NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c, casms_core.offering o, casms_core.supplier s
            WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id
              AND o.id = NEW.offering_id AND o.supplier_id = NEW.supplier_id
              AND s.id = NEW.supplier_id
              AND c.status = 'ACTIVE' AND c.valid_to >= today
              AND NEW.effective_to >= today
              AND o.status = 'ACTIVE' AND s.status = 'ACTIVE')
           OR EXISTS (SELECT 1 FROM casms_core.contract_offering r
            WHERE r.offering_id = NEW.offering_id AND r.id <> NEW.id AND r.status = 'APPROVED'
              AND daterange(r.effective_from, r.effective_to, '[]') && daterange(NEW.effective_from, NEW.effective_to, '[]')) THEN
            RAISE EXCEPTION 'Rate is ineligible or overlaps an approved rate' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    -- All other updates (retire or legacy transitions): content is strictly immutable
    IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.price_vnd,
           NEW.commission_rate, NEW.effective_from, NEW.effective_to, NEW.proposed_by, NEW.proposed_at,
           NEW.direct_activated_by, NEW.direct_activated_at, NEW.predecessor_rate_id)
        IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
           OLD.commission_rate, OLD.effective_from, OLD.effective_to, OLD.proposed_by, OLD.proposed_at,
           OLD.direct_activated_by, OLD.direct_activated_at, OLD.predecessor_rate_id) THEN
        RAISE EXCEPTION 'Rate content is immutable; propose a successor' USING ERRCODE = '23514';
    END IF;

    IF OLD.activation_mode = 'DIRECT' AND OLD.status = 'APPROVED' AND NEW.status = 'RETIRED' THEN
        IF NOT (casms_core.active_supplier_actor(NEW.updated_by, OLD.supplier_id)
                OR casms_core.actor_has_role(NEW.updated_by, 'FINANCE_OFFICER')) THEN
            RAISE EXCEPTION 'Invalid rate transition' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    IF NOT ((OLD.status = 'PROPOSED' AND NEW.status IN ('APPROVED','REJECTED'))
        OR (OLD.status = 'APPROVED' AND NEW.status = 'RETIRED'))
        OR NOT casms_core.actor_has_role(NEW.updated_by, 'FINANCE_OFFICER') THEN
        RAISE EXCEPTION 'Invalid rate transition' USING ERRCODE = '23514';
    END IF;

    IF NEW.status = 'APPROVED' THEN
        IF NEW.approved_by IS DISTINCT FROM NEW.updated_by OR NEW.approved_by = NEW.proposed_by
          OR NOT EXISTS (SELECT 1 FROM casms_core.supplier_contract c, casms_core.offering o, casms_core.supplier s
             WHERE c.id = NEW.contract_id AND o.id = NEW.offering_id AND s.id = NEW.supplier_id
             AND c.status = 'ACTIVE' AND c.valid_to >= today
             AND NEW.effective_to >= today
             AND o.status = 'ACTIVE' AND s.status = 'ACTIVE')
          OR EXISTS (SELECT 1 FROM casms_core.contract_offering r
             WHERE r.offering_id = NEW.offering_id AND r.id <> NEW.id AND r.status = 'APPROVED'
                AND daterange(r.effective_from, r.effective_to, '[]') && daterange(NEW.effective_from, NEW.effective_to, '[]')) THEN
            RAISE EXCEPTION 'Rate is ineligible or overlaps an approved rate' USING ERRCODE = '23514';
        END IF;
    ELSIF ROW(NEW.approved_by, NEW.approved_at) IS DISTINCT FROM ROW(OLD.approved_by, OLD.approved_at) THEN
        RAISE EXCEPTION 'Rate approval audit cannot change' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION casms_core.guard_rate_calendar() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE today date := casms_core.catalog_business_date();
BEGIN
    IF (TG_OP = 'INSERT' OR NEW.status = 'APPROVED') AND (
        NEW.effective_to < today OR NOT EXISTS (
            SELECT 1 FROM casms_core.supplier_contract c
            WHERE c.id = NEW.contract_id AND c.supplier_id = NEW.supplier_id AND c.valid_to >= today
                AND (c.status = 'ACTIVE'
                     OR (TG_OP = 'INSERT' AND NEW.activation_mode = 'LEGACY_APPROVAL' AND c.status = 'DRAFT')))) THEN
        RAISE EXCEPTION 'Expired or unavailable contract cannot accept a commercial rate' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
