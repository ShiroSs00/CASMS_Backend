-- V52: BE-SETTLE-01 Finance-Selected Settlement Due Date (PO APPROVED 31/12/2026)
-- Additive & transactional; preserves all 913 legacy HF03 settlements with due_date = NULL
-- (zero synthetic backfill), enforces due_date on all new positive finalizations, keeps
-- zero-obligation due_date = NULL, and makes due_date immutable once finalized.

ALTER TABLE casms_core.supplier_settlement
    ADD COLUMN IF NOT EXISTS due_date date;

CREATE OR REPLACE FUNCTION casms_core.guard_supplier_settlement_immutability() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Supplier settlement records cannot be hard-deleted' USING ERRCODE = '23514';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status IN ('DRAFT', 'READY_FOR_REVIEW') AND NEW.due_date IS NOT NULL THEN
            RAISE EXCEPTION 'Draft or ready-for-review settlement cannot have a due_date' USING ERRCODE = '23514';
        END IF;
        IF NEW.status IN ('FINALIZED', 'PAID') THEN
            IF NEW.finalized_at IS NULL OR NEW.finalized_by IS NULL THEN
                RAISE EXCEPTION 'Finalized or paid settlement requires finalized_at and finalized_by' USING ERRCODE = '23514';
            END IF;
            IF NEW.approved_amount_vnd = 0 AND NEW.due_date IS NOT NULL THEN
                RAISE EXCEPTION 'Zero-obligation settlement must not have a due_date' USING ERRCODE = '23514';
            END IF;
            IF NEW.approved_amount_vnd > 0 THEN
                IF NEW.status = 'PAID' THEN
                    RAISE EXCEPTION 'Positive settlement cannot be inserted directly as PAID without payment ledger' USING ERRCODE = '23514';
                END IF;
                IF NEW.due_date IS NULL THEN
                    RAISE EXCEPTION 'Positive finalized settlement requires a due_date' USING ERRCODE = '23514';
                END IF;
                IF NEW.due_date < (NEW.finalized_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date THEN
                    RAISE EXCEPTION 'Settlement due_date cannot be before finalized_at VN date' USING ERRCODE = '23514';
                END IF;
            END IF;
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.status IN ('FINALIZED', 'PAID') THEN
            IF ROW(NEW.settlement_code, NEW.cruise_id, NEW.supplier_id, NEW.settlement_type,
                   NEW.gross_amount_vnd, NEW.commission_amount_vnd, NEW.payable_amount_vnd,
                   NEW.adjustment_amount_vnd, NEW.approved_amount_vnd,
                   NEW.finalized_by, NEW.finalized_at, NEW.due_date)
               IS DISTINCT FROM
               ROW(OLD.settlement_code, OLD.cruise_id, OLD.supplier_id, OLD.settlement_type,
                   OLD.gross_amount_vnd, OLD.commission_amount_vnd, OLD.payable_amount_vnd,
                   OLD.adjustment_amount_vnd, OLD.approved_amount_vnd,
                   OLD.finalized_by, OLD.finalized_at, OLD.due_date) THEN
                RAISE EXCEPTION 'Finalized supplier settlement monetary snapshot, approved amount, and due_date are immutable'
                    USING ERRCODE = '23514';
            END IF;
            IF OLD.status = 'PAID' AND NEW.status <> 'PAID' THEN
                RAISE EXCEPTION 'Paid supplier settlement cannot revert status' USING ERRCODE = '23514';
            END IF;
            IF OLD.status = 'FINALIZED' AND NEW.status NOT IN ('FINALIZED', 'PAID') THEN
                RAISE EXCEPTION 'Finalized supplier settlement can only transition to PAID' USING ERRCODE = '23514';
            END IF;
            IF OLD.status = 'FINALIZED' AND NEW.status = 'PAID' AND OLD.approved_amount_vnd > 0 THEN
                IF COALESCE((SELECT sum(amount_vnd) FROM casms_core.supplier_settlement_payment WHERE settlement_id = OLD.id), 0)
                   <> OLD.approved_amount_vnd THEN
                    RAISE EXCEPTION 'Positive settlement can only transition to PAID when payment ledger equals approved_amount_vnd'
                        USING ERRCODE = '23514';
                END IF;
            END IF;
        ELSE
            -- Pre-finalization states: DRAFT / READY_FOR_REVIEW
            IF NEW.status IN ('DRAFT', 'READY_FOR_REVIEW') AND NEW.due_date IS NOT NULL THEN
                RAISE EXCEPTION 'Draft or ready-for-review settlement cannot have a due_date' USING ERRCODE = '23514';
            END IF;
            IF NEW.status IN ('FINALIZED', 'PAID') THEN
                IF NEW.finalized_at IS NULL OR NEW.finalized_by IS NULL THEN
                    RAISE EXCEPTION 'Finalized or paid settlement requires finalized_at and finalized_by' USING ERRCODE = '23514';
                END IF;
                IF NEW.approved_amount_vnd = 0 AND NEW.due_date IS NOT NULL THEN
                    RAISE EXCEPTION 'Zero-obligation settlement must not have a due_date' USING ERRCODE = '23514';
                END IF;
                IF NEW.approved_amount_vnd > 0 THEN
                    IF NEW.status = 'PAID' THEN
                        RAISE EXCEPTION 'Positive settlement cannot skip FINALIZED directly to PAID without payment ledger'
                            USING ERRCODE = '23514';
                    END IF;
                    IF NEW.due_date IS NULL THEN
                        RAISE EXCEPTION 'Positive finalized settlement requires a due_date' USING ERRCODE = '23514';
                    END IF;
                    IF NEW.due_date < (NEW.finalized_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date THEN
                        RAISE EXCEPTION 'Settlement due_date cannot be before finalized_at VN date' USING ERRCODE = '23514';
                    END IF;
                END IF;
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS supplier_settlement_immutability_guard ON casms_core.supplier_settlement;

CREATE TRIGGER supplier_settlement_immutability_guard
    BEFORE INSERT OR UPDATE OR DELETE ON casms_core.supplier_settlement
    FOR EACH ROW
    EXECUTE FUNCTION casms_core.guard_supplier_settlement_immutability();
