SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V21: BE07 — Actual Cost Verification Workflow, Append-Only Cost History,
-- Supplier Settlement (Commercial & Crew Rental), Payment Evidence & Guards
-- (Additive over V1-V20; zero modification to released migrations)
-- ============================================================================

-- 1. Extend cruise_cost with actual cost verification workflow (BE07-05)
ALTER TABLE casms_core.cruise_cost
    ADD COLUMN verification_status varchar(24) NOT NULL DEFAULT 'MISSING'
        CHECK (verification_status IN ('MISSING', 'SUBMITTED', 'VERIFIED', 'RETURNED')),
    ADD COLUMN evidence_ref varchar(500),
    ADD COLUMN submitted_by uuid REFERENCES casms_core.app_user(id),
    ADD COLUMN submitted_at timestamptz,
    ADD COLUMN verified_by uuid REFERENCES casms_core.app_user(id),
    ADD COLUMN verified_at timestamptz,
    ADD COLUMN return_reason varchar(500),
    ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);

CREATE TABLE casms_core.cruise_cost_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cruise_cost_id uuid NOT NULL REFERENCES casms_core.cruise_cost(id),
    cruise_id uuid NOT NULL REFERENCES casms_core.cruise(id),
    action varchar(32) NOT NULL CHECK (action IN ('ACTUAL_SUBMITTED', 'VERIFIED', 'RETURNED', 'ADJUSTED')),
    previous_actual_vnd bigint,
    new_actual_vnd bigint,
    previous_status varchar(24),
    new_status varchar(24) NOT NULL,
    evidence_ref varchar(500),
    note varchar(500),
    actor_user_id uuid NOT NULL REFERENCES casms_core.app_user(id),
    occurred_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_cruise_cost_history_cost ON casms_core.cruise_cost_history(cruise_cost_id, occurred_at);

CREATE OR REPLACE FUNCTION casms_core.guard_cruise_cost_verification() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.verification_status = 'VERIFIED' AND OLD.verification_status IS DISTINCT FROM 'VERIFIED' THEN
            IF NEW.verified_by IS NULL OR NOT casms_core.actor_has_role(NEW.verified_by, 'FINANCE_OFFICER') THEN
                RAISE EXCEPTION 'Only active FINANCE_OFFICER can verify actual cruise costs'
                    USING ERRCODE = '23514';
            END IF;
            IF NEW.submitted_by IS NOT NULL AND NEW.verified_by = NEW.submitted_by THEN
                RAISE EXCEPTION 'Submitter cannot self-verify actual cruise cost'
                    USING ERRCODE = '23514';
            END IF;
            IF NEW.actual_vnd IS NULL THEN
                RAISE EXCEPTION 'Cannot verify cruise cost without actual_vnd'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
        IF NEW.verification_status = 'RETURNED' AND OLD.verification_status IS DISTINCT FROM 'RETURNED' THEN
            IF NEW.verified_by IS NULL OR NOT casms_core.actor_has_role(NEW.verified_by, 'FINANCE_OFFICER') THEN
                RAISE EXCEPTION 'Only active FINANCE_OFFICER can return actual cruise costs'
                    USING ERRCODE = '23514';
            END IF;
            IF NEW.return_reason IS NULL OR btrim(NEW.return_reason) = '' THEN
                RAISE EXCEPTION 'Returning actual cruise cost requires non-blank return_reason'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER cruise_cost_verification_guard
    BEFORE UPDATE ON casms_core.cruise_cost
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_cost_verification();

-- 2. Supplier Settlement Header (BE07-06)
CREATE TABLE casms_core.supplier_settlement (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_code varchar(64) NOT NULL UNIQUE CHECK (btrim(settlement_code) <> ''),
    cruise_id uuid NOT NULL REFERENCES casms_core.cruise(id),
    supplier_id uuid NOT NULL REFERENCES casms_core.supplier(id),
    settlement_type varchar(24) NOT NULL CHECK (settlement_type IN ('COMMERCIAL', 'CREW_RENTAL')),
    status varchar(24) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'READY_FOR_REVIEW', 'FINALIZED', 'PAID')),
    gross_amount_vnd bigint NOT NULL CHECK (gross_amount_vnd >= 0),
    commission_amount_vnd bigint NOT NULL CHECK (commission_amount_vnd >= 0),
    payable_amount_vnd bigint NOT NULL CHECK (payable_amount_vnd >= 0),
    adjustment_amount_vnd bigint NOT NULL DEFAULT 0,
    approved_amount_vnd bigint NOT NULL CHECK (approved_amount_vnd >= 0),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    finalized_by uuid REFERENCES casms_core.app_user(id),
    finalized_at timestamptz,
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (cruise_id, supplier_id, settlement_type),
    CHECK (settlement_type <> 'COMMERCIAL' OR gross_amount_vnd = commission_amount_vnd + payable_amount_vnd),
    CHECK (settlement_type <> 'CREW_RENTAL' OR commission_amount_vnd = 0),
    CHECK (approved_amount_vnd = payable_amount_vnd + adjustment_amount_vnd)
);
CREATE INDEX idx_supplier_settlement_supplier ON casms_core.supplier_settlement(supplier_id, status);
CREATE INDEX idx_supplier_settlement_cruise ON casms_core.supplier_settlement(cruise_id);

