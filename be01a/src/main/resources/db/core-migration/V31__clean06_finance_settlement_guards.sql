-- ============================================================================
-- CLEAN-06: Financial SQL Integrity Guards (V31)
-- Preserves V1-V30 byte-for-byte. Zero changes to released migrations.
-- ============================================================================

SET search_path TO casms_core, public;

-- 1. C06-F07: Freeze adjustment_amount_vnd and approved_amount_vnd once settlement is FINALIZED or PAID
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
                   NEW.adjustment_amount_vnd, NEW.approved_amount_vnd,
                   NEW.finalized_by, NEW.finalized_at)
               IS DISTINCT FROM
               ROW(OLD.settlement_code, OLD.cruise_id, OLD.supplier_id, OLD.settlement_type,
                   OLD.gross_amount_vnd, OLD.commission_amount_vnd, OLD.payable_amount_vnd,
                   OLD.adjustment_amount_vnd, OLD.approved_amount_vnd,
                   OLD.finalized_by, OLD.finalized_at) THEN
                RAISE EXCEPTION 'Finalized supplier settlement monetary snapshot and approved amount are immutable'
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

-- 2. C06-F06 & CLEAN06-12: Enforce settlement payment bounds & FINALIZED parent state at DB level
CREATE OR REPLACE FUNCTION casms_core.guard_settlement_payment_bounds() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_status varchar(24);
    v_approved bigint;
    v_paid bigint;
BEGIN
    SELECT status, approved_amount_vnd
      INTO v_status, v_approved
      FROM casms_core.supplier_settlement
     WHERE id = NEW.settlement_id
       FOR UPDATE;
    IF NOT FOUND OR v_status <> 'FINALIZED' THEN
        RAISE EXCEPTION 'Payments can only be recorded against a FINALIZED supplier settlement'
            USING ERRCODE = '23514';
    END IF;
    SELECT coalesce(sum(amount_vnd), 0)
      INTO v_paid
      FROM casms_core.supplier_settlement_payment
     WHERE settlement_id = NEW.settlement_id;
    IF v_paid + NEW.amount_vnd > v_approved THEN
        RAISE EXCEPTION 'Cumulative settlement payments (%) exceed approved obligation (%)',
            v_paid + NEW.amount_vnd, v_approved
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER supplier_settlement_payment_bounds_guard
    BEFORE INSERT ON casms_core.supplier_settlement_payment
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_settlement_payment_bounds();

-- 3. C06-F11: Prevent direct overwrite of already VERIFIED cruise_cost rows
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_cost_verification() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.verification_status = 'VERIFIED' THEN
            RAISE EXCEPTION 'Verified actual cruise cost is immutable'
                USING ERRCODE = '23514';
        END IF;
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

-- 4. Append-only guard on cruise_cost_history
CREATE OR REPLACE FUNCTION casms_core.guard_cruise_cost_history_append_only() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    RAISE EXCEPTION 'Cruise cost verification history is append-only and immutable'
        USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER cruise_cost_history_immutable
    BEFORE UPDATE OR DELETE ON casms_core.cruise_cost_history
    FOR EACH ROW EXECUTE FUNCTION casms_core.guard_cruise_cost_history_append_only();
