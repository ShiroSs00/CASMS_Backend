SET LOCAL search_path = casms_core, pg_catalog;

-- ============================================================================
-- V13: BE05 Booking, Room Allocation, Passenger, Payment (SePay) & Entitlement
-- ============================================================================

CREATE TABLE booking (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_code varchar(40) NOT NULL UNIQUE CHECK (booking_code ~ '^[A-Z0-9][A-Z0-9_-]{3,39}$'),
    cruise_id uuid NOT NULL REFERENCES cruise(id),
    booker_user_id uuid NOT NULL REFERENCES app_user(id),
    service_package_id uuid NOT NULL,
    booking_status varchar(24) NOT NULL DEFAULT 'PENDING_PAYMENT'
        CHECK (booking_status IN ('PENDING_PAYMENT','CONFIRMED','EXPIRED','CANCELLED')),
    payment_status varchar(24) NOT NULL DEFAULT 'UNPAID'
        CHECK (payment_status IN ('UNPAID','PAID','EXCEPTION','REFUND_REQUIRED')),
    passenger_count integer NOT NULL CHECK (passenger_count > 0),
    room_total_vnd bigint NOT NULL CHECK (room_total_vnd > 0),
    package_total_vnd bigint NOT NULL CHECK (package_total_vnd >= 0),
    total_amount_vnd bigint NOT NULL CHECK (total_amount_vnd = room_total_vnd + package_total_vnd),
    currency varchar(3) NOT NULL DEFAULT 'VND' CHECK (currency = 'VND'),
    hold_expires_at timestamptz NOT NULL,
    payment_reference varchar(64) NOT NULL UNIQUE,
    idempotency_key varchar(120),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    confirmed_at timestamptz,
    cancelled_at timestamptz,
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    UNIQUE (id, cruise_id),
    FOREIGN KEY (service_package_id, cruise_id) REFERENCES service_package(id, cruise_id)
);
CREATE UNIQUE INDEX booking_booker_idempotency_unique
    ON booking(booker_user_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX booking_by_cruise_status ON booking(cruise_id, booking_status);
CREATE INDEX booking_by_booker ON booking(booker_user_id, created_at DESC);
CREATE INDEX booking_pending_expiry ON booking(hold_expires_at) WHERE booking_status = 'PENDING_PAYMENT';

CREATE TRIGGER booking_revision BEFORE UPDATE ON booking
    FOR EACH ROW EXECUTE FUNCTION catalog_revision();

CREATE TABLE booking_room (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_cabin_id uuid NOT NULL,
    cabin_type_id uuid NOT NULL REFERENCES cabin_type(id),
    cabin_code_snapshot varchar(60) NOT NULL,
    cabin_type_name_snapshot varchar(200) NOT NULL,
    min_occupancy_snapshot integer NOT NULL CHECK (min_occupancy_snapshot >= 1),
    max_occupancy_snapshot integer NOT NULL CHECK (max_occupancy_snapshot >= min_occupancy_snapshot),
    room_price_snapshot_vnd bigint NOT NULL CHECK (room_price_snapshot_vnd > 0),
    allocation_status varchar(16) NOT NULL DEFAULT 'HELD'
        CHECK (allocation_status IN ('HELD','CONFIRMED','RELEASED')),
    UNIQUE (id, booking_id),
    UNIQUE (booking_id, cruise_cabin_id),
    FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    FOREIGN KEY (cruise_cabin_id, cruise_id) REFERENCES cruise_cabin(id, cruise_id)
);
-- Guarantees no physical cruise cabin can be held or sold simultaneously by two active bookings
CREATE UNIQUE INDEX booking_room_one_active_cabin
    ON booking_room(cruise_cabin_id) WHERE allocation_status IN ('HELD','CONFIRMED');
CREATE INDEX booking_room_by_cruise ON booking_room(cruise_id, allocation_status);

CREATE TABLE booking_passenger (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL,
    booking_room_id uuid NOT NULL,
    full_name varchar(200) NOT NULL CHECK (btrim(full_name) <> ''),
    date_of_birth date NOT NULL,
    nationality varchar(2) NOT NULL CHECK (nationality ~ '^[A-Z]{2}$'),
    identity_document_type varchar(32),
    identity_document_number varchar(80),
    contact_phone varchar(40),
    passenger_status varchar(24) NOT NULL DEFAULT 'RESERVED'
        CHECK (passenger_status IN ('RESERVED','CONFIRMED','CANCELLED')),
    checkin_status varchar(24) NOT NULL DEFAULT 'NOT_CHECKED_IN'
        CHECK (checkin_status IN ('NOT_CHECKED_IN','CHECKED_IN')),
    UNIQUE (id, booking_id),
    FOREIGN KEY (booking_room_id, booking_id) REFERENCES booking_room(id, booking_id)
);
CREATE INDEX booking_passenger_by_booking ON booking_passenger(booking_id);

CREATE TABLE booking_package_snapshot (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL UNIQUE REFERENCES booking(id),
    cruise_id uuid NOT NULL,
    service_package_id uuid NOT NULL,
    package_code_snapshot varchar(60) NOT NULL,
    package_name_snapshot varchar(200) NOT NULL,
    unit_price_snapshot_vnd bigint NOT NULL CHECK (unit_price_snapshot_vnd >= 0),
    commission_unit_snapshot_vnd bigint NOT NULL CHECK (commission_unit_snapshot_vnd >= 0),
    supplier_payable_unit_snapshot_vnd bigint NOT NULL
        CHECK (supplier_payable_unit_snapshot_vnd = unit_price_snapshot_vnd - commission_unit_snapshot_vnd),
    passenger_count integer NOT NULL CHECK (passenger_count > 0),
    package_total_vnd bigint NOT NULL CHECK (package_total_vnd = unit_price_snapshot_vnd * passenger_count),
    FOREIGN KEY (service_package_id, cruise_id) REFERENCES service_package(id, cruise_id)
);

CREATE TABLE booking_offering_snapshot (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    supplier_id uuid NOT NULL REFERENCES supplier(id),
    contract_id uuid NOT NULL REFERENCES supplier_contract(id),
    rate_id uuid NOT NULL REFERENCES contract_offering(id),
    offering_name_snapshot varchar(200) NOT NULL,
    unit_price_vnd bigint NOT NULL CHECK (unit_price_vnd >= 0),
    commission_rate numeric(6,5) NOT NULL CHECK (commission_rate BETWEEN 0 AND 1),
    commission_unit_vnd bigint NOT NULL CHECK (commission_unit_vnd >= 0),
    supplier_payable_unit_vnd bigint NOT NULL
        CHECK (supplier_payable_unit_vnd = unit_price_vnd - commission_unit_vnd),
    allocated_passengers integer NOT NULL CHECK (allocated_passengers > 0),
    gross_total_vnd bigint NOT NULL CHECK (gross_total_vnd = unit_price_vnd * allocated_passengers),
    commission_total_vnd bigint NOT NULL CHECK (commission_total_vnd = commission_unit_vnd * allocated_passengers),
    supplier_payable_total_vnd bigint NOT NULL CHECK (supplier_payable_total_vnd = supplier_payable_unit_vnd * allocated_passengers),
    UNIQUE (booking_id, cruise_offering_id),
    FOREIGN KEY (booking_id, cruise_id) REFERENCES booking(id, cruise_id),
    FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES cruise_offering(id, cruise_id)
);
CREATE INDEX booking_offering_by_supplier_cruise ON booking_offering_snapshot(supplier_id, cruise_id);

CREATE TABLE payment_instruction (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL UNIQUE REFERENCES booking(id),
    provider varchar(24) NOT NULL DEFAULT 'SEPAY',
    bank_name varchar(60) NOT NULL,
    account_number_masked varchar(40) NOT NULL,
    account_name varchar(120) NOT NULL,
    payment_reference varchar(64) NOT NULL UNIQUE,
    expected_amount_vnd bigint NOT NULL CHECK (expected_amount_vnd > 0),
    currency varchar(3) NOT NULL DEFAULT 'VND' CHECK (currency = 'VND'),
    qr_url text NOT NULL,
    expires_at timestamptz NOT NULL,
    status varchar(24) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PAID','EXPIRED','CANCELLED','EXCEPTION')),
    created_at timestamptz NOT NULL DEFAULT now()
);

-- Raw provider events: matched_booking_id is NULLABLE for unmatched incoming transfers!
CREATE TABLE payment_provider_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider varchar(24) NOT NULL DEFAULT 'SEPAY',
    provider_event_id varchar(120) NOT NULL UNIQUE,
    bank_reference_code varchar(120),
    transfer_type varchar(16) NOT NULL,
    receiving_account varchar(40),
    currency varchar(8) NOT NULL DEFAULT 'VND',
    amount_vnd bigint NOT NULL,
    extracted_reference varchar(64),
    content text,
    transaction_at timestamptz,
    matched_booking_id uuid REFERENCES booking(id),
    processing_status varchar(32) NOT NULL
        CHECK (processing_status IN (
            'RECEIVED','MATCHED_CONFIRMED','DUPLICATE','UNMATCHED',
            'AMOUNT_MISMATCH','EXPIRED_OR_CANCELLED','IGNORED_OUTGOING')),
    processing_note varchar(400),
    received_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX payment_event_bank_ref_unique
    ON payment_provider_event(bank_reference_code) WHERE bank_reference_code IS NOT NULL;
CREATE INDEX payment_event_by_booking ON payment_provider_event(matched_booking_id);

CREATE TABLE verified_bank_transaction (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider_event_id uuid NOT NULL UNIQUE REFERENCES payment_provider_event(id),
    booking_id uuid NOT NULL UNIQUE REFERENCES booking(id),
    bank_reference_code varchar(120),
    amount_vnd bigint NOT NULL CHECK (amount_vnd > 0),
    currency varchar(3) NOT NULL DEFAULT 'VND' CHECK (currency = 'VND'),
    verified_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE payment_reconciliation (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    provider_event_id uuid NOT NULL UNIQUE REFERENCES payment_provider_event(id),
    booking_id uuid REFERENCES booking(id),
    exception_type varchar(32) NOT NULL
        CHECK (exception_type IN (
            'UNMATCHED','UNDERPAID','OVERPAID','LATE_AFTER_EXPIRY',
            'BOOKING_CANCELLED','DUPLICATE_PAYMENT','CRUISE_CANCELLED_PAID')),
    received_amount_vnd bigint NOT NULL CHECK (received_amount_vnd >= 0),
    expected_amount_vnd bigint,
    refund_required boolean NOT NULL DEFAULT true,
    status varchar(24) NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('OPEN','RESOLVED','REFUND_PENDING')),
    resolution_note varchar(500),
    resolved_by uuid REFERENCES app_user(id),
    resolved_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payment_recon_by_status ON payment_reconciliation(status, created_at DESC);

CREATE TABLE passenger_entitlement (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    cruise_offering_id uuid NOT NULL,
    entitlement_source varchar(24) NOT NULL CHECK (entitlement_source IN ('SERVICE_PACKAGE','SHIP_INCLUDED')),
    status varchar(24) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','REVOKED')),
    valid_from timestamptz NOT NULL,
    valid_to timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (booking_passenger_id, cruise_offering_id),
    FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger(id, booking_id),
    FOREIGN KEY (cruise_offering_id, cruise_id) REFERENCES cruise_offering(id, cruise_id)
);
CREATE INDEX passenger_entitlement_by_cruise ON passenger_entitlement(cruise_id, status);

CREATE TABLE booking_audit_log (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    booking_id uuid NOT NULL REFERENCES booking(id),
    actor_user_id uuid REFERENCES app_user(id),
    event_type varchar(48) NOT NULL,
    from_status varchar(24),
    to_status varchar(24),
    detail varchar(500),
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX booking_audit_by_booking ON booking_audit_log(booking_id, created_at);

-- Guard: prevent silently cancelling a cruise that already has CONFIRMED paid bookings
CREATE FUNCTION guard_cruise_cancel_paid_bookings() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, casms_core AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status <> 'CANCELLED' AND NEW.status = 'CANCELLED' THEN
        IF EXISTS (
            SELECT 1 FROM booking b
            WHERE b.cruise_id = NEW.id AND b.booking_status = 'CONFIRMED'
        ) THEN
            RAISE EXCEPTION 'Cannot cancel cruise directly while confirmed paid bookings exist' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER cruise_cancel_paid_bookings_guard BEFORE UPDATE ON cruise
    FOR EACH ROW EXECUTE FUNCTION guard_cruise_cancel_paid_bookings();

GRANT SELECT, INSERT, UPDATE
    ON booking, booking_room, booking_passenger, booking_package_snapshot,
       booking_offering_snapshot, payment_instruction, payment_provider_event,
       verified_bank_transaction, payment_reconciliation, passenger_entitlement,
       booking_audit_log
    TO casms_be01a_runtime;