-- 3. Supplier Settlement Lines (Source Integrity: No Double Counting!)
CREATE TABLE casms_core.supplier_settlement_line (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES casms_core.supplier_settlement(id),
    source_type varchar(32) NOT NULL
        CHECK (source_type IN ('BOOKING_OFFERING_SNAPSHOT', 'CRUISE_TEAM_COST', 'ADJUSTMENT')),
    source_ref_id uuid,
    description varchar(300) NOT NULL CHECK (btrim(description) <> ''),
    gross_vnd bigint NOT NULL DEFAULT 0,
    commission_vnd bigint NOT NULL DEFAULT 0,
    payable_vnd bigint NOT NULL,
    adjustment_reason varchar(500),
    created_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (source_type <> 'ADJUSTMENT' OR (adjustment_reason IS NOT NULL AND btrim(adjustment_reason) <> ''))
);
CREATE UNIQUE INDEX uq_settlement_line_source
    ON casms_core.supplier_settlement_line(source_type, source_ref_id)
    WHERE source_ref_id IS NOT NULL;
CREATE INDEX idx_settlement_line_settlement ON casms_core.supplier_settlement_line(settlement_id);

-- 4. Supplier Settlement Payments (Append-Only Payment Evidence; Paid Derived!)
CREATE TABLE casms_core.supplier_settlement_payment (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_id uuid NOT NULL REFERENCES casms_core.supplier_settlement(id),
    client_payment_id uuid NOT NULL UNIQUE,
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    payment_date date NOT NULL,
    evidence_ref varchar(500) NOT NULL CHECK (btrim(evidence_ref) <> ''),
    note varchar(500),
    recorded_by uuid NOT NULL REFERENCES casms_core.app_user(id),
    recorded_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_settlement_payment_settlement ON casms_core.supplier_settlement_payment(settlement_id, payment_date);

-- 5. SQL Immutability Guards on Finalized Settlements & Payment Evidence
CREATE OR REPLACE FUNCTION casms_core.guard_supplier_settlement_immutability() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Supplier settlement records cannot be hard-deleted' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF OLD.status IN ('FINALIZED', 'PAID') THEN
            IF ROW(NEW.settlement_code, NEW.cruise_id, NEW.supplier_id, NEW.settlement_type,
                   NEW.gross_amount_vnd, NEW.commission_amount_vnd, NEW.payable_amount_vnd,
                   NEW.finalized_by, NEW.finalized_at)
               IS DISTINCT FROM
               ROW(OLD.settlement_code, OLD.cruise_id, OLD.supplier_id, OLD.settlement_type,
                   OLD.gross_amount_vnd, OLD.commission_amount_vnd, OLD.payable_amount_vnd,
                   OLD.finalized_by, OLD.finalized_at) THEN
                RAISE EXCEPTION 'Finalized supplier settlement monetary snapshot is immutable'
                    USING ERRCODE = '23514';
            END IF;
            IF OLD.status = 'PAID' AND NEW.status <> 'PAID' THEN
                RAISE EXCEPTION 'PAID supplier settlement cannot revert status'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER supplier_settlement_immutability_guard
    BEFORE UPDATE OR DELETE ON casms_core.supplier_settlement
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_supplier_settlement_immutability();

CREATE OR REPLACE FUNCTION casms_core.guard_settlement_line_and_payment_append_only() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    RAISE EXCEPTION 'Settlement lines and payment evidence are append-only and immutable'
        USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER supplier_settlement_line_immutable
    BEFORE UPDATE OR DELETE ON casms_core.supplier_settlement_line
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_settlement_line_and_payment_append_only();

CREATE TRIGGER supplier_settlement_payment_immutable
    BEFORE UPDATE OR DELETE ON casms_core.supplier_settlement_payment
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_settlement_line_and_payment_append_only();

-- 6. Runtime privileges
GRANT SELECT, INSERT, UPDATE ON casms_core.cruise_cost_history, casms_core.supplier_settlement,
    casms_core.supplier_settlement_line, casms_core.supplier_settlement_payment TO casms_be01a_runtime;
