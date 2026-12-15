SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V14: H05 Booking & Payment Hardening — Composite FKs, Immutable Snapshots,
-- Atomic Idempotency Fingerprints, and Audit Evidence Protection
-- ============================================================================

-- 1. Superkeys for composite FKs (H05-06)
ALTER TABLE booking
    ADD COLUMN request_fingerprint varchar(64),
    ADD CONSTRAINT booking_cruise_pkg_ref UNIQUE (id, cruise_id, service_package_id);

ALTER TABLE cruise_cabin
    ADD CONSTRAINT cruise_cabin_type_ref UNIQUE (id, cruise_id, cabin_type_id);

ALTER TABLE cruise_offering
    ADD CONSTRAINT cruise_offering_commercial_ref UNIQUE (id, cruise_id, supplier_id, contract_id, rate_id);

ALTER TABLE payment_provider_event
    ADD COLUMN payload_fingerprint varchar(64);

-- 2. H05-06 Composite FKs & validity checks
ALTER TABLE passenger_entitlement
    ADD CONSTRAINT entitlement_booking_cruise_fk
        FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    ADD CONSTRAINT entitlement_valid_window_check
        CHECK (valid_to > valid_from);

ALTER TABLE booking_package_snapshot
    ADD CONSTRAINT booking_pkg_snap_booking_fk
        FOREIGN KEY (booking_id, cruise_id, service_package_id)
        REFERENCES booking(id, cruise_id, service_package_id);

ALTER TABLE booking_room
    ADD CONSTRAINT booking_room_cabin_type_fk
        FOREIGN KEY (cruise_cabin_id, cruise_id, cabin_type_id)
        REFERENCES cruise_cabin(id, cruise_id, cabin_type_id);

ALTER TABLE booking_offering_snapshot
    ADD CONSTRAINT booking_off_snap_commercial_fk
        FOREIGN KEY (cruise_offering_id, cruise_id, supplier_id, contract_id, rate_id)
        REFERENCES cruise_offering(id, cruise_id, supplier_id, contract_id, rate_id);

-- 3. Entitlement source_kind consistency trigger
CREATE FUNCTION guard_entitlement_source_and_immutability() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
DECLARE
    v_source_kind varchar(24);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Entitlement records cannot be deleted' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF ROW(NEW.booking_id, NEW.booking_passenger_id, NEW.cruise_id, NEW.cruise_offering_id,
               NEW.entitlement_source, NEW.valid_from, NEW.valid_to)
           IS DISTINCT FROM
           ROW(OLD.booking_id, OLD.booking_passenger_id, OLD.cruise_id, OLD.cruise_offering_id,
               OLD.entitlement_source, OLD.valid_from, OLD.valid_to) THEN
            RAISE EXCEPTION 'Entitlement identity and scope are immutable' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    SELECT source_kind INTO v_source_kind FROM cruise_offering WHERE id = NEW.cruise_offering_id AND cruise_id = NEW.cruise_id;
    IF NEW.entitlement_source = 'SERVICE_PACKAGE' AND v_source_kind <> 'COMMERCIAL' THEN
        RAISE EXCEPTION 'SERVICE_PACKAGE entitlement requires a COMMERCIAL offering' USING ERRCODE = '23514';
    END IF;
    IF NEW.entitlement_source = 'SHIP_INCLUDED' AND v_source_kind <> 'SHIP_INCLUDED' THEN
        RAISE EXCEPTION 'SHIP_INCLUDED entitlement requires a SHIP_INCLUDED offering' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER passenger_entitlement_integrity_guard
    BEFORE INSERT OR UPDATE OR DELETE ON passenger_entitlement
    FOR EACH ROW EXECUTE FUNCTION guard_entitlement_source_and_immutability();

-- 4. Immutable snapshot & append-only evidence guards (H05-06)
CREATE FUNCTION guard_be05_append_only() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    RAISE EXCEPTION 'Table % is immutable/append-only', TG_TABLE_NAME USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER booking_package_snapshot_immutable BEFORE UPDATE OR DELETE ON booking_package_snapshot
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER booking_offering_snapshot_immutable BEFORE UPDATE OR DELETE ON booking_offering_snapshot
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER verified_bank_tx_immutable BEFORE UPDATE OR DELETE ON verified_bank_transaction
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER payment_provider_event_immutable BEFORE UPDATE OR DELETE ON payment_provider_event
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();
CREATE TRIGGER booking_audit_log_immutable BEFORE UPDATE OR DELETE ON booking_audit_log
    FOR EACH ROW EXECUTE FUNCTION guard_be05_append_only();

CREATE FUNCTION guard_booking_room_snapshot_immutable() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'booking_room cannot be deleted' USING ERRCODE = '23514';
    END IF;
    IF ROW(NEW.booking_id, NEW.cruise_id, NEW.cruise_cabin_id, NEW.cabin_type_id,
           NEW.cabin_code_snapshot, NEW.cabin_type_name_snapshot,
           NEW.min_occupancy_snapshot, NEW.max_occupancy_snapshot, NEW.room_price_snapshot_vnd)
       IS DISTINCT FROM
       ROW(OLD.booking_id, OLD.cruise_id, OLD.cruise_cabin_id, OLD.cabin_type_id,
           OLD.cabin_code_snapshot, OLD.cabin_type_name_snapshot,
           OLD.min_occupancy_snapshot, OLD.max_occupancy_snapshot, OLD.room_price_snapshot_vnd) THEN
        RAISE EXCEPTION 'booking_room snapshot fields are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER booking_room_snapshot_guard BEFORE UPDATE OR DELETE ON booking_room
    FOR EACH ROW EXECUTE FUNCTION guard_booking_room_snapshot_immutable();
