-- V51: BE-RATE-01 Atomic Commercial Rate Supersession & History Immutability Guards
-- Additive & transactional; preserves all existing LEGACY_APPROVAL and DIRECT rates,
-- ownership (casms_be01a_ddl), ACL parity, and historical snapshot immutability.

ALTER TABLE casms_core.contract_offering
    ADD COLUMN IF NOT EXISTS original_effective_to date,
    ADD COLUMN IF NOT EXISTS superseded_at timestamp with time zone,
    ADD COLUMN IF NOT EXISTS superseded_by uuid REFERENCES casms_core.app_user(id);

ALTER TABLE casms_core.contract_offering
    DROP CONSTRAINT IF EXISTS contract_offering_supersession_audit_check;

ALTER TABLE casms_core.contract_offering
    ADD CONSTRAINT contract_offering_supersession_audit_check
    CHECK (
        ((superseded_at IS NULL) = (superseded_by IS NULL))
        AND (original_effective_to IS NULL OR original_effective_to > effective_to)
    );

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
        IF NEW.original_effective_to IS NOT NULL OR NEW.superseded_at IS NOT NULL OR NEW.superseded_by IS NOT NULL THEN
            RAISE EXCEPTION 'New rate cannot be inserted as superseded' USING ERRCODE = '23514';
        END IF;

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
            IF NEW.predecessor_rate_id IS NOT NULL THEN
                IF NEW.predecessor_rate_id = NEW.id THEN
                    RAISE EXCEPTION 'Rate cannot reference itself as predecessor' USING ERRCODE = '23514';
                END IF;
                IF NEW.effective_from <= today THEN
                    RAISE EXCEPTION 'Successor rate must start from tomorrow VN or later' USING ERRCODE = '23514';
                END IF;
                IF NOT EXISTS (SELECT 1 FROM casms_core.contract_offering p
                    WHERE p.id = NEW.predecessor_rate_id
                      AND p.contract_id = NEW.contract_id
                      AND p.supplier_id = NEW.supplier_id
                      AND p.offering_id = NEW.offering_id) THEN
                    RAISE EXCEPTION 'Invalid predecessor rate reference' USING ERRCODE = '23514';
                END IF;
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

    -- Once superseded, audit fields and historical content are strictly immutable
    IF OLD.superseded_at IS NOT NULL THEN
        IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.price_vnd,
               NEW.commission_rate, NEW.effective_from, NEW.effective_to, NEW.proposed_by, NEW.proposed_at,
               NEW.direct_activated_by, NEW.direct_activated_at, NEW.approved_by, NEW.approved_at,
               NEW.predecessor_rate_id, NEW.original_effective_to, NEW.superseded_at, NEW.superseded_by)
            IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
               OLD.commission_rate, OLD.effective_from, OLD.effective_to, OLD.proposed_by, OLD.proposed_at,
               OLD.direct_activated_by, OLD.direct_activated_at, OLD.approved_by, OLD.approved_at,
               OLD.predecessor_rate_id, OLD.original_effective_to, OLD.superseded_at, OLD.superseded_by) THEN
            RAISE EXCEPTION 'Superseded rate content and audit fields are immutable' USING ERRCODE = '23514';
        END IF;
    END IF;

    -- Narrow atomic tail supersession cutoff: APPROVED -> APPROVED, shortening effective_to ONLY
    -- Must be paired with a contiguous DIRECT successor committed in the same transaction
    -- (enforced at COMMIT by contract_offering_supersession_commit_guard).
    IF OLD.status = 'APPROVED' AND NEW.status = 'APPROVED'
       AND OLD.superseded_at IS NULL AND NEW.superseded_at IS NOT NULL THEN
        IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.price_vnd,
               NEW.commission_rate, NEW.effective_from, NEW.proposed_by, NEW.proposed_at,
               NEW.direct_activated_by, NEW.direct_activated_at, NEW.approved_by, NEW.approved_at,
               NEW.predecessor_rate_id)
            IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
               OLD.commission_rate, OLD.effective_from, OLD.proposed_by, OLD.proposed_at,
               OLD.direct_activated_by, OLD.direct_activated_at, OLD.approved_by, OLD.approved_at,
               OLD.predecessor_rate_id) THEN
            RAISE EXCEPTION 'Superseded rate identity, price, commission, and provenance are immutable' USING ERRCODE = '23514';
        END IF;
        IF NEW.superseded_by IS DISTINCT FROM NEW.updated_by
           OR NOT casms_core.active_supplier_actor(NEW.superseded_by, OLD.supplier_id) THEN
            RAISE EXCEPTION 'Rate supersession requires an active actor of this supplier' USING ERRCODE = '23514';
        END IF;
        IF NEW.effective_to >= OLD.effective_to
           OR NEW.effective_to < OLD.effective_from
           OR NEW.effective_to < today
           OR NEW.original_effective_to IS DISTINCT FROM OLD.effective_to THEN
            RAISE EXCEPTION 'Rate supersession cutoff must strictly shorten effective_to to today VN or later' USING ERRCODE = '23514';
        END IF;
        -- Protect all referenced cruises & booking snapshots against retroactive or mid-voyage truncation
        IF EXISTS (
            SELECT 1 FROM casms_core.cruise_offering co
            JOIN casms_core.cruise c ON c.id = co.cruise_id
            WHERE co.rate_id = OLD.id
              AND ((c.return_at - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date > NEW.effective_to
        ) OR EXISTS (
            SELECT 1 FROM casms_core.offering_window ow
            JOIN casms_core.cruise_offering co ON co.id = ow.cruise_offering_id
            WHERE co.rate_id = OLD.id
              AND ((ow.ends_at - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date > NEW.effective_to
        ) OR EXISTS (
            SELECT 1 FROM casms_core.booking_offering_snapshot bos
            JOIN casms_core.booking b ON b.id = bos.booking_id
            JOIN casms_core.cruise c ON c.id = b.cruise_id
            WHERE bos.rate_id = OLD.id
              AND ((c.return_at - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date > NEW.effective_to
        ) THEN
            RAISE EXCEPTION 'Rate supersession cutoff conflicts with referenced cruise or booking dates' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    -- Narrow atomic full replacement of an unreferenced future LEGACY_APPROVAL rate
    IF OLD.activation_mode = 'LEGACY_APPROVAL' AND OLD.status = 'APPROVED' AND NEW.status = 'RETIRED'
       AND OLD.superseded_at IS NULL AND NEW.superseded_at IS NOT NULL THEN
        IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.price_vnd,
               NEW.commission_rate, NEW.effective_from, NEW.effective_to, NEW.proposed_by, NEW.proposed_at,
               NEW.direct_activated_by, NEW.direct_activated_at, NEW.approved_by, NEW.approved_at,
               NEW.predecessor_rate_id)
            IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
               OLD.commission_rate, OLD.effective_from, OLD.effective_to, OLD.proposed_by, OLD.proposed_at,
               OLD.direct_activated_by, OLD.direct_activated_at, OLD.approved_by, OLD.approved_at,
               OLD.predecessor_rate_id) THEN
            RAISE EXCEPTION 'Rate content is immutable; propose a successor' USING ERRCODE = '23514';
        END IF;
        IF NEW.superseded_by IS DISTINCT FROM NEW.updated_by
           OR NOT casms_core.active_supplier_actor(NEW.superseded_by, OLD.supplier_id)
           OR OLD.effective_from <= today
           OR NEW.original_effective_to IS NOT NULL
           OR EXISTS (SELECT 1 FROM casms_core.cruise_offering co WHERE co.rate_id = OLD.id)
           OR EXISTS (SELECT 1 FROM casms_core.booking_offering_snapshot bos WHERE bos.rate_id = OLD.id) THEN
            RAISE EXCEPTION 'Future legacy rate full replacement requires an unreferenced future rate and active supplier actor' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;

    -- Direct rate in-place edit: allowed ONLY while unreferenced and NOT already superseded
    IF OLD.activation_mode = 'DIRECT' AND OLD.status = 'APPROVED' AND NEW.status = 'APPROVED'
       AND OLD.superseded_at IS NULL THEN
        IF ROW(NEW.id, NEW.contract_id, NEW.supplier_id, NEW.offering_id, NEW.proposed_by, NEW.proposed_at,
               NEW.direct_activated_by, NEW.direct_activated_at, NEW.approved_by, NEW.approved_at,
               NEW.predecessor_rate_id, NEW.original_effective_to, NEW.superseded_at, NEW.superseded_by)
            IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.proposed_by, OLD.proposed_at,
               OLD.direct_activated_by, OLD.direct_activated_at, OLD.approved_by, OLD.approved_at,
               OLD.predecessor_rate_id, OLD.original_effective_to, OLD.superseded_at, OLD.superseded_by) THEN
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
           NEW.direct_activated_by, NEW.direct_activated_at, NEW.predecessor_rate_id,
           NEW.original_effective_to, NEW.superseded_at, NEW.superseded_by)
        IS DISTINCT FROM ROW(OLD.id, OLD.contract_id, OLD.supplier_id, OLD.offering_id, OLD.price_vnd,
           OLD.commission_rate, OLD.effective_from, OLD.effective_to, OLD.proposed_by, OLD.proposed_at,
           OLD.direct_activated_by, OLD.direct_activated_at, OLD.predecessor_rate_id,
           OLD.original_effective_to, OLD.superseded_at, OLD.superseded_by) THEN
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

CREATE OR REPLACE FUNCTION casms_core.guard_rate_supersession_commit() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path TO 'pg_catalog', 'casms_core'
    AS $$
DECLARE
    pred_id uuid;
    pred_row RECORD;
    req_start date;
    req_end date;
    covered boolean;
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.superseded_at IS NOT NULL THEN
            RAISE EXCEPTION 'Superseded rate history cannot be deleted' USING ERRCODE = '23514';
        END IF;
        IF OLD.predecessor_rate_id IS NULL THEN
            RETURN NULL;
        END IF;
        pred_id := OLD.predecessor_rate_id;
    ELSE
        IF NEW.superseded_at IS NULL AND OLD.predecessor_rate_id IS NULL THEN
            RETURN NULL;
        END IF;
        pred_id := NULL;
    END IF;

    -- 1. If the updated row itself is superseded, verify its own contiguous same-contract successor chain
    IF TG_OP = 'UPDATE' AND NEW.superseded_at IS NOT NULL THEN
        IF NEW.status = 'APPROVED' THEN
            req_start := NEW.effective_to + 1;
            req_end := NEW.original_effective_to;
        ELSIF NEW.status = 'RETIRED' THEN
            req_start := NEW.effective_from;
            req_end := NEW.effective_to;
        ELSE
            RAISE EXCEPTION 'Superseded rate must remain APPROVED or RETIRED' USING ERRCODE = '23514';
        END IF;

        WITH RECURSIVE chain AS (
            SELECT s.id, s.effective_from, s.effective_to, s.superseded_at, 1 AS depth
            FROM casms_core.contract_offering s
            WHERE s.predecessor_rate_id = NEW.id
              AND s.contract_id = NEW.contract_id
              AND s.supplier_id = NEW.supplier_id
              AND s.offering_id = NEW.offering_id
              AND s.status = 'APPROVED'
              AND s.activation_mode = 'DIRECT'
              AND s.effective_from <= req_start
              AND s.effective_to >= req_start
            UNION ALL
            SELECT nxt.id, nxt.effective_from, nxt.effective_to, nxt.superseded_at, c.depth + 1
            FROM chain c
            JOIN casms_core.contract_offering nxt
              ON nxt.predecessor_rate_id = c.id
             AND nxt.contract_id = NEW.contract_id
             AND nxt.supplier_id = NEW.supplier_id
             AND nxt.offering_id = NEW.offering_id
             AND nxt.status = 'APPROVED'
             AND nxt.activation_mode = 'DIRECT'
             AND nxt.effective_from = c.effective_to + 1
            WHERE c.superseded_at IS NOT NULL
              AND c.depth < 32
        )
        SELECT EXISTS (SELECT 1 FROM chain WHERE effective_to >= req_end) INTO covered;

        IF NOT covered THEN
            RAISE EXCEPTION 'Atomic rate supersession requires a contiguous same-contract DIRECT successor chain covering through original_effective_to'
                USING ERRCODE = '23514';
        END IF;
    END IF;

    -- 2. If this row is a successor of a superseded predecessor (on UPDATE or DELETE), re-verify predecessor coverage
    IF TG_OP = 'UPDATE' AND OLD.predecessor_rate_id IS NOT NULL THEN
        pred_id := OLD.predecessor_rate_id;
    END IF;

    IF pred_id IS NOT NULL THEN
        SELECT id, contract_id, supplier_id, offering_id, status, effective_from, effective_to,
               original_effective_to, superseded_at
          INTO pred_row
          FROM casms_core.contract_offering
         WHERE id = pred_id;

        IF FOUND AND pred_row.superseded_at IS NOT NULL THEN
            IF pred_row.status = 'APPROVED' THEN
                req_start := pred_row.effective_to + 1;
                req_end := pred_row.original_effective_to;
            ELSIF pred_row.status = 'RETIRED' THEN
                req_start := pred_row.effective_from;
                req_end := pred_row.effective_to;
            ELSE
                RAISE EXCEPTION 'Superseded predecessor rate is in invalid status' USING ERRCODE = '23514';
            END IF;

            WITH RECURSIVE chain AS (
                SELECT s.id, s.effective_from, s.effective_to, s.superseded_at, 1 AS depth
                FROM casms_core.contract_offering s
                WHERE s.predecessor_rate_id = pred_row.id
                  AND s.contract_id = pred_row.contract_id
                  AND s.supplier_id = pred_row.supplier_id
                  AND s.offering_id = pred_row.offering_id
                  AND s.status = 'APPROVED'
                  AND s.activation_mode = 'DIRECT'
                  AND s.effective_from <= req_start
                  AND s.effective_to >= req_start
                UNION ALL
                SELECT nxt.id, nxt.effective_from, nxt.effective_to, nxt.superseded_at, c.depth + 1
                FROM chain c
                JOIN casms_core.contract_offering nxt
                  ON nxt.predecessor_rate_id = c.id
                 AND nxt.contract_id = pred_row.contract_id
                 AND nxt.supplier_id = pred_row.supplier_id
                 AND nxt.offering_id = pred_row.offering_id
                 AND nxt.status = 'APPROVED'
                 AND nxt.activation_mode = 'DIRECT'
                 AND nxt.effective_from = c.effective_to + 1
                WHERE c.superseded_at IS NOT NULL
                  AND c.depth < 32
            )
            SELECT EXISTS (SELECT 1 FROM chain WHERE effective_to >= req_end) INTO covered;

            IF NOT covered THEN
                RAISE EXCEPTION 'Successor rate cannot be modified, retired, or deleted in a way that breaks superseded predecessor coverage'
                    USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;

    RETURN NULL;
END;
$$;

DROP TRIGGER IF EXISTS contract_offering_supersession_commit_guard ON casms_core.contract_offering;

CREATE CONSTRAINT TRIGGER contract_offering_supersession_commit_guard
    AFTER UPDATE OR DELETE ON casms_core.contract_offering
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
    EXECUTE FUNCTION casms_core.guard_rate_supersession_commit();
