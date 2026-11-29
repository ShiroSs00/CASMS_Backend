-- Final PostgreSQL schema after legacy production migration V153.
-- Source: common and production Flyway locations at 7ff2b22b.
-- Flyway creates and manages its own schema history table.
SET LOCAL search_path = '';
SET LOCAL check_function_bodies = false;
SET LOCAL standard_conforming_strings = on;

--
-- Name: BookingContract_status; Type: TYPE; Schema: public
--

CREATE TYPE public."BookingContract_status" AS ENUM (
    'Draft',
    'Accepted',
    'Cancelled'
);


--
-- Name: BookingPassenger_participation_status; Type: TYPE; Schema: public
--

CREATE TYPE public."BookingPassenger_participation_status" AS ENUM (
    'Active',
    'Cancelled'
);


--
-- Name: Booking_booking_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Booking_booking_status" AS ENUM (
    'Draft',
    'Confirmed',
    'Cancelled'
);


--
-- Name: Cabin_cabin_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Cabin_cabin_type" AS ENUM (
    'INTERIOR',
    'OCEAN_VIEW',
    'BALCONY',
    'SUITE'
);


--
-- Name: Cabin_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Cabin_status" AS ENUM (
    'AVAILABLE',
    'OCCUPIED',
    'MAINTENANCE',
    'OUT_OF_SERVICE'
);


--
-- Name: ChargeDispute_reason_code; Type: TYPE; Schema: public
--

CREATE TYPE public."ChargeDispute_reason_code" AS ENUM (
    'UNRECOGNIZED_CHARGE',
    'WRONG_AMOUNT',
    'DUPLICATE_CHARGE',
    'SERVICE_NOT_RECEIVED',
    'OTHER'
);


--
-- Name: ChargeDispute_resolution_type; Type: TYPE; Schema: public
--

CREATE TYPE public."ChargeDispute_resolution_type" AS ENUM (
    'NO_CHANGE',
    'REVERSE_CHARGE',
    'ADJUST_CHARGE',
    'REFUND_REQUIRED'
);


--
-- Name: ChargeDispute_status; Type: TYPE; Schema: public
--

CREATE TYPE public."ChargeDispute_status" AS ENUM (
    'OPEN',
    'UNDER_REVIEW',
    'RESOLVED',
    'REJECTED',
    'CANCELLED'
);


--
-- Name: CheckinStep_status; Type: TYPE; Schema: public
--

CREATE TYPE public."CheckinStep_status" AS ENUM (
    'Pending',
    'Accepted',
    'NeedsReview'
);


--
-- Name: CheckinStep_step_code; Type: TYPE; Schema: public
--

CREATE TYPE public."CheckinStep_step_code" AS ENUM (
    'Identity',
    'Document',
    'EmergencyContact',
    'PaymentEligibility'
);


--
-- Name: CruiseCheckin_checkin_status; Type: TYPE; Schema: public
--

CREATE TYPE public."CruiseCheckin_checkin_status" AS ENUM (
    'NotStarted',
    'InProgress',
    'NeedsReview',
    'Completed',
    'BoardingReady'
);


--
-- Name: CruiseCheckout_checkout_status; Type: TYPE; Schema: public
--

CREATE TYPE public."CruiseCheckout_checkout_status" AS ENUM (
    'NotStarted',
    'InProgress',
    'Blocked',
    'Completed'
);


--
-- Name: CruiseStop_arrival_method; Type: TYPE; Schema: public
--

CREATE TYPE public."CruiseStop_arrival_method" AS ENUM (
    'BERTH',
    'TENDER'
);


--
-- Name: CruiseStop_call_type; Type: TYPE; Schema: public
--

CREATE TYPE public."CruiseStop_call_type" AS ENUM (
    'NORMAL',
    'LATE_NIGHT',
    'OVERNIGHT'
);


--
-- Name: CruiseStop_status; Type: TYPE; Schema: public
--

CREATE TYPE public."CruiseStop_status" AS ENUM (
    'PLANNED',
    'DELAYED',
    'COMPLETED',
    'OMITTED',
    'SUBSTITUTED'
);


--
-- Name: Cruise_cruise_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Cruise_cruise_type" AS ENUM (
    'ONE_DAY',
    'MULTI_DAYS'
);


--
-- Name: Cruise_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Cruise_status" AS ENUM (
    'DRAFT',
    'PUBLISHED',
    'IN_PROGRESS',
    'COMPLETED',
    'CANCELLED'
);


--
-- Name: Destination_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Destination_status" AS ENUM (
    'ACTIVE',
    'INACTIVE'
);


--
-- Name: FinalSettlement_status; Type: TYPE; Schema: public
--

CREATE TYPE public."FinalSettlement_status" AS ENUM (
    'Pending',
    'PaymentRequired',
    'Settled',
    'Processing',
    'Completed',
    'PartiallyPaid',
    'Failed',
    'Disputed'
);


--
-- Name: GangwayEvent_event_type; Type: TYPE; Schema: public
--

CREATE TYPE public."GangwayEvent_event_type" AS ENUM (
    'Embark',
    'ShoreExit',
    'ShoreReturn',
    'FinalDisembark'
);


--
-- Name: GangwayEvent_result; Type: TYPE; Schema: public
--

CREATE TYPE public."GangwayEvent_result" AS ENUM (
    'Accepted',
    'Rejected'
);


--
-- Name: GuidanceSessionParticipant_attendance_status; Type: TYPE; Schema: public
--

CREATE TYPE public."GuidanceSessionParticipant_attendance_status" AS ENUM (
    'Registered',
    'Attended',
    'Absent'
);


--
-- Name: GuidanceSession_status; Type: TYPE; Schema: public
--

CREATE TYPE public."GuidanceSession_status" AS ENUM (
    'Scheduled',
    'Completed',
    'Cancelled',
    'Published'
);


--
-- Name: Installment_installment_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Installment_installment_type" AS ENUM (
    'Deposit',
    'FinalFare'
);


--
-- Name: Installment_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Installment_status" AS ENUM (
    'Scheduled',
    'Cancelled'
);


--
-- Name: Invoice_document_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Invoice_document_type" AS ENUM (
    'BookingInvoice',
    'PreliminaryFolio',
    'FinalStatement',
    'AdjustmentStatement'
);


--
-- Name: Invoice_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Invoice_status" AS ENUM (
    'Draft',
    'Issued',
    'Superseded',
    'Voided'
);


--
-- Name: ItineraryChangeHistory_change_type; Type: TYPE; Schema: public
--

CREATE TYPE public."ItineraryChangeHistory_change_type" AS ENUM (
    'TIME_CHANGE',
    'PORT_OMITTED',
    'PORT_SUBSTITUTED',
    'STOP_REORDERED',
    'EXCURSION_IMPACT',
    'OTHER'
);


--
-- Name: ItineraryDay_day_type; Type: TYPE; Schema: public
--

CREATE TYPE public."ItineraryDay_day_type" AS ENUM (
    'SEA_DAY',
    'PORT_DAY'
);


--
-- Name: Itinerary_itinerary_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Itinerary_itinerary_type" AS ENUM (
    'ROUND_TRIP',
    'ONE_WAY'
);


--
-- Name: Itinerary_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Itinerary_status" AS ENUM (
    'DRAFT',
    'PENDING_APPROVAL',
    'APPROVED',
    'OPEN_FOR_SALE',
    'ACTIVE',
    'COMPLETED',
    'REJECTED',
    'SUSPENDED',
    'CANCELLED'
);


--
-- Name: OnboardAccountMember_charge_permission; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardAccountMember_charge_permission" AS ENUM (
    'ALLOWED',
    'NOT_ALLOWED'
);


--
-- Name: OnboardAccountMember_member_role; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardAccountMember_member_role" AS ENUM (
    'OWNER',
    'AUTHORIZED'
);


--
-- Name: OnboardAccountMember_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardAccountMember_status" AS ENUM (
    'ACTIVE',
    'REVOKED'
);


--
-- Name: OnboardAccount_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardAccount_status" AS ENUM (
    'PENDING_ACTIVATION',
    'ACTIVE',
    'POSTING_BLOCKED',
    'CLOSED',
    'SUSPENDED'
);


--
-- Name: OnboardActivity_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardActivity_status" AS ENUM (
    'PLANNED',
    'OPEN',
    'FULL',
    'IN_PROGRESS',
    'COMPLETED',
    'CANCELLED'
);


--
-- Name: OnboardTransaction_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardTransaction_status" AS ENUM (
    'PENDING',
    'POSTED',
    'FAILED',
    'VOIDED'
);


--
-- Name: OnboardTransaction_sync_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardTransaction_sync_status" AS ENUM (
    'PENDING',
    'SYNCED',
    'FAILED',
    'NOT_SYNCED',
    'SYNCING',
    'SYNC_FAILED',
    'CONFLICT'
);


--
-- Name: OnboardTransaction_transaction_type; Type: TYPE; Schema: public
--

CREATE TYPE public."OnboardTransaction_transaction_type" AS ENUM (
    'CHARGE',
    'PAYMENT',
    'REFUND',
    'VOID',
    'ADJUSTMENT',
    'REVERSAL'
);


--
-- Name: OperationalIssue_issue_type; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalIssue_issue_type" AS ENUM (
    'WEATHER',
    'TECHNICAL',
    'CABIN',
    'SAFETY',
    'OPERATIONAL'
);


--
-- Name: OperationalIssue_severity; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalIssue_severity" AS ENUM (
    'LOW',
    'MEDIUM',
    'HIGH',
    'CRITICAL'
);


--
-- Name: OperationalIssue_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalIssue_status" AS ENUM (
    'OPEN',
    'IN_PROGRESS',
    'RESOLVED',
    'CLOSED'
);


--
-- Name: OperationalRegulation_regulation_type; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalRegulation_regulation_type" AS ENUM (
    'SAFETY',
    'CAPACITY',
    'SPEED',
    'WEATHER',
    'ENVIRONMENT',
    'HEALTH'
);


--
-- Name: OperationalRegulation_scope; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalRegulation_scope" AS ENUM (
    'GLOBAL',
    'SHIP',
    'CRUISE'
);


--
-- Name: OperationalRegulation_status; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalRegulation_status" AS ENUM (
    'DRAFT',
    'ACTIVE',
    'INACTIVE',
    'EXPIRED'
);


--
-- Name: OperationalRegulation_unit; Type: TYPE; Schema: public
--

CREATE TYPE public."OperationalRegulation_unit" AS ENUM (
    'KNOT',
    'KM',
    'METER',
    'PERCENT',
    'PERSON',
    'CELSIUS',
    'NONE'
);


--
-- Name: Participation_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Participation_status" AS ENUM (
    'REGISTERED',
    'CHECKED_IN',
    'IN_PROGRESS',
    'COMPLETED',
    'NO_SHOW',
    'CANCELLED'
);


--
-- Name: PassengerIdentifier_identifier_type; Type: TYPE; Schema: public
--

CREATE TYPE public."PassengerIdentifier_identifier_type" AS ENUM (
    'QR',
    'CruiseCard',
    'WearableDemo'
);


--
-- Name: PassengerIdentifier_status; Type: TYPE; Schema: public
--

CREATE TYPE public."PassengerIdentifier_status" AS ENUM (
    'Active',
    'Revoked',
    'Expired'
);


--
-- Name: Passenger_document_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Passenger_document_type" AS ENUM (
    'NationalID',
    'Passport'
);


--
-- Name: Payment_operation_type; Type: TYPE; Schema: public
--

CREATE TYPE public."Payment_operation_type" AS ENUM (
    'Collect',
    'Void'
);


--
-- Name: Payment_payment_method; Type: TYPE; Schema: public
--

CREATE TYPE public."Payment_payment_method" AS ENUM (
    'Cash',
    'GatewaySandbox',
    'Sepay',
    'CreditCard',
    'TokenizedCard'
);


--
-- Name: Payment_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Payment_status" AS ENUM (
    'Pending',
    'Confirmed',
    'Failed',
    'Cancelled',
    'Initiated',
    'Authorized',
    'Captured',
    'PartiallyRefunded',
    'Refunded'
);


--
-- Name: Port_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Port_status" AS ENUM (
    'ACTIVE',
    'INACTIVE'
);


--
-- Name: Product_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Product_status" AS ENUM (
    'ACTIVE',
    'INACTIVE',
    'DISCONTINUED'
);


--
-- Name: Refund_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Refund_status" AS ENUM (
    'Requested',
    'Approved',
    'Completed',
    'Failed',
    'Rejected'
);


--
-- Name: Registration_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Registration_status" AS ENUM (
    'PENDING',
    'CONFIRMED',
    'CANCELLED',
    'COMPLETED'
);


--
-- Name: ServiceRequest_status; Type: TYPE; Schema: public
--

CREATE TYPE public."ServiceRequest_status" AS ENUM (
    'REQUESTED',
    'ACCEPTED',
    'IN_PROGRESS',
    'COMPLETED',
    'REJECTED',
    'CANCELLED'
);


--
-- Name: Service_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Service_status" AS ENUM (
    'ACTIVE',
    'INACTIVE',
    'SUSPENDED',
    'CANCELLED'
);


--
-- Name: Ship_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Ship_status" AS ENUM (
    'ACTIVE',
    'MAINTENANCE',
    'INACTIVE'
);


--
-- Name: ShoreExcursion_status; Type: TYPE; Schema: public
--

CREATE TYPE public."ShoreExcursion_status" AS ENUM (
    'PLANNED',
    'OPEN',
    'FULL',
    'CLOSED',
    'IN_PROGRESS',
    'COMPLETED',
    'CANCELLED'
);


--
-- Name: SpendingLimit_status; Type: TYPE; Schema: public
--

CREATE TYPE public."SpendingLimit_status" AS ENUM (
    'ACTIVE',
    'EXPIRED',
    'CANCELLED'
);


--
-- Name: Supplier_status; Type: TYPE; Schema: public
--

CREATE TYPE public."Supplier_status" AS ENUM (
    'ACTIVE',
    'INACTIVE'
);


--
-- Name: TourGroupPassenger_assignment_status; Type: TYPE; Schema: public
--

CREATE TYPE public."TourGroupPassenger_assignment_status" AS ENUM (
    'ASSIGNED',
    'CHECKED_IN',
    'COMPLETED',
    'CANCELLED'
);


--
-- Name: TourGroup_status; Type: TYPE; Schema: public
--

CREATE TYPE public."TourGroup_status" AS ENUM (
    'PLANNED',
    'ASSEMBLING',
    'DEPARTED',
    'RETURNED',
    'CANCELLED'
);


--
-- Name: TourPackageActivity_benefit_type; Type: TYPE; Schema: public
--

CREATE TYPE public."TourPackageActivity_benefit_type" AS ENUM (
    'INCLUDED',
    'OPTIONAL'
);


--
-- Name: TourPackageExcursion_benefit_type; Type: TYPE; Schema: public
--

CREATE TYPE public."TourPackageExcursion_benefit_type" AS ENUM (
    'INCLUDED',
    'OPTIONAL'
);


--
-- Name: TourPackageService_benefit_type; Type: TYPE; Schema: public
--

CREATE TYPE public."TourPackageService_benefit_type" AS ENUM (
    'INCLUDED',
    'OPTIONAL'
);


--
-- Name: TourPackage_package_type; Type: TYPE; Schema: public
--

CREATE TYPE public."TourPackage_package_type" AS ENUM (
    'BASIC',
    'PREMIUM',
    'ADVANCED',
    'PLUS',
    'PREMIUM_PLUS',
    'ADD_ON'
);


--
-- Name: TourPackage_status; Type: TYPE; Schema: public
--

CREATE TYPE public."TourPackage_status" AS ENUM (
    'DRAFT',
    'ACTIVE',
    'INACTIVE',
    'EXPIRED',
    'CANCELLED'
);


--
-- Name: User_status; Type: TYPE; Schema: public
--

CREATE TYPE public."User_status" AS ENUM (
    'ACTIVE',
    'LOCKED',
    'DISABLED'
);


--
-- Name: casms_guard_private_regulation_assignment(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_guard_private_regulation_assignment() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE owner_id uuid;
BEGIN
    SELECT owning_cruise_id INTO owner_id FROM "OperationalRegulation" WHERE regulation_id=NEW.regulation_id FOR SHARE;
    IF owner_id IS NOT NULL AND owner_id<>NEW.cruise_id THEN
        RAISE EXCEPTION 'Private regulation belongs to another cruise' USING ERRCODE='23514',CONSTRAINT='ck_private_regulation_owner';
    END IF;
    RETURN NEW;
END $$;


--
-- Name: casms_normalize_ship_profile_dates(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_normalize_ship_profile_dates() RETURNS trigger
    LANGUAGE plpgsql
    AS $_$
DECLARE field text; value jsonb; normalized date;
BEGIN
    IF NEW.ship_type_id IS NULL OR NEW.operational_profile IS NULL THEN RETURN NEW; END IF;
    IF TG_OP='UPDATE' AND NEW.operational_profile IS NOT DISTINCT FROM OLD.operational_profile
        AND NOT (NEW.status='READY' AND OLD.status<>'READY') THEN RETURN NEW; END IF;
    FOREACH field IN ARRAY ARRAY['deliveryDate','classificationDate','classificationExpiryDate'] LOOP
        value := NEW.operational_profile->field;
        IF jsonb_typeof(value)='array' THEN
            BEGIN
                IF jsonb_array_length(value)<>3 OR (value->>0)!~'^[0-9]{1,4}$'
                    OR (value->>1)!~'^[0-9]{1,2}$' OR (value->>2)!~'^[0-9]{1,2}$' THEN
                    RAISE EXCEPTION 'Invalid legacy date';
                END IF;
                normalized := make_date((value->>0)::integer,(value->>1)::integer,(value->>2)::integer);
                NEW.operational_profile := jsonb_set(NEW.operational_profile,ARRAY[field],to_jsonb(to_char(normalized,'YYYY-MM-DD')));
            EXCEPTION WHEN OTHERS THEN
                RAISE EXCEPTION 'Invalid operational profile date: %',field
                    USING ERRCODE='23514',CONSTRAINT='ck_ship_operational_profile';
            END;
        END IF;
    END LOOP;
    RETURN NEW;
END $_$;


--
-- Name: casms_record_ship_profile_history(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_record_ship_profile_history() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.operational_profile IS DISTINCT FROM OLD.operational_profile THEN
        INSERT INTO ship_operational_profile_history(ship_id,previous_profile,profile,changed_by)
        VALUES(NEW.ship_id,OLD.operational_profile,NEW.operational_profile,
            nullif(current_setting('casms.ship_profile_actor',true),'')::uuid);
    END IF;
    RETURN NEW;
END $$;


--
-- Name: casms_ship_archive_blockers(uuid); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_ship_archive_blockers(vessel uuid) RETURNS TABLE(blocker text)
    LANGUAGE plpgsql STABLE
    AS $_$
DECLARE
    ref record;
    blocker_codes text[] := ARRAY[]::text[];
    present boolean;
BEGIN
    IF EXISTS (SELECT 1 FROM "ShipCruiseUsage" WHERE ship_id = vessel) THEN
        blocker_codes := array_append(blocker_codes, 'CRUISE_HISTORY');
    END IF;
    FOR ref IN SELECT * FROM casms_ship_archive_dependencies d WHERE d.blocker IS NOT NULL LOOP
        IF ref.blocker = ANY(blocker_codes) THEN CONTINUE; END IF;
        EXECUTE format('SELECT EXISTS (
            SELECT 1 FROM %s r JOIN casms_ship_archive_objects o ON o.id = r.%I
            WHERE o.ship_id = $1 AND o.kind = $2 %s)', ref.relation, ref.field,
            CASE WHEN ref.blocker = 'MODEL_IMPORT_RUNNING' THEN 'AND r.status = ''RUNNING''' ELSE '' END)
          INTO present USING vessel, ref.target;
        IF present THEN blocker_codes := array_append(blocker_codes, ref.blocker); END IF;
    END LOOP;
    RETURN QUERY SELECT unnest(blocker_codes);
END;
$_$;


--
-- Name: casms_ship_archive_guard_reference(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_ship_archive_guard_reference() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    ids uuid[] := ARRAY[]::uuid[];
    vessel uuid;
BEGIN
    IF TG_OP <> 'INSERT' THEN ids := array_append(ids, (to_jsonb(OLD)->>TG_ARGV[0])::uuid); END IF;
    IF TG_OP <> 'DELETE' THEN ids := array_append(ids, (to_jsonb(NEW)->>TG_ARGV[0])::uuid); END IF;
    FOR vessel IN SELECT DISTINCT ship_id FROM casms_ship_archive_objects
        WHERE kind = TG_ARGV[1] AND id = ANY(ids) ORDER BY ship_id LOOP
        PERFORM casms_ship_archive_lock(vessel);
        IF TG_TABLE_NAME = 'Cruise' THEN
            INSERT INTO "ShipCruiseUsage" (ship_id) VALUES (vessel) ON CONFLICT DO NOTHING;
        END IF;
    END LOOP;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;


--
-- Name: casms_ship_archive_guard_vessel(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_ship_archive_guard_vessel() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF OLD.archived_at IS NOT NULL THEN
        RAISE EXCEPTION USING ERRCODE = '23514', MESSAGE = 'casms_ship_archived';
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END;
$$;


--
-- Name: casms_ship_archive_lock(uuid); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_ship_archive_lock(vessel uuid) RETURNS void
    LANGUAGE plpgsql
    AS $$
DECLARE
    archived timestamptz;
BEGIN
    SELECT archived_at INTO archived FROM "Ship" WHERE ship_id = vessel FOR SHARE;
    IF archived IS NOT NULL THEN
        RAISE EXCEPTION USING ERRCODE = '23514', MESSAGE = 'casms_ship_archived';
    END IF;
END;
$$;


--
-- Name: casms_unlink_ship_model_asset_blob(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_unlink_ship_model_asset_blob() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM lo_unlink(OLD.blob_oid);
    RETURN OLD;
END;
$$;


--
-- Name: casms_validate_ship_operational_profile(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.casms_validate_ship_operational_profile() RETURNS trigger
    LANGUAGE plpgsql
    AS $_$
DECLARE p jsonb; field text; today date := (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Ho_Chi_Minh')::date;
BEGIN
    IF NEW.ship_type_id IS NULL THEN RETURN NEW; END IF;
    IF TG_OP = 'UPDATE' AND NEW.operational_profile IS NOT DISTINCT FROM OLD.operational_profile
       AND NOT (NEW.status = 'READY' AND OLD.status <> 'READY') THEN RETURN NEW; END IF;
    p := NEW.operational_profile;
    FOREACH field IN ARRAY ARRAY['deliveryDate','imoNumber','registrationCountry','registrationNumber',
        'classificationSociety','classificationDate','classificationExpiryDate'] LOOP
        IF p IS NULL OR jsonb_typeof(p->field) IS DISTINCT FROM 'string' OR length(btrim(p->>field)) = 0 THEN
            RAISE EXCEPTION 'Required operational profile field: %', field
                USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
        END IF;
    END LOOP;
    IF (p->>'imoNumber') !~ '^[0-9]{7}$' OR (p->>'registrationCountry') !~ '^[A-Z]{2}$'
       OR length(p->>'registrationNumber') > 50 OR length(p->>'classificationSociety') NOT BETWEEN 2 AND 150 THEN
        RAISE EXCEPTION 'Invalid ship identity' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    IF (SELECT sum(substr(p->>'imoNumber', i, 1)::int * (8-i)) % 10 FROM generate_series(1,6) i)
       <> substr(p->>'imoNumber',7,1)::int THEN
        RAISE EXCEPTION 'Invalid IMO checksum' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    FOREACH field IN ARRAY ARRAY['deliveryDate','classificationDate','classificationExpiryDate'] LOOP
        IF (p->>field) !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' THEN
            RAISE EXCEPTION 'Invalid profile date: %', field USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
        END IF;
    END LOOP;
    IF (p->>'deliveryDate')::date > today OR (p->>'classificationDate')::date > today
       OR (p->>'classificationExpiryDate')::date <= (p->>'classificationDate')::date
       OR (p->>'classificationExpiryDate')::date < (p->>'deliveryDate')::date THEN
        RAISE EXCEPTION 'Invalid classification dates' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    IF NEW.status = 'READY' AND (TG_OP = 'INSERT' OR OLD.status <> 'READY')
       AND (p->>'classificationExpiryDate')::date < today THEN
        RAISE EXCEPTION 'Expired classification cannot enter READY' USING ERRCODE='23514', CONSTRAINT='ck_ship_operational_profile';
    END IF;
    RETURN NEW;
END $_$;


--
-- Name: check_cruise_staff_window(uuid, uuid, timestamp with time zone, timestamp with time zone); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.check_cruise_staff_window(employee uuid, cruise uuid, departure timestamp with time zone, arrival timestamp with time zone) RETURNS void
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM 1 FROM "User" WHERE user_id = employee FOR UPDATE;
    IF EXISTS (
        SELECT 1 FROM "CruiseStaff" cs JOIN "Cruise" c USING (cruise_id)
        WHERE cs.user_id = employee AND cs.status = 'ACTIVE' AND cs.cruise_id <> cruise
          AND c.status NOT IN ('COMPLETED','CANCELLED')
          AND c.departure_datetime < arrival AND c.return_datetime > departure
    ) THEN
        RAISE EXCEPTION 'SHIP_STAFF_SCHEDULE_CONFLICT' USING ERRCODE = '23514';
    END IF;
END $$;


--
-- Name: check_staff_work_window(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.check_staff_work_window() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    changed_window uuid;
    changed_kind text;
    changed_cruise uuid;
    staff_user uuid;
BEGIN
    CASE TG_TABLE_NAME
        WHEN 'ServiceSchedule' THEN changed_window := NEW.service_schedule_id; changed_kind := 'SERVICE';
        WHEN 'OnboardActivity' THEN changed_window := NEW.onboard_activity_id; changed_kind := 'ONBOARD';
        WHEN 'ShoreExcursion' THEN changed_window := NEW.shore_excursion_id; changed_kind := 'SHORE';
    END CASE;
    SELECT cruise_id INTO changed_cruise FROM "CruiseStaffWorkWindow"
    WHERE kind = changed_kind AND window_id = changed_window;
    PERFORM 1 FROM "Cruise" WHERE cruise_id = changed_cruise FOR NO KEY UPDATE;
    FOR staff_user IN
        SELECT DISTINCT user_id FROM "CruiseStaffDutyWindow"
        WHERE kind = changed_kind AND window_id = changed_window ORDER BY user_id
    LOOP
        PERFORM 1 FROM "User" WHERE user_id = staff_user FOR NO KEY UPDATE;
        IF EXISTS (
            SELECT 1 FROM "CruiseStaffDutyWindow" changed
            JOIN "CruiseStaffDutyWindow" other
                ON other.user_id = changed.user_id AND other.duty_id <> changed.duty_id
                AND changed.starts_at < other.ends_at AND other.starts_at < changed.ends_at
            WHERE changed.kind = changed_kind AND changed.window_id = changed_window
                AND changed.user_id = staff_user
        ) THEN
            RAISE EXCEPTION 'STAFF_WORK_TIME_CONFLICT' USING ERRCODE = '23514',
                CONSTRAINT = 'staff_work_time_conflict';
        END IF;
    END LOOP;
    RETURN NEW;
END $$;


--
-- Name: enforce_cruise_schedule_staff_windows(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.enforce_cruise_schedule_staff_windows() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE employee uuid;
BEGIN
    IF NEW.status NOT IN ('COMPLETED','CANCELLED') THEN
        FOR employee IN SELECT user_id FROM "CruiseStaff"
            WHERE cruise_id = NEW.cruise_id AND status = 'ACTIVE' ORDER BY user_id
        LOOP
            PERFORM check_cruise_staff_window(employee, NEW.cruise_id,
                NEW.departure_datetime, NEW.return_datetime);
        END LOOP;
    END IF;
    RETURN NEW;
END $$;


--
-- Name: enforce_cruise_staff_window(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.enforce_cruise_staff_window() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE trip "Cruise"%ROWTYPE;
BEGIN
    IF NEW.status = 'ACTIVE' THEN
        SELECT * INTO trip FROM "Cruise" WHERE cruise_id = NEW.cruise_id FOR SHARE;
        PERFORM check_cruise_staff_window(NEW.user_id, NEW.cruise_id,
            trip.departure_datetime, trip.return_datetime);
    END IF;
    RETURN NEW;
END $$;


--
-- Name: ensure_active_cruise_staff_has_open_cruise(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.ensure_active_cruise_staff_has_open_cruise() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE cruise_status text;
BEGIN
    IF NEW.status <> 'ACTIVE' THEN RETURN NEW; END IF;
    SELECT c.status::text INTO cruise_status FROM "Cruise" c
        WHERE c.cruise_id = NEW.cruise_id FOR SHARE;
    IF cruise_status IN ('COMPLETED', 'CANCELLED') THEN
        RAISE EXCEPTION 'CRUISE_STAFF_CRUISE_CLOSED' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;


--
-- Name: finish_cruise_staff_assignments(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.finish_cruise_staff_assignments() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    UPDATE "CruiseStaff" SET status = NEW.status::text,
        ended_at = COALESCE(CASE WHEN NEW.status = 'COMPLETED' THEN NEW.actual_return_datetime END, now())
    WHERE cruise_id = NEW.cruise_id AND status = 'ACTIVE';
    RETURN NEW;
END $$;


--
-- Name: guard_activity_space_reclassification(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.guard_activity_space_reclassification() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.area_usage<>OLD.area_usage AND (
        (NEW.area_usage='ACTIVITY_SPACE' AND EXISTS(SELECT 1 FROM "AreaServiceAssignment" WHERE area_object_id=NEW.ship_model_object_id AND enabled))
        OR (NEW.area_usage<>'ACTIVITY_SPACE' AND (EXISTS(SELECT 1 FROM "OnboardActivity" WHERE area_object_id=NEW.ship_model_object_id AND status IN ('PLANNED','OPEN','FULL','IN_PROGRESS'))
            OR EXISTS(SELECT 1 FROM "AreaActivityAssignment" WHERE area_object_id=NEW.ship_model_object_id AND enabled)))) THEN
        RAISE EXCEPTION 'Area classification conflicts with existing enabled assignments' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;


--
-- Name: guard_program_area_assignment(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.guard_program_area_assignment() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE usage_value text;
BEGIN
    IF NOT NEW.enabled THEN RETURN NEW; END IF;
    SELECT area_usage INTO usage_value FROM "ShipModelObject"
      WHERE ship_model_object_id=NEW.area_object_id FOR UPDATE;
    IF TG_TABLE_NAME='AreaServiceAssignment' AND usage_value='ACTIVITY_SPACE' THEN
        RAISE EXCEPTION 'Activity spaces cannot host service assignments' USING ERRCODE='23514';
    ELSIF TG_TABLE_NAME='AreaActivityAssignment' AND (usage_value<>'ACTIVITY_SPACE' OR EXISTS(
        SELECT 1 FROM "AreaServiceAssignment" WHERE area_object_id=NEW.area_object_id AND enabled)) THEN
        RAISE EXCEPTION 'Activity assignment requires a dedicated activity space' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;


--
-- Name: invalidate_staffing_legacy_plan(uuid); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_legacy_plan(affected_cruise uuid) RETURNS void
    LANGUAGE sql
    AS $$
    UPDATE "StaffingRequest"
    SET status='CANCELLED', revision=revision+1, updated_at=now()
    WHERE cruise_id=affected_cruise AND workflow_version='LEGACY' AND status NOT IN ('CANCELLED','RETURNED');
    SELECT invalidate_staffing_preparation(affected_cruise);
$$;


--
-- Name: invalidate_staffing_on_area_crew_change(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_on_area_crew_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE affected_cruise uuid;
BEGIN
    FOR affected_cruise IN
        SELECT DISTINCT cruise_id FROM "CruiseStaff"
        WHERE (TG_OP <> 'INSERT' AND cruise_staff_id=OLD.cruise_staff_id)
           OR (TG_OP <> 'DELETE' AND cruise_staff_id=NEW.cruise_staff_id)
        ORDER BY cruise_id
    LOOP
        -- This also serializes area edits against workflow review.
        PERFORM 1 FROM "Cruise" WHERE cruise_id=affected_cruise FOR NO KEY UPDATE;
        IF EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=affected_cruise
                AND ship_review_workflow AND status IN ('HR_SUBMITTED','SHIP_CONFIRMED','HR_APPROVED','OPS_APPROVED')) THEN
            PERFORM reset_staffing_approval(affected_cruise);
        END IF;
    END LOOP;
    RETURN NULL;
END $$;


--
-- Name: invalidate_staffing_on_cruise_plan_change(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_on_cruise_plan_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    PERFORM invalidate_staffing_plan(NEW.cruise_id);
    RETURN NULL;
END $$;


--
-- Name: invalidate_staffing_on_duty_change(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_on_duty_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE affected_cruise uuid;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        SELECT cruise_id INTO affected_cruise FROM "CruiseStaff"
        WHERE cruise_staff_id=OLD.cruise_staff_id;
        PERFORM reset_staffing_approval(affected_cruise);
    END IF;
    IF TG_OP='INSERT' OR (TG_OP='UPDATE' AND NEW.cruise_staff_id IS DISTINCT FROM OLD.cruise_staff_id) THEN
        SELECT cruise_id INTO affected_cruise FROM "CruiseStaff"
        WHERE cruise_staff_id=NEW.cruise_staff_id;
        PERFORM reset_staffing_approval(affected_cruise);
    END IF;
    RETURN NULL;
END $$;


--
-- Name: invalidate_staffing_on_membership_change(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_on_membership_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        PERFORM reset_staffing_approval(OLD.cruise_id);
    END IF;
    IF TG_OP='INSERT' OR (TG_OP='UPDATE' AND NEW.cruise_id IS DISTINCT FROM OLD.cruise_id) THEN
        PERFORM reset_staffing_approval(NEW.cruise_id);
    END IF;
    RETURN NULL;
END $$;


--
-- Name: invalidate_staffing_on_service_status(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_on_service_status() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE affected_cruise uuid;
BEGIN
    FOR affected_cruise IN
        SELECT DISTINCT req.cruise_id FROM "StaffingRequest" req
        JOIN "StaffingRequirement" r USING (request_id)
        WHERE r.service_id=NEW.service_id AND req.status NOT IN ('CANCELLED','RETURNED')
        ORDER BY req.cruise_id
    LOOP
        PERFORM reset_staffing_approval(affected_cruise);
    END LOOP;
    RETURN NULL;
END $$;


--
-- Name: invalidate_staffing_on_user_change(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_on_user_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE affected_user uuid;
DECLARE affected_cruise uuid;
BEGIN
    IF TG_OP='DELETE' THEN
        affected_user := OLD.user_id;
    ELSE
        affected_user := NEW.user_id;
    END IF;

    FOR affected_cruise IN
        SELECT cruise_id FROM "CruiseStaff" WHERE user_id=affected_user AND status='ACTIVE'
        UNION
        SELECT cruise_id FROM "StaffingRequest"
        WHERE affected_user IN (hr_submitted_by, ship_confirmed_by, planner_confirmed_by, ops_approved_by)
        ORDER BY cruise_id
    LOOP
        PERFORM reset_staffing_approval(affected_cruise);
    END LOOP;
    RETURN NULL;
END $$;


--
-- Name: invalidate_staffing_plan(uuid); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_plan(affected_cruise uuid) RETURNS void
    LANGUAGE sql
    AS $$
    UPDATE "StaffingRequest"
    SET status='CANCELLED', revision=revision+1, updated_at=now()
    WHERE cruise_id=affected_cruise AND status NOT IN ('CANCELLED','RETURNED');
    SELECT invalidate_staffing_preparation(affected_cruise);
$$;


--
-- Name: invalidate_staffing_preparation(uuid); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.invalidate_staffing_preparation(affected_cruise uuid) RETURNS void
    LANGUAGE sql
    AS $$
    UPDATE "CruisePreparationSection"
    SET status='RETURNED', revision=revision+1, updated_at=now(), returned_at=now(),
        returned_by_user_id=NULL, return_reason='Yêu cầu nhân sự đã thay đổi.'
    WHERE cruise_id=affected_cruise AND section_code='SAFETY_CREW'
        AND status IN ('SUBMITTED','CONFIRMED');
$$;


--
-- Name: protect_booking_commercial_terms_snapshot(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.protect_booking_commercial_terms_snapshot() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.commercial_terms_snapshot IS DISTINCT FROM OLD.commercial_terms_snapshot THEN
        RAISE EXCEPTION 'Booking commercial terms snapshot is immutable'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: protect_invoice_reversal_document_type(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.protect_invoice_reversal_document_type() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.document_type <> 'AdjustmentStatement' AND EXISTS (
        SELECT 1 FROM "InvoiceLine" WHERE invoice_id=NEW.invoice_id
            AND (base_amount_snapshot < 0 OR total_amount_snapshot < 0)
    ) THEN
        RAISE EXCEPTION 'An invoice with reversal lines must remain an adjustment statement'
            USING ERRCODE='23514', CONSTRAINT='invoice_reversal_document_check';
    END IF;
    RETURN NEW;
END;
$$;


--
-- Name: reset_staffing_approval(uuid); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.reset_staffing_approval(affected_cruise uuid) RETURNS void
    LANGUAGE sql
    AS $$
    UPDATE "StaffingRequest"
    SET status='SENT_TO_HR', revision=revision+1, updated_at=now(),
        hr_submitted_by=NULL, ship_confirmed_by=NULL, planner_confirmed_by=NULL,
        ops_approved_by=NULL, hr_approved_by=NULL, staffing_approved_revision=NULL
    WHERE cruise_id=affected_cruise
        AND status IN ('HR_SUBMITTED','SHIP_CONFIRMED','HR_APPROVED','PLANNER_CONFIRMED','OPS_APPROVED');
    SELECT invalidate_staffing_preparation(affected_cruise);
$$;


--
-- Name: validate_invoice_reversal_document(); Type: FUNCTION; Schema: public
--

CREATE FUNCTION public.validate_invoice_reversal_document() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF NEW.base_amount_snapshot < 0 OR NEW.total_amount_snapshot < 0 THEN
        PERFORM 1 FROM "Invoice" WHERE invoice_id=NEW.invoice_id
            AND document_type='AdjustmentStatement' FOR SHARE;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Signed reversal lines require an adjustment statement'
                USING ERRCODE='23514', CONSTRAINT='invoice_reversal_document_check';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;


SET LOCAL default_tablespace = '';

SET LOCAL default_table_access_method = heap;

--
-- Name: ActivityOperationPolicy; Type: TABLE; Schema: public
--

CREATE TABLE public."ActivityOperationPolicy" (
    activity_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    updated_by_user_id uuid,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "ActivityOperationPolicy_permissions_check" CHECK ((permissions <@ ARRAY['ACTIVITY_READ'::text, 'ACTIVITY_REGISTRATION'::text, 'ACTIVITY_ATTENDANCE'::text, 'ACTIVITY_LIFECYCLE'::text]))
);


--
-- Name: AreaActivityAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."AreaActivityAssignment" (
    area_object_id uuid NOT NULL,
    activity_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    inherit_permissions boolean DEFAULT true NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT "AreaActivityAssignment_permissions_check" CHECK ((permissions <@ ARRAY['ACTIVITY_READ'::text, 'ACTIVITY_REGISTRATION'::text, 'ACTIVITY_ATTENDANCE'::text, 'ACTIVITY_LIFECYCLE'::text]))
);


--
-- Name: AreaServiceAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."AreaServiceAssignment" (
    assignment_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    service_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    inherit_permissions boolean DEFAULT false NOT NULL,
    CONSTRAINT "AreaServiceAssignment_permissions_check" CHECK ((permissions <@ ARRAY['SERVICE_READ'::text, 'SERVICE_REQUEST_READ'::text, 'SERVICE_REQUEST_ASSIGN'::text, 'SERVICE_REQUEST_EXECUTE'::text, 'SERVICE_SALE'::text]))
);


--
-- Name: AreaStaffAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."AreaStaffAssignment" (
    assignment_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    cruise_staff_id uuid NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone,
    assigned_by_user_id uuid NOT NULL,
    assigned_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT "AreaStaffAssignment_check" CHECK (((ends_at IS NULL) OR (ends_at > starts_at)))
);


--
-- Name: Booking; Type: TABLE; Schema: public
--

CREATE TABLE public."Booking" (
    booking_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    representative_booking_passenger_id uuid,
    booking_reference character varying(255) NOT NULL,
    booked_by_user_id uuid NOT NULL,
    booking_status public."Booking_booking_status" NOT NULL,
    agreed_fare_amount numeric(19,4) NOT NULL,
    currency character(3) NOT NULL,
    required_deposit_amount numeric(19,4) NOT NULL,
    final_payment_due_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    confirmed_at timestamp with time zone,
    cancelled_at timestamp with time zone,
    cancellation_reason text,
    settlement_onboard_account_id uuid,
    hold_expires_at timestamp with time zone,
    quote_id uuid,
    pricing_policy_version character varying(50),
    commercial_terms_snapshot jsonb,
    CONSTRAINT booking_commercial_terms_snapshot_object CHECK ((jsonb_typeof(commercial_terms_snapshot) = 'object'::text))
);


--
-- Name: COLUMN "Booking".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".booking_id IS 'khóa chính booking';


--
-- Name: COLUMN "Booking".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".cruise_id IS 'FK Cruise; nguồn chuyến đi duy nhất';


--
-- Name: COLUMN "Booking".representative_booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".representative_booking_passenger_id IS 'FK BookingPassenger thuộc cùng booking; NULL khi Draft';


--
-- Name: COLUMN "Booking".booking_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".booking_reference IS 'mã đặt chuyến duy nhất';


--
-- Name: COLUMN "Booking".booked_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".booked_by_user_id IS 'FK User đặt chuyến/đặt thay';


--
-- Name: COLUMN "Booking".booking_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".booking_status IS 'Draft, Confirmed hoặc Cancelled; độc lập với check-in';


--
-- Name: COLUMN "Booking".agreed_fare_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".agreed_fare_amount IS 'giá tour đã chốt, không phải số dư còn phải trả; thay giá phải có log';


--
-- Name: COLUMN "Booking".currency; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".currency IS 'tiền tệ booking, MVP dùng một tiền tệ thống nhất';


--
-- Name: COLUMN "Booking".required_deposit_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".required_deposit_amount IS 'mức cọc theo cấu hình đơn giản của nhóm; không mặc định quy tắc mọi hãng';


--
-- Name: COLUMN "Booking".final_payment_due_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".final_payment_due_at IS 'hạn thanh toán nếu nhóm dùng lịch trả trước chuyến';


--
-- Name: COLUMN "Booking".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".created_at IS 'thời điểm tạo';


--
-- Name: COLUMN "Booking".confirmed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".confirmed_at IS 'thời điểm đủ điều kiện xác nhận';


--
-- Name: COLUMN "Booking".cancelled_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".cancelled_at IS 'thời điểm hủy';


--
-- Name: COLUMN "Booking".cancellation_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".cancellation_reason IS 'lý do hủy';


--
-- Name: COLUMN "Booking".settlement_onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Booking".settlement_onboard_account_id IS 'ADDED: account responsible for the remaining booking fare at final settlement; same cruise, fare allocated once. NULL until an account is assigned or if booking is fully handled before sailing.';


--
-- Name: BookingAccountSetup; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingAccountSetup" (
    user_id uuid NOT NULL,
    token_hash character varying(64),
    expires_at timestamp with time zone,
    activated_at timestamp with time zone
);


--
-- Name: BookingContract; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingContract" (
    booking_contract_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    contract_reference character varying(255) NOT NULL,
    document_reference character varying(255) NOT NULL,
    accepted_by_booking_passenger_id uuid,
    accepted_at timestamp with time zone,
    status public."BookingContract_status" NOT NULL
);


--
-- Name: COLUMN "BookingContract".booking_contract_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".booking_contract_id IS 'khóa chính thỏa thuận booking';


--
-- Name: COLUMN "BookingContract".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".booking_id IS 'FK Booking';


--
-- Name: COLUMN "BookingContract".contract_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".contract_reference IS 'mã thỏa thuận';


--
-- Name: COLUMN "BookingContract".document_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".document_reference IS 'bản điều khoản/tệp đã lưu';


--
-- Name: COLUMN "BookingContract".accepted_by_booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".accepted_by_booking_passenger_id IS 'FK BookingPassenger thuộc booking';


--
-- Name: COLUMN "BookingContract".accepted_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".accepted_at IS 'thời điểm xác nhận đồng ý';


--
-- Name: COLUMN "BookingContract".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingContract".status IS 'Draft, Accepted hoặc Cancelled';


--
-- Name: BookingEmailOutbox; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingEmailOutbox" (
    event_key character varying(255) NOT NULL,
    booking_id uuid NOT NULL,
    recipient character varying(255) NOT NULL,
    subject character varying(255) NOT NULL,
    body text NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    sent_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: BookingFareBenefitSnapshot; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingFareBenefitSnapshot" (
    snapshot_benefit_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    source_benefit_id uuid NOT NULL,
    inclusion character varying(25) NOT NULL,
    onboard_activity_id uuid,
    shore_excursion_id uuid,
    service_id uuid,
    quantity_limit integer,
    eligibility text NOT NULL,
    resource_name character varying(250) NOT NULL,
    occurrence_bindings jsonb NOT NULL,
    usage_unit character varying(30),
    usage_policy character varying(20),
    service_unit_code character varying(30),
    requires_reservation boolean,
    usage_starts_at timestamp with time zone,
    usage_ends_at timestamp with time zone,
    entitlement_granted_at timestamp with time zone,
    CONSTRAINT "BookingFareBenefitSnapshot_check" CHECK ((num_nonnulls(onboard_activity_id, shore_excursion_id, service_id) = 1)),
    CONSTRAINT fare_snapshot_grant_inclusion CHECK (((entitlement_granted_at IS NULL) OR ((inclusion)::text = ANY ((ARRAY['INCLUDED'::character varying, 'LIMITED_INCLUDED'::character varying])::text[])))),
    CONSTRAINT fare_snapshot_usage_window_pair CHECK ((((usage_starts_at IS NULL) AND (usage_ends_at IS NULL)) OR ((usage_starts_at IS NOT NULL) AND (usage_ends_at IS NOT NULL) AND (usage_starts_at < usage_ends_at))))
);


--
-- Name: BookingFareSnapshot; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingFareSnapshot" (
    booking_passenger_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    offer_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    price_revision_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    logical_category character varying(100) NOT NULL,
    cabin_type character varying(30) NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency_code character varying(3) NOT NULL,
    price_unit character varying(10) NOT NULL,
    template_name character varying(200) NOT NULL,
    template_description text,
    purchased_at timestamp with time zone NOT NULL,
    logical_category_id uuid,
    cabin_mapping_id uuid,
    physical_cabin_ids jsonb,
    CONSTRAINT "BookingFareSnapshot_check" CHECK ((((currency_code)::text = 'USD'::text) OR (((currency_code)::text = 'VND'::text) AND (amount = trunc(amount))))),
    CONSTRAINT "BookingFareSnapshot_price_unit_check" CHECK (((price_unit)::text = 'PERSON'::text))
);


--
-- Name: BookingPassenger; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingPassenger" (
    booking_passenger_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    participation_status public."BookingPassenger_participation_status" NOT NULL,
    requested_cabin_category character varying(255),
    cabin_selection_mode character varying(20),
    cabin_group_key character varying(100),
    fare_offer_id uuid,
    fare_price_revision_id uuid,
    fare_template_version_id uuid,
    fare_cabin_category character varying(30),
    fare_selection_payload jsonb,
    CONSTRAINT booking_passenger_cabin_mode CHECK (((cabin_selection_mode IS NULL) OR ((cabin_selection_mode)::text = ANY ((ARRAY['PHYSICAL_CABIN'::character varying, 'CATEGORY_HOLD'::character varying])::text[])))),
    CONSTRAINT booking_passenger_fare_selection_complete CHECK ((((fare_offer_id IS NULL) AND (fare_price_revision_id IS NULL) AND (fare_template_version_id IS NULL) AND (fare_cabin_category IS NULL) AND (fare_selection_payload IS NULL) AND ((cabin_selection_mode)::text IS DISTINCT FROM 'CATEGORY_HOLD'::text)) OR ((fare_offer_id IS NOT NULL) AND (fare_price_revision_id IS NOT NULL) AND (fare_template_version_id IS NOT NULL) AND (fare_cabin_category IS NOT NULL) AND (fare_selection_payload IS NOT NULL) AND (cabin_group_key IS NOT NULL) AND (cabin_selection_mode IS NOT NULL) AND ((cabin_selection_mode)::text = ANY ((ARRAY['PHYSICAL_CABIN'::character varying, 'CATEGORY_HOLD'::character varying])::text[])))))
);


--
-- Name: COLUMN "BookingPassenger".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingPassenger".booking_passenger_id IS 'khóa chính quan hệ một người đi trong booking';


--
-- Name: COLUMN "BookingPassenger".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingPassenger".booking_id IS 'FK Booking';


--
-- Name: COLUMN "BookingPassenger".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingPassenger".passenger_id IS 'FK Passenger; UNIQUE với booking_id';


--
-- Name: COLUMN "BookingPassenger".participation_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingPassenger".participation_status IS 'Active hoặc Cancelled';


--
-- Name: COLUMN "BookingPassenger".requested_cabin_category; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingPassenger".requested_cabin_category IS 'hạng phòng khách yêu cầu, nếu chưa gán phòng cụ thể';


--
-- Name: BookingPassengerPackage; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingPassengerPackage" (
    booking_passenger_id uuid NOT NULL,
    tour_package_id uuid NOT NULL,
    assigned_at timestamp with time zone NOT NULL,
    agreed_price numeric(19,4) NOT NULL,
    currency character(3) NOT NULL,
    CONSTRAINT "BookingPassengerPackage_agreed_price_check" CHECK ((agreed_price >= (0)::numeric))
);


--
-- Name: TABLE "BookingPassengerPackage"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."BookingPassengerPackage" IS 'ADDED: MVP chooses one package per booking passenger. Upgrades are an update subject to business rules; package versioning is not added.';


--
-- Name: COLUMN "BookingPassengerPackage".agreed_price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."BookingPassengerPackage".agreed_price IS 'Price snapshot; clarify whether included in agreed_fare_amount to prevent duplicate charges.';


--
-- Name: BookingQuote; Type: TABLE; Schema: public
--

CREATE TABLE public."BookingQuote" (
    quote_id uuid DEFAULT gen_random_uuid() NOT NULL,
    quote_code character varying(50) NOT NULL,
    cruise_id uuid NOT NULL,
    user_id uuid,
    policy_version character varying(50) NOT NULL,
    currency character varying(3) DEFAULT 'USD'::character varying NOT NULL,
    subtotal_amount numeric(19,4) NOT NULL,
    taxes_and_fees_amount numeric(19,4) DEFAULT 0.0000 NOT NULL,
    total_amount numeric(19,4) NOT NULL,
    deposit_amount numeric(19,4) NOT NULL,
    payment_plan character varying(30) DEFAULT 'DEPOSIT'::character varying NOT NULL,
    final_payment_due_at timestamp with time zone NOT NULL,
    fingerprint character varying(128) NOT NULL,
    quote_payload_json text,
    status character varying(30) DEFAULT 'ACTIVE'::character varying NOT NULL,
    issued_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    guest_token character varying(128),
    commercial_terms_fingerprint character varying(64)
);


--
-- Name: Cabin; Type: TABLE; Schema: public
--

CREATE TABLE public."Cabin" (
    cabin_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    deck_id uuid NOT NULL,
    cabin_number character varying(10) NOT NULL,
    cabin_type public."Cabin_cabin_type" NOT NULL,
    capacity integer NOT NULL,
    status public."Cabin_status" NOT NULL,
    is_accessible boolean NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    model_position_x double precision,
    model_position_y double precision,
    model_position_z double precision,
    model_rotation_x double precision,
    model_rotation_y double precision,
    model_rotation_z double precision,
    model_width double precision,
    model_height double precision,
    model_depth double precision,
    minimum_occupancy integer DEFAULT 1 NOT NULL,
    bed_count integer,
    bed_configuration character varying(100),
    area_square_meters numeric(8,2),
    balcony_area_square_meters numeric(8,2),
    location_code character varying(30),
    has_balcony boolean DEFAULT false NOT NULL,
    has_connecting_door boolean DEFAULT false NOT NULL,
    is_family_cabin boolean DEFAULT false NOT NULL,
    has_bathtub boolean DEFAULT false NOT NULL,
    has_separate_living_area boolean DEFAULT false NOT NULL,
    room_name character varying(150),
    CONSTRAINT "Cabin_capacity_check" CHECK ((capacity > 0)),
    CONSTRAINT cabin_area_check CHECK ((((area_square_meters IS NULL) OR (area_square_meters > (0)::numeric)) AND ((balcony_area_square_meters IS NULL) OR (balcony_area_square_meters >= (0)::numeric)))),
    CONSTRAINT cabin_balcony_type_check CHECK (((NOT has_balcony) OR (cabin_type = 'BALCONY'::public."Cabin_cabin_type") OR (cabin_type = 'SUITE'::public."Cabin_cabin_type"))),
    CONSTRAINT cabin_bed_count_check CHECK (((bed_count IS NULL) OR (bed_count > 0))),
    CONSTRAINT cabin_occupancy_range_check CHECK (((minimum_occupancy > 0) AND (minimum_occupancy <= capacity)))
);


--
-- Name: COLUMN "Cabin".cabin_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".cabin_id IS 'Khóa chính';


--
-- Name: COLUMN "Cabin".ship_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".ship_id IS 'BR-CAB-01';


--
-- Name: COLUMN "Cabin".deck_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".deck_id IS 'BR-CAB-02';


--
-- Name: COLUMN "Cabin".cabin_number; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".cabin_number IS 'Đặc tả ghi UNIQUE toàn bảng, nhưng BR-CAB-03 chỉ yêu cầu duy nhất trong cùng tàu';


--
-- Name: COLUMN "Cabin".cabin_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".cabin_type IS 'Chuẩn hóa chuỗi viết hoa, không dấu cách';


--
-- Name: COLUMN "Cabin".capacity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".capacity IS 'BR-CAB-04';


--
-- Name: COLUMN "Cabin".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".status IS 'Xem lưu ý về OCCUPIED bên dưới';


--
-- Name: COLUMN "Cabin".is_accessible; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".is_accessible IS 'Cabin dành cho người khuyết tật';


--
-- Name: COLUMN "Cabin".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".created_at IS 'Hệ thống sinh';


--
-- Name: COLUMN "Cabin".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cabin".updated_at IS 'Đặc tả ghi update_at, thống nhất thành updated_at';


--
-- Name: CabinAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."CabinAssignment" (
    cabin_assignment_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    cabin_id uuid NOT NULL,
    valid_from timestamp with time zone NOT NULL,
    valid_to timestamp with time zone,
    assigned_by_user_id uuid NOT NULL,
    change_reason text,
    CONSTRAINT "CabinAssignment_check" CHECK (((valid_to IS NULL) OR (valid_to >= valid_from)))
);


--
-- Name: COLUMN "CabinAssignment".cabin_assignment_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".cabin_assignment_id IS 'khóa chính một lần gán phòng';


--
-- Name: COLUMN "CabinAssignment".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".booking_passenger_id IS 'FK BookingPassenger';


--
-- Name: COLUMN "CabinAssignment".cabin_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".cabin_id IS 'FK Cabin thuộc tàu/chuyến phù hợp';


--
-- Name: COLUMN "CabinAssignment".valid_from; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".valid_from IS 'bắt đầu hiệu lực';


--
-- Name: COLUMN "CabinAssignment".valid_to; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".valid_to IS 'kết thúc hiệu lực; NULL là mapping hiện hành';


--
-- Name: COLUMN "CabinAssignment".assigned_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".assigned_by_user_id IS 'FK User gán/đổi phòng';


--
-- Name: COLUMN "CabinAssignment".change_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CabinAssignment".change_reason IS 'lý do thay đổi nếu có';


--
-- Name: CatalogTranslation; Type: TABLE; Schema: public
--

CREATE TABLE public."CatalogTranslation" (
    entity_kind character varying(30) NOT NULL,
    entity_code character varying(50) NOT NULL,
    locale character varying(16) NOT NULL,
    display_name character varying(250) NOT NULL,
    description text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "CatalogTranslation_entity_kind_check" CHECK (((entity_kind)::text = ANY ((ARRAY['SERVICE_CATEGORY'::character varying, 'SERVICE'::character varying, 'ACTIVITY'::character varying, 'PACKAGE'::character varying, 'POLICY'::character varying, 'SHORE_TOUR'::character varying])::text[]))),
    CONSTRAINT "CatalogTranslation_locale_check" CHECK (((locale)::text ~ '^[a-z]{2}(-[A-Z]{2})?$'::text))
);


--
-- Name: Charge; Type: TABLE; Schema: public
--

CREATE TABLE public."Charge" (
    charge_id uuid NOT NULL,
    transaction_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    source_type character varying(255) NOT NULL,
    source_reference_id uuid NOT NULL,
    quantity numeric(12,3),
    unit_price numeric(19,4),
    gross_amount numeric(19,4),
    discount_amount numeric(19,4),
    net_amount numeric(19,4) NOT NULL,
    charged_at timestamp with time zone NOT NULL,
    created_by_user_id uuid,
    note character varying(500),
    tax_amount numeric(19,4) NOT NULL,
    CONSTRAINT "Charge_discount_amount_check" CHECK (((discount_amount IS NULL) OR (discount_amount >= (0)::numeric))),
    CONSTRAINT "Charge_gross_amount_check" CHECK (((gross_amount IS NULL) OR (gross_amount >= (0)::numeric))),
    CONSTRAINT "Charge_net_amount_check" CHECK ((net_amount >= (0)::numeric)),
    CONSTRAINT "Charge_quantity_check" CHECK (((quantity IS NULL) OR (quantity > (0)::numeric))),
    CONSTRAINT "Charge_tax_amount_check" CHECK ((tax_amount >= (0)::numeric)),
    CONSTRAINT "Charge_unit_price_check" CHECK (((unit_price IS NULL) OR (unit_price >= (0)::numeric)))
);


--
-- Name: TABLE "Charge"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."Charge" IS 'SourceType + SourceReferenceId is polymorphic; resolve in service, NOT a database FK. Original charge remains non-negative. Reversal is a signed ledger VOID/ADJUSTMENT entry; RefundLine.reversal_charge_id is optional and unused under this convention. net_amount = gross_amount - discount_amount + tax_amount.';


--
-- Name: COLUMN "Charge".charge_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".charge_id IS 'Mã khoản phí.';


--
-- Name: COLUMN "Charge".transaction_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".transaction_id IS 'Transaction loại CHARGE tương ứng.';


--
-- Name: COLUMN "Charge".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".passenger_id IS 'Người thực tế sử dụng.';


--
-- Name: COLUMN "Charge".source_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".source_type IS 'SERVICE/PRODUCT/ACTIVITY.';


--
-- Name: COLUMN "Charge".source_reference_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".source_reference_id IS 'ID của dữ liệu nguồn.';


--
-- Name: COLUMN "Charge".quantity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".quantity IS 'Số lượng.';


--
-- Name: COLUMN "Charge".unit_price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".unit_price IS 'Đơn giá.';


--
-- Name: COLUMN "Charge".gross_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".gross_amount IS 'Tổng trước giảm trừ.';


--
-- Name: COLUMN "Charge".discount_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".discount_amount IS 'Giảm giá/quyền lợi.';


--
-- Name: COLUMN "Charge".net_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".net_amount IS 'Số thực tế ghi account.';


--
-- Name: COLUMN "Charge".charged_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".charged_at IS 'Thời điểm phát sinh.';


--
-- Name: COLUMN "Charge".created_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".created_by_user_id IS 'Người ghi nhận.';


--
-- Name: COLUMN "Charge".note; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".note IS 'Ghi chú.';


--
-- Name: COLUMN "Charge".tax_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Charge".tax_amount IS 'ADDED: InvoiceLine requires a source tax amount; net_amount includes tax.';


--
-- Name: ChargeDispute; Type: TABLE; Schema: public
--

CREATE TABLE public."ChargeDispute" (
    charge_dispute_id uuid NOT NULL,
    charge_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    disputed_amount numeric(19,4) NOT NULL,
    reason_code public."ChargeDispute_reason_code" NOT NULL,
    description character varying(1000) NOT NULL,
    status public."ChargeDispute_status" NOT NULL,
    reported_at timestamp with time zone NOT NULL,
    assigned_to_user_id uuid,
    resolution_type public."ChargeDispute_resolution_type",
    resolution_note character varying(1000),
    approved_amount numeric(19,4),
    resolution_transaction_id uuid,
    resolved_by_user_id uuid,
    resolved_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT "ChargeDispute_disputed_amount_check" CHECK ((disputed_amount > (0)::numeric))
);


--
-- Name: COLUMN "ChargeDispute".charge_dispute_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".charge_dispute_id IS 'Mã hồ sơ tranh chấp.';


--
-- Name: COLUMN "ChargeDispute".charge_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".charge_id IS 'Khoản phí bị tranh chấp.';


--
-- Name: COLUMN "ChargeDispute".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".passenger_id IS 'Hành khách gửi yêu cầu.';


--
-- Name: COLUMN "ChargeDispute".disputed_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".disputed_amount IS 'Số tiền đang tranh chấp.';


--
-- Name: COLUMN "ChargeDispute".reason_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".reason_code IS 'Nhóm lý do.';


--
-- Name: COLUMN "ChargeDispute".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".description IS 'Nội dung phản ánh.';


--
-- Name: COLUMN "ChargeDispute".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".status IS 'OPEN, UNDER_REVIEW, RESOLVED, REJECTED, CANCELLED.';


--
-- Name: COLUMN "ChargeDispute".reported_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".reported_at IS 'Thời điểm tiếp nhận.';


--
-- Name: COLUMN "ChargeDispute".assigned_to_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".assigned_to_user_id IS 'Người phụ trách.';


--
-- Name: COLUMN "ChargeDispute".resolution_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".resolution_type IS 'Kết luận/hành động được xác định sau khi xử lý dispute.';


--
-- Name: COLUMN "ChargeDispute".resolution_note; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".resolution_note IS 'Giải thích kết quả.';


--
-- Name: COLUMN "ChargeDispute".approved_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".approved_amount IS 'Số tiền được chấp nhận điều chỉnh.';


--
-- Name: COLUMN "ChargeDispute".resolution_transaction_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".resolution_transaction_id IS 'Ledger transaction dùng để đảo/điều chỉnh Charge nếu có.';


--
-- Name: COLUMN "ChargeDispute".resolved_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".resolved_by_user_id IS 'Người chốt xử lý.';


--
-- Name: COLUMN "ChargeDispute".resolved_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".resolved_at IS 'Thời điểm hoàn tất.';


--
-- Name: COLUMN "ChargeDispute".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "ChargeDispute".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ChargeDispute".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: CheckinStep; Type: TABLE; Schema: public
--

CREATE TABLE public."CheckinStep" (
    checkin_step_id uuid NOT NULL,
    cruise_checkin_id uuid NOT NULL,
    step_code public."CheckinStep_step_code" NOT NULL,
    is_required boolean NOT NULL,
    status public."CheckinStep_status" NOT NULL,
    checked_by_user_id uuid,
    checked_at timestamp with time zone,
    review_note text
);


--
-- Name: COLUMN "CheckinStep".checkin_step_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".checkin_step_id IS 'khóa chính một bước kiểm tra';


--
-- Name: COLUMN "CheckinStep".cruise_checkin_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".cruise_checkin_id IS 'FK CruiseCheckin';


--
-- Name: COLUMN "CheckinStep".step_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".step_code IS 'Identity, Document, EmergencyContact hoặc PaymentEligibility';


--
-- Name: COLUMN "CheckinStep".is_required; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".is_required IS 'bắt buộc theo cấu hình chuyến';


--
-- Name: COLUMN "CheckinStep".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".status IS 'Pending, Accepted hoặc NeedsReview';


--
-- Name: COLUMN "CheckinStep".checked_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".checked_by_user_id IS 'FK User xác nhận nếu cần nhân viên';


--
-- Name: COLUMN "CheckinStep".checked_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".checked_at IS 'thời điểm kiểm tra';


--
-- Name: COLUMN "CheckinStep".review_note; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CheckinStep".review_note IS 'lý do cần bổ sung';


--
-- Name: CommercialPolicyCatalog; Type: TABLE; Schema: public
--

CREATE TABLE public."CommercialPolicyCatalog" (
    policy_id uuid DEFAULT gen_random_uuid() NOT NULL,
    policy_code character varying(50) NOT NULL,
    policy_name character varying(200) NOT NULL,
    policy_group character varying(100) NOT NULL,
    description text NOT NULL,
    status character varying(20) DEFAULT 'DRAFT'::character varying NOT NULL,
    effective_from timestamp with time zone,
    approved_by uuid,
    approved_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "CommercialPolicyCatalog_check" CHECK ((((status)::text <> 'APPROVED'::text) OR ((approved_by IS NOT NULL) AND (approved_at IS NOT NULL) AND (effective_from IS NOT NULL)))),
    CONSTRAINT "CommercialPolicyCatalog_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'APPROVED'::character varying, 'RETIRED'::character varying])::text[])))
);


--
-- Name: Cruise; Type: TABLE; Schema: public
--

CREATE TABLE public."Cruise" (
    cruise_id uuid NOT NULL,
    cruise_code character varying(20) NOT NULL,
    cruise_name character varying(150) NOT NULL,
    ship_id uuid,
    cruise_type public."Cruise_cruise_type" NOT NULL,
    departure_datetime timestamp with time zone NOT NULL,
    return_datetime timestamp with time zone NOT NULL,
    departure_port_id uuid NOT NULL,
    return_port_id uuid NOT NULL,
    status public."Cruise_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    source_trip_id uuid,
    source_version_id uuid,
    revision bigint DEFAULT 1 NOT NULL,
    stopped_at timestamp with time zone,
    stopped_by_user_id uuid,
    stop_reason text,
    stop_evidence text,
    stop_scope character varying(50),
    stop_event_identity character varying(100),
    source_version_revision bigint,
    sale_scope character varying(30),
    opened_for_sale_at timestamp with time zone,
    opened_for_sale_by uuid,
    sale_event_identity character varying(100),
    actual_departure_datetime timestamp with time zone,
    actual_return_datetime timestamp with time zone,
    departure_actor_id uuid,
    completion_actor_id uuid,
    closure_notes text,
    itinerary_mode character varying(12) DEFAULT 'FIXED'::character varying NOT NULL,
    planned_scope character varying(20),
    booking_opens_at timestamp with time zone,
    booking_closes_at timestamp with time zone,
    guidance_opens_at timestamp with time zone,
    guidance_closes_at timestamp with time zone,
    preparation_coordinator_id uuid,
    sale_approval_fingerprint character varying(64),
    base_currency character(3) DEFAULT 'USD'::bpchar NOT NULL,
    expected_passenger_count integer,
    operating_budget_vnd numeric(18,0),
    sale_currency character varying(3) DEFAULT 'USD'::character varying NOT NULL,
    CONSTRAINT "Cruise_check" CHECK ((return_datetime > departure_datetime)),
    CONSTRAINT "Cruise_itinerary_mode_check" CHECK (((itinerary_mode)::text = ANY ((ARRAY['FIXED'::character varying, 'CUSTOM'::character varying])::text[]))),
    CONSTRAINT "Cruise_planned_scope_check" CHECK (((planned_scope)::text = ANY ((ARRAY['DOMESTIC'::character varying, 'INTERNATIONAL'::character varying])::text[]))),
    CONSTRAINT "Cruise_sale_currency_check" CHECK (((sale_currency)::text = ANY ((ARRAY['VND'::character varying, 'USD'::character varying])::text[]))),
    CONSTRAINT ck_cruise_source_pair CHECK (((source_trip_id IS NULL) = (source_version_id IS NULL))),
    CONSTRAINT cruise_booking_window CHECK (((booking_opens_at IS NULL) OR (booking_closes_at IS NULL) OR ((booking_opens_at < booking_closes_at) AND (booking_closes_at < departure_datetime)))),
    CONSTRAINT cruise_expected_passenger_count_positive CHECK ((expected_passenger_count > 0)),
    CONSTRAINT cruise_guidance_window CHECK (((guidance_opens_at IS NULL) OR (guidance_closes_at IS NULL) OR ((guidance_opens_at < guidance_closes_at) AND (guidance_closes_at <= departure_datetime)))),
    CONSTRAINT cruise_operating_budget_positive CHECK ((operating_budget_vnd > (0)::numeric))
);


--
-- Name: COLUMN "Cruise".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".cruise_id IS 'Khóa chính';


--
-- Name: COLUMN "Cruise".cruise_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".cruise_code IS 'Mã chuyến';


--
-- Name: COLUMN "Cruise".cruise_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".cruise_name IS 'Tên chuyến';


--
-- Name: COLUMN "Cruise".ship_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".ship_id IS 'Đặc tả ghi bắt buộc, nhưng luồng gán tàu diễn ra sau khi tạo; cho phép NULL khi DRAFT';


--
-- Name: COLUMN "Cruise".cruise_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".cruise_type IS 'Đặc tả viết lẫn MULTI-DAYS và MULTI_DAYS, thống nhất MULTI_DAYS';


--
-- Name: COLUMN "Cruise".departure_datetime; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".departure_datetime IS 'Giờ khởi hành';


--
-- Name: COLUMN "Cruise".return_datetime; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".return_datetime IS 'BR-CRUISE-01';


--
-- Name: COLUMN "Cruise".departure_port_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".departure_port_id IS 'Cảng đi';


--
-- Name: COLUMN "Cruise".return_port_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".return_port_id IS 'Cảng về, được phép trùng cảng đi (chuyến vòng)';


--
-- Name: COLUMN "Cruise".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".status IS 'Xem mục 3';


--
-- Name: COLUMN "Cruise".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".created_at IS 'Hệ thống sinh';


--
-- Name: COLUMN "Cruise".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".updated_at IS 'Hệ thống sinh';


--
-- Name: COLUMN "Cruise".actual_departure_datetime; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".actual_departure_datetime IS 'Thời điểm khởi hành thực tế của chuyến đi (ghi nhận khi bấm Start sau khi vượt qua Departure Gate)';


--
-- Name: COLUMN "Cruise".actual_return_datetime; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Cruise".actual_return_datetime IS 'Thời điểm kết thúc thực tế của chuyến đi (ghi nhận khi bấm Complete sau khi kiểm tra Checklist đóng chuyến)';


--
-- Name: CruiseAuditEvent; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseAuditEvent" (
    event_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    event_type character varying(50) NOT NULL,
    event_identity character varying(100) NOT NULL,
    actor_id uuid,
    actor_username character varying(100),
    actor_role character varying(100),
    required_permission character varying(100),
    scope character varying(50) DEFAULT 'WHOLE_CRUISE'::character varying NOT NULL,
    before_digest text,
    after_digest text,
    reason text,
    evidence text,
    fingerprint character varying(100),
    source_version_id uuid,
    revision bigint,
    "timestamp" timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: CruiseServiceLocationRequest; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseServiceLocationRequest" (
    cruise_id uuid NOT NULL,
    service_id uuid NOT NULL,
    deck_id uuid NOT NULL,
    requested_by uuid NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    note character varying(500) NOT NULL,
    status character varying(20) NOT NULL,
    reviewed_by uuid,
    review_note character varying(500),
    revision bigint DEFAULT 1 NOT NULL,
    CONSTRAINT "CruiseServiceLocationRequest_status_check" CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'CONFIRMED'::character varying, 'RETURNED'::character varying])::text[])))
);


--
-- Name: Deck; Type: TABLE; Schema: public
--

CREATE TABLE public."Deck" (
    deck_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    deck_number integer NOT NULL,
    deck_name character varying(50),
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    model_position_x double precision,
    model_position_y double precision,
    model_position_z double precision,
    model_rotation_x double precision,
    model_rotation_y double precision,
    model_rotation_z double precision,
    price_multiplier numeric(5,2) DEFAULT 1.00 NOT NULL,
    service_level boolean DEFAULT false NOT NULL,
    model_metadata_json text,
    CONSTRAINT deck_number_kind_check CHECK (((service_level AND (deck_number <= 0)) OR ((NOT service_level) AND (deck_number > 0))))
);


--
-- Name: COLUMN "Deck".deck_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Deck".deck_id IS 'Khóa chính';


--
-- Name: COLUMN "Deck".ship_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Deck".ship_id IS 'Boong thuộc đúng một tàu';


--
-- Name: COLUMN "Deck".deck_number; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Deck".deck_number IS 'Số boong; không lớn hơn ships.total_decks';


--
-- Name: COLUMN "Deck".deck_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Deck".deck_name IS 'Tên hiển thị';


--
-- Name: COLUMN "Deck".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Deck".created_at IS 'Hệ thống sinh';


--
-- Name: COLUMN "Deck".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Deck".updated_at IS 'Hệ thống sinh';


--
-- Name: DeckServiceAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."DeckServiceAssignment" (
    assignment_id uuid NOT NULL,
    deck_id uuid NOT NULL,
    service_id uuid NOT NULL,
    created_at timestamp with time zone NOT NULL
);


--
-- Name: Service; Type: TABLE; Schema: public
--

CREATE TABLE public."Service" (
    service_id uuid NOT NULL,
    service_code character varying(50) NOT NULL,
    service_name character varying(200) NOT NULL,
    description character varying(1000),
    service_type character varying(50) NOT NULL,
    price numeric(19,4),
    currency_code character(3),
    capacity integer,
    status public."Service_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    service_category_id uuid,
    unit_code character varying(30),
    can_sell_independently boolean DEFAULT true NOT NULL,
    can_buy_pre_cruise boolean DEFAULT true NOT NULL,
    can_buy_onboard boolean DEFAULT true NOT NULL,
    requires_schedule boolean DEFAULT false NOT NULL,
    has_allowance boolean DEFAULT false NOT NULL,
    applicability_scope character varying(20) DEFAULT 'PASSENGER'::character varying NOT NULL,
    requires_staff boolean DEFAULT false NOT NULL,
    duration_minutes integer,
    advance_notice_minutes integer,
    minimum_age integer,
    maximum_age integer,
    usage_terms text,
    cancellation_terms text,
    pre_cruise_usage_policy character varying(20) DEFAULT 'UNLIMITED'::character varying NOT NULL,
    pre_cruise_usage_limit integer,
    usage_time_zone character varying(100) DEFAULT 'Asia/Ho_Chi_Minh'::character varying NOT NULL,
    operating_periods jsonb,
    default_required_staff integer DEFAULT 1 NOT NULL,
    operating_windows jsonb,
    CONSTRAINT "Service_capacity_check" CHECK (((capacity IS NULL) OR (capacity > 0))),
    CONSTRAINT "Service_check" CHECK (((price IS NULL) OR (currency_code IS NOT NULL))),
    CONSTRAINT "Service_default_required_staff_check" CHECK ((default_required_staff >= 1)),
    CONSTRAINT "Service_price_check" CHECK (((price IS NULL) OR (price >= (0)::numeric))),
    CONSTRAINT service_advance_notice_check CHECK (((advance_notice_minutes IS NULL) OR (advance_notice_minutes >= 0))),
    CONSTRAINT service_age_range_check CHECK (((minimum_age IS NULL) OR (maximum_age IS NULL) OR (maximum_age >= minimum_age))),
    CONSTRAINT service_applicability_scope_check CHECK (((applicability_scope)::text = ANY ((ARRAY['PASSENGER'::character varying, 'CABIN'::character varying, 'BOOKING'::character varying, 'GROUP'::character varying])::text[]))),
    CONSTRAINT service_duration_check CHECK (((duration_minutes IS NULL) OR (duration_minutes > 0))),
    CONSTRAINT service_operating_windows_array CHECK (((operating_windows IS NULL) OR (jsonb_typeof(operating_windows) = 'array'::text))),
    CONSTRAINT service_usage_policy_check CHECK (((((pre_cruise_usage_policy)::text = 'UNLIMITED'::text) AND (pre_cruise_usage_limit IS NULL)) OR (((pre_cruise_usage_policy)::text = ANY ((ARRAY['PER_DAY'::character varying, 'PER_CRUISE'::character varying])::text[])) AND (pre_cruise_usage_limit IS NOT NULL) AND (pre_cruise_usage_limit > 0))))
);


--
-- Name: COLUMN "Service".service_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".service_id IS 'Mã dịch vụ.';


--
-- Name: COLUMN "Service".service_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".service_code IS 'Mã định danh nghiệp vụ của dịch vụ.';


--
-- Name: COLUMN "Service".service_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".service_name IS 'Tên dịch vụ.';


--
-- Name: COLUMN "Service".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".description IS 'Mô tả dịch vụ.';


--
-- Name: COLUMN "Service".service_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".service_type IS 'Loại dịch vụ.';


--
-- Name: COLUMN "Service".price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".price IS 'Giá dịch vụ nếu có tính phí.';


--
-- Name: COLUMN "Service".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".currency_code IS 'Đơn vị tiền tệ của Price.';


--
-- Name: COLUMN "Service".capacity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".capacity IS 'Số lượng tối đa có thể phục vụ tại cùng thời điểm nếu dịch vụ có giới hạn.';


--
-- Name: COLUMN "Service".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".status IS 'Trạng thái cung cấp dịch vụ.';


--
-- Name: COLUMN "Service".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Service".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Service".updated_at IS 'Thời điểm cập nhật gần nhất.';


--
-- Name: CruiseAvailablePackageService; Type: VIEW; Schema: public
--

CREATE VIEW public."CruiseAvailablePackageService" AS
 SELECT DISTINCT c.cruise_id,
    s.service_id
   FROM ((((public."Cruise" c
     JOIN public."Deck" d USING (ship_id))
     JOIN public."DeckServiceAssignment" a USING (deck_id))
     JOIN public."Service" s USING (service_id))
     LEFT JOIN public."CruiseServiceLocationRequest" r ON (((r.cruise_id = c.cruise_id) AND (r.service_id = s.service_id))))
  WHERE ((s.status = 'ACTIVE'::public."Service_status") AND ((r.service_id IS NULL) OR (((r.status)::text = 'CONFIRMED'::text) AND (d.deck_id = r.deck_id))));


--
-- Name: CruiseCheckin; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseCheckin" (
    cruise_checkin_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    checkin_status public."CruiseCheckin_checkin_status" NOT NULL,
    identity_document_snapshot jsonb,
    emergency_contact_name character varying(255),
    emergency_contact_phone character varying(255),
    location_tracking_allowed boolean NOT NULL,
    location_sharing_allowed boolean NOT NULL,
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    boarding_ready_at timestamp with time zone,
    boarding_block_reason text
);


--
-- Name: COLUMN "CruiseCheckin".cruise_checkin_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".cruise_checkin_id IS 'khóa chính hồ sơ check-in';


--
-- Name: COLUMN "CruiseCheckin".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".booking_passenger_id IS 'FK BookingPassenger; UNIQUE, suy ra Passenger/Booking/Cruise';


--
-- Name: COLUMN "CruiseCheckin".checkin_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".checkin_status IS 'NotStarted, InProgress, NeedsReview, Completed hoặc BoardingReady';


--
-- Name: COLUMN "CruiseCheckin".identity_document_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".identity_document_snapshot IS 'một bộ tên/ngày sinh/giấy tờ được xác nhận theo lần đi; không chứa danh sách giấy tờ';


--
-- Name: COLUMN "CruiseCheckin".emergency_contact_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".emergency_contact_name IS 'người liên hệ khẩn cấp chính cho chuyến';


--
-- Name: COLUMN "CruiseCheckin".emergency_contact_phone; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".emergency_contact_phone IS 'số liên hệ khẩn cấp';


--
-- Name: COLUMN "CruiseCheckin".location_tracking_allowed; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".location_tracking_allowed IS 'cho phép demo định vị nếu chức năng được sử dụng';


--
-- Name: COLUMN "CruiseCheckin".location_sharing_allowed; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".location_sharing_allowed IS 'cho phép hiển thị vị trí cho nhóm được phân quyền; không lưu danh sách ID';


--
-- Name: COLUMN "CruiseCheckin".started_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".started_at IS 'bắt đầu check-in';


--
-- Name: COLUMN "CruiseCheckin".completed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".completed_at IS 'hoàn tất checklist, chưa đồng nghĩa đã lên tàu';


--
-- Name: COLUMN "CruiseCheckin".boarding_ready_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".boarding_ready_at IS 'đủ điều kiện phát QR/credential';


--
-- Name: COLUMN "CruiseCheckin".boarding_block_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckin".boarding_block_reason IS 'lý do chưa đủ điều kiện';


--
-- Name: CruiseCheckout; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseCheckout" (
    cruise_checkout_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    final_settlement_id uuid,
    checkout_status public."CruiseCheckout_checkout_status" NOT NULL,
    requested_at timestamp with time zone,
    cabin_released_at timestamp with time zone,
    exit_verified_by_user_id uuid,
    completed_at timestamp with time zone,
    block_reason text
);


--
-- Name: COLUMN "CruiseCheckout".cruise_checkout_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".cruise_checkout_id IS 'khóa chính check-out';


--
-- Name: COLUMN "CruiseCheckout".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".booking_passenger_id IS 'FK BookingPassenger; UNIQUE';


--
-- Name: COLUMN "CruiseCheckout".final_settlement_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".final_settlement_id IS 'FK FinalSettlement; chỉ tham chiếu, không sao chép số tiền/financial clearance';


--
-- Name: COLUMN "CruiseCheckout".checkout_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".checkout_status IS 'NotStarted, InProgress, Blocked hoặc Completed';


--
-- Name: COLUMN "CruiseCheckout".requested_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".requested_at IS 'bắt đầu check-out';


--
-- Name: COLUMN "CruiseCheckout".cabin_released_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".cabin_released_at IS 'thời điểm trả phòng, độc lập với thanh toán';


--
-- Name: COLUMN "CruiseCheckout".exit_verified_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".exit_verified_by_user_id IS 'FK User cho phép rời tàu theo quy trình demo';


--
-- Name: COLUMN "CruiseCheckout".completed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".completed_at IS 'hoàn tất sau scan FinalDisembark Accepted';


--
-- Name: COLUMN "CruiseCheckout".block_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseCheckout".block_reason IS 'lý do chưa đạt';


--
-- Name: CruiseDestinationVisit; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseDestinationVisit" (
    visit_id uuid NOT NULL,
    cruise_stop_id uuid NOT NULL,
    destination_id uuid NOT NULL,
    source_visit_id uuid NOT NULL,
    sequence integer NOT NULL,
    destination_name_snapshot character varying(255) NOT NULL,
    CONSTRAINT "CruiseDestinationVisit_sequence_check" CHECK ((sequence > 0))
);


--
-- Name: CruiseImpactTask; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseImpactTask" (
    task_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    task_code character varying(50) NOT NULL,
    category character varying(50) NOT NULL,
    title character varying(250) NOT NULL,
    description text,
    status character varying(30) NOT NULL,
    severity character varying(20) NOT NULL,
    assigned_to_user_id uuid,
    evidence text,
    resolution_notes text,
    revision bigint DEFAULT 1 NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    event_identity character varying(100),
    target_type character varying(50),
    target_id character varying(100),
    resolved_by_user_id uuid,
    resolved_at timestamp with time zone
);


--
-- Name: CruiseOperatingBudgetReview; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseOperatingBudgetReview" (
    cruise_id uuid NOT NULL,
    revision bigint NOT NULL,
    status character varying(20) NOT NULL,
    submitted_by uuid NOT NULL,
    reason text,
    CONSTRAINT "CruiseOperatingBudgetReview_revision_check" CHECK ((revision > 0)),
    CONSTRAINT "CruiseOperatingBudgetReview_status_check" CHECK (((status)::text = ANY ((ARRAY['SUBMITTED'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: CruisePackageAddonOffer; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePackageAddonOffer" (
    addon_offer_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    onboard_activity_id uuid,
    shore_excursion_id uuid,
    service_id uuid,
    resource_name character varying(250) NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency_code character varying(3) NOT NULL,
    pricing_unit character varying(30) NOT NULL,
    service_unit_code character varying(30),
    sales_windows jsonb NOT NULL,
    eligibility text NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    published_by uuid,
    published_at timestamp with time zone,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT "CruisePackageAddonOffer_amount_check" CHECK ((amount >= (0)::numeric)),
    CONSTRAINT "CruisePackageAddonOffer_check" CHECK ((num_nonnulls(onboard_activity_id, shore_excursion_id, service_id) = 1)),
    CONSTRAINT "CruisePackageAddonOffer_check1" CHECK (((published_by IS NULL) = (published_at IS NULL))),
    CONSTRAINT "CruisePackageAddonOffer_currency_code_check" CHECK (((currency_code)::text = ANY ((ARRAY['USD'::character varying, 'VND'::character varying])::text[])))
);


--
-- Name: CruisePackageLogicalCategory; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePackageLogicalCategory" (
    logical_category_id uuid NOT NULL,
    origin_template_id uuid NOT NULL,
    display_name character varying(100) NOT NULL,
    source_ship_id uuid,
    source_cabin_type character varying(30),
    CONSTRAINT cruise_package_category_source_pair CHECK ((((source_ship_id IS NULL) AND (source_cabin_type IS NULL)) OR ((source_ship_id IS NOT NULL) AND (source_cabin_type IS NOT NULL) AND ((source_cabin_type)::text = ANY ((ARRAY['INTERIOR'::character varying, 'OCEAN_VIEW'::character varying, 'BALCONY'::character varying, 'SUITE'::character varying])::text[])))))
);


--
-- Name: CruisePackageVersionCategory; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePackageVersionCategory" (
    logical_category_id uuid NOT NULL,
    template_version_id uuid NOT NULL
);


--
-- Name: CruisePlanEvent; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePlanEvent" (
    event_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    revision bigint NOT NULL,
    action character varying(32) NOT NULL,
    actor_id uuid NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    reason text,
    snapshot jsonb NOT NULL
);


--
-- Name: CruisePlanPackageSelection; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePlanPackageSelection" (
    cruise_id uuid NOT NULL,
    revision bigint NOT NULL,
    changed_by uuid NOT NULL,
    changed_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "CruisePlanPackageSelection_revision_check" CHECK ((revision >= 0))
);


--
-- Name: CruisePlanPackageSelectionItem; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePlanPackageSelectionItem" (
    cruise_id uuid NOT NULL,
    offer_id uuid NOT NULL,
    price_revision_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    offer_revision bigint NOT NULL,
    commercial_revision bigint NOT NULL
);


--
-- Name: CruisePlanReview; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePlanReview" (
    cruise_id uuid NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    status character varying(24) DEFAULT 'DRAFT'::character varying NOT NULL,
    snapshot jsonb,
    fingerprint character varying(64),
    submitted_by uuid,
    submitted_at timestamp with time zone,
    reviewed_by uuid,
    reviewed_at timestamp with time zone,
    reason text,
    ready_by uuid,
    ready_at timestamp with time zone,
    ready_fingerprint character varying(64),
    ready_evidence jsonb,
    submitted_revision bigint,
    CONSTRAINT "CruisePlanReview_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'SUBMITTED'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying, 'REVISION_REQUESTED'::character varying, 'WITHDRAWN'::character varying])::text[])))
);


--
-- Name: CruisePreparationEvent; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePreparationEvent" (
    event_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    section_code character varying(50),
    revision bigint NOT NULL,
    action character varying(40) NOT NULL,
    actor_id uuid,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    reason text,
    snapshot jsonb NOT NULL,
    previous_status character varying(30),
    previous_revision bigint
);


--
-- Name: CruisePreparationSection; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePreparationSection" (
    preparation_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    section_code character varying(50) NOT NULL,
    section_name character varying(100) NOT NULL,
    owner_role character varying(50) NOT NULL,
    status character varying(30) DEFAULT 'NOT_STARTED'::character varying NOT NULL,
    evidence text,
    notes text,
    submitted_by_user_id uuid,
    submitted_at timestamp with time zone,
    confirmed_by_user_id uuid,
    confirmed_by_username character varying(100),
    confirmed_at timestamp with time zone,
    returned_by_user_id uuid,
    return_reason text,
    returned_at timestamp with time zone,
    revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: CruisePricingEvent; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePricingEvent" (
    event_id uuid NOT NULL,
    pricing_policy_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    revision bigint NOT NULL,
    action character varying(24) NOT NULL,
    actor_id uuid NOT NULL,
    reason text,
    snapshot text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: CruisePricingMaker; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePricingMaker" (
    pricing_policy_id uuid NOT NULL,
    user_id uuid NOT NULL
);


--
-- Name: CruisePricingPolicy; Type: TABLE; Schema: public
--

CREATE TABLE public."CruisePricingPolicy" (
    pricing_policy_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid,
    policy_version character varying(50) DEFAULT 'PRC-2026.10-V1'::character varying NOT NULL,
    currency character varying(3) DEFAULT 'USD'::character varying NOT NULL,
    interior_base_fare numeric(19,4),
    ocean_view_base_fare numeric(19,4),
    balcony_base_fare numeric(19,4),
    suite_base_fare numeric(19,4),
    port_fee_per_passenger numeric(19,4) DEFAULT 50.0000 NOT NULL,
    tax_rate numeric(5,4) DEFAULT 0.0800 NOT NULL,
    deposit_percentage numeric(5,4) DEFAULT 0.3000 NOT NULL,
    final_payment_due_days integer DEFAULT 14 NOT NULL,
    full_payment_cutoff_days integer DEFAULT 7 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    status character varying(30) DEFAULT 'APPROVED'::character varying NOT NULL,
    cancellation_policy text,
    approved_by uuid,
    approved_at timestamp with time zone,
    policy_number integer DEFAULT 1 NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    reviewed_by uuid,
    reviewed_at timestamp with time zone,
    decision_reason text,
    submitted_snapshot text,
    snapshot_hash character varying(64)
);


--
-- Name: CruiseRegulation; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseRegulation" (
    cruise_id uuid NOT NULL,
    regulation_id uuid NOT NULL
);


--
-- Name: CruiseSaleTermsRequest; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseSaleTermsRequest" (
    cruise_id uuid NOT NULL,
    requested_by uuid NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    completed_at timestamp with time zone
);


--
-- Name: CruiseStaff; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseStaff" (
    cruise_staff_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    user_id uuid NOT NULL,
    role_in_cruise character varying(100) NOT NULL,
    assigned_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    status character varying(50) DEFAULT 'ACTIVE'::character varying NOT NULL,
    notes text,
    assigned_by_user_id uuid,
    ended_at timestamp with time zone,
    ended_by_user_id uuid,
    removal_reason character varying(500)
);


--
-- Name: CruiseStaffDuty; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseStaffDuty" (
    duty_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_staff_id uuid NOT NULL,
    service_id uuid,
    onboard_activity_id uuid,
    shore_excursion_id uuid,
    assigned_by uuid NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_by uuid,
    ended_at timestamp with time zone,
    CONSTRAINT "CruiseStaffDuty_check" CHECK ((num_nonnulls(service_id, onboard_activity_id, shore_excursion_id) = 1)),
    CONSTRAINT "CruiseStaffDuty_check1" CHECK (((ended_at IS NULL) = (ended_by IS NULL)))
);


--
-- Name: CruiseStop; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseStop" (
    cruise_stop_id uuid NOT NULL,
    itinerary_id uuid NOT NULL,
    arrival_itinerary_day_id uuid NOT NULL,
    departure_itinerary_day_id uuid NOT NULL,
    port_id uuid NOT NULL,
    destination_id uuid,
    stop_order integer NOT NULL,
    planned_arrival timestamp with time zone NOT NULL,
    planned_departure timestamp with time zone NOT NULL,
    actual_arrival timestamp with time zone,
    actual_departure timestamp with time zone,
    call_type public."CruiseStop_call_type" NOT NULL,
    arrival_method public."CruiseStop_arrival_method",
    all_aboard_time timestamp with time zone,
    tender_transfer_minutes integer,
    status public."CruiseStop_status" NOT NULL,
    cancellation_reason character varying(500),
    substituted_by_stop_id uuid,
    port_contact_name character varying(200),
    port_contact_role character varying(100),
    port_contact_phone character varying(50),
    port_contact_email character varying(255),
    port_contact_responsibility character varying(500),
    notes character varying(1000),
    coordination_status character varying(50) DEFAULT 'NOT_STARTED'::character varying NOT NULL,
    coordination_deadline timestamp with time zone,
    dossier_reference character varying(100),
    official_clearance_reference character varying(100),
    clearance_authority character varying(150),
    sequence_change_reason character varying(500),
    port_agency_name character varying(200),
    berth_identifier character varying(100),
    port_facts jsonb,
    source_stop_id uuid,
    port_window_evidence jsonb,
    disembarkation_starts_at timestamp with time zone,
    disembarkation_minutes integer,
    disembarkation_planned_arrival timestamp with time zone,
    disembarkation_revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT "CruiseStop_check" CHECK ((planned_departure > planned_arrival)),
    CONSTRAINT "CruiseStop_check1" CHECK (((actual_departure IS NULL) OR ((actual_arrival IS NOT NULL) AND (actual_departure >= actual_arrival)))),
    CONSTRAINT "CruiseStop_tender_transfer_minutes_check" CHECK (((tender_transfer_minutes IS NULL) OR (tender_transfer_minutes >= 0))),
    CONSTRAINT cruise_stop_disembarkation_complete CHECK ((((disembarkation_starts_at IS NULL) AND (disembarkation_minutes IS NULL) AND (disembarkation_planned_arrival IS NULL)) OR ((disembarkation_starts_at IS NOT NULL) AND (disembarkation_minutes IS NOT NULL) AND (disembarkation_minutes > 0) AND (disembarkation_planned_arrival IS NOT NULL) AND (disembarkation_starts_at >= disembarkation_planned_arrival))))
);


--
-- Name: COLUMN "CruiseStop".cruise_stop_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".cruise_stop_id IS 'Mã lượt ghé.';


--
-- Name: COLUMN "CruiseStop".itinerary_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".itinerary_id IS 'Hải trình chứa lượt ghé.';


--
-- Name: COLUMN "CruiseStop".arrival_itinerary_day_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".arrival_itinerary_day_id IS 'Ngày hành trình khi tàu đến.';


--
-- Name: COLUMN "CruiseStop".departure_itinerary_day_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".departure_itinerary_day_id IS 'Ngày hành trình khi tàu rời.';


--
-- Name: COLUMN "CruiseStop".port_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".port_id IS 'Cảng thực tế tàu ghé.';


--
-- Name: COLUMN "CruiseStop".destination_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".destination_id IS 'Điểm đến mà lượt ghé phục vụ.';


--
-- Name: COLUMN "CruiseStop".stop_order; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".stop_order IS 'Thứ tự lượt ghé.';


--
-- Name: COLUMN "CruiseStop".planned_arrival; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".planned_arrival IS 'Thời điểm dự kiến đến.';


--
-- Name: COLUMN "CruiseStop".planned_departure; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".planned_departure IS 'Thời điểm dự kiến rời.';


--
-- Name: COLUMN "CruiseStop".actual_arrival; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".actual_arrival IS 'Thời điểm đến thực tế.';


--
-- Name: COLUMN "CruiseStop".actual_departure; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".actual_departure IS 'Thời điểm rời thực tế.';


--
-- Name: COLUMN "CruiseStop".call_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".call_type IS 'NORMAL, LATE_NIGHT, OVERNIGHT.';


--
-- Name: COLUMN "CruiseStop".arrival_method; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".arrival_method IS 'BERTH hoặc TENDER khi áp dụng.';


--
-- Name: COLUMN "CruiseStop".all_aboard_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".all_aboard_time IS 'Mốc khách phải quay lại tàu.';


--
-- Name: COLUMN "CruiseStop".tender_transfer_minutes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".tender_transfer_minutes IS 'Thời gian tender dự kiến.';


--
-- Name: COLUMN "CruiseStop".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".status IS 'Trạng thái lượt ghé.';


--
-- Name: COLUMN "CruiseStop".cancellation_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".cancellation_reason IS 'Lý do bỏ/hủy lượt ghé.';


--
-- Name: COLUMN "CruiseStop".substituted_by_stop_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".substituted_by_stop_id IS 'Stop thay thế nếu có.';


--
-- Name: COLUMN "CruiseStop".port_contact_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".port_contact_name IS 'Đầu mối phối hợp tại cảng nếu chỉ lưu một đầu mối chính.';


--
-- Name: COLUMN "CruiseStop".port_contact_role; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".port_contact_role IS 'Vai trò đầu mối.';


--
-- Name: COLUMN "CruiseStop".port_contact_phone; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".port_contact_phone IS 'Thông tin liên hệ.';


--
-- Name: COLUMN "CruiseStop".port_contact_email; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".port_contact_email IS 'Thông tin liên hệ.';


--
-- Name: COLUMN "CruiseStop".port_contact_responsibility; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".port_contact_responsibility IS 'Phạm vi trách nhiệm.';


--
-- Name: COLUMN "CruiseStop".notes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".notes IS 'Ghi chú vận hành.';


--
-- Name: COLUMN "CruiseStop".coordination_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".coordination_status IS 'Trạng thái phối hợp cảng: NOT_STARTED, SUBMITTED, IN_COORDINATION, CONFIRMED, REJECTED';


--
-- Name: COLUMN "CruiseStop".official_clearance_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".official_clearance_reference IS 'Mã tham chiếu giấy phép rời/cập cảng từ cơ quan chức năng hải cảng bên ngoài (CASMS không tự cấp phép)';


--
-- Name: COLUMN "CruiseStop".sequence_change_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."CruiseStop".sequence_change_reason IS 'Lý do thay đổi thứ tự hoặc điều chỉnh lượt ghé cảng';


--
-- Name: Itinerary; Type: TABLE; Schema: public
--

CREATE TABLE public."Itinerary" (
    itinerary_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    itinerary_name character varying(200),
    start_date date NOT NULL,
    end_date date NOT NULL,
    itinerary_type public."Itinerary_itinerary_type" NOT NULL,
    status public."Itinerary_status" NOT NULL,
    approved_by_user_id uuid,
    approved_at timestamp with time zone,
    created_by_user_id uuid,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    approval_inherited boolean DEFAULT false,
    content_modified_after_materialization boolean DEFAULT false,
    departure_port_facts jsonb,
    return_port_facts jsonb,
    source_duration_nights integer,
    source_content_hash character varying(64),
    CONSTRAINT "Itinerary_check" CHECK ((end_date >= start_date))
);


--
-- Name: TABLE "Itinerary"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."Itinerary" IS 'One current itinerary per cruise (integration choice). Dates and lifecycle must agree with Cruise; Itinerary approval remains separate from cruise operation status.';


--
-- Name: COLUMN "Itinerary".itinerary_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".itinerary_id IS 'Mã hải trình.';


--
-- Name: COLUMN "Itinerary".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".cruise_id IS 'Chuyến du thuyền sở hữu hải trình.';


--
-- Name: COLUMN "Itinerary".itinerary_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".itinerary_name IS 'Tên hiển thị của hải trình.';


--
-- Name: COLUMN "Itinerary".start_date; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".start_date IS 'Ngày bắt đầu.';


--
-- Name: COLUMN "Itinerary".end_date; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".end_date IS 'Ngày kết thúc.';


--
-- Name: COLUMN "Itinerary".itinerary_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".itinerary_type IS 'ROUND_TRIP hoặc ONE_WAY.';


--
-- Name: COLUMN "Itinerary".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".status IS 'Trạng thái vòng đời hải trình.';


--
-- Name: COLUMN "Itinerary".approved_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".approved_by_user_id IS 'Người phê duyệt.';


--
-- Name: COLUMN "Itinerary".approved_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".approved_at IS 'Thời điểm phê duyệt.';


--
-- Name: COLUMN "Itinerary".created_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".created_by_user_id IS 'Người tạo hải trình.';


--
-- Name: COLUMN "Itinerary".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Itinerary".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Itinerary".updated_at IS 'Cập nhật gần nhất.';


--
-- Name: OnboardActivity; Type: TABLE; Schema: public
--

CREATE TABLE public."OnboardActivity" (
    onboard_activity_id uuid NOT NULL,
    activity_code character varying(50) NOT NULL,
    activity_name character varying(200) NOT NULL,
    description character varying(1000),
    start_time timestamp with time zone,
    end_time timestamp with time zone,
    location character varying(250),
    capacity integer,
    price numeric(19,4),
    currency_code character(3),
    status public."OnboardActivity_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    cruise_id uuid,
    deck_id uuid,
    cabin_id uuid,
    category character varying(50),
    meeting_point character varying(255),
    catalog_entry boolean DEFAULT false NOT NULL,
    source_activity_id uuid,
    responsible_user_id uuid,
    area_object_id uuid,
    required_staff_count integer DEFAULT 1 NOT NULL,
    CONSTRAINT "OnboardActivity_capacity_check" CHECK ((capacity > 0)),
    CONSTRAINT "OnboardActivity_check" CHECK ((end_time > start_time)),
    CONSTRAINT "OnboardActivity_check1" CHECK (((price IS NULL) OR (currency_code IS NOT NULL))),
    CONSTRAINT "OnboardActivity_required_staff_count_check" CHECK ((required_staff_count >= 1)),
    CONSTRAINT activity_catalog_schedule_check CHECK (((catalog_entry AND (start_time IS NULL) AND (end_time IS NULL) AND (cruise_id IS NULL) AND (deck_id IS NULL) AND (cabin_id IS NULL) AND (area_object_id IS NULL) AND (location IS NULL)) OR ((NOT catalog_entry) AND ((status = ANY (ARRAY['PLANNED'::public."OnboardActivity_status", 'CANCELLED'::public."OnboardActivity_status"])) OR ((start_time IS NOT NULL) AND (end_time IS NOT NULL)))))),
    CONSTRAINT onboard_actual_times_required CHECK (((cruise_id IS NULL) OR (status = ANY (ARRAY['PLANNED'::public."OnboardActivity_status", 'CANCELLED'::public."OnboardActivity_status"])) OR ((start_time IS NOT NULL) AND (end_time IS NOT NULL) AND (capacity IS NOT NULL))))
);


--
-- Name: COLUMN "OnboardActivity".onboard_activity_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".onboard_activity_id IS 'Mã hoạt động.';


--
-- Name: COLUMN "OnboardActivity".activity_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".activity_code IS 'Mã hoạt động.';


--
-- Name: COLUMN "OnboardActivity".activity_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".activity_name IS 'Tên hoạt động.';


--
-- Name: COLUMN "OnboardActivity".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".description IS 'Mô tả.';


--
-- Name: COLUMN "OnboardActivity".start_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".start_time IS 'Thời gian bắt đầu.';


--
-- Name: COLUMN "OnboardActivity".end_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".end_time IS 'Thời gian kết thúc.';


--
-- Name: COLUMN "OnboardActivity".location; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".location IS 'Địa điểm trên tàu.';


--
-- Name: COLUMN "OnboardActivity".capacity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".capacity IS 'Sức chứa tối đa.';


--
-- Name: COLUMN "OnboardActivity".price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".price IS 'Giá nếu hoạt động không nằm trong quyền lợi package hoặc được bán riêng.';


--
-- Name: COLUMN "OnboardActivity".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".currency_code IS 'Đơn vị tiền tệ.';


--
-- Name: COLUMN "OnboardActivity".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".status IS 'Trạng thái hoạt động.';


--
-- Name: COLUMN "OnboardActivity".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "OnboardActivity".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: COLUMN "OnboardActivity".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardActivity".cruise_id IS 'ADDED: activity belongs to one cruise.';


--
-- Name: ServiceSchedule; Type: TABLE; Schema: public
--

CREATE TABLE public."ServiceSchedule" (
    service_schedule_id uuid DEFAULT gen_random_uuid() NOT NULL,
    schedule_code character varying(60) NOT NULL,
    service_id uuid NOT NULL,
    cruise_id uuid,
    cruise_stop_id uuid,
    supplier_id uuid,
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    location character varying(250) NOT NULL,
    capacity integer NOT NULL,
    status character varying(20) DEFAULT 'OPEN'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    responsible_user_id uuid,
    required_staff_count integer DEFAULT 1 NOT NULL,
    CONSTRAINT "ServiceSchedule_capacity_check" CHECK ((capacity > 0)),
    CONSTRAINT "ServiceSchedule_check" CHECK ((ends_at > starts_at)),
    CONSTRAINT "ServiceSchedule_required_staff_count_check" CHECK ((required_staff_count >= 1)),
    CONSTRAINT "ServiceSchedule_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'OPEN'::character varying, 'FULL'::character varying, 'CLOSED'::character varying, 'CANCELLED'::character varying])::text[])))
);


--
-- Name: ShoreExcursion; Type: TABLE; Schema: public
--

CREATE TABLE public."ShoreExcursion" (
    shore_excursion_id uuid NOT NULL,
    cruise_stop_id uuid,
    excursion_code character varying(50) NOT NULL,
    excursion_name character varying(250) NOT NULL,
    supplier_id uuid NOT NULL,
    start_time timestamp with time zone,
    planned_return_time timestamp with time zone,
    meeting_point character varying(250) NOT NULL,
    minimum_participants integer,
    maximum_capacity integer,
    price numeric(19,4),
    currency_code character(3),
    status public."ShoreExcursion_status" NOT NULL,
    cancellation_reason character varying(500),
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    port_id uuid,
    is_mandatory boolean DEFAULT false NOT NULL,
    location_text character varying(255),
    notes text,
    destination_id uuid,
    source_excursion_id uuid,
    required_staff_count integer DEFAULT 1 NOT NULL,
    CONSTRAINT "ShoreExcursion_check" CHECK ((planned_return_time > start_time)),
    CONSTRAINT "ShoreExcursion_maximum_capacity_check" CHECK ((maximum_capacity > 0)),
    CONSTRAINT "ShoreExcursion_required_staff_count_check" CHECK ((required_staff_count >= 1)),
    CONSTRAINT excursion_actual_fields_required CHECK (((cruise_stop_id IS NULL) OR (status = ANY (ARRAY['PLANNED'::public."ShoreExcursion_status", 'CANCELLED'::public."ShoreExcursion_status"])) OR ((start_time IS NOT NULL) AND (planned_return_time IS NOT NULL) AND (maximum_capacity IS NOT NULL))))
);


--
-- Name: COLUMN "ShoreExcursion".shore_excursion_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".shore_excursion_id IS 'Mã excursion.';


--
-- Name: COLUMN "ShoreExcursion".cruise_stop_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".cruise_stop_id IS 'Lượt ghé cảng mà excursion thuộc về.';


--
-- Name: COLUMN "ShoreExcursion".excursion_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".excursion_code IS 'Mã nghiệp vụ của excursion.';


--
-- Name: COLUMN "ShoreExcursion".excursion_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".excursion_name IS 'Tên excursion.';


--
-- Name: COLUMN "ShoreExcursion".supplier_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".supplier_id IS 'Nhà cung cấp.';


--
-- Name: COLUMN "ShoreExcursion".start_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".start_time IS 'Thời điểm khởi hành dự kiến.';


--
-- Name: COLUMN "ShoreExcursion".planned_return_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".planned_return_time IS 'Thời điểm dự kiến quay lại.';


--
-- Name: COLUMN "ShoreExcursion".meeting_point; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".meeting_point IS 'Điểm tập trung.';


--
-- Name: COLUMN "ShoreExcursion".minimum_participants; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".minimum_participants IS 'Số khách tối thiểu nếu áp dụng.';


--
-- Name: COLUMN "ShoreExcursion".maximum_capacity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".maximum_capacity IS 'Sức chứa tối đa.';


--
-- Name: COLUMN "ShoreExcursion".price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".price IS 'Giá nếu excursion trả phí.';


--
-- Name: COLUMN "ShoreExcursion".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".currency_code IS 'Đồng tiền của Price.';


--
-- Name: COLUMN "ShoreExcursion".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".status IS 'Trạng thái excursion.';


--
-- Name: COLUMN "ShoreExcursion".cancellation_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".cancellation_reason IS 'Lý do hủy/thay đổi.';


--
-- Name: COLUMN "ShoreExcursion".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "ShoreExcursion".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ShoreExcursion".updated_at IS 'Cập nhật gần nhất.';


--
-- Name: CruiseStaffWorkWindow; Type: VIEW; Schema: public
--

CREATE VIEW public."CruiseStaffWorkWindow" AS
 SELECT "ServiceSchedule".cruise_id,
    'SERVICE'::text AS kind,
    "ServiceSchedule".service_id AS resource_id,
    "ServiceSchedule".service_schedule_id AS window_id,
    "ServiceSchedule".service_id AS definition_id,
    "Service".service_name AS name,
    "ServiceSchedule".starts_at,
    "ServiceSchedule".ends_at
   FROM (public."ServiceSchedule"
     JOIN public."Service" USING (service_id))
  WHERE (("ServiceSchedule".status)::text <> 'CANCELLED'::text)
UNION ALL
 SELECT "OnboardActivity".cruise_id,
    'ONBOARD'::text AS kind,
    "OnboardActivity".onboard_activity_id AS resource_id,
    "OnboardActivity".onboard_activity_id AS window_id,
    COALESCE("OnboardActivity".source_activity_id, "OnboardActivity".onboard_activity_id) AS definition_id,
    "OnboardActivity".activity_name AS name,
    "OnboardActivity".start_time AS starts_at,
    "OnboardActivity".end_time AS ends_at
   FROM public."OnboardActivity"
  WHERE ((NOT "OnboardActivity".catalog_entry) AND ("OnboardActivity".status <> 'CANCELLED'::public."OnboardActivity_status") AND ("OnboardActivity".start_time IS NOT NULL) AND ("OnboardActivity".end_time IS NOT NULL))
UNION ALL
 SELECT i.cruise_id,
    'SHORE'::text AS kind,
    e.shore_excursion_id AS resource_id,
    e.shore_excursion_id AS window_id,
    COALESCE(e.source_excursion_id, e.shore_excursion_id) AS definition_id,
    e.excursion_name AS name,
    e.start_time AS starts_at,
    e.planned_return_time AS ends_at
   FROM ((public."ShoreExcursion" e
     JOIN public."CruiseStop" s USING (cruise_stop_id))
     JOIN public."Itinerary" i USING (itinerary_id))
  WHERE ((e.status <> 'CANCELLED'::public."ShoreExcursion_status") AND (e.start_time IS NOT NULL) AND (e.planned_return_time IS NOT NULL));


--
-- Name: User; Type: TABLE; Schema: public
--

CREATE TABLE public."User" (
    user_id uuid NOT NULL,
    username character varying(100) NOT NULL,
    password_hash character varying(255) NOT NULL,
    email character varying(255),
    status public."User_status" NOT NULL,
    user_type character varying(50),
    last_login_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL
);


--
-- Name: COLUMN "User".user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".user_id IS 'Mã người dùng.';


--
-- Name: COLUMN "User".username; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".username IS 'Tên đăng nhập.';


--
-- Name: COLUMN "User".password_hash; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".password_hash IS 'Mật khẩu đã băm nếu CASMS tự xác thực.';


--
-- Name: COLUMN "User".email; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".email IS 'Email tài khoản.';


--
-- Name: COLUMN "User".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".status IS 'ACTIVE, LOCKED, DISABLED.';


--
-- Name: COLUMN "User".user_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".user_type IS 'Nhóm người dùng ở tầng xác thực nếu cần.';


--
-- Name: COLUMN "User".last_login_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".last_login_at IS 'Lần đăng nhập gần nhất.';


--
-- Name: COLUMN "User".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "User".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."User".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: CruiseStaffDutyWindow; Type: VIEW; Schema: public
--

CREATE VIEW public."CruiseStaffDutyWindow" AS
 SELECT d.duty_id,
    cs.user_id,
    w.cruise_id,
    w.kind,
    w.resource_id,
    w.window_id,
    w.definition_id,
    w.name,
    w.starts_at,
    w.ends_at
   FROM ((((public."CruiseStaffDuty" d
     JOIN public."CruiseStaff" cs USING (cruise_staff_id))
     JOIN public."Cruise" c ON ((c.cruise_id = cs.cruise_id)))
     JOIN public."User" u ON ((u.user_id = cs.user_id)))
     JOIN public."CruiseStaffWorkWindow" w ON (((w.cruise_id = cs.cruise_id) AND (((w.kind = 'SERVICE'::text) AND (w.resource_id = d.service_id)) OR ((w.kind = 'ONBOARD'::text) AND (w.resource_id = d.onboard_activity_id)) OR ((w.kind = 'SHORE'::text) AND (w.resource_id = d.shore_excursion_id))))))
  WHERE ((d.ended_at IS NULL) AND ((cs.status)::text = 'ACTIVE'::text) AND (u.status = 'ACTIVE'::public."User_status") AND (c.status <> ALL (ARRAY['COMPLETED'::public."Cruise_status", 'CANCELLED'::public."Cruise_status"])));


--
-- Name: CruiseTourPackage; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseTourPackage" (
    cruise_tour_package_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    tour_package_id uuid NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    is_mandatory boolean DEFAULT false NOT NULL,
    entitlement_type character varying(30) DEFAULT 'OPTIONAL_ADDON'::character varying NOT NULL
);


--
-- Name: CruiseWorkHandoff; Type: TABLE; Schema: public
--

CREATE TABLE public."CruiseWorkHandoff" (
    cruise_id uuid NOT NULL,
    work_group character varying(8) NOT NULL,
    requested_by uuid NOT NULL,
    assignee_id uuid,
    request_text character varying(2000) NOT NULL,
    response_text character varying(2000),
    status character varying(20) NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "CruiseWorkHandoff_status_check" CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'IN_PROGRESS'::character varying, 'COMPLETED'::character varying, 'RETURNED'::character varying])::text[]))),
    CONSTRAINT "CruiseWorkHandoff_work_group_check" CHECK (((work_group)::text = ANY ((ARRAY['ASM'::character varying, 'SHIP'::character varying])::text[])))
);


--
-- Name: CurrencyExchangeRate; Type: TABLE; Schema: public
--

CREATE TABLE public."CurrencyExchangeRate" (
    exchange_rate_id uuid NOT NULL,
    base_currency character(3) NOT NULL,
    target_currency character(3) NOT NULL,
    rate numeric(19,6) NOT NULL,
    source character varying(100) NOT NULL,
    effective_from timestamp with time zone NOT NULL,
    effective_to timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT "CurrencyExchangeRate_rate_check" CHECK ((rate > (0)::numeric))
);


--
-- Name: DepartureFarePackage; Type: TABLE; Schema: public
--

CREATE TABLE public."DepartureFarePackage" (
    offer_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    logical_category character varying(100) NOT NULL,
    proposed_cabin_type character varying(30) NOT NULL,
    commercial_revision bigint DEFAULT 0 NOT NULL,
    sale_enabled boolean DEFAULT false NOT NULL,
    sale_requested boolean DEFAULT false NOT NULL,
    sales_start timestamp with time zone NOT NULL,
    sales_end timestamp with time zone NOT NULL,
    status character varying(20) NOT NULL,
    published_at timestamp with time zone,
    published_by uuid,
    revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone NOT NULL,
    created_by uuid NOT NULL,
    logical_category_id uuid,
    CONSTRAINT "DepartureFarePackage_check" CHECK ((sales_start < sales_end)),
    CONSTRAINT "DepartureFarePackage_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying])::text[])))
);


--
-- Name: DepartureFarePackageBenefit; Type: TABLE; Schema: public
--

CREATE TABLE public."DepartureFarePackageBenefit" (
    binding_id uuid NOT NULL,
    offer_id uuid NOT NULL,
    benefit_id uuid NOT NULL,
    onboard_activity_id uuid,
    shore_excursion_id uuid,
    service_id uuid,
    CONSTRAINT "DepartureFarePackageBenefit_check" CHECK ((num_nonnulls(onboard_activity_id, shore_excursion_id, service_id) = 1))
);


--
-- Name: DepartureFarePackagePrice; Type: TABLE; Schema: public
--

CREATE TABLE public."DepartureFarePackagePrice" (
    price_revision_id uuid NOT NULL,
    offer_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    revision_number integer NOT NULL,
    offer_commercial_revision bigint NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency_code character varying(3) NOT NULL,
    price_unit character varying(10) NOT NULL,
    status character varying(20) NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    reviewed_by uuid,
    reviewed_at timestamp with time zone,
    review_reason text,
    CONSTRAINT "DepartureFarePackagePrice_amount_check" CHECK ((amount >= (0)::numeric)),
    CONSTRAINT "DepartureFarePackagePrice_check" CHECK ((((currency_code)::text = 'USD'::text) OR (((currency_code)::text = 'VND'::text) AND (amount = trunc(amount))))),
    CONSTRAINT "DepartureFarePackagePrice_price_unit_check" CHECK (((price_unit)::text = 'PERSON'::text)),
    CONSTRAINT "DepartureFarePackagePrice_revision_number_check" CHECK ((revision_number > 0)),
    CONSTRAINT "DepartureFarePackagePrice_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'SUBMITTED'::character varying, 'APPROVED'::character varying, 'RETURNED'::character varying])::text[])))
);


--
-- Name: DepartureSaleTerms; Type: TABLE; Schema: public
--

CREATE TABLE public."DepartureSaleTerms" (
    cruise_id uuid NOT NULL,
    revision bigint NOT NULL,
    status character varying(24) NOT NULL,
    terms text NOT NULL,
    submitted_hash character varying(64),
    maker_ids uuid[] NOT NULL,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    reviewed_by uuid,
    reviewed_at timestamp with time zone,
    CONSTRAINT "DepartureSaleTerms_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING_APPROVAL'::character varying, 'APPROVED'::character varying, 'RETURNED'::character varying])::text[])))
);


--
-- Name: Destination; Type: TABLE; Schema: public
--

CREATE TABLE public."Destination" (
    destination_id uuid NOT NULL,
    destination_name character varying(200) NOT NULL,
    country_code character(2) NOT NULL,
    description character varying(1000),
    status public."Destination_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    domestic_region character varying(20)
);


--
-- Name: COLUMN "Destination".destination_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".destination_id IS 'Mã điểm đến.';


--
-- Name: COLUMN "Destination".destination_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".destination_name IS 'Tên điểm đến.';


--
-- Name: COLUMN "Destination".country_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".country_code IS 'Quốc gia.';


--
-- Name: COLUMN "Destination".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".description IS 'Mô tả điểm đến.';


--
-- Name: COLUMN "Destination".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".status IS 'ACTIVE/INACTIVE.';


--
-- Name: COLUMN "Destination".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Destination".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Destination".updated_at IS 'Cập nhật gần nhất.';


--
-- Name: DestinationVisit; Type: TABLE; Schema: public
--

CREATE TABLE public."DestinationVisit" (
    visit_id uuid NOT NULL,
    stop_id uuid NOT NULL,
    destination_id uuid NOT NULL,
    client_key character varying(100) NOT NULL,
    sequence integer NOT NULL,
    destination_name_snapshot character varying(255),
    CONSTRAINT "DestinationVisit_sequence_check" CHECK ((sequence > 0))
);


--
-- Name: Employee; Type: TABLE; Schema: public
--

CREATE TABLE public."Employee" (
    employee_id uuid DEFAULT gen_random_uuid() NOT NULL,
    user_id uuid NOT NULL,
    employee_code character varying(50) NOT NULL,
    full_name character varying(180) NOT NULL,
    phone character varying(30),
    gender character varying(50),
    date_of_birth date,
    address character varying(350),
    department character varying(150),
    "position" character varying(150),
    status character varying(24) NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "Employee_status_check" CHECK (((status)::text = ANY ((ARRAY['PENDING_ACTIVATION'::character varying, 'ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);


--
-- Name: EmployeeActivationOutbox; Type: TABLE; Schema: public
--

CREATE TABLE public."EmployeeActivationOutbox" (
    activation_id uuid DEFAULT gen_random_uuid() NOT NULL,
    employee_id uuid NOT NULL,
    expires_at timestamp with time zone DEFAULT (now() + '7 days'::interval) NOT NULL,
    consumed_at timestamp with time zone,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    sent_at timestamp with time zone,
    last_retry_at timestamp with time zone,
    last_retry_by uuid,
    CONSTRAINT "EmployeeActivationOutbox_attempts_check" CHECK (((attempts >= 0) AND (attempts <= 5)))
);


--
-- Name: EmployeeImportBatch; Type: TABLE; Schema: public
--

CREATE TABLE public."EmployeeImportBatch" (
    batch_id uuid DEFAULT gen_random_uuid() NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    confirmed_by uuid,
    confirmed_at timestamp with time zone
);


--
-- Name: EmployeeImportRow; Type: TABLE; Schema: public
--

CREATE TABLE public."EmployeeImportRow" (
    batch_id uuid NOT NULL,
    row_number integer NOT NULL,
    payload jsonb,
    validation_error character varying(200),
    result character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    result_code character varying(200),
    employee_id uuid,
    processed_at timestamp with time zone,
    CONSTRAINT "EmployeeImportRow_check" CHECK ((((result)::text = 'CREATED'::text) = (employee_id IS NOT NULL))),
    CONSTRAINT "EmployeeImportRow_result_check" CHECK (((result)::text = ANY ((ARRAY['PENDING'::character varying, 'INVALID'::character varying, 'CREATED'::character varying, 'FAILED'::character varying])::text[]))),
    CONSTRAINT "EmployeeImportRow_row_number_check" CHECK ((row_number > 1))
);


--
-- Name: FarePackageBenefit; Type: TABLE; Schema: public
--

CREATE TABLE public."FarePackageBenefit" (
    benefit_id uuid NOT NULL,
    template_version_id uuid NOT NULL,
    inclusion character varying(25) NOT NULL,
    onboard_activity_id uuid,
    shore_excursion_id uuid,
    service_id uuid,
    quantity_limit integer,
    eligibility text NOT NULL,
    usage_unit character varying(30),
    usage_policy character varying(20),
    service_unit_code character varying(30),
    requires_reservation boolean,
    usage_starts_at timestamp with time zone,
    usage_ends_at timestamp with time zone,
    CONSTRAINT "FarePackageBenefit_check" CHECK ((num_nonnulls(onboard_activity_id, shore_excursion_id, service_id) = 1)),
    CONSTRAINT "FarePackageBenefit_check1" CHECK ((((inclusion)::text <> 'LIMITED_INCLUDED'::text) OR (quantity_limit IS NOT NULL))),
    CONSTRAINT "FarePackageBenefit_inclusion_check" CHECK (((inclusion)::text = ANY ((ARRAY['INCLUDED'::character varying, 'LIMITED_INCLUDED'::character varying, 'OPTIONAL'::character varying, 'NOT_INCLUDED'::character varying])::text[]))),
    CONSTRAINT "FarePackageBenefit_quantity_limit_check" CHECK ((quantity_limit > 0)),
    CONSTRAINT fare_benefit_usage_window_pair CHECK ((((usage_starts_at IS NULL) AND (usage_ends_at IS NULL)) OR ((usage_starts_at IS NOT NULL) AND (usage_ends_at IS NOT NULL) AND (usage_starts_at < usage_ends_at))))
);


--
-- Name: FarePackageTemplate; Type: TABLE; Schema: public
--

CREATE TABLE public."FarePackageTemplate" (
    template_id uuid NOT NULL,
    template_code character varying(50) NOT NULL,
    created_by uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    revision bigint DEFAULT 0 NOT NULL
);


--
-- Name: FarePackageTemplateVersion; Type: TABLE; Schema: public
--

CREATE TABLE public."FarePackageTemplateVersion" (
    template_version_id uuid NOT NULL,
    template_id uuid NOT NULL,
    version_number integer NOT NULL,
    name character varying(200) NOT NULL,
    description text,
    logical_categories jsonb NOT NULL,
    status character varying(20) NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone NOT NULL,
    published_at timestamp with time zone,
    published_by uuid,
    source_ship_id uuid,
    CONSTRAINT "FarePackageTemplateVersion_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PUBLISHED'::character varying, 'SUPERSEDED'::character varying])::text[]))),
    CONSTRAINT "FarePackageTemplateVersion_version_number_check" CHECK ((version_number > 0))
);


--
-- Name: Feedback; Type: TABLE; Schema: public
--

CREATE TABLE public."Feedback" (
    feedback_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    service_id uuid,
    rating integer NOT NULL,
    comment character varying(2000),
    submitted_at timestamp with time zone NOT NULL,
    status character varying(50) NOT NULL,
    registration_id uuid,
    booking_passenger_id uuid
);


--
-- Name: TABLE "Feedback"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."Feedback" IS 'Service feedback uses service_id; activity/excursion feedback uses registration_id; general voyage feedback uses booking_passenger_id. Passenger consistency and completed usage checked in service.';


--
-- Name: COLUMN "Feedback".feedback_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".feedback_id IS 'Mã feedback.';


--
-- Name: COLUMN "Feedback".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".passenger_id IS 'Hành khách gửi feedback.';


--
-- Name: COLUMN "Feedback".service_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".service_id IS 'Service được đánh giá.';


--
-- Name: COLUMN "Feedback".rating; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".rating IS 'Điểm đánh giá.';


--
-- Name: COLUMN "Feedback".comment; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".comment IS 'Nội dung phản hồi.';


--
-- Name: COLUMN "Feedback".submitted_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".submitted_at IS 'Thời điểm gửi.';


--
-- Name: COLUMN "Feedback".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".status IS 'Trạng thái feedback.';


--
-- Name: COLUMN "Feedback".registration_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".registration_id IS 'ADDED: feedback for an onboard activity or shore excursion.';


--
-- Name: COLUMN "Feedback".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Feedback".booking_passenger_id IS 'ADDED: voyage context for general cruise feedback; must match passenger_id.';


--
-- Name: FinalSettlement; Type: TABLE; Schema: public
--

CREATE TABLE public."FinalSettlement" (
    final_settlement_id uuid NOT NULL,
    onboard_account_id uuid NOT NULL,
    final_invoice_id uuid,
    source_cutoff_at timestamp with time zone NOT NULL,
    amount_due_snapshot numeric(19,4) NOT NULL,
    refund_due_snapshot numeric(19,4) NOT NULL,
    statement_confirmed_at timestamp with time zone,
    started_at timestamp with time zone NOT NULL,
    completed_at timestamp with time zone,
    status public."FinalSettlement_status" NOT NULL,
    handled_by_user_id uuid,
    base_currency character(3) DEFAULT 'USD'::bpchar NOT NULL,
    total_charges_snapshot numeric(19,4) DEFAULT 0 NOT NULL,
    total_refunds_snapshot numeric(19,4) DEFAULT 0 NOT NULL,
    total_payments_snapshot numeric(19,4) DEFAULT 0 NOT NULL,
    paid_amount numeric(19,4) DEFAULT 0 NOT NULL,
    outstanding_balance_snapshot numeric(19,4) DEFAULT 0 NOT NULL,
    notes text,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT "FinalSettlement_amount_due_snapshot_check" CHECK ((amount_due_snapshot >= (0)::numeric)),
    CONSTRAINT "FinalSettlement_refund_due_snapshot_check" CHECK ((refund_due_snapshot >= (0)::numeric))
);


--
-- Name: TABLE "FinalSettlement"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."FinalSettlement" IS 'Final account settlement includes remaining fare from Booking.settlement_onboard_account_id plus onboard ledger balance. Service allocates each remaining booking fare once and attributes confirmed final payments without subtracting booking collections again from onboard charges. Snapshots are immutable.';


--
-- Name: COLUMN "FinalSettlement".final_settlement_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".final_settlement_id IS 'khóa chính một phiên chốt thanh toán';


--
-- Name: COLUMN "FinalSettlement".onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".onboard_account_id IS 'FK OnboardAccount; nguồn context duy nhất';


--
-- Name: COLUMN "FinalSettlement".final_invoice_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".final_invoice_id IS 'FK Invoice FinalStatement của cùng account';


--
-- Name: COLUMN "FinalSettlement".source_cutoff_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".source_cutoff_at IS 'mốc chốt dữ liệu';


--
-- Name: COLUMN "FinalSettlement".amount_due_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".amount_due_snapshot IS 'số cần thu chụp từ ledger tại cutoff, không tính lại/nhập tay';


--
-- Name: COLUMN "FinalSettlement".refund_due_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".refund_due_snapshot IS 'số cần hoàn chụp từ ledger khi có tiền dư';


--
-- Name: COLUMN "FinalSettlement".statement_confirmed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".statement_confirmed_at IS 'thời điểm khách xác nhận hóa đơn';


--
-- Name: COLUMN "FinalSettlement".started_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".started_at IS 'bắt đầu xử lý';


--
-- Name: COLUMN "FinalSettlement".completed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".completed_at IS 'hoàn tất thu/hoàn theo quy trình';


--
-- Name: COLUMN "FinalSettlement".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".status IS 'Pending, PaymentRequired hoặc Settled';


--
-- Name: COLUMN "FinalSettlement".handled_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."FinalSettlement".handled_by_user_id IS 'FK User xử lý nếu có';


--
-- Name: GangwayEvent; Type: TABLE; Schema: public
--

CREATE TABLE public."GangwayEvent" (
    gangway_event_id uuid NOT NULL,
    passenger_identifier_id uuid NOT NULL,
    cruise_stop_id uuid,
    event_type public."GangwayEvent_event_type" NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    result public."GangwayEvent_result" NOT NULL,
    rejection_reason text,
    idempotency_key character varying(255) NOT NULL
);


--
-- Name: COLUMN "GangwayEvent".gangway_event_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".gangway_event_id IS 'khóa chính một lần scan lên/xuống tàu';


--
-- Name: COLUMN "GangwayEvent".passenger_identifier_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".passenger_identifier_id IS 'FK PassengerIdentifier đang được dùng';


--
-- Name: COLUMN "GangwayEvent".cruise_stop_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".cruise_stop_id IS 'FK CruiseStop; có thể NULL tại boarding/final disembark ở cảng chính';


--
-- Name: COLUMN "GangwayEvent".event_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".event_type IS 'Embark, ShoreExit, ShoreReturn hoặc FinalDisembark';


--
-- Name: COLUMN "GangwayEvent".occurred_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".occurred_at IS 'thời điểm sự kiện thực tế';


--
-- Name: COLUMN "GangwayEvent".result; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".result IS 'Accepted hoặc Rejected';


--
-- Name: COLUMN "GangwayEvent".rejection_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".rejection_reason IS 'lý do từ chối nếu có';


--
-- Name: COLUMN "GangwayEvent".idempotency_key; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GangwayEvent".idempotency_key IS 'khóa duy nhất chống scan/đồng bộ ghi trùng';


--
-- Name: GuidanceSession; Type: TABLE; Schema: public
--

CREATE TABLE public."GuidanceSession" (
    guidance_session_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    session_name character varying(255) NOT NULL,
    location character varying(255) NOT NULL,
    start_at timestamp with time zone NOT NULL,
    end_at timestamp with time zone NOT NULL,
    instructor_user_id uuid NOT NULL,
    status public."GuidanceSession_status" NOT NULL,
    content text,
    published_at timestamp with time zone,
    published_by uuid,
    revision bigint DEFAULT 1 NOT NULL,
    capacity integer,
    CONSTRAINT "GuidanceSession_capacity_check" CHECK ((capacity > 0)),
    CONSTRAINT "GuidanceSession_check" CHECK ((end_at > start_at))
);


--
-- Name: COLUMN "GuidanceSession".guidance_session_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".guidance_session_id IS 'khóa chính buổi hướng dẫn đã có trong phạm vi';


--
-- Name: COLUMN "GuidanceSession".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".cruise_id IS 'FK Cruise';


--
-- Name: COLUMN "GuidanceSession".session_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".session_name IS 'tên buổi';


--
-- Name: COLUMN "GuidanceSession".location; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".location IS 'địa điểm';


--
-- Name: COLUMN "GuidanceSession".start_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".start_at IS 'giờ bắt đầu';


--
-- Name: COLUMN "GuidanceSession".end_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".end_at IS 'giờ kết thúc';


--
-- Name: COLUMN "GuidanceSession".instructor_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".instructor_user_id IS 'FK User hướng dẫn';


--
-- Name: COLUMN "GuidanceSession".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSession".status IS 'Scheduled, Completed hoặc Cancelled';


--
-- Name: GuidanceSessionParticipant; Type: TABLE; Schema: public
--

CREATE TABLE public."GuidanceSessionParticipant" (
    guidance_session_participant_id uuid NOT NULL,
    guidance_session_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    attendance_status public."GuidanceSessionParticipant_attendance_status" NOT NULL,
    attended_at timestamp with time zone
);


--
-- Name: COLUMN "GuidanceSessionParticipant".guidance_session_participant_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSessionParticipant".guidance_session_participant_id IS 'khóa chính quan hệ buổi hướng dẫn–người đi';


--
-- Name: COLUMN "GuidanceSessionParticipant".guidance_session_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSessionParticipant".guidance_session_id IS 'FK GuidanceSession';


--
-- Name: COLUMN "GuidanceSessionParticipant".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSessionParticipant".booking_passenger_id IS 'FK BookingPassenger cùng cruise';


--
-- Name: COLUMN "GuidanceSessionParticipant".attendance_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSessionParticipant".attendance_status IS 'Registered, Attended hoặc Absent';


--
-- Name: COLUMN "GuidanceSessionParticipant".attended_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."GuidanceSessionParticipant".attended_at IS 'thời điểm tham dự nếu có';


--
-- Name: IdempotencyRecord; Type: TABLE; Schema: public
--

CREATE TABLE public."IdempotencyRecord" (
    idempotency_id uuid DEFAULT gen_random_uuid() NOT NULL,
    actor_id uuid,
    operation character varying(100) NOT NULL,
    idempotency_key character varying(255) NOT NULL,
    request_hash character varying(64) NOT NULL,
    resulting_id uuid,
    response_payload text,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: ImpactNotificationOutbox; Type: TABLE; Schema: public
--

CREATE TABLE public."ImpactNotificationOutbox" (
    outbox_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    task_id uuid,
    booking_id uuid NOT NULL,
    recipient_user_id uuid NOT NULL,
    event_identity character varying(100) NOT NULL,
    notification_type character varying(50) NOT NULL,
    title character varying(255) NOT NULL,
    content text NOT NULL,
    status character varying(30) DEFAULT 'PENDING'::character varying NOT NULL,
    sent_at timestamp with time zone,
    acknowledged_at timestamp with time zone,
    retry_count integer DEFAULT 0 NOT NULL,
    failure_reason character varying(500),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    delivery_channel character varying(30),
    delivery_semantics character varying(255),
    in_app_delivered_at timestamp with time zone,
    notification_id uuid
);


--
-- Name: TABLE "ImpactNotificationOutbox"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."ImpactNotificationOutbox" IS 'Hàng đợi và lịch sử gửi thông báo tác động tới khách hàng khi có thay đổi lịch/tàu/dừng bán (BE-19)';


--
-- Name: COLUMN "ImpactNotificationOutbox".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ImpactNotificationOutbox".status IS 'Trạng thái phát thông báo: PENDING, SENT, FAILED, ACK';


--
-- Name: Installment; Type: TABLE; Schema: public
--

CREATE TABLE public."Installment" (
    installment_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    sequence_no integer NOT NULL,
    installment_type public."Installment_installment_type" NOT NULL,
    required_amount numeric(19,4) NOT NULL,
    currency character(3) NOT NULL,
    due_at timestamp with time zone NOT NULL,
    status public."Installment_status" NOT NULL,
    CONSTRAINT "Installment_required_amount_check" CHECK ((required_amount >= (0)::numeric)),
    CONSTRAINT "Installment_sequence_no_check" CHECK ((sequence_no > 0))
);


--
-- Name: COLUMN "Installment".installment_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".installment_id IS 'khóa chính một đợt thanh toán booking';


--
-- Name: COLUMN "Installment".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".booking_id IS 'FK Booking';


--
-- Name: COLUMN "Installment".sequence_no; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".sequence_no IS 'thứ tự; UNIQUE trong booking';


--
-- Name: COLUMN "Installment".installment_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".installment_type IS 'Deposit hoặc FinalFare; không có financing bên thứ ba';


--
-- Name: COLUMN "Installment".required_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".required_amount IS 'số phải trả của đợt';


--
-- Name: COLUMN "Installment".currency; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".currency IS 'tiền tệ thống nhất';


--
-- Name: COLUMN "Installment".due_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".due_at IS 'hạn thanh toán';


--
-- Name: COLUMN "Installment".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Installment".status IS 'Scheduled hoặc Cancelled; trạng thái Paid/Overdue tính từ Payment';


--
-- Name: Invoice; Type: TABLE; Schema: public
--

CREATE TABLE public."Invoice" (
    invoice_id uuid NOT NULL,
    booking_id uuid,
    onboard_account_id uuid,
    invoice_reference character varying(255) NOT NULL,
    document_type public."Invoice_document_type" NOT NULL,
    version_no integer NOT NULL,
    issued_at timestamp with time zone NOT NULL,
    source_cutoff_at timestamp with time zone NOT NULL,
    currency character(3) NOT NULL,
    snapshot_total_amount numeric(19,4) NOT NULL,
    snapshot_net_amount_due numeric(19,4) NOT NULL,
    status public."Invoice_status" NOT NULL,
    document_reference character varying(255),
    CONSTRAINT "Invoice_check" CHECK ((((booking_id IS NOT NULL) AND (onboard_account_id IS NULL)) OR ((booking_id IS NULL) AND (onboard_account_id IS NOT NULL)))),
    CONSTRAINT "Invoice_version_no_check" CHECK ((version_no > 0))
);


--
-- Name: COLUMN "Invoice".invoice_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".invoice_id IS 'khóa chính chứng từ/snapshot tài chính';


--
-- Name: COLUMN "Invoice".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".booking_id IS 'FK Booking nếu scope Booking';


--
-- Name: COLUMN "Invoice".onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".onboard_account_id IS 'FK OnboardAccount nếu scope Onboard; đúng một FK context khác NULL';


--
-- Name: COLUMN "Invoice".invoice_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".invoice_reference IS 'mã chứng từ duy nhất';


--
-- Name: COLUMN "Invoice".document_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".document_type IS 'BookingInvoice, PreliminaryFolio, FinalStatement hoặc AdjustmentStatement';


--
-- Name: COLUMN "Invoice".version_no; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".version_no IS 'phiên bản chứng từ; không ghi đè bản đã phát hành';


--
-- Name: COLUMN "Invoice".issued_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".issued_at IS 'thời điểm phát hành';


--
-- Name: COLUMN "Invoice".source_cutoff_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".source_cutoff_at IS 'mốc chốt dữ liệu nguồn';


--
-- Name: COLUMN "Invoice".currency; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".currency IS 'tiền tệ thống nhất của scope';


--
-- Name: COLUMN "Invoice".snapshot_total_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".snapshot_total_amount IS 'tổng từ dòng snapshot, không tự tạo charge';


--
-- Name: COLUMN "Invoice".snapshot_net_amount_due; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".snapshot_net_amount_due IS 'số dư chụp từ nguồn tại cutoff; không phải balance nhập tay';


--
-- Name: COLUMN "Invoice".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".status IS 'Draft, Issued, Superseded hoặc Voided';


--
-- Name: COLUMN "Invoice".document_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Invoice".document_reference IS 'tham chiếu file chứng từ';


--
-- Name: InvoiceLine; Type: TABLE; Schema: public
--

CREATE TABLE public."InvoiceLine" (
    invoice_line_id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    source_charge_id uuid,
    line_no integer NOT NULL,
    description_snapshot text NOT NULL,
    quantity_snapshot numeric(19,4) NOT NULL,
    base_amount_snapshot numeric(19,4) NOT NULL,
    tax_amount_snapshot numeric(19,4) NOT NULL,
    total_amount_snapshot numeric(19,4) NOT NULL,
    booking_fare_amount_snapshot numeric(19,4),
    CONSTRAINT "InvoiceLine_booking_fare_amount_snapshot_check" CHECK (((booking_fare_amount_snapshot IS NULL) OR (booking_fare_amount_snapshot >= (0)::numeric))),
    CONSTRAINT "InvoiceLine_line_no_check" CHECK ((line_no > 0)),
    CONSTRAINT "InvoiceLine_quantity_snapshot_check" CHECK ((quantity_snapshot > (0)::numeric)),
    CONSTRAINT "InvoiceLine_tax_amount_snapshot_check" CHECK ((tax_amount_snapshot >= (0)::numeric)),
    CONSTRAINT invoice_line_source_or_reversal_check CHECK ((((base_amount_snapshot >= (0)::numeric) AND (total_amount_snapshot >= (0)::numeric) AND (((source_charge_id IS NOT NULL) AND (booking_fare_amount_snapshot IS NULL)) OR ((source_charge_id IS NULL) AND (booking_fare_amount_snapshot IS NOT NULL)))) OR ((base_amount_snapshot < (0)::numeric) AND (total_amount_snapshot = base_amount_snapshot) AND (tax_amount_snapshot = (0)::numeric) AND (source_charge_id IS NULL) AND (booking_fare_amount_snapshot IS NULL))))
);


--
-- Name: TABLE "InvoiceLine"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."InvoiceLine" IS 'source_charge_id is optional for a booking-fare line. Exactly one of source_charge_id and booking_fare_amount_snapshot. Other amounts are immutable snapshots; no second fee is created.';


--
-- Name: COLUMN "InvoiceLine".invoice_line_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".invoice_line_id IS 'khóa chính dòng chứng từ';


--
-- Name: COLUMN "InvoiceLine".invoice_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".invoice_id IS 'FK Invoice';


--
-- Name: COLUMN "InvoiceLine".source_charge_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".source_charge_id IS 'FK Charge nguồn đã ghi nhận trong nhóm Onboard';


--
-- Name: COLUMN "InvoiceLine".line_no; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".line_no IS 'thứ tự; UNIQUE trong invoice';


--
-- Name: COLUMN "InvoiceLine".description_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".description_snapshot IS 'tên/mô tả tại thời điểm chốt';


--
-- Name: COLUMN "InvoiceLine".quantity_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".quantity_snapshot IS 'số lượng chụp từ nguồn';


--
-- Name: COLUMN "InvoiceLine".base_amount_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".base_amount_snapshot IS 'giá sau discount/entitlement, chưa cộng thuế của dòng';


--
-- Name: COLUMN "InvoiceLine".tax_amount_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".tax_amount_snapshot IS 'thuế đã tính ở Charge; MVP dùng cấu hình thuế đơn giản';


--
-- Name: COLUMN "InvoiceLine".total_amount_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".total_amount_snapshot IS 'tổng chụp từ Charge, không nhập độc lập';


--
-- Name: COLUMN "InvoiceLine".booking_fare_amount_snapshot; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."InvoiceLine".booking_fare_amount_snapshot IS 'ADDED: booking fare snapshot when source_charge_id is NULL; prevents inventing an onboard charge.';


--
-- Name: ItineraryChangeHistory; Type: TABLE; Schema: public
--

CREATE TABLE public."ItineraryChangeHistory" (
    change_history_id uuid NOT NULL,
    itinerary_id uuid NOT NULL,
    cruise_stop_id uuid,
    changed_entity_type character varying(50) NOT NULL,
    changed_entity_id uuid NOT NULL,
    change_type public."ItineraryChangeHistory_change_type" NOT NULL,
    before_data jsonb,
    after_data jsonb,
    change_summary character varying(1000) NOT NULL,
    reason character varying(1000) NOT NULL,
    changed_by_user_id uuid NOT NULL,
    changed_at timestamp with time zone NOT NULL
);


--
-- Name: COLUMN "ItineraryChangeHistory".change_history_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".change_history_id IS 'Mã bản ghi lịch sử.';


--
-- Name: COLUMN "ItineraryChangeHistory".itinerary_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".itinerary_id IS 'Hải trình bị thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".cruise_stop_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".cruise_stop_id IS 'Stop bị tác động nếu thay đổi ở cấp stop.';


--
-- Name: COLUMN "ItineraryChangeHistory".changed_entity_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".changed_entity_type IS 'Loại đối tượng thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".changed_entity_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".changed_entity_id IS 'ID đối tượng thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".change_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".change_type IS 'Loại thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".before_data; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".before_data IS 'Dữ liệu trước thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".after_data; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".after_data IS 'Dữ liệu sau thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".change_summary; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".change_summary IS 'Nội dung thay đổi dễ đọc.';


--
-- Name: COLUMN "ItineraryChangeHistory".reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".reason IS 'Lý do thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".changed_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".changed_by_user_id IS 'Người thay đổi.';


--
-- Name: COLUMN "ItineraryChangeHistory".changed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryChangeHistory".changed_at IS 'Thời điểm thay đổi.';


--
-- Name: ItineraryDay; Type: TABLE; Schema: public
--

CREATE TABLE public."ItineraryDay" (
    itinerary_day_id uuid NOT NULL,
    itinerary_id uuid NOT NULL,
    day_number integer NOT NULL,
    date date NOT NULL,
    day_type public."ItineraryDay_day_type" NOT NULL,
    ship_time_zone_id character varying(100),
    description character varying(500),
    day_role character varying(40) DEFAULT 'REGULAR'::character varying NOT NULL,
    source_day_description text,
    CONSTRAINT "ItineraryDay_day_number_check" CHECK ((day_number >= 1)),
    CONSTRAINT ck_itinerary_day_role CHECK (((day_role)::text = ANY ((ARRAY['DEPARTURE'::character varying, 'REGULAR'::character varying, 'ARRIVAL'::character varying, 'DEPARTURE_AND_ARRIVAL'::character varying])::text[])))
);


--
-- Name: COLUMN "ItineraryDay".itinerary_day_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".itinerary_day_id IS 'Mã ngày hành trình.';


--
-- Name: COLUMN "ItineraryDay".itinerary_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".itinerary_id IS 'Hải trình chứa ngày này.';


--
-- Name: COLUMN "ItineraryDay".day_number; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".day_number IS 'Số thứ tự ngày.';


--
-- Name: COLUMN "ItineraryDay".date; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".date IS 'Ngày lịch thực tế.';


--
-- Name: COLUMN "ItineraryDay".day_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".day_type IS 'SEA_DAY hoặc PORT_DAY.';


--
-- Name: COLUMN "ItineraryDay".ship_time_zone_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".ship_time_zone_id IS 'Múi giờ/giờ tàu áp dụng cho ngày.';


--
-- Name: COLUMN "ItineraryDay".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ItineraryDay".description IS 'Mô tả bổ sung.';


--
-- Name: LocationDevice; Type: TABLE; Schema: public
--

CREATE TABLE public."LocationDevice" (
    location_device_id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    device_code character varying(100) NOT NULL,
    device_name character varying(120),
    ble_identifier character varying(150),
    model_node_key character varying(200),
    device_type character varying(30) NOT NULL,
    status character varying(20) DEFAULT 'INACTIVE'::character varying NOT NULL,
    deck_id uuid,
    model_position_x double precision,
    model_position_y double precision,
    model_position_z double precision,
    model_rotation_x double precision DEFAULT 0 NOT NULL,
    model_rotation_y double precision DEFAULT 0 NOT NULL,
    model_rotation_z double precision DEFAULT 0 NOT NULL,
    tx_power_dbm double precision DEFAULT '-59'::integer NOT NULL,
    path_loss_exponent double precision DEFAULT 2.2 NOT NULL,
    model_units_per_meter double precision DEFAULT 1 NOT NULL,
    installed_at timestamp with time zone,
    installed_by character varying(100),
    last_seen_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    calibrated boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_location_device_path_loss CHECK (((path_loss_exponent >= (1)::double precision) AND (path_loss_exponent <= (5)::double precision))),
    CONSTRAINT ck_location_device_position CHECK ((((device_type)::text <> ALL ((ARRAY['BLE_BEACON'::character varying, 'BLE_RECEIVER'::character varying])::text[])) OR ((model_position_x IS NOT NULL) AND (model_position_y IS NOT NULL) AND (model_position_z IS NOT NULL)))),
    CONSTRAINT ck_location_device_scale CHECK (((model_units_per_meter >= (0.1)::double precision) AND (model_units_per_meter <= (10)::double precision))),
    CONSTRAINT ck_location_device_tx_power CHECK (((tx_power_dbm >= ('-100'::integer)::double precision) AND (tx_power_dbm <= ('-20'::integer)::double precision))),
    CONSTRAINT ck_location_device_type CHECK (((device_type)::text = ANY ((ARRAY['BLE_BEACON'::character varying, 'BLE_RECEIVER'::character varying, 'GPS'::character varying, 'OTHER'::character varying])::text[])))
);


--
-- Name: LocationRecord; Type: TABLE; Schema: public
--

CREATE TABLE public."LocationRecord" (
    location_record_id uuid DEFAULT gen_random_uuid() NOT NULL,
    location_device_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    deck_id uuid,
    cabin_id uuid,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    latitude numeric(10,7),
    longitude numeric(10,7),
    zone_key character varying(200),
    accuracy_meters numeric(8,2),
    rssi_dbm integer,
    estimated_distance_meters numeric(8,2),
    ble_identifier character varying(150),
    CONSTRAINT ck_location_record_distance CHECK (((estimated_distance_meters IS NULL) OR (estimated_distance_meters >= (0)::numeric))),
    CONSTRAINT ck_location_record_rssi CHECK (((rssi_dbm IS NULL) OR ((rssi_dbm >= '-127'::integer) AND (rssi_dbm <= '-1'::integer))))
);


--
-- Name: ModelImportIssue; Type: TABLE; Schema: public
--

CREATE TABLE public."ModelImportIssue" (
    model_import_issue_id uuid DEFAULT gen_random_uuid() NOT NULL,
    model_import_job_id uuid NOT NULL,
    object_identifier character varying(200),
    object_type character varying(30),
    error_code character varying(80) NOT NULL,
    message character varying(1000) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: ModelImportJob; Type: TABLE; Schema: public
--

CREATE TABLE public."ModelImportJob" (
    model_import_job_id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_model_id uuid NOT NULL,
    status character varying(20) NOT NULL,
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    finished_at timestamp with time zone,
    requested_by character varying(120),
    total_objects integer DEFAULT 0 NOT NULL,
    decks_imported integer DEFAULT 0 NOT NULL,
    cabins_imported integer DEFAULT 0 NOT NULL,
    objects_succeeded integer DEFAULT 0 NOT NULL,
    objects_failed integer DEFAULT 0 NOT NULL,
    objects_skipped integer DEFAULT 0 NOT NULL,
    error_message character varying(1000),
    CONSTRAINT "ModelImportJob_cabins_imported_check" CHECK ((cabins_imported >= 0)),
    CONSTRAINT "ModelImportJob_decks_imported_check" CHECK ((decks_imported >= 0)),
    CONSTRAINT "ModelImportJob_objects_failed_check" CHECK ((objects_failed >= 0)),
    CONSTRAINT "ModelImportJob_objects_skipped_check" CHECK ((objects_skipped >= 0)),
    CONSTRAINT "ModelImportJob_objects_succeeded_check" CHECK ((objects_succeeded >= 0)),
    CONSTRAINT "ModelImportJob_total_objects_check" CHECK ((total_objects >= 0)),
    CONSTRAINT ck_model_import_job_status CHECK (((status)::text = ANY ((ARRAY['RUNNING'::character varying, 'SUCCEEDED'::character varying, 'PARTIAL'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: Notification; Type: TABLE; Schema: public
--

CREATE TABLE public."Notification" (
    notification_id uuid NOT NULL,
    recipient_user_id uuid NOT NULL,
    booking_passenger_id uuid,
    notification_type character varying(255) NOT NULL,
    title character varying(255) NOT NULL,
    content text NOT NULL,
    created_at timestamp with time zone NOT NULL,
    read_at timestamp with time zone,
    port_call_alert_key character varying(120)
);


--
-- Name: COLUMN "Notification".notification_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".notification_id IS 'khóa chính thông báo cho một người nhận';


--
-- Name: COLUMN "Notification".recipient_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".recipient_user_id IS 'FK User nhận thông báo';


--
-- Name: COLUMN "Notification".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".booking_passenger_id IS 'FK BookingPassenger nếu gắn với chuyến; có thể NULL';


--
-- Name: COLUMN "Notification".notification_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".notification_type IS 'loại thông báo';


--
-- Name: COLUMN "Notification".title; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".title IS 'tiêu đề';


--
-- Name: COLUMN "Notification".content; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".content IS 'nội dung';


--
-- Name: COLUMN "Notification".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".created_at IS 'thời điểm tạo';


--
-- Name: COLUMN "Notification".read_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Notification".read_at IS 'thời điểm đọc; NULL nếu chưa đọc';


--
-- Name: OfflineSyncLog; Type: TABLE; Schema: public
--

CREATE TABLE public."OfflineSyncLog" (
    sync_log_id uuid NOT NULL,
    batch_id uuid NOT NULL,
    pos_terminal_id uuid,
    device_reference character varying(100),
    transaction_id uuid,
    onboard_account_id uuid,
    idempotency_key character varying(100) NOT NULL,
    sync_outcome character varying(30) NOT NULL,
    conflict_code character varying(100),
    error_detail text,
    occurrence_time timestamp with time zone NOT NULL,
    synced_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT "OfflineSyncLog_sync_outcome_check" CHECK (((sync_outcome)::text = ANY ((ARRAY['SYNCED'::character varying, 'DUPLICATE_IGNORED'::character varying, 'CONFLICT'::character varying, 'SYNC_FAILED'::character varying])::text[])))
);


--
-- Name: OnboardAccount; Type: TABLE; Schema: public
--

CREATE TABLE public."OnboardAccount" (
    onboard_account_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    status public."OnboardAccount_status" NOT NULL,
    credit_limit numeric(19,4),
    activated_at timestamp with time zone,
    closed_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    base_currency character(3) DEFAULT 'USD'::bpchar NOT NULL,
    primary_passenger_id uuid,
    pre_authorized_amount numeric(19,4) DEFAULT 0 NOT NULL,
    CONSTRAINT "OnboardAccount_credit_limit_check" CHECK (((credit_limit IS NULL) OR (credit_limit >= (0)::numeric)))
);


--
-- Name: COLUMN "OnboardAccount".onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".onboard_account_id IS 'Định danh duy nhất của tài khoản.';


--
-- Name: COLUMN "OnboardAccount".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".cruise_id IS 'Chuyến mà tài khoản có hiệu lực.';


--
-- Name: COLUMN "OnboardAccount".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".status IS 'Trạng thái vòng đời tài khoản.';


--
-- Name: COLUMN "OnboardAccount".credit_limit; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".credit_limit IS 'Hạn mức tín dụng toàn tài khoản nếu áp dụng.';


--
-- Name: COLUMN "OnboardAccount".activated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".activated_at IS 'Thời điểm kích hoạt.';


--
-- Name: COLUMN "OnboardAccount".closed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".closed_at IS 'Thời điểm tài khoản đóng.';


--
-- Name: COLUMN "OnboardAccount".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "OnboardAccount".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccount".updated_at IS 'Thời điểm cập nhật gần nhất.';


--
-- Name: OnboardAccountMember; Type: TABLE; Schema: public
--

CREATE TABLE public."OnboardAccountMember" (
    account_member_id uuid NOT NULL,
    onboard_account_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    member_role public."OnboardAccountMember_member_role" NOT NULL,
    charge_permission public."OnboardAccountMember_charge_permission" NOT NULL,
    status public."OnboardAccountMember_status" NOT NULL,
    effective_from timestamp with time zone,
    effective_to timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL
);


--
-- Name: COLUMN "OnboardAccountMember".account_member_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".account_member_id IS 'Định danh quan hệ thành viên.';


--
-- Name: COLUMN "OnboardAccountMember".onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".onboard_account_id IS 'Tài khoản mà thành viên được gắn vào.';


--
-- Name: COLUMN "OnboardAccountMember".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".passenger_id IS 'Hành khách được phép sử dụng tài khoản.';


--
-- Name: COLUMN "OnboardAccountMember".member_role; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".member_role IS 'Vai trò OWNER hoặc AUTHORIZED.';


--
-- Name: COLUMN "OnboardAccountMember".charge_permission; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".charge_permission IS 'ALLOWED hoặc NOT_ALLOWED.';


--
-- Name: COLUMN "OnboardAccountMember".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".status IS 'ACTIVE hoặc REVOKED.';


--
-- Name: COLUMN "OnboardAccountMember".effective_from; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".effective_from IS 'Thời điểm quyền bắt đầu.';


--
-- Name: COLUMN "OnboardAccountMember".effective_to; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".effective_to IS 'Thời điểm quyền kết thúc.';


--
-- Name: COLUMN "OnboardAccountMember".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "OnboardAccountMember".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardAccountMember".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: OnboardAllowanceChange; Type: TABLE; Schema: public
--

CREATE TABLE public."OnboardAllowanceChange" (
    change_id uuid NOT NULL,
    onboard_account_id uuid NOT NULL,
    actor_user_id uuid NOT NULL,
    allocated_amount numeric(19,4) NOT NULL,
    member_limits_json text NOT NULL,
    recorded_at timestamp with time zone NOT NULL,
    CONSTRAINT "OnboardAllowanceChange_allocated_amount_check" CHECK ((allocated_amount >= (0)::numeric))
);


--
-- Name: OnboardTransaction; Type: TABLE; Schema: public
--

CREATE TABLE public."OnboardTransaction" (
    transaction_id uuid NOT NULL,
    onboard_account_id uuid NOT NULL,
    passenger_id uuid,
    transaction_type public."OnboardTransaction_transaction_type" NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency_code character(3) NOT NULL,
    transaction_time timestamp with time zone NOT NULL,
    posted_at timestamp with time zone,
    status public."OnboardTransaction_status" NOT NULL,
    source_type character varying(255),
    source_reference_id uuid,
    original_transaction_id uuid,
    created_by_user_id uuid,
    sync_status public."OnboardTransaction_sync_status",
    synced_at timestamp with time zone,
    description character varying(500),
    pos_terminal_id uuid,
    device_reference character varying(100),
    idempotency_key character varying(100),
    service_reference character varying(255),
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT "OnboardTransaction_amount_check" CHECK ((amount <> (0)::numeric))
);


--
-- Name: TABLE "OnboardTransaction"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."OnboardTransaction" IS 'INTEGRATION DECISION: signed amount. CHARGE > 0, PAYMENT < 0, actual REFUND > 0, charge VOID < 0; ADJUSTMENT signed. Balance = SUM(amount) WHERE status=POSTED. SourceType + SourceReferenceId is polymorphic, not FK. PAYMENT/REFUND entry must resolve to one confirmed payment/completed refund and be posted once. Booking payments enter booking balance, never again reduce onboard charges.';


--
-- Name: COLUMN "OnboardTransaction".transaction_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".transaction_id IS 'Mã giao dịch.';


--
-- Name: COLUMN "OnboardTransaction".onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".onboard_account_id IS 'Tài khoản chịu tác động.';


--
-- Name: COLUMN "OnboardTransaction".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".passenger_id IS 'Hành khách thực tế phát sinh.';


--
-- Name: COLUMN "OnboardTransaction".transaction_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".transaction_type IS 'Loại tác động được ghi trong ledger.';


--
-- Name: COLUMN "OnboardTransaction".amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".amount IS 'Giá trị giao dịch.';


--
-- Name: COLUMN "OnboardTransaction".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".currency_code IS 'Đồng tiền.';


--
-- Name: COLUMN "OnboardTransaction".transaction_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".transaction_time IS 'Thời điểm nghiệp vụ phát sinh.';


--
-- Name: COLUMN "OnboardTransaction".posted_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".posted_at IS 'Thời điểm được ghi chính thức.';


--
-- Name: COLUMN "OnboardTransaction".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".status IS 'PENDING, POSTED, FAILED.';


--
-- Name: COLUMN "OnboardTransaction".source_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".source_type IS 'Nguồn phát sinh.';


--
-- Name: COLUMN "OnboardTransaction".source_reference_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".source_reference_id IS 'ID bản ghi nguồn.';


--
-- Name: COLUMN "OnboardTransaction".original_transaction_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".original_transaction_id IS 'Transaction gốc được void/refund/adjust.';


--
-- Name: COLUMN "OnboardTransaction".created_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".created_by_user_id IS 'Người ghi nhận.';


--
-- Name: COLUMN "OnboardTransaction".sync_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".sync_status IS 'Trạng thái đồng bộ khi giao dịch được tạo trong chế độ Offline POS.';


--
-- Name: COLUMN "OnboardTransaction".synced_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".synced_at IS 'Thời điểm đồng bộ thành công.';


--
-- Name: COLUMN "OnboardTransaction".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OnboardTransaction".description IS 'Mô tả ngắn.';


--
-- Name: OperationalIssue; Type: TABLE; Schema: public
--

CREATE TABLE public."OperationalIssue" (
    issue_id uuid NOT NULL,
    issue_code character varying(30) NOT NULL,
    cruise_id uuid,
    ship_id uuid NOT NULL,
    cabin_id uuid,
    issue_type public."OperationalIssue_issue_type" NOT NULL,
    severity public."OperationalIssue_severity" NOT NULL,
    description text NOT NULL,
    reported_at timestamp with time zone NOT NULL,
    resolved_at timestamp with time zone,
    status public."OperationalIssue_status" NOT NULL,
    reported_by uuid NOT NULL,
    resolved_by uuid,
    resolution text,
    assigned_to uuid,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    verified_by uuid,
    verified_at timestamp with time zone,
    CONSTRAINT "OperationalIssue_check" CHECK (((issue_type <> 'CABIN'::public."OperationalIssue_issue_type") OR (cabin_id IS NOT NULL))),
    CONSTRAINT "OperationalIssue_check1" CHECK (((resolved_at IS NULL) OR (resolved_at >= reported_at)))
);


--
-- Name: COLUMN "OperationalIssue".issue_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".issue_id IS 'Khóa chính';


--
-- Name: COLUMN "OperationalIssue".issue_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".issue_code IS 'BR-OI-01';


--
-- Name: COLUMN "OperationalIssue".cruise_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".cruise_id IS 'BR-OI-03';


--
-- Name: COLUMN "OperationalIssue".ship_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".ship_id IS 'BR-OI-02';


--
-- Name: COLUMN "OperationalIssue".cabin_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".cabin_id IS 'BR-OI-04';


--
-- Name: COLUMN "OperationalIssue".issue_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".issue_type IS 'Bỏ khoảng trắng thừa so với đặc tả';


--
-- Name: COLUMN "OperationalIssue".severity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".severity IS 'Mức độ nghiêm trọng';


--
-- Name: COLUMN "OperationalIssue".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".description IS 'Mô tả sự cố';


--
-- Name: COLUMN "OperationalIssue".reported_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".reported_at IS 'Thời điểm báo cáo';


--
-- Name: COLUMN "OperationalIssue".resolved_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".resolved_at IS 'Bắt buộc khi RESOLVED/CLOSED';


--
-- Name: COLUMN "OperationalIssue".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".status IS 'Xem mục 3';


--
-- Name: COLUMN "OperationalIssue".reported_by; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".reported_by IS 'Người báo cáo';


--
-- Name: COLUMN "OperationalIssue".resolved_by; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".resolved_by IS 'Bắt buộc khi RESOLVED/CLOSED';


--
-- Name: COLUMN "OperationalIssue".resolution; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".resolution IS 'Bắt buộc khi RESOLVED/CLOSED';


--
-- Name: COLUMN "OperationalIssue".assigned_to; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".assigned_to IS 'Người phụ trách xử lý; giữ lại vì luồng có bước Assign Responsible Staff';


--
-- Name: COLUMN "OperationalIssue".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".created_at IS 'Hệ thống sinh';


--
-- Name: COLUMN "OperationalIssue".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalIssue".updated_at IS 'Đặc tả chưa có, thêm cho thống nhất với các bảng khác';


--
-- Name: OperationalRegulation; Type: TABLE; Schema: public
--

CREATE TABLE public."OperationalRegulation" (
    regulation_id uuid NOT NULL,
    regulation_code character varying(30) NOT NULL,
    name character varying(150) NOT NULL,
    description text,
    regulation_type public."OperationalRegulation_regulation_type" NOT NULL,
    scope public."OperationalRegulation_scope" NOT NULL,
    value character varying(100) NOT NULL,
    unit public."OperationalRegulation_unit",
    effective_from timestamp with time zone NOT NULL,
    effective_to timestamp with time zone,
    status public."OperationalRegulation_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    owning_cruise_id uuid,
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT "OperationalRegulation_check" CHECK (((effective_to IS NULL) OR (effective_to > effective_from))),
    CONSTRAINT ck_private_regulation_scope CHECK (((owning_cruise_id IS NULL) OR (scope = 'CRUISE'::public."OperationalRegulation_scope")))
);


--
-- Name: COLUMN "OperationalRegulation".regulation_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".regulation_id IS 'Đặc tả ghi UUID, đổi sang INT cho thống nhất với các bảng khác';


--
-- Name: COLUMN "OperationalRegulation".regulation_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".regulation_code IS 'BR-REG-01';


--
-- Name: COLUMN "OperationalRegulation".name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".name IS 'Tên quy định';


--
-- Name: COLUMN "OperationalRegulation".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".description IS 'Mô tả chi tiết';


--
-- Name: COLUMN "OperationalRegulation".regulation_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".regulation_type IS 'Giá trị đề xuất vì đặc tả chưa liệt kê';


--
-- Name: COLUMN "OperationalRegulation".scope; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".scope IS 'GLOBAL áp dụng toàn hệ thống; SHIP/CRUISE cần có bảng nối';


--
-- Name: COLUMN "OperationalRegulation".value; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".value IS 'Đặc tả ghi Decimal/String; lưu dạng chuỗi và ép kiểu theo regulation_type và unit';


--
-- Name: COLUMN "OperationalRegulation".unit; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".unit IS 'Giá trị đề xuất; NONE hoặc NULL khi value là văn bản';


--
-- Name: COLUMN "OperationalRegulation".effective_from; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".effective_from IS 'Bắt đầu hiệu lực';


--
-- Name: COLUMN "OperationalRegulation".effective_to; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".effective_to IS 'NULL nghĩa là không có ngày kết thúc (BR-REG-02)';


--
-- Name: COLUMN "OperationalRegulation".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".status IS 'Giá trị đề xuất; chỉ ACTIVE được dùng để kiểm tra (BR-REG-03)';


--
-- Name: COLUMN "OperationalRegulation".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".created_at IS 'Đặc tả chưa có hai cột này, thêm cho thống nhất';


--
-- Name: COLUMN "OperationalRegulation".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."OperationalRegulation".updated_at IS 'Đặc tả chưa có hai cột này, thêm cho thống nhất';


--
-- Name: OperationalSeedEmployee; Type: TABLE; Schema: public
--

CREATE TABLE public."OperationalSeedEmployee" (
    employee_code character varying(50) NOT NULL,
    full_name character varying(180) NOT NULL,
    department character varying(150) NOT NULL,
    "position" character varying(150) NOT NULL,
    proposed_role character varying(50) NOT NULL,
    proposed_email character varying(100) NOT NULL,
    status character varying(20) DEFAULT 'DRAFT'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "OperationalSeedEmployee_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'IMPORTED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: OperationalSeedTour; Type: TABLE; Schema: public
--

CREATE TABLE public."OperationalSeedTour" (
    tour_code character varying(50) NOT NULL,
    tour_name character varying(250) NOT NULL,
    port_region character varying(150) NOT NULL,
    duration_minutes integer NOT NULL,
    capacity integer NOT NULL,
    reference_price_vnd numeric(19,4) NOT NULL,
    status character varying(20) DEFAULT 'DRAFT'::character varying NOT NULL,
    verified_port_id uuid,
    verified_supplier_id uuid,
    reviewed_by uuid,
    reviewed_at timestamp with time zone,
    port_evidence_url text,
    supplier_evidence_url text,
    review_note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    verified_destination_id uuid,
    verified_cruise_stop_id uuid,
    verified_travel_minutes integer,
    verified_tour_start_time timestamp with time zone,
    verified_planned_return_time timestamp with time zone,
    CONSTRAINT "OperationalSeedTour_capacity_check" CHECK ((capacity > 0)),
    CONSTRAINT "OperationalSeedTour_check" CHECK (((reviewed_by IS NULL) = (reviewed_at IS NULL))),
    CONSTRAINT "OperationalSeedTour_check1" CHECK ((((status)::text <> 'VERIFIED'::text) OR ((verified_port_id IS NOT NULL) AND (verified_supplier_id IS NOT NULL) AND (reviewed_by IS NOT NULL) AND (reviewed_at IS NOT NULL) AND (port_evidence_url IS NOT NULL) AND (supplier_evidence_url IS NOT NULL) AND (review_note IS NOT NULL) AND ((char_length(btrim(review_note)) >= 12) AND (char_length(btrim(review_note)) <= 2000)) AND (port_evidence_url ~* '^https?://[^ ]+'::text) AND (supplier_evidence_url ~* '^https?://[^ ]+'::text)))),
    CONSTRAINT "OperationalSeedTour_duration_minutes_check" CHECK ((duration_minutes > 0)),
    CONSTRAINT "OperationalSeedTour_reference_price_vnd_check" CHECK ((reference_price_vnd >= (0)::numeric)),
    CONSTRAINT "OperationalSeedTour_status_check" CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'VERIFIED'::character varying, 'REJECTED'::character varying])::text[]))),
    CONSTRAINT operational_seed_tour_travel_minutes_check CHECK (((verified_travel_minutes IS NULL) OR (verified_travel_minutes >= 0)))
);


--
-- Name: Port; Type: TABLE; Schema: public
--

CREATE TABLE public."Port" (
    port_id uuid NOT NULL,
    port_code character varying(50),
    port_name character varying(200) NOT NULL,
    country_code character(2) NOT NULL,
    time_zone_id character varying(100) NOT NULL,
    latitude numeric,
    longitude numeric,
    status public."Port_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    destination_id uuid,
    description character varying(1000),
    location_type character varying(20),
    domestic_region character varying(20),
    coordinate_source jsonb
);


--
-- Name: COLUMN "Port".port_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".port_id IS 'Mã cảng.';


--
-- Name: COLUMN "Port".port_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".port_code IS 'Mã nghiệp vụ/định danh cảng.';


--
-- Name: COLUMN "Port".port_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".port_name IS 'Tên cảng.';


--
-- Name: COLUMN "Port".country_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".country_code IS 'Quốc gia.';


--
-- Name: COLUMN "Port".time_zone_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".time_zone_id IS 'Múi giờ địa phương.';


--
-- Name: COLUMN "Port".latitude; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".latitude IS 'Vĩ độ.';


--
-- Name: COLUMN "Port".longitude; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".longitude IS 'Kinh độ.';


--
-- Name: COLUMN "Port".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".status IS 'ACTIVE/INACTIVE.';


--
-- Name: COLUMN "Port".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Port".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Port".updated_at IS 'Cập nhật gần nhất.';


--
-- Name: PortDestinationAccess; Type: TABLE; Schema: public
--

CREATE TABLE public."PortDestinationAccess" (
    port_id uuid NOT NULL,
    destination_id uuid NOT NULL
);


--
-- Name: Supplier; Type: TABLE; Schema: public
--

CREATE TABLE public."Supplier" (
    supplier_id uuid NOT NULL,
    supplier_name character varying(250) NOT NULL,
    supplier_type character varying(100),
    contact_name character varying(200) NOT NULL,
    contact_phone character varying(50),
    contact_email character varying(255),
    status public."Supplier_status" NOT NULL,
    notes character varying(1000),
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    verification_status character varying(30) DEFAULT 'PENDING'::character varying NOT NULL,
    verified_at timestamp with time zone,
    verified_by uuid,
    verification_notes character varying(1000),
    CONSTRAINT "Supplier_verification_status_check" CHECK (((verification_status)::text = ANY ((ARRAY['PENDING'::character varying, 'VERIFIED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: COLUMN "Supplier".supplier_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".supplier_id IS 'Mã nhà cung cấp.';


--
-- Name: COLUMN "Supplier".supplier_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".supplier_name IS 'Tên nhà cung cấp.';


--
-- Name: COLUMN "Supplier".supplier_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".supplier_type IS 'Loại nhà cung cấp nếu nhóm cần phân loại.';


--
-- Name: COLUMN "Supplier".contact_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".contact_name IS 'Đầu mối vận hành.';


--
-- Name: COLUMN "Supplier".contact_phone; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".contact_phone IS 'Số liên hệ.';


--
-- Name: COLUMN "Supplier".contact_email; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".contact_email IS 'Email liên hệ.';


--
-- Name: COLUMN "Supplier".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".status IS 'ACTIVE/INACTIVE.';


--
-- Name: COLUMN "Supplier".notes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".notes IS 'Ghi chú điều kiện/phối hợp.';


--
-- Name: COLUMN "Supplier".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Supplier".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".updated_at IS 'Cập nhật gần nhất.';


--
-- Name: COLUMN "Supplier".verification_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".verification_status IS 'Trạng thái xác minh: PENDING, VERIFIED, REJECTED.';


--
-- Name: COLUMN "Supplier".verified_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".verified_at IS 'Thời điểm xác minh nhà cung cấp.';


--
-- Name: COLUMN "Supplier".verified_by; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".verified_by IS 'ID nhân viên thực hiện xác minh.';


--
-- Name: COLUMN "Supplier".verification_notes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Supplier".verification_notes IS 'Ghi chú xác minh nhà cung cấp.';


--
-- Name: OperationalVerifiedTour; Type: VIEW; Schema: public
--

CREATE VIEW public."OperationalVerifiedTour" AS
 SELECT t.tour_code,
    t.tour_name,
    t.port_region,
    t.duration_minutes,
    t.capacity,
    t.reference_price_vnd,
    t.verified_port_id,
    t.verified_destination_id,
    t.verified_cruise_stop_id,
    t.verified_supplier_id,
    t.verified_travel_minutes,
    t.verified_tour_start_time,
    t.verified_planned_return_time,
    t.reviewed_by,
    t.reviewed_at
   FROM (((((public."OperationalSeedTour" t
     JOIN public."Port" p ON ((p.port_id = t.verified_port_id)))
     JOIN public."PortDestinationAccess" a ON (((a.port_id = p.port_id) AND (a.destination_id = t.verified_destination_id))))
     JOIN public."Destination" d ON (((d.destination_id = a.destination_id) AND (d.status = 'ACTIVE'::public."Destination_status"))))
     JOIN public."CruiseStop" cs ON (((cs.cruise_stop_id = t.verified_cruise_stop_id) AND (cs.port_id = p.port_id))))
     JOIN public."Supplier" s ON ((s.supplier_id = t.verified_supplier_id)))
  WHERE (((t.status)::text = 'VERIFIED'::text) AND (t.verified_destination_id IS NOT NULL) AND (t.verified_cruise_stop_id IS NOT NULL) AND (t.verified_travel_minutes IS NOT NULL) AND (t.verified_tour_start_time IS NOT NULL) AND (t.verified_planned_return_time IS NOT NULL) AND ((cs.status)::text <> ALL (ARRAY['OMITTED'::text, 'SUBSTITUTED'::text])) AND ((cs.destination_id = t.verified_destination_id) OR (EXISTS ( SELECT 1
           FROM public."CruiseDestinationVisit" v
          WHERE ((v.cruise_stop_id = cs.cruise_stop_id) AND (v.destination_id = t.verified_destination_id))))) AND ((p.status)::text = 'ACTIVE'::text) AND (TRIM(BOTH FROM p.country_code) = 'VN'::text) AND (p.latitude IS NOT NULL) AND (p.longitude IS NOT NULL) AND ((s.status)::text = 'ACTIVE'::text) AND ((s.verification_status)::text = 'VERIFIED'::text));


--
-- Name: PackageEntitlement; Type: TABLE; Schema: public
--

CREATE TABLE public."PackageEntitlement" (
    package_entitlement_id uuid DEFAULT gen_random_uuid() NOT NULL,
    tour_package_id uuid NOT NULL,
    service_category_id uuid NOT NULL,
    benefit_type character varying(20) NOT NULL,
    quantity_limit integer,
    unit_code character varying(30),
    discount_percent numeric(5,2),
    owner_scope character varying(20) DEFAULT 'PASSENGER'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "PackageEntitlement_benefit_type_check" CHECK (((benefit_type)::text = ANY ((ARRAY['INCLUDED'::character varying, 'LIMITED'::character varying, 'DISCOUNT'::character varying, 'NOT_INCLUDED'::character varying])::text[]))),
    CONSTRAINT "PackageEntitlement_discount_percent_check" CHECK (((discount_percent IS NULL) OR ((discount_percent >= (0)::numeric) AND (discount_percent <= (100)::numeric)))),
    CONSTRAINT "PackageEntitlement_owner_scope_check" CHECK (((owner_scope)::text = ANY ((ARRAY['PASSENGER'::character varying, 'CABIN'::character varying, 'BOOKING'::character varying, 'GROUP'::character varying])::text[]))),
    CONSTRAINT "PackageEntitlement_quantity_limit_check" CHECK (((quantity_limit IS NULL) OR (quantity_limit >= 0)))
);


--
-- Name: Participation; Type: TABLE; Schema: public
--

CREATE TABLE public."Participation" (
    participation_id uuid NOT NULL,
    registration_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    onboard_activity_id uuid,
    check_in_time timestamp with time zone,
    check_out_time timestamp with time zone,
    status public."Participation_status" NOT NULL,
    notes character varying(500),
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    shore_excursion_id uuid,
    CONSTRAINT "Participation_check" CHECK ((((onboard_activity_id IS NOT NULL) AND (shore_excursion_id IS NULL)) OR ((onboard_activity_id IS NULL) AND (shore_excursion_id IS NOT NULL)))),
    CONSTRAINT "Participation_check1" CHECK (((check_out_time IS NULL) OR ((check_in_time IS NOT NULL) AND (check_out_time >= check_in_time))))
);


--
-- Name: TABLE "Participation"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."Participation" IS 'One attendance record per Registration (MVP choice). Passenger and target must match Registration; redundant source fields retained for compatibility. Group quantities do not identify every attendee; use one Registration per named participant when individual attendance is needed.';


--
-- Name: COLUMN "Participation".participation_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".participation_id IS 'Mã lượt tham gia.';


--
-- Name: COLUMN "Participation".registration_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".registration_id IS 'Registration tương ứng.';


--
-- Name: COLUMN "Participation".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".passenger_id IS 'Hành khách tham gia.';


--
-- Name: COLUMN "Participation".onboard_activity_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".onboard_activity_id IS 'Activity được tham gia.';


--
-- Name: COLUMN "Participation".check_in_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".check_in_time IS 'Thời điểm ghi nhận tham gia.';


--
-- Name: COLUMN "Participation".check_out_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".check_out_time IS 'Thời điểm kết thúc/rời hoạt động.';


--
-- Name: COLUMN "Participation".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".status IS 'Trạng thái tham gia.';


--
-- Name: COLUMN "Participation".notes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".notes IS 'Ghi chú.';


--
-- Name: COLUMN "Participation".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Participation".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: COLUMN "Participation".shore_excursion_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Participation".shore_excursion_id IS 'ADDED: must match the target of Registration.';


--
-- Name: Passenger; Type: TABLE; Schema: public
--

CREATE TABLE public."Passenger" (
    passenger_id uuid NOT NULL,
    user_id uuid,
    full_name character varying(255) NOT NULL,
    date_of_birth date,
    nationality character varying(255),
    document_type public."Passenger_document_type",
    document_number_protected character varying(255),
    email character varying(255),
    phone_number character varying(255),
    created_at timestamp with time zone NOT NULL
);


--
-- Name: COLUMN "Passenger".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".passenger_id IS 'khóa chính hồ sơ hành khách';


--
-- Name: COLUMN "Passenger".user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".user_id IS 'FK User; NULL nếu khách chưa có tài khoản';


--
-- Name: COLUMN "Passenger".full_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".full_name IS 'họ tên hành khách';


--
-- Name: COLUMN "Passenger".date_of_birth; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".date_of_birth IS 'ngày sinh';


--
-- Name: COLUMN "Passenger".nationality; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".nationality IS 'quốc tịch nếu cần cho hồ sơ';


--
-- Name: COLUMN "Passenger".document_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".document_type IS 'NationalID hoặc Passport theo yêu cầu của chuyến';


--
-- Name: COLUMN "Passenger".document_number_protected; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".document_number_protected IS 'số giấy tờ được bảo vệ, không đưa vào QR/thẻ';


--
-- Name: COLUMN "Passenger".email; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".email IS 'email liên hệ';


--
-- Name: COLUMN "Passenger".phone_number; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".phone_number IS 'số điện thoại liên hệ';


--
-- Name: COLUMN "Passenger".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Passenger".created_at IS 'thời điểm tạo hồ sơ';


--
-- Name: PassengerBleIdentity; Type: TABLE; Schema: public
--

CREATE TABLE public."PassengerBleIdentity" (
    passenger_ble_identity_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    ble_identifier character varying(150) NOT NULL,
    active_ble_identifier character varying(150),
    active_booking_passenger_id uuid,
    status character varying(20) NOT NULL,
    device_name character varying(80),
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    assigned_by character varying(100),
    revoked_at timestamp with time zone,
    revoked_by character varying(100),
    revocation_reason character varying(500),
    CONSTRAINT ck_passenger_ble_active_fields CHECK (((((status)::text = 'ACTIVE'::text) AND (active_ble_identifier IS NOT NULL) AND (active_booking_passenger_id IS NOT NULL)) OR (((status)::text = 'REVOKED'::text) AND (active_ble_identifier IS NULL) AND (active_booking_passenger_id IS NULL)))),
    CONSTRAINT ck_passenger_ble_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'REVOKED'::character varying])::text[])))
);


--
-- Name: PassengerCardClaim; Type: TABLE; Schema: public
--

CREATE TABLE public."PassengerCardClaim" (
    booking_passenger_id uuid NOT NULL,
    code_hash character varying(64) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    consumed_at timestamp with time zone
);


--
-- Name: PassengerIdentifier; Type: TABLE; Schema: public
--

CREATE TABLE public."PassengerIdentifier" (
    passenger_identifier_id uuid NOT NULL,
    cruise_checkin_id uuid NOT NULL,
    identifier_type public."PassengerIdentifier_identifier_type" NOT NULL,
    secure_token_reference character varying(255) NOT NULL,
    issued_at timestamp with time zone NOT NULL,
    valid_to timestamp with time zone NOT NULL,
    status public."PassengerIdentifier_status" NOT NULL,
    previous_identifier_id uuid,
    revoked_at timestamp with time zone,
    last_known_area character varying(255),
    location_updated_at timestamp with time zone
);


--
-- Name: COLUMN "PassengerIdentifier".passenger_identifier_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".passenger_identifier_id IS 'khóa chính QR/thẻ định danh';


--
-- Name: COLUMN "PassengerIdentifier".cruise_checkin_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".cruise_checkin_id IS 'FK CruiseCheckin; nguồn duy nhất nối credential với người đi/chuyến';


--
-- Name: COLUMN "PassengerIdentifier".identifier_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".identifier_type IS 'QR, CruiseCard hoặc WearableDemo';


--
-- Name: COLUMN "PassengerIdentifier".secure_token_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".secure_token_reference IS 'token duy nhất, không chứa toàn bộ PII hoặc thẻ thanh toán';


--
-- Name: COLUMN "PassengerIdentifier".issued_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".issued_at IS 'thời điểm cấp';


--
-- Name: COLUMN "PassengerIdentifier".valid_to; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".valid_to IS 'hạn dùng theo voyage';


--
-- Name: COLUMN "PassengerIdentifier".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".status IS 'Active, Revoked hoặc Expired';


--
-- Name: COLUMN "PassengerIdentifier".previous_identifier_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".previous_identifier_id IS 'FK PassengerIdentifier bị thay thế nếu mất/hỏng';


--
-- Name: COLUMN "PassengerIdentifier".revoked_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".revoked_at IS 'thời điểm vô hiệu hóa';


--
-- Name: COLUMN "PassengerIdentifier".last_known_area; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".last_known_area IS 'vị trí gần nhất nếu demo BLE/3D cần hiển thị; cache, không phải lịch sử hay nguồn presence';


--
-- Name: COLUMN "PassengerIdentifier".location_updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."PassengerIdentifier".location_updated_at IS 'thời điểm quan sát vị trí gần nhất; có thể NULL';


--
-- Name: PassengerNfcCard; Type: TABLE; Schema: public
--

CREATE TABLE public."PassengerNfcCard" (
    booking_passenger_id uuid NOT NULL,
    cruise_id uuid NOT NULL,
    card_identifier character varying(64) NOT NULL,
    confirmed_by uuid NOT NULL,
    confirmed_at timestamp with time zone NOT NULL
);


--
-- Name: Payment; Type: TABLE; Schema: public
--

CREATE TABLE public."Payment" (
    payment_id uuid NOT NULL,
    booking_id uuid,
    onboard_account_id uuid,
    installment_id uuid,
    final_settlement_id uuid,
    operation_type public."Payment_operation_type" NOT NULL,
    retry_of_payment_id uuid,
    parent_operation_id uuid,
    payment_method public."Payment_payment_method" NOT NULL,
    requested_amount numeric(19,4) NOT NULL,
    confirmed_amount numeric(19,4),
    currency character(3) NOT NULL,
    requested_at timestamp with time zone NOT NULL,
    confirmed_at timestamp with time zone,
    processor_reference character varying(255),
    internal_receipt_reference character varying(255),
    status public."Payment_status" NOT NULL,
    failure_reason text,
    idempotency_key character varying(255) NOT NULL,
    registered_payment_method_id uuid,
    provider character varying(50),
    payment_token character varying(255),
    authorized_amount numeric(19,4),
    captured_amount numeric(19,4),
    refunded_amount numeric(19,4) DEFAULT 0 NOT NULL,
    original_amount numeric(19,4),
    original_currency character(3),
    converted_amount numeric(19,4),
    settlement_currency character(3),
    exchange_rate_applied numeric(19,6),
    exchange_rate_source character varying(100),
    exchange_rate_timestamp timestamp with time zone,
    authorized_at timestamp with time zone,
    captured_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    checkout_payment_type character varying(30),
    qr_code_url text,
    qr_bank_name character varying(100),
    qr_account_number character varying(100),
    qr_account_holder_name character varying(255),
    qr_expires_at timestamp with time zone,
    CONSTRAINT "Payment_requested_amount_check" CHECK ((requested_amount > (0)::numeric)),
    CONSTRAINT chk_payment_booking_onboard_excl CHECK ((NOT ((booking_id IS NOT NULL) AND (onboard_account_id IS NOT NULL))))
);


--
-- Name: COLUMN "Payment".payment_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".payment_id IS 'khóa chính một thao tác/lần thử thu tiền';


--
-- Name: COLUMN "Payment".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".booking_id IS 'FK Booking nếu context booking';


--
-- Name: COLUMN "Payment".onboard_account_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".onboard_account_id IS 'FK OnboardAccount nếu context onboard; đúng một context khác NULL';


--
-- Name: COLUMN "Payment".installment_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".installment_id IS 'FK Installment nếu trả một đợt; NULL ở thanh toán account';


--
-- Name: COLUMN "Payment".final_settlement_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".final_settlement_id IS 'FK FinalSettlement nếu trả số dư cuối chuyến';


--
-- Name: COLUMN "Payment".operation_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".operation_type IS 'Collect hoặc Void; Void chỉ dùng cho lần thu chưa hoàn tất, tiền đã thu dùng Refund';


--
-- Name: COLUMN "Payment".retry_of_payment_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".retry_of_payment_id IS 'FK Payment lần thử thất bại trước; không ghi đè bản cũ';


--
-- Name: COLUMN "Payment".parent_operation_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".parent_operation_id IS 'FK Payment gốc nếu Void; NULL với Collect, tách ý nghĩa với retry';


--
-- Name: COLUMN "Payment".payment_method; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".payment_method IS 'Cash hoặc GatewaySandbox theo phương thức nhóm triển khai';


--
-- Name: COLUMN "Payment".requested_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".requested_amount IS 'số đề nghị thu';


--
-- Name: COLUMN "Payment".confirmed_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".confirmed_amount IS 'tiền thực thu chỉ khi Collect Confirmed; không có authorization hold trong MVP';


--
-- Name: COLUMN "Payment".currency; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".currency IS 'tiền tệ thống nhất';


--
-- Name: COLUMN "Payment".requested_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".requested_at IS 'thời điểm tạo thao tác';


--
-- Name: COLUMN "Payment".confirmed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".confirmed_at IS 'thời điểm callback sandbox/cash đã được xác nhận';


--
-- Name: COLUMN "Payment".processor_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".processor_reference IS 'reference sandbox nếu dùng gateway';


--
-- Name: COLUMN "Payment".internal_receipt_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".internal_receipt_reference IS 'reference nội bộ cho cash; phải có reference phù hợp khi Confirmed';


--
-- Name: COLUMN "Payment".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".status IS 'Pending, Confirmed, Failed hoặc Cancelled';


--
-- Name: COLUMN "Payment".failure_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".failure_reason IS 'lý do thất bại';


--
-- Name: COLUMN "Payment".idempotency_key; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Payment".idempotency_key IS 'khóa duy nhất chống submit/callback trùng';


--
-- Name: PaymentAttempt; Type: TABLE; Schema: public
--

CREATE TABLE public."PaymentAttempt" (
    attempt_id uuid NOT NULL,
    payment_id uuid NOT NULL,
    attempt_no integer NOT NULL,
    operation character varying(40) NOT NULL,
    provider character varying(50) NOT NULL,
    provider_transaction_id character varying(255),
    amount numeric(19,4) NOT NULL,
    currency character(3) NOT NULL,
    idempotency_key character varying(255) NOT NULL,
    status character varying(30) NOT NULL,
    error_code character varying(100),
    error_message text,
    requested_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    completed_at timestamp with time zone,
    CONSTRAINT "PaymentAttempt_amount_check" CHECK ((amount > (0)::numeric)),
    CONSTRAINT "PaymentAttempt_attempt_no_check" CHECK ((attempt_no > 0)),
    CONSTRAINT "PaymentAttempt_operation_check" CHECK (((operation)::text = ANY ((ARRAY['AUTHORIZE'::character varying, 'CAPTURE'::character varying, 'CHARGE'::character varying, 'REFUND'::character varying, 'VOID'::character varying, 'STATUS_QUERY'::character varying])::text[]))),
    CONSTRAINT "PaymentAttempt_status_check" CHECK (((status)::text = ANY ((ARRAY['SUCCESS'::character varying, 'FAILED'::character varying, 'TIMEOUT'::character varying, 'UNCERTAIN'::character varying])::text[])))
);


--
-- Name: PaymentWebhookEvent; Type: TABLE; Schema: public
--

CREATE TABLE public."PaymentWebhookEvent" (
    webhook_event_id uuid NOT NULL,
    provider character varying(50) NOT NULL,
    external_event_id character varying(255) NOT NULL,
    event_type character varying(100) NOT NULL,
    payment_id uuid,
    signature_verified boolean DEFAULT false NOT NULL,
    processing_status character varying(30) NOT NULL,
    payload_json text NOT NULL,
    error_message text,
    received_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    processed_at timestamp with time zone,
    CONSTRAINT "PaymentWebhookEvent_processing_status_check" CHECK (((processing_status)::text = ANY ((ARRAY['RECEIVED'::character varying, 'PROCESSED'::character varying, 'IGNORED'::character varying, 'FAILED'::character varying])::text[])))
);


--
-- Name: PortCallWindow; Type: TABLE; Schema: public
--

CREATE TABLE public."PortCallWindow" (
    window_id uuid NOT NULL,
    window_type character varying(255) NOT NULL,
    local_start_time time without time zone NOT NULL,
    local_end_time time without time zone NOT NULL,
    overnight_allowed boolean,
    max_stay_minutes integer,
    port_id uuid NOT NULL,
    valid_from date NOT NULL,
    valid_to date,
    source_type character varying(255) NOT NULL,
    source_reference character varying(2000) NOT NULL,
    source_effective_date date,
    verification_status character varying(255) DEFAULT 'UNVERIFIED'::character varying NOT NULL,
    lifecycle_status character varying(255) DEFAULT 'INACTIVE'::character varying NOT NULL,
    verified_by uuid,
    verified_at timestamp with time zone,
    verified_time_zone_id character varying(255),
    revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "PortCallWindow_check" CHECK (((valid_to IS NULL) OR (valid_to >= valid_from))),
    CONSTRAINT "PortCallWindow_check1" CHECK ((local_end_time > local_start_time)),
    CONSTRAINT "PortCallWindow_lifecycle_status_check" CHECK (((lifecycle_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[]))),
    CONSTRAINT "PortCallWindow_max_stay_minutes_check" CHECK ((max_stay_minutes > 0)),
    CONSTRAINT "PortCallWindow_source_type_check" CHECK (((source_type)::text = ANY ((ARRAY['PORT_AUTHORITY'::character varying, 'PORT_AGENT'::character varying])::text[]))),
    CONSTRAINT "PortCallWindow_verification_status_check" CHECK (((verification_status)::text = ANY ((ARRAY['UNVERIFIED'::character varying, 'VERIFIED'::character varying])::text[]))),
    CONSTRAINT "PortCallWindow_window_type_check" CHECK (((window_type)::text = ANY ((ARRAY['ARRIVAL'::character varying, 'DEPARTURE'::character varying])::text[])))
);


--
-- Name: PortCallWindowException; Type: TABLE; Schema: public
--

CREATE TABLE public."PortCallWindowException" (
    exception_id uuid NOT NULL,
    exception_type character varying(255) DEFAULT 'CLOSURE'::character varying NOT NULL,
    reason character varying(2000) NOT NULL,
    port_id uuid NOT NULL,
    valid_from date NOT NULL,
    valid_to date,
    source_type character varying(255) NOT NULL,
    source_reference character varying(2000) NOT NULL,
    source_effective_date date,
    verification_status character varying(255) DEFAULT 'UNVERIFIED'::character varying NOT NULL,
    lifecycle_status character varying(255) DEFAULT 'INACTIVE'::character varying NOT NULL,
    verified_by uuid,
    verified_at timestamp with time zone,
    verified_time_zone_id character varying(255),
    revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "PortCallWindowException_check" CHECK (((valid_to IS NULL) OR (valid_to >= valid_from))),
    CONSTRAINT "PortCallWindowException_exception_type_check" CHECK (((exception_type)::text = 'CLOSURE'::text)),
    CONSTRAINT "PortCallWindowException_lifecycle_status_check" CHECK (((lifecycle_status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[]))),
    CONSTRAINT "PortCallWindowException_source_type_check" CHECK (((source_type)::text = ANY ((ARRAY['PORT_AUTHORITY'::character varying, 'PORT_AGENT'::character varying])::text[]))),
    CONSTRAINT "PortCallWindowException_valid_to_check" CHECK ((valid_to IS NOT NULL)),
    CONSTRAINT "PortCallWindowException_verification_status_check" CHECK (((verification_status)::text = ANY ((ARRAY['UNVERIFIED'::character varying, 'VERIFIED'::character varying])::text[])))
);


--
-- Name: PosAreaActivityPermission; Type: TABLE; Schema: public
--

CREATE TABLE public."PosAreaActivityPermission" (
    terminal_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    activity_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    inherit_permissions boolean DEFAULT true NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT "PosAreaActivityPermission_permissions_check" CHECK ((permissions <@ ARRAY['ACTIVITY_READ'::text, 'ACTIVITY_REGISTRATION'::text, 'ACTIVITY_ATTENDANCE'::text, 'ACTIVITY_LIFECYCLE'::text]))
);


--
-- Name: PosAreaServicePermission; Type: TABLE; Schema: public
--

CREATE TABLE public."PosAreaServicePermission" (
    terminal_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    service_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    inherit_permissions boolean DEFAULT false NOT NULL,
    CONSTRAINT "PosAreaServicePermission_permissions_check" CHECK ((permissions <@ ARRAY['SERVICE_READ'::text, 'SERVICE_REQUEST_READ'::text, 'SERVICE_REQUEST_ASSIGN'::text, 'SERVICE_REQUEST_EXECUTE'::text, 'SERVICE_SALE'::text]))
);


--
-- Name: PosSale; Type: TABLE; Schema: public
--

CREATE TABLE public."PosSale" (
    sale_id uuid NOT NULL,
    terminal_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    service_id uuid NOT NULL,
    service_request_id uuid NOT NULL,
    onboard_account_id uuid NOT NULL,
    booking_passenger_id uuid NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency character(3) NOT NULL,
    created_by_user_id uuid NOT NULL,
    charge_id uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    reversed_at timestamp with time zone,
    reversal_transaction_id uuid,
    idempotency_key character varying(100) NOT NULL,
    request_fingerprint character(64) NOT NULL,
    CONSTRAINT "PosSale_amount_check" CHECK ((amount > (0)::numeric)),
    CONSTRAINT "PosSale_check" CHECK ((((reversal_transaction_id IS NULL) AND (reversed_at IS NULL)) OR ((reversal_transaction_id IS NOT NULL) AND (reversed_at IS NOT NULL)))),
    CONSTRAINT "PosSale_quantity_check" CHECK ((quantity > 0)),
    CONSTRAINT "PosSale_unit_price_check" CHECK ((unit_price > (0)::numeric))
);


--
-- Name: PosSession; Type: TABLE; Schema: public
--

CREATE TABLE public."PosSession" (
    token_hash character(64) NOT NULL,
    terminal_id uuid NOT NULL,
    user_id uuid NOT NULL,
    created_at timestamp with time zone NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    area_staff_assignment_id uuid,
    area_object_id uuid,
    cruise_id uuid,
    CONSTRAINT "PosSession_check" CHECK ((expires_at > created_at))
);


--
-- Name: PosTerminal; Type: TABLE; Schema: public
--

CREATE TABLE public."PosTerminal" (
    terminal_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    terminal_code character varying(60) NOT NULL,
    terminal_name character varying(200) NOT NULL,
    secret_hash character varying(255) NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    device_user_id uuid,
    CONSTRAINT "PosTerminal_permissions_check" CHECK ((permissions <@ ARRAY['SERVICE_READ'::text, 'SERVICE_REQUEST_READ'::text, 'SERVICE_REQUEST_ASSIGN'::text, 'SERVICE_REQUEST_EXECUTE'::text, 'SERVICE_SALE'::text, 'ACTIVITY_READ'::text, 'ACTIVITY_REGISTRATION'::text, 'ACTIVITY_ATTENDANCE'::text, 'ACTIVITY_LIFECYCLE'::text]))
);


--
-- Name: PosTerminalArea; Type: TABLE; Schema: public
--

CREATE TABLE public."PosTerminalArea" (
    terminal_id uuid NOT NULL,
    area_object_id uuid NOT NULL,
    enabled boolean DEFAULT true NOT NULL
);


--
-- Name: Product; Type: TABLE; Schema: public
--

CREATE TABLE public."Product" (
    product_id uuid NOT NULL,
    product_code character varying(50) NOT NULL,
    product_name character varying(200) NOT NULL,
    description character varying(1000),
    product_type character varying(50) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    currency_code character(3) NOT NULL,
    status public."Product_status" NOT NULL,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT "Product_unit_price_check" CHECK ((unit_price >= (0)::numeric))
);


--
-- Name: COLUMN "Product".product_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".product_id IS 'Mã sản phẩm.';


--
-- Name: COLUMN "Product".product_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".product_code IS 'Mã sản phẩm.';


--
-- Name: COLUMN "Product".product_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".product_name IS 'Tên sản phẩm.';


--
-- Name: COLUMN "Product".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".description IS 'Mô tả sản phẩm.';


--
-- Name: COLUMN "Product".product_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".product_type IS 'Loại sản phẩm.';


--
-- Name: COLUMN "Product".unit_price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".unit_price IS 'Giá trên một đơn vị.';


--
-- Name: COLUMN "Product".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".currency_code IS 'Đơn vị tiền tệ.';


--
-- Name: COLUMN "Product".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".status IS 'Trạng thái sản phẩm.';


--
-- Name: COLUMN "Product".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Product".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Product".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: Refund; Type: TABLE; Schema: public
--

CREATE TABLE public."Refund" (
    refund_id uuid NOT NULL,
    original_payment_id uuid NOT NULL,
    final_settlement_id uuid,
    refund_reason text NOT NULL,
    requested_amount numeric(19,4) NOT NULL,
    approved_amount numeric(19,4),
    currency character(3) NOT NULL,
    requested_at timestamp with time zone NOT NULL,
    approved_by_user_id uuid,
    approved_at timestamp with time zone,
    completed_at timestamp with time zone,
    processor_or_receipt_reference character varying(255),
    status public."Refund_status" NOT NULL,
    idempotency_key character varying(255) NOT NULL,
    rejection_reason text,
    rejected_by_user_id uuid,
    rejected_at timestamp with time zone,
    adjustment_invoice_id uuid,
    CONSTRAINT "Refund_approved_amount_check" CHECK (((approved_amount IS NULL) OR (approved_amount >= (0)::numeric))),
    CONSTRAINT "Refund_requested_amount_check" CHECK ((requested_amount > (0)::numeric)),
    CONSTRAINT refund_rejection_audit_complete CHECK ((((rejection_reason IS NULL) AND (rejected_by_user_id IS NULL) AND (rejected_at IS NULL)) OR ((status = 'Rejected'::public."Refund_status") AND (rejection_reason IS NOT NULL) AND (btrim(rejection_reason) <> ''::text) AND (rejected_by_user_id IS NOT NULL) AND (rejected_at IS NOT NULL))))
);


--
-- Name: COLUMN "Refund".refund_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".refund_id IS 'khóa chính yêu cầu hoàn tiền';


--
-- Name: COLUMN "Refund".original_payment_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".original_payment_id IS 'FK Payment Collect Confirmed gốc';


--
-- Name: COLUMN "Refund".final_settlement_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".final_settlement_id IS 'FK FinalSettlement nếu trả lại tiền dư cuối chuyến';


--
-- Name: COLUMN "Refund".refund_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".refund_reason IS 'lý do hoàn';


--
-- Name: COLUMN "Refund".requested_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".requested_amount IS 'số đề nghị hoàn';


--
-- Name: COLUMN "Refund".approved_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".approved_amount IS 'số được duyệt, bằng tổng RefundLine của yêu cầu';


--
-- Name: COLUMN "Refund".currency; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".currency IS 'tiền tệ khớp giao dịch gốc';


--
-- Name: COLUMN "Refund".requested_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".requested_at IS 'thời điểm yêu cầu';


--
-- Name: COLUMN "Refund".approved_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".approved_by_user_id IS 'FK User duyệt';


--
-- Name: COLUMN "Refund".approved_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".approved_at IS 'thời điểm duyệt';


--
-- Name: COLUMN "Refund".completed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".completed_at IS 'thời điểm xác nhận tiền hoàn theo sandbox/cash';


--
-- Name: COLUMN "Refund".processor_or_receipt_reference; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".processor_or_receipt_reference IS 'reference xác nhận refund';


--
-- Name: COLUMN "Refund".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".status IS 'Requested, Approved, Completed, Failed hoặc Rejected';


--
-- Name: COLUMN "Refund".idempotency_key; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Refund".idempotency_key IS 'khóa duy nhất chống hoàn trùng';


--
-- Name: RefundLine; Type: TABLE; Schema: public
--

CREATE TABLE public."RefundLine" (
    refund_line_id uuid NOT NULL,
    refund_id uuid NOT NULL,
    invoice_line_id uuid NOT NULL,
    base_refund_amount numeric(19,4) NOT NULL,
    tax_refund_amount numeric(19,4) NOT NULL,
    reversal_charge_id uuid,
    CONSTRAINT "RefundLine_base_refund_amount_check" CHECK ((base_refund_amount >= (0)::numeric)),
    CONSTRAINT "RefundLine_check" CHECK (((base_refund_amount + tax_refund_amount) > (0)::numeric)),
    CONSTRAINT "RefundLine_tax_refund_amount_check" CHECK ((tax_refund_amount >= (0)::numeric))
);


--
-- Name: COLUMN "RefundLine".refund_line_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."RefundLine".refund_line_id IS 'khóa chính phần hoàn của một dòng hóa đơn';


--
-- Name: COLUMN "RefundLine".refund_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."RefundLine".refund_id IS 'FK Refund';


--
-- Name: COLUMN "RefundLine".invoice_line_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."RefundLine".invoice_line_id IS 'FK InvoiceLine đã chụp charge gốc';


--
-- Name: COLUMN "RefundLine".base_refund_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."RefundLine".base_refund_amount IS 'giá cơ sở được hoàn sau chính sách đơn giản của nhóm';


--
-- Name: COLUMN "RefundLine".tax_refund_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."RefundLine".tax_refund_amount IS 'phần thuế tương ứng được hoàn; không chỉ hoàn base';


--
-- Name: COLUMN "RefundLine".reversal_charge_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."RefundLine".reversal_charge_id IS 'FK Charge credit/reversal đã post nếu dùng folio; giữ nguyên Charge gốc';


--
-- Name: RegisteredPaymentMethod; Type: TABLE; Schema: public
--

CREATE TABLE public."RegisteredPaymentMethod" (
    payment_method_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    provider character varying(50) NOT NULL,
    payment_token character varying(255) NOT NULL,
    provider_customer_reference character varying(255),
    card_brand character varying(30) NOT NULL,
    card_last4 character(4) NOT NULL,
    card_holder_name character varying(150),
    expiry_month integer NOT NULL,
    expiry_year integer NOT NULL,
    issuing_country character(2),
    issuing_currency character(3) DEFAULT 'USD'::bpchar NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    status character varying(30) DEFAULT 'ACTIVE'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT "RegisteredPaymentMethod_expiry_month_check" CHECK (((expiry_month >= 1) AND (expiry_month <= 12))),
    CONSTRAINT "RegisteredPaymentMethod_expiry_year_check" CHECK ((expiry_year >= 2024)),
    CONSTRAINT "RegisteredPaymentMethod_status_check" CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'EXPIRED'::character varying, 'REVOKED'::character varying])::text[])))
);


--
-- Name: Registration; Type: TABLE; Schema: public
--

CREATE TABLE public."Registration" (
    registration_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    onboard_activity_id uuid,
    registration_time timestamp with time zone NOT NULL,
    quantity integer NOT NULL,
    status public."Registration_status" NOT NULL,
    cancellation_reason character varying(500),
    notes character varying(500),
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    booking_passenger_id uuid NOT NULL,
    shore_excursion_id uuid,
    fare_benefit_snapshot_id uuid,
    CONSTRAINT "Registration_check" CHECK ((((onboard_activity_id IS NOT NULL) AND (shore_excursion_id IS NULL)) OR ((onboard_activity_id IS NULL) AND (shore_excursion_id IS NOT NULL)))),
    CONSTRAINT "Registration_quantity_check" CHECK ((quantity > 0))
);


--
-- Name: COLUMN "Registration".registration_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".registration_id IS 'Mã đăng ký.';


--
-- Name: COLUMN "Registration".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".passenger_id IS 'Hành khách đăng ký.';


--
-- Name: COLUMN "Registration".onboard_activity_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".onboard_activity_id IS 'Hoạt động được đăng ký.';


--
-- Name: COLUMN "Registration".registration_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".registration_time IS 'Thời điểm đăng ký.';


--
-- Name: COLUMN "Registration".quantity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".quantity IS 'Số lượng suất đăng ký.';


--
-- Name: COLUMN "Registration".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".status IS 'Trạng thái đăng ký.';


--
-- Name: COLUMN "Registration".cancellation_reason; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".cancellation_reason IS 'Lý do hủy.';


--
-- Name: COLUMN "Registration".notes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".notes IS 'Ghi chú.';


--
-- Name: COLUMN "Registration".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "Registration".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: COLUMN "Registration".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".booking_passenger_id IS 'ADDED: person registered on this voyage; must match passenger_id.';


--
-- Name: COLUMN "Registration".shore_excursion_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Registration".shore_excursion_id IS 'ADDED: exactly one of onboard_activity_id and shore_excursion_id is present.';


--
-- Name: RolePermission; Type: TABLE; Schema: public
--

CREATE TABLE public."RolePermission" (
    role character varying(50) NOT NULL,
    CONSTRAINT "RolePermission_role_check" CHECK (((role)::text = ANY (ARRAY['ADMIN'::text, 'CRUISE_MANAGER'::text, 'SHIP_MANAGER'::text, 'OPERATIONS_MANAGER'::text, 'BOOKING_AGENT'::text, 'ONBOARD_STAFF'::text, 'FINANCE_OFFICER'::text, 'POS'::text, 'PASSENGER'::text, 'ACTIVITY_SERVICE_MANAGER'::text, 'HR_MANAGER'::text])))
);


--
-- Name: RolePermissionMapping; Type: TABLE; Schema: public
--

CREATE TABLE public."RolePermissionMapping" (
    role character varying(50) NOT NULL,
    permission character varying(100) NOT NULL,
    CONSTRAINT "RolePermissionMapping_permission_check" CHECK ((((permission)::text = ANY (ARRAY['ACTIVITY_ATTENDANCE'::text, 'ACTIVITY_CREATE'::text, 'ACTIVITY_LIFECYCLE'::text, 'ACTIVITY_READ'::text, 'ACTIVITY_REGISTRATION'::text, 'ACTIVITY_UPDATE'::text, 'BLE_ANCHOR_ACTIVATE'::text, 'BLE_ANCHOR_CREATE'::text, 'BLE_ANCHOR_DEACTIVATE'::text, 'BLE_ANCHOR_DELETE'::text, 'BLE_ANCHOR_INSTALL'::text, 'BLE_ANCHOR_READ'::text, 'BLE_ANCHOR_RETIRE'::text, 'BLE_ANCHOR_UPDATE'::text, 'BLE_ANCHOR_VALIDATE'::text, 'BLE_TELEMETRY_READ'::text, 'BLE_TELEMETRY_RECEIVE'::text, 'BOOKING_CABIN_ASSIGN'::text, 'BOOKING_CANCEL'::text, 'BOOKING_CONFIRM'::text, 'BOOKING_CONTRACT_MANAGE'::text, 'BOOKING_CREATE'::text, 'BOOKING_READ'::text, 'BOOKING_UPDATE'::text, 'CABIN_ASSIGNMENTS_VIEW'::text, 'CABIN_AVAILABILITY'::text, 'CABIN_BLOCK'::text, 'CABIN_CREATE'::text, 'CABIN_DELETE'::text, 'CABIN_READ'::text, 'CABIN_RELEASE'::text, 'CABIN_SEARCH'::text, 'CABIN_STATUS_CHANGE'::text, 'CABIN_UPDATE'::text, 'CABIN_VALIDATE'::text, 'CHECKIN_BOARDING'::text, 'CHECKIN_CREATE'::text, 'CHECKIN_DOCUMENT_VERIFY'::text, 'CHECKIN_IDENTITY_VERIFY'::text, 'CHECKIN_PAYMENT_VERIFY'::text, 'CHECKIN_READ'::text, 'CHECKIN_STEP_UPDATE'::text, 'CHECKIN_UPDATE'::text, 'CHECKOUT_PROCESS'::text, 'CRUISE_ASSIGN_SHIP'::text, 'CRUISE_CANCEL'::text, 'CRUISE_CHANGE_SHIP'::text, 'CRUISE_COMPLETE'::text, 'CRUISE_CREATE'::text, 'CRUISE_DELETE_DRAFT'::text, 'CRUISE_MANIFEST_READ'::text, 'CRUISE_OPEN_SALE'::text, 'CRUISE_PREPARATION_CONFIRM'::text, 'CRUISE_PREPARATION_READ'::text, 'CRUISE_PREPARATION_SUBMIT'::text, 'CRUISE_PRICING_APPROVE'::text, 'CRUISE_PUBLISH'::text, 'CRUISE_READ'::text, 'CRUISE_REGULATION_ASSIGN'::text, 'CRUISE_REGULATION_READ'::text, 'CRUISE_REGULATION_REMOVE'::text, 'CRUISE_RESUME_SALE'::text, 'CRUISE_STAFF_ASSIGN'::text, 'CRUISE_STAFF_READ'::text, 'CRUISE_STAFF_REMOVE'::text, 'CRUISE_START'::text, 'CRUISE_STATUS_CHANGE'::text, 'CRUISE_STOP_ACTUAL_ARRIVAL'::text, 'CRUISE_STOP_ACTUAL_DEPARTURE'::text, 'CRUISE_STOP_ADD'::text, 'CRUISE_STOP_ALL_ABOARD'::text, 'CRUISE_STOP_OMIT'::text, 'CRUISE_STOP_READ'::text, 'CRUISE_STOP_REMOVE_DRAFT'::text, 'CRUISE_STOP_REORDER'::text, 'CRUISE_STOP_SALE'::text, 'CRUISE_STOP_SUBSTITUTE'::text, 'CRUISE_STOP_TIME_MANAGE'::text, 'CRUISE_STOP_UPDATE'::text, 'CRUISE_STOP_VALIDATE'::text, 'CRUISE_UNASSIGN_SHIP'::text, 'CRUISE_UPDATE_DRAFT'::text, 'CRUISE_VALIDATE'::text, 'DECK_CABINS_VIEW'::text, 'DECK_CREATE'::text, 'DECK_DELETE'::text, 'DECK_READ'::text, 'DECK_UPDATE'::text, 'DECK_VALIDATE'::text, 'DESTINATION_CREATE'::text, 'DESTINATION_DELETE_UNUSED'::text, 'DESTINATION_PORTS_VIEW'::text, 'DESTINATION_READ'::text, 'DESTINATION_UPDATE'::text, 'DESTINATION_VALIDATE'::text, 'EXCURSION_BOOKING'::text, 'EXCURSION_CREATE'::text, 'EXCURSION_DELETE_DRAFT'::text, 'EXCURSION_READ'::text, 'EXCURSION_STATUS_CHANGE'::text, 'EXCURSION_UPDATE'::text, 'EXCURSION_VALIDATE'::text, 'FEEDBACK_READ'::text, 'FEEDBACK_REVIEW'::text, 'FEEDBACK_SUBMIT'::text, 'INVOICE_GENERATE'::text, 'ITINERARY_APPLY_CHANGE'::text, 'ITINERARY_APPROVE'::text, 'ITINERARY_CANCEL'::text, 'ITINERARY_CHANGE_READ'::text, 'ITINERARY_CHANGE_RECORD'::text, 'ITINERARY_CREATE'::text, 'ITINERARY_DAY_CREATE'::text, 'ITINERARY_DAY_DELETE'::text, 'ITINERARY_DAY_READ'::text, 'ITINERARY_DAY_TIMEZONE_SET'::text, 'ITINERARY_DAY_TYPE_SET'::text, 'ITINERARY_DAY_UPDATE'::text, 'ITINERARY_DAYS_MANAGE'::text, 'ITINERARY_DELETE_DRAFT'::text, 'ITINERARY_PUBLISH'::text, 'ITINERARY_READ'::text, 'ITINERARY_REJECT'::text, 'ITINERARY_SUBMIT'::text, 'ITINERARY_UPDATE_DRAFT'::text, 'ITINERARY_VALIDATE'::text, 'NOTIFICATION_READ'::text, 'NOTIFICATION_SEND'::text, 'OPERATIONAL_ISSUE_ASSIGN'::text, 'OPERATIONAL_ISSUE_CREATE'::text, 'OPERATIONAL_ISSUE_ESCALATE'::text, 'OPERATIONAL_ISSUE_READ'::text, 'OPERATIONAL_ISSUE_RESOLVE'::text, 'OPERATIONAL_ISSUE_UPDATE'::text, 'PACKAGE_COMPONENT_MANAGE'::text, 'PARTICIPATION_ATTENDANCE'::text, 'PASSENGER_BLE_ASSIGN'::text, 'PASSENGER_BLE_HISTORY'::text, 'PASSENGER_BLE_READ'::text, 'PASSENGER_BLE_REVOKE'::text, 'PAYMENT_PROCESS'::text, 'PAYMENT_READ'::text, 'PAYMENT_REFUND'::text, 'PAYMENT_REPORT'::text, 'PORT_ACTIVATE'::text, 'PORT_CREATE'::text, 'PORT_DEACTIVATE'::text, 'PORT_DELETE_UNUSED'::text, 'PORT_READ'::text, 'PORT_UPDATE'::text, 'PORT_VALIDATE'::text, 'POS_ACCESS'::text, 'POS_MANAGE'::text, 'PRODUCT_MANAGE'::text, 'PRODUCT_SALE'::text, 'REGISTRATION_MANAGE'::text, 'REGULATION_ACTIVATE'::text, 'REGULATION_CREATE'::text, 'REGULATION_DEACTIVATE'::text, 'REGULATION_DELETE'::text, 'REGULATION_READ'::text, 'REGULATION_UPDATE'::text, 'REGULATION_VALIDATE'::text, 'REPORT_EXPORT'::text, 'REPORT_GENERATE'::text, 'SERVICE_ACTIVATE'::text, 'SERVICE_CREATE'::text, 'SERVICE_DELETE_UNUSED'::text, 'SERVICE_READ'::text, 'SERVICE_REQUEST_ASSIGN'::text, 'SERVICE_REQUEST_CREATE'::text, 'SERVICE_REQUEST_EXECUTE'::text, 'SERVICE_REQUEST_READ'::text, 'SERVICE_SALE'::text, 'SERVICE_SUSPEND'::text, 'SERVICE_UPDATE'::text, 'SETTLEMENT_PROCESS'::text, 'SHIP_AFFECTED_CRUISES'::text, 'SHIP_CAPACITY_SUMMARY'::text, 'SHIP_CONFIGURATION_READ'::text, 'SHIP_CONFIGURATION_VALIDATE'::text, 'SHIP_CREATE'::text, 'SHIP_CURRENT_CRUISE'::text, 'SHIP_DELETE'::text, 'SHIP_MODEL_CREATE'::text, 'SHIP_MODEL_DELETE'::text, 'SHIP_MODEL_OBJECT_CREATE'::text, 'SHIP_MODEL_OBJECT_DELETE'::text, 'SHIP_MODEL_OBJECT_UPDATE'::text, 'SHIP_MODEL_PUBLISH'::text, 'SHIP_MODEL_READ'::text, 'SHIP_MODEL_UPDATE'::text, 'SHIP_READ'::text, 'SHIP_READINESS'::text, 'SHIP_REGULATION_ASSIGN'::text, 'SHIP_REGULATION_READ'::text, 'SHIP_REGULATION_REMOVE'::text, 'SHIP_SCHEDULE_CHECK'::text, 'SHIP_STATUS_CHANGE'::text, 'SHIP_UPDATE'::text, 'SHIP_VALIDATE'::text, 'SUPPLIER_CREATE'::text, 'SUPPLIER_DELETE'::text, 'SUPPLIER_READ'::text, 'SUPPLIER_STATUS_CHANGE'::text, 'SUPPLIER_UPDATE'::text, 'SUPPLIER_VALIDATE'::text, 'SUPPLIER_VERIFY'::text, 'TOUR_GROUP_CREATE'::text, 'TOUR_GROUP_GUIDE_ASSIGN'::text, 'TOUR_GROUP_PASSENGER_ASSIGN'::text, 'TOUR_GROUP_PASSENGER_ATTENDANCE'::text, 'TOUR_GROUP_PASSENGER_MOVE'::text, 'TOUR_GROUP_PASSENGER_READ'::text, 'TOUR_GROUP_PASSENGER_REMOVE'::text, 'TOUR_GROUP_PASSENGER_VALIDATE'::text, 'TOUR_GROUP_READ'::text, 'TOUR_GROUP_STATUS_CHANGE'::text, 'TOUR_GROUP_UPDATE'::text, 'TOUR_GROUP_VALIDATE'::text, 'TOUR_PACKAGE_ASSIGN'::text, 'TOUR_PACKAGE_MANAGE'::text, 'TRIP_CREATE'::text, 'TRIP_DELETE'::text, 'TRIP_PLAN_REVIEW'::text, 'TRIP_PLAN_SUBMIT'::text, 'TRIP_PLAN_VALIDATE'::text, 'TRIP_PLAN_WRITE'::text, 'TRIP_PUBLISH'::text, 'TRIP_READ'::text, 'TRIP_SUBMIT'::text, 'TRIP_UPDATE'::text, 'USER_CREATE'::text, 'USER_READ'::text, 'USER_ROLE_ASSIGN'::text, 'USER_STATUS_CHANGE'::text, 'USER_UPDATE'::text])) OR ((permission)::text = ANY (ARRAY[('PORT_CALL_WINDOW_READ'::character varying)::text, ('PORT_CALL_WINDOW_CREATE'::character varying)::text, ('PORT_CALL_WINDOW_UPDATE'::character varying)::text, ('PORT_CALL_WINDOW_VERIFY'::character varying)::text])) OR ((permission)::text = 'SHIP_CABIN_CATEGORY_MAPPING_CONFIRM'::text)))
);


--
-- Name: SepayReconciliationAudit; Type: TABLE; Schema: public
--

CREATE TABLE public."SepayReconciliationAudit" (
    id uuid NOT NULL,
    sepay_transaction_id uuid NOT NULL,
    action character varying(50) NOT NULL,
    from_status character varying(50),
    to_status character varying(50),
    actor_user_id uuid,
    actor_username character varying(100),
    reason text,
    evidence_reference character varying(255),
    related_booking_id uuid,
    related_payment_id uuid,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: SepayTransaction; Type: TABLE; Schema: public
--

CREATE TABLE public."SepayTransaction" (
    id uuid NOT NULL,
    sepay_id bigint NOT NULL,
    gateway character varying(100),
    transaction_date timestamp with time zone,
    account_number character varying(100),
    transfer_type character varying(20),
    transfer_amount numeric(19,4) NOT NULL,
    accumulated numeric(19,4),
    code character varying(100),
    content text,
    reference_code character varying(255),
    description text,
    payment_id uuid,
    booking_id uuid,
    status character varying(50) NOT NULL,
    matched_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    currency character varying(10) DEFAULT 'VND'::character varying,
    expected_amount numeric(19,4),
    exception_code character varying(64),
    exception_reason text,
    reconciliation_status character varying(40) DEFAULT 'NONE'::character varying NOT NULL,
    reconciliation_action character varying(40),
    reconciliation_reason text,
    reconciliation_evidence_ref character varying(255),
    reconciled_by_user_id uuid,
    reconciled_by_username character varying(100),
    reconciled_at timestamp with time zone,
    posted_at timestamp with time zone,
    retry_count integer DEFAULT 0 NOT NULL,
    last_error text,
    last_attempt_at timestamp with time zone
);


--
-- Name: ServiceAdditionalCharge; Type: TABLE; Schema: public
--

CREATE TABLE public."ServiceAdditionalCharge" (
    service_additional_charge_id uuid DEFAULT gen_random_uuid() NOT NULL,
    service_request_id uuid NOT NULL,
    booking_passenger_id uuid,
    charge_id uuid,
    charge_code character varying(50) NOT NULL,
    reason character varying(30) NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    currency_code character(3) NOT NULL,
    status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    idempotency_key character varying(100),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "ServiceAdditionalCharge_check" CHECK (((quantity > 0) AND (unit_price >= (0)::numeric))),
    CONSTRAINT "ServiceAdditionalCharge_reason_check" CHECK (((reason)::text = ANY ((ARRAY['PURCHASE'::character varying, 'OVERAGE'::character varying, 'UPGRADE'::character varying])::text[]))),
    CONSTRAINT "ServiceAdditionalCharge_status_check" CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'POSTED'::character varying, 'VOIDED'::character varying, 'REFUNDED'::character varying])::text[])))
);


--
-- Name: ServiceCategory; Type: TABLE; Schema: public
--

CREATE TABLE public."ServiceCategory" (
    service_category_id uuid DEFAULT gen_random_uuid() NOT NULL,
    category_code character varying(50) NOT NULL,
    category_name character varying(150) NOT NULL,
    parent_category_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "ServiceCategory_check" CHECK (((parent_category_id IS NULL) OR (parent_category_id <> service_category_id)))
);


--
-- Name: ServiceOperationPolicy; Type: TABLE; Schema: public
--

CREATE TABLE public."ServiceOperationPolicy" (
    service_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    updated_by_user_id uuid,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "ServiceOperationPolicy_permissions_check" CHECK ((permissions <@ ARRAY['SERVICE_READ'::text, 'SERVICE_REQUEST_READ'::text, 'SERVICE_REQUEST_ASSIGN'::text, 'SERVICE_REQUEST_EXECUTE'::text, 'SERVICE_SALE'::text]))
);


--
-- Name: ServiceRequest; Type: TABLE; Schema: public
--

CREATE TABLE public."ServiceRequest" (
    service_request_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    service_id uuid NOT NULL,
    booking_id uuid,
    request_time timestamp with time zone NOT NULL,
    quantity integer NOT NULL,
    status public."ServiceRequest_status" NOT NULL,
    assigned_user_id uuid,
    note character varying(500),
    completed_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    booking_passenger_id uuid,
    service_schedule_id uuid,
    unit_price_snapshot numeric(19,4),
    currency_snapshot character(3),
    idempotency_key character varying(100),
    fare_benefit_snapshot_id uuid,
    usage_mode character varying(20) DEFAULT 'LEGACY'::character varying NOT NULL,
    usage_policy_snapshot character varying(20) DEFAULT 'UNLIMITED'::character varying NOT NULL,
    usage_limit_snapshot integer,
    usage_time_zone_snapshot character varying(100) DEFAULT 'Asia/Ho_Chi_Minh'::character varying NOT NULL,
    CONSTRAINT "ServiceRequest_quantity_check" CHECK ((quantity > 0)),
    CONSTRAINT service_request_price_snapshot_check CHECK (((unit_price_snapshot IS NULL) OR (unit_price_snapshot >= (0)::numeric))),
    CONSTRAINT service_request_usage_mode_check CHECK (((usage_mode)::text = ANY ((ARRAY['LEGACY'::character varying, 'PRE_CRUISE'::character varying, 'ONBOARD'::character varying])::text[])))
);


--
-- Name: TABLE "ServiceRequest"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."ServiceRequest" IS 'MVP voyage requests use booking_passenger_id. PassengerId and BookingId are retained from source, validated against BookingPassenger. Context consistency enforced in service.';


--
-- Name: COLUMN "ServiceRequest".service_request_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".service_request_id IS 'Mã yêu cầu dịch vụ.';


--
-- Name: COLUMN "ServiceRequest".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".passenger_id IS 'Hành khách tạo yêu cầu.';


--
-- Name: COLUMN "ServiceRequest".service_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".service_id IS 'Dịch vụ được yêu cầu.';


--
-- Name: COLUMN "ServiceRequest".booking_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".booking_id IS 'Context chosen as Booking; Cruise is derived.';


--
-- Name: COLUMN "ServiceRequest".request_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".request_time IS 'Thời điểm gửi yêu cầu.';


--
-- Name: COLUMN "ServiceRequest".quantity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".quantity IS 'Số lượng yêu cầu.';


--
-- Name: COLUMN "ServiceRequest".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".status IS 'Trạng thái xử lý.';


--
-- Name: COLUMN "ServiceRequest".assigned_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".assigned_user_id IS 'Nhân viên được phân công.';


--
-- Name: COLUMN "ServiceRequest".note; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".note IS 'Ghi chú của yêu cầu.';


--
-- Name: COLUMN "ServiceRequest".completed_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".completed_at IS 'Thời điểm hoàn thành.';


--
-- Name: COLUMN "ServiceRequest".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".created_at IS 'Thời điểm tạo record.';


--
-- Name: COLUMN "ServiceRequest".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: COLUMN "ServiceRequest".booking_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."ServiceRequest".booking_passenger_id IS 'ADDED: exact person and voyage context; must match passenger_id and booking_id.';


--
-- Name: ServiceUsage; Type: TABLE; Schema: public
--

CREATE TABLE public."ServiceUsage" (
    service_usage_id uuid DEFAULT gen_random_uuid() NOT NULL,
    service_request_id uuid NOT NULL,
    quantity integer NOT NULL,
    used_at timestamp with time zone DEFAULT now() NOT NULL,
    recorded_by_user_id uuid,
    note character varying(500),
    fare_benefit_snapshot_id uuid,
    unit_code_snapshot character varying(30),
    operation_identity character varying(100),
    CONSTRAINT "ServiceUsage_quantity_check" CHECK ((quantity > 0)),
    CONSTRAINT fare_service_usage_identity_required CHECK (((fare_benefit_snapshot_id IS NULL) OR ((operation_identity IS NOT NULL) AND (unit_code_snapshot IS NOT NULL))))
);


--
-- Name: SettlementItem; Type: TABLE; Schema: public
--

CREATE TABLE public."SettlementItem" (
    settlement_item_id uuid NOT NULL,
    final_settlement_id uuid NOT NULL,
    source_transaction_id uuid,
    source_payment_id uuid,
    item_type character varying(40) NOT NULL,
    description character varying(500) NOT NULL,
    amount numeric(19,4) NOT NULL,
    currency character(3) DEFAULT 'USD'::bpchar NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT "SettlementItem_item_type_check" CHECK (((item_type)::text = ANY ((ARRAY['CHARGE'::character varying, 'REFUND'::character varying, 'PAYMENT'::character varying, 'ADJUSTMENT'::character varying, 'REVERSAL'::character varying])::text[])))
);


--
-- Name: Ship; Type: TABLE; Schema: public
--

CREATE TABLE public."Ship" (
    ship_id uuid NOT NULL,
    ship_code character varying(20) NOT NULL,
    ship_name character varying(100) NOT NULL,
    status character varying(32) NOT NULL,
    total_capacity integer NOT NULL,
    total_decks integer NOT NULL,
    commission_date date,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    manifest_model_id character varying(80),
    length_meters double precision,
    beam_meters double precision,
    deck_number_limit integer,
    manufacturer_name character varying(150),
    origin character varying(100),
    production_year integer,
    engine_type character varying(100),
    ship_type_id uuid,
    created_by_ship_manager_id uuid,
    operational_profile jsonb,
    design_model_key character varying(80),
    design_asset_version character varying(80),
    design_manifest_path character varying(500) GENERATED ALWAYS AS ('manifest.json'::character varying(500)) STORED,
    archived_at timestamp with time zone,
    archived_by uuid,
    CONSTRAINT "Ship_total_capacity_check" CHECK ((total_capacity > 0)),
    CONSTRAINT "Ship_total_decks_check" CHECK ((total_decks > 0)),
    CONSTRAINT ck_ship_archive CHECK ((((archived_at IS NULL) AND (archived_by IS NULL)) OR ((archived_at IS NOT NULL) AND (archived_by IS NOT NULL) AND ((status)::text = 'DRAFT'::text)))),
    CONSTRAINT ck_ship_deck_number_limit_positive CHECK (((deck_number_limit IS NULL) OR (deck_number_limit > 0))),
    CONSTRAINT ck_ship_design_reference_pair CHECK (((design_model_key IS NULL) = (design_asset_version IS NULL))),
    CONSTRAINT ck_ship_lifecycle_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'READY'::character varying, 'IN_SERVICE'::character varying, 'MAINTENANCE'::character varying, 'SUSPENDED'::character varying, 'RETIRED'::character varying])::text[]))),
    CONSTRAINT ck_ship_model_dimensions_positive CHECK ((((length_meters IS NULL) OR (length_meters > (0)::double precision)) AND ((beam_meters IS NULL) OR (beam_meters > (0)::double precision)))),
    CONSTRAINT ck_ship_production_year CHECK (((production_year >= 1) AND (production_year <= 9999)))
);


--
-- Name: COLUMN "Ship".ship_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".ship_id IS 'Khóa chính';


--
-- Name: COLUMN "Ship".ship_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".ship_code IS 'Mã nghiệp vụ, không đổi sau khi tạo (BR-SH-01)';


--
-- Name: COLUMN "Ship".ship_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".ship_name IS 'Không chấp nhận chuỗi rỗng hoặc chỉ có khoảng trắng';


--
-- Name: COLUMN "Ship".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".status IS 'Quyết định tàu có được gán cho Cruise hay không';


--
-- Name: COLUMN "Ship".total_capacity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".total_capacity IS 'Tổng sức chứa hành khách (BR-SH-02)';


--
-- Name: COLUMN "Ship".total_decks; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".total_decks IS 'Số boong (BR-SH-03)';


--
-- Name: COLUMN "Ship".commission_date; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".commission_date IS 'Không dùng CURRENT_DATE trong CHECK; kiểm tra ngày hiệu lực ở service hoặc trigger';


--
-- Name: COLUMN "Ship".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".created_at IS 'Hệ thống sinh';


--
-- Name: COLUMN "Ship".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."Ship".updated_at IS 'Hệ thống sinh';


--
-- Name: ShipCruisePackageCabinMapping; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipCruisePackageCabinMapping" (
    mapping_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    mapping_revision bigint NOT NULL,
    structure_fingerprint character varying(64) NOT NULL,
    confirmed_by uuid NOT NULL,
    confirmed_at timestamp with time zone NOT NULL,
    CONSTRAINT "ShipCruisePackageCabinMapping_mapping_revision_check" CHECK ((mapping_revision > 0))
);


--
-- Name: ShipCruisePackageCabinMappingItem; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipCruisePackageCabinMappingItem" (
    mapping_id uuid NOT NULL,
    logical_category_id uuid NOT NULL,
    cabin_id uuid,
    cabin_id_snapshot uuid NOT NULL
);


--
-- Name: ShipCruiseUsage; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipCruiseUsage" (
    ship_id uuid NOT NULL
);


--
-- Name: ShipModel; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipModel" (
    ship_model_id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_id uuid NOT NULL,
    version character varying(161) NOT NULL,
    file_uri character varying(1000) NOT NULL,
    file_format character varying(10) NOT NULL,
    checksum_sha256 character varying(64),
    coordinate_system character varying(30) DEFAULT 'MODEL_LOCAL'::character varying NOT NULL,
    coordinate_unit character varying(30) DEFAULT 'model_unit'::character varying NOT NULL,
    model_units_per_meter double precision DEFAULT 1 NOT NULL,
    calibrated boolean DEFAULT false NOT NULL,
    status character varying(20) DEFAULT 'DRAFT'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    model_key character varying(80),
    asset_revision character varying(160),
    asset_version character varying(80),
    ship_manufacturer_name character varying(200),
    model_provider character varying(200),
    CONSTRAINT ck_ship_model_format CHECK ((lower((file_format)::text) = ANY (ARRAY['glb'::text, 'gltf'::text]))),
    CONSTRAINT ck_ship_model_scale CHECK (((model_units_per_meter >= (0.1)::double precision) AND (model_units_per_meter <= (10)::double precision)))
);


--
-- Name: ShipModelAssetBlob; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipModelAssetBlob" (
    asset_id uuid NOT NULL,
    model_key character varying(80) NOT NULL,
    asset_version character varying(80) NOT NULL,
    asset_path character varying(500) NOT NULL,
    blob_oid oid NOT NULL,
    byte_size bigint NOT NULL,
    sha256 character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "ShipModelAssetBlob_byte_size_check" CHECK ((byte_size >= 0))
);


--
-- Name: ShipModelObject; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipModelObject" (
    ship_model_object_id uuid DEFAULT gen_random_uuid() NOT NULL,
    ship_model_id uuid NOT NULL,
    node_key character varying(200) NOT NULL,
    display_name character varying(200),
    object_type character varying(30) NOT NULL,
    deck_id uuid,
    cabin_id uuid,
    metadata_json text,
    position_x double precision,
    position_y double precision,
    position_z double precision,
    rotation_x double precision,
    rotation_y double precision,
    rotation_z double precision,
    scale_x double precision DEFAULT 1 NOT NULL,
    scale_y double precision DEFAULT 1 NOT NULL,
    scale_z double precision DEFAULT 1 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    area_usage character varying(24) DEFAULT 'OTHER'::character varying NOT NULL,
    CONSTRAINT ck_ship_model_object_metadata_json CHECK (((metadata_json IS NULL) OR (jsonb_typeof((metadata_json)::jsonb) IS NOT NULL))),
    CONSTRAINT ck_ship_model_object_scale CHECK (((scale_x > (0)::double precision) AND (scale_y > (0)::double precision) AND (scale_z > (0)::double precision))),
    CONSTRAINT ship_area_usage_check CHECK (((area_usage)::text = ANY ((ARRAY['OTHER'::character varying, 'SERVICE'::character varying, 'ACTIVITY_SPACE'::character varying])::text[])))
);


--
-- Name: ShipRegulation; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipRegulation" (
    ship_id uuid NOT NULL,
    regulation_id uuid NOT NULL
);


--
-- Name: ShipType; Type: TABLE; Schema: public
--

CREATE TABLE public."ShipType" (
    ship_type_id uuid NOT NULL,
    type_code character varying(80) NOT NULL,
    type_name character varying(100) NOT NULL,
    active boolean DEFAULT true NOT NULL,
    model_key character varying(80) NOT NULL,
    asset_version character varying(80) NOT NULL,
    manifest_path character varying(500) DEFAULT 'manifest.json'::character varying NOT NULL,
    manufacturer_name character varying(150) NOT NULL,
    engine_type character varying(100) NOT NULL,
    total_capacity integer NOT NULL,
    total_decks integer NOT NULL,
    length_meters double precision NOT NULL,
    beam_meters double precision NOT NULL,
    CONSTRAINT "ShipType_beam_meters_check" CHECK ((beam_meters > (0)::double precision)),
    CONSTRAINT "ShipType_length_meters_check" CHECK ((length_meters > (0)::double precision)),
    CONSTRAINT "ShipType_manifest_path_check" CHECK (((manifest_path)::text = 'manifest.json'::text)),
    CONSTRAINT "ShipType_total_capacity_check" CHECK ((total_capacity > 0)),
    CONSTRAINT "ShipType_total_decks_check" CHECK ((total_decks > 0))
);


--
-- Name: SpendingLimit; Type: TABLE; Schema: public
--

CREATE TABLE public."SpendingLimit" (
    spending_limit_id uuid NOT NULL,
    account_member_id uuid NOT NULL,
    limit_amount numeric(19,4) NOT NULL,
    currency_code character(3) NOT NULL,
    effective_from timestamp with time zone NOT NULL,
    effective_to timestamp with time zone,
    status public."SpendingLimit_status" NOT NULL,
    set_by_user_id uuid,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    CONSTRAINT "SpendingLimit_limit_amount_check" CHECK ((limit_amount >= (0)::numeric))
);


--
-- Name: TABLE "SpendingLimit"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."SpendingLimit" IS 'OPTIONAL SOURCE TABLE: retain only if this functionality is in project scope.';


--
-- Name: COLUMN "SpendingLimit".spending_limit_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".spending_limit_id IS 'Mã hạn mức.';


--
-- Name: COLUMN "SpendingLimit".account_member_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".account_member_id IS 'Thành viên bị áp hạn mức.';


--
-- Name: COLUMN "SpendingLimit".limit_amount; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".limit_amount IS 'Mức chi tiêu tối đa.';


--
-- Name: COLUMN "SpendingLimit".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".currency_code IS 'Đồng tiền của hạn mức.';


--
-- Name: COLUMN "SpendingLimit".effective_from; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".effective_from IS 'Thời điểm bắt đầu hiệu lực.';


--
-- Name: COLUMN "SpendingLimit".effective_to; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".effective_to IS 'Thời điểm kết thúc hiệu lực.';


--
-- Name: COLUMN "SpendingLimit".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".status IS 'ACTIVE, EXPIRED, CANCELLED.';


--
-- Name: COLUMN "SpendingLimit".set_by_user_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".set_by_user_id IS 'Người thiết lập.';


--
-- Name: COLUMN "SpendingLimit".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "SpendingLimit".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."SpendingLimit".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: StaffActivityAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffActivityAssignment" (
    assignment_id uuid NOT NULL,
    activity_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    inherit_permissions boolean DEFAULT true NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT "StaffActivityAssignment_permissions_check" CHECK ((permissions <@ ARRAY['ACTIVITY_READ'::text, 'ACTIVITY_REGISTRATION'::text, 'ACTIVITY_ATTENDANCE'::text, 'ACTIVITY_LIFECYCLE'::text]))
);


--
-- Name: StaffActivityQualification; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffActivityQualification" (
    qualification_id uuid DEFAULT gen_random_uuid() NOT NULL,
    user_id uuid NOT NULL,
    onboard_activity_id uuid,
    shore_excursion_id uuid,
    assigned_by uuid NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_by uuid,
    ended_at timestamp with time zone,
    CONSTRAINT "StaffActivityQualification_check" CHECK ((num_nonnulls(onboard_activity_id, shore_excursion_id) = 1)),
    CONSTRAINT "StaffActivityQualification_check1" CHECK (((ended_at IS NULL) = (ended_by IS NULL)))
);


--
-- Name: StaffAssignmentEmailOutbox; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffAssignmentEmailOutbox" (
    outbox_id uuid DEFAULT gen_random_uuid() NOT NULL,
    assignment_id uuid,
    template_version bigint,
    recipient character varying(255),
    subject character varying(180) NOT NULL,
    body_text text NOT NULL,
    body_html text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    sent_at timestamp with time zone,
    last_retry_by uuid,
    last_retry_at timestamp with time zone,
    CONSTRAINT "StaffAssignmentEmailOutbox_attempts_check" CHECK (((attempts >= 0) AND (attempts <= 5)))
);


--
-- Name: StaffAssignmentEmailTemplate; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffAssignmentEmailTemplate" (
    version bigint NOT NULL,
    subject character varying(180) NOT NULL,
    heading character varying(180) NOT NULL,
    introduction character varying(4000) NOT NULL,
    image_url character varying(2048),
    button_label character varying(80),
    button_url character varying(2048),
    published_by uuid NOT NULL,
    published_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "StaffAssignmentEmailTemplate_check" CHECK (((button_label IS NULL) = (button_url IS NULL)))
);


--
-- Name: StaffAssignmentEmailTemplate_version_seq; Type: SEQUENCE; Schema: public
--

ALTER TABLE public."StaffAssignmentEmailTemplate" ALTER COLUMN version ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public."StaffAssignmentEmailTemplate_version_seq"
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: StaffServiceAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffServiceAssignment" (
    assignment_id uuid NOT NULL,
    service_id uuid NOT NULL,
    permissions text[] DEFAULT '{}'::text[] NOT NULL,
    inherit_permissions boolean DEFAULT true NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT "StaffServiceAssignment_permissions_check" CHECK ((permissions <@ ARRAY['SERVICE_READ'::text, 'SERVICE_REQUEST_READ'::text, 'SERVICE_REQUEST_ASSIGN'::text, 'SERVICE_REQUEST_EXECUTE'::text, 'SERVICE_SALE'::text]))
);


--
-- Name: StaffingActiveArea; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingActiveArea" (
    request_id uuid NOT NULL,
    area_id uuid NOT NULL,
    terminal_id uuid
);


--
-- Name: StaffingShipModel; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingShipModel" AS
 SELECT c.cruise_id,
    c.ship_id,
    m.ship_model_id
   FROM (public."Cruise" c
     JOIN LATERAL ( SELECT m_1.ship_model_id
           FROM public."ShipModel" m_1
          WHERE ((m_1.ship_id = c.ship_id) AND ((m_1.status)::text = 'READY'::text))
          ORDER BY (m_1.model_key IS NOT NULL) DESC, m_1.created_at DESC, m_1.ship_model_id DESC
         LIMIT 1) m ON (true));


--
-- Name: StaffingServingArea; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingServingArea" AS
 SELECT m.cruise_id,
    m.ship_id,
    a.ship_model_object_id AS area_id,
    a.display_name AS area_name
   FROM (public."StaffingShipModel" m
     JOIN public."ShipModelObject" a USING (ship_model_id))
  WHERE (((a.object_type)::text = 'FACILITY'::text) AND ((a.area_usage)::text = 'SERVICE'::text));


--
-- Name: StaffingAreaCrew; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingAreaCrew" AS
 SELECT a.cruise_id,
    a.area_id,
    cs.user_id
   FROM ((((public."StaffingServingArea" a
     JOIN public."Cruise" c USING (cruise_id))
     JOIN public."AreaStaffAssignment" asa ON (((asa.area_object_id = a.area_id) AND asa.enabled)))
     JOIN public."CruiseStaff" cs ON (((cs.cruise_staff_id = asa.cruise_staff_id) AND (cs.cruise_id = a.cruise_id) AND ((cs.status)::text = 'ACTIVE'::text))))
     JOIN public."User" u ON (((u.user_id = cs.user_id) AND (u.status = 'ACTIVE'::public."User_status"))))
  WHERE ((asa.starts_at < c.return_datetime) AND ((asa.ends_at IS NULL) OR (asa.ends_at > c.departure_datetime)));


--
-- Name: StaffingAreaPos; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingAreaPos" AS
 SELECT a.cruise_id,
    a.area_id,
    t.terminal_id,
    t.terminal_name
   FROM ((public."StaffingServingArea" a
     JOIN public."PosTerminalArea" ta ON (((ta.area_object_id = a.area_id) AND ta.enabled)))
     JOIN public."PosTerminal" t ON (((t.terminal_id = ta.terminal_id) AND (t.ship_id = a.ship_id) AND t.enabled)));


--
-- Name: StaffingDecision; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingDecision" (
    decision_id uuid DEFAULT gen_random_uuid() NOT NULL,
    request_id uuid NOT NULL,
    revision bigint NOT NULL,
    action character varying(32) NOT NULL,
    actor_id uuid NOT NULL,
    comment text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: StaffingNeed; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingNeed" (
    need_id uuid DEFAULT gen_random_uuid() NOT NULL,
    request_id uuid NOT NULL,
    area_id uuid NOT NULL,
    position_code character varying(32) NOT NULL,
    required_count integer NOT NULL,
    plan_revision bigint NOT NULL,
    CONSTRAINT "StaffingNeed_plan_revision_check" CHECK ((plan_revision > 0)),
    CONSTRAINT "StaffingNeed_position_code_check" CHECK (((position_code)::text = ANY ((ARRAY['ONBOARD_STAFF'::character varying, 'SHIP_MANAGER'::character varying, 'FINANCE_OFFICER'::character varying])::text[]))),
    CONSTRAINT "StaffingNeed_required_count_check" CHECK ((required_count > 0))
);


--
-- Name: StaffingNeedAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingNeedAssignment" (
    request_id uuid NOT NULL,
    need_id uuid NOT NULL,
    cruise_staff_id uuid NOT NULL
);


--
-- Name: StaffingPlannedOnboardService; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingPlannedOnboardService" AS
 SELECT DISTINCT w.cruise_id,
    s.service_id,
    s.service_name
   FROM (public."ServiceSchedule" w
     JOIN public."Service" s USING (service_id))
  WHERE ((w.cruise_id IS NOT NULL) AND (w.cruise_stop_id IS NULL) AND ((w.status)::text <> 'CANCELLED'::text));


--
-- Name: StaffingPlannedServicePlacement; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingPlannedServicePlacement" AS
 SELECT planned.cruise_id,
    planned.service_id,
    a.area_id,
    pos.terminal_id
   FROM ((((((((((public."StaffingPlannedOnboardService" planned
     JOIN public."Service" s ON (((s.service_id = planned.service_id) AND (s.status = 'ACTIVE'::public."Service_status"))))
     JOIN public."StaffingServingArea" a ON ((a.cruise_id = planned.cruise_id)))
     JOIN public."ShipModelObject" o ON (((o.ship_model_object_id = a.area_id) AND (o.cabin_id IS NULL))))
     JOIN public."Deck" deck ON (((deck.deck_id = o.deck_id) AND (deck.ship_id = a.ship_id))))
     JOIN public."DeckServiceAssignment" d ON (((d.deck_id = o.deck_id) AND (d.service_id = planned.service_id))))
     JOIN public."AreaServiceAssignment" assignment ON (((assignment.area_object_id = a.area_id) AND (assignment.service_id = planned.service_id) AND assignment.enabled)))
     JOIN public."StaffingAreaPos" pos ON (((pos.cruise_id = a.cruise_id) AND (pos.area_id = a.area_id))))
     JOIN public."PosTerminal" terminal ON ((terminal.terminal_id = pos.terminal_id)))
     JOIN public."ServiceOperationPolicy" policy ON ((policy.service_id = planned.service_id)))
     LEFT JOIN public."PosAreaServicePermission" permission ON (((permission.terminal_id = pos.terminal_id) AND (permission.area_object_id = a.area_id) AND (permission.service_id = planned.service_id))))
  WHERE (('SERVICE_READ'::text = ANY (policy.permissions)) AND ('SERVICE_READ'::text = ANY (terminal.permissions)) AND (assignment.inherit_permissions OR ('SERVICE_READ'::text = ANY (assignment.permissions))) AND ((permission.service_id IS NULL) OR (permission.enabled AND (permission.inherit_permissions OR ('SERVICE_READ'::text = ANY (permission.permissions))))));


--
-- Name: StaffingProgramInspection; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingProgramInspection" AS
 SELECT cruise_id,
    (EXISTS ( SELECT 1
           FROM public."CruiseWorkHandoff" w
          WHERE ((w.cruise_id = c.cruise_id) AND ((w.work_group)::text = 'ASM'::text) AND ((w.status)::text = 'COMPLETED'::text)))) AS asm_completed,
    (NOT (EXISTS ( SELECT 1
           FROM public."StaffingPlannedOnboardService" service
          WHERE ((service.cruise_id = c.cruise_id) AND (NOT (EXISTS ( SELECT 1
                   FROM public."StaffingPlannedServicePlacement" p
                  WHERE ((p.cruise_id = c.cruise_id) AND (p.service_id = service.service_id))))))))) AS services_covered,
    md5((ARRAY( SELECT jsonb_build_array(s.service_id, p.area_id, p.terminal_id) AS jsonb_build_array
           FROM (public."StaffingPlannedOnboardService" s
             LEFT JOIN public."StaffingPlannedServicePlacement" p USING (cruise_id, service_id))
          WHERE (s.cruise_id = c.cruise_id)
          ORDER BY s.service_id, p.area_id, p.terminal_id))::text) AS fingerprint
   FROM public."Cruise" c;


--
-- Name: StaffingRequest; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingRequest" (
    request_id uuid DEFAULT gen_random_uuid() NOT NULL,
    cruise_id uuid NOT NULL,
    schedule_revision bigint NOT NULL,
    status character varying(32) DEFAULT 'SENT_TO_HR'::character varying NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    requested_by uuid NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    hr_submitted_by uuid,
    ship_confirmed_by uuid,
    planner_confirmed_by uuid,
    ops_approved_by uuid,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    ship_review_workflow boolean DEFAULT false NOT NULL,
    ship_review_fingerprint text,
    hr_approved_by uuid,
    asm_program_workflow boolean DEFAULT false NOT NULL,
    service_review_fingerprint text,
    workflow_version character varying(8) DEFAULT 'LEGACY'::character varying NOT NULL,
    ship_reviewed_by uuid,
    dispatched_by uuid,
    staffing_approved_revision bigint,
    CONSTRAINT "StaffingRequest_revision_check" CHECK ((revision >= 0)),
    CONSTRAINT "StaffingRequest_schedule_revision_check" CHECK ((schedule_revision >= 0)),
    CONSTRAINT "StaffingRequest_workflow_version_check" CHECK (((workflow_version)::text = ANY ((ARRAY['LEGACY'::character varying, 'V2'::character varying])::text[]))),
    CONSTRAINT staffing_request_ops_approval_check CHECK ((((status)::text <> 'OPS_APPROVED'::text) OR ((hr_submitted_by IS NOT NULL) AND (ops_approved_by IS NOT NULL) AND
CASE
    WHEN ((workflow_version)::text = 'V2'::text) THEN ((ship_reviewed_by IS NOT NULL) AND (dispatched_by IS NOT NULL) AND (planner_confirmed_by IS NOT NULL) AND (staffing_approved_revision IS NOT NULL) AND (staffing_approved_revision = revision))
    ELSE ((ship_confirmed_by IS NOT NULL) AND ((ship_review_workflow AND (hr_approved_by IS NOT NULL)) OR ((NOT ship_review_workflow) AND (planner_confirmed_by IS NOT NULL))))
END))),
    CONSTRAINT staffing_request_status_check CHECK ((((status)::text = ANY ((ARRAY['PENDING_ASM'::character varying, 'PENDING_SHIP_REVIEW'::character varying, 'SENT_TO_HR'::character varying, 'HR_SUBMITTED'::character varying, 'SHIP_CONFIRMED'::character varying, 'PLANNER_CONFIRMED'::character varying, 'OPS_APPROVED'::character varying, 'RETURNED'::character varying, 'CANCELLED'::character varying])::text[])) OR (((workflow_version)::text = 'LEGACY'::text) AND ((status)::text = 'HR_APPROVED'::text)) OR (((workflow_version)::text = 'V2'::text) AND ((status)::text = 'SHIP_REVIEWED'::text))))
);


--
-- Name: StaffingRequirement; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingRequirement" (
    requirement_id uuid DEFAULT gen_random_uuid() NOT NULL,
    request_id uuid NOT NULL,
    service_id uuid NOT NULL,
    required_count integer NOT NULL,
    CONSTRAINT "StaffingRequirement_required_count_check" CHECK ((required_count > 0))
);


--
-- Name: StaffingServiceAssignment; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingServiceAssignment" (
    request_id uuid NOT NULL,
    service_id uuid NOT NULL,
    cruise_staff_id uuid NOT NULL
);


--
-- Name: StaffingServicePlacement; Type: TABLE; Schema: public
--

CREATE TABLE public."StaffingServicePlacement" (
    request_id uuid NOT NULL,
    service_id uuid NOT NULL,
    area_id uuid NOT NULL
);


--
-- Name: StaffingShipInspection; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingShipInspection" AS
 SELECT c.cruise_id,
    m.ship_model_id,
    (((s.status)::text = ANY ((ARRAY['READY'::character varying, 'IN_SERVICE'::character varying])::text[])) AND (EXISTS ( SELECT 1
           FROM public."Cabin" b
          WHERE ((b.ship_id = s.ship_id) AND (b.status = ANY (ARRAY['AVAILABLE'::public."Cabin_status", 'OCCUPIED'::public."Cabin_status"])))))) AS ship_ready,
    (NOT (EXISTS ( SELECT 1
           FROM public."StaffingServingArea" a
          WHERE ((a.cruise_id = c.cruise_id) AND (NOT (EXISTS ( SELECT 1
                   FROM public."StaffingAreaPos" p
                  WHERE ((p.cruise_id = a.cruise_id) AND (p.area_id = a.area_id))))))))) AS pos_covered,
    md5((jsonb_build_array(m.ship_model_id, ARRAY( SELECT jsonb_build_array(a.area_id, p.terminal_id) AS jsonb_build_array
           FROM (public."StaffingServingArea" a
             LEFT JOIN public."StaffingAreaPos" p USING (cruise_id, area_id))
          WHERE (a.cruise_id = c.cruise_id)
          ORDER BY a.area_id, p.terminal_id)))::text) AS fingerprint
   FROM ((public."Cruise" c
     LEFT JOIN public."Ship" s USING (ship_id))
     LEFT JOIN public."StaffingShipModel" m USING (cruise_id));


--
-- Name: StaffingV2EligibleArea; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingV2EligibleArea" AS
 SELECT a.cruise_id,
    a.ship_id,
    a.area_id,
    a.area_name,
    o.deck_id
   FROM ((public."StaffingServingArea" a
     JOIN public."ShipModelObject" o ON ((o.ship_model_object_id = a.area_id)))
     JOIN public."Deck" d ON (((d.deck_id = o.deck_id) AND (d.ship_id = a.ship_id))))
  WHERE (o.cabin_id IS NULL);


--
-- Name: UserRole; Type: TABLE; Schema: public
--

CREATE TABLE public."UserRole" (
    user_id uuid NOT NULL,
    role character varying(50) NOT NULL,
    CONSTRAINT "UserRole_role_check" CHECK (((role)::text = ANY (ARRAY['ADMIN'::text, 'CRUISE_MANAGER'::text, 'SHIP_MANAGER'::text, 'OPERATIONS_MANAGER'::text, 'BOOKING_AGENT'::text, 'ONBOARD_STAFF'::text, 'FINANCE_OFFICER'::text, 'POS'::text, 'PASSENGER'::text, 'ACTIVITY_SERVICE_MANAGER'::text, 'HR_MANAGER'::text])))
);


--
-- Name: StaffingV2QualifiedAssignment; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingV2QualifiedAssignment" AS
 SELECT assignment.request_id,
    assignment.need_id,
    cs.user_id
   FROM ((((public."StaffingNeedAssignment" assignment
     JOIN public."StaffingNeed" need USING (request_id, need_id))
     JOIN public."StaffingRequest" req USING (request_id))
     JOIN public."CruiseStaff" cs ON (((cs.cruise_staff_id = assignment.cruise_staff_id) AND (cs.cruise_id = req.cruise_id) AND ((cs.status)::text = 'ACTIVE'::text) AND ((cs.role_in_cruise)::text = (need.position_code)::text))))
     JOIN public."User" u ON (((u.user_id = cs.user_id) AND (u.status = 'ACTIVE'::public."User_status"))))
  WHERE ((EXISTS ( SELECT 1
           FROM public."UserRole" ur
          WHERE ((ur.user_id = cs.user_id) AND ((ur.role)::text = (need.position_code)::text)))) AND (NOT (EXISTS ( SELECT 1
           FROM public."UserRole" ur
          WHERE ((ur.user_id = cs.user_id) AND ((ur.role)::text = 'ADMIN'::text))))));


--
-- Name: StaffingV2ServicePlacement; Type: VIEW; Schema: public
--

CREATE VIEW public."StaffingV2ServicePlacement" AS
 SELECT placement.request_id,
    placement.service_id,
    placement.area_id,
    area.terminal_id,
    jsonb_build_array(t.permissions, policy.permissions, assignment.permissions, assignment.inherit_permissions, permission.enabled, permission.permissions, permission.inherit_permissions) AS permissions_snapshot
   FROM ((((((((((public."StaffingServicePlacement" placement
     JOIN public."StaffingRequest" req USING (request_id))
     JOIN public."StaffingActiveArea" area USING (request_id, area_id))
     JOIN public."StaffingPlannedOnboardService" planned ON (((planned.cruise_id = req.cruise_id) AND (planned.service_id = placement.service_id))))
     JOIN public."Service" s ON (((s.service_id = placement.service_id) AND (s.status = 'ACTIVE'::public."Service_status"))))
     JOIN public."StaffingV2EligibleArea" eligible ON (((eligible.cruise_id = req.cruise_id) AND (eligible.area_id = area.area_id))))
     JOIN public."PosTerminal" t ON (((t.terminal_id = area.terminal_id) AND (t.ship_id = eligible.ship_id) AND t.enabled)))
     JOIN public."DeckServiceAssignment" d ON (((d.deck_id = eligible.deck_id) AND (d.service_id = s.service_id))))
     JOIN public."AreaServiceAssignment" assignment ON (((assignment.area_object_id = area.area_id) AND (assignment.service_id = s.service_id) AND assignment.enabled)))
     JOIN public."ServiceOperationPolicy" policy ON ((policy.service_id = s.service_id)))
     LEFT JOIN public."PosAreaServicePermission" permission ON (((permission.terminal_id = t.terminal_id) AND (permission.area_object_id = area.area_id) AND (permission.service_id = s.service_id))))
  WHERE (('SERVICE_READ'::text = ANY (policy.permissions)) AND ('SERVICE_READ'::text = ANY (t.permissions)) AND (assignment.inherit_permissions OR ('SERVICE_READ'::text = ANY (assignment.permissions))) AND ((permission.service_id IS NULL) OR (permission.enabled AND (permission.inherit_permissions OR ('SERVICE_READ'::text = ANY (permission.permissions))))));


--
-- Name: TourGroup; Type: TABLE; Schema: public
--

CREATE TABLE public."TourGroup" (
    tour_group_id uuid NOT NULL,
    shore_excursion_id uuid NOT NULL,
    group_code character varying(50) NOT NULL,
    maximum_capacity integer NOT NULL,
    guide_id uuid,
    vehicle_id uuid,
    meeting_point character varying(250),
    assembly_time timestamp with time zone,
    planned_departure_time timestamp with time zone,
    planned_return_time timestamp with time zone,
    actual_departure_time timestamp with time zone,
    actual_return_time timestamp with time zone,
    status public."TourGroup_status" NOT NULL,
    notes character varying(500),
    CONSTRAINT "TourGroup_maximum_capacity_check" CHECK ((maximum_capacity > 0))
);


--
-- Name: TABLE "TourGroup"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."TourGroup" IS 'OPTIONAL SOURCE TABLE: retain only if this functionality is in project scope.';


--
-- Name: COLUMN "TourGroup".tour_group_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".tour_group_id IS 'Mã nhóm tour.';


--
-- Name: COLUMN "TourGroup".shore_excursion_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".shore_excursion_id IS 'Excursion chứa nhóm.';


--
-- Name: COLUMN "TourGroup".group_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".group_code IS 'Mã nhóm.';


--
-- Name: COLUMN "TourGroup".maximum_capacity; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".maximum_capacity IS 'Sức chứa nhóm.';


--
-- Name: COLUMN "TourGroup".guide_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".guide_id IS 'UNRESOLVED EXTERNAL REFERENCE: guide_id has no entity definition in the six source documents. No enforceable FK is declared.';


--
-- Name: COLUMN "TourGroup".vehicle_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".vehicle_id IS 'UNRESOLVED EXTERNAL REFERENCE: vehicle_id has no entity definition in the six source documents. No enforceable FK is declared.';


--
-- Name: COLUMN "TourGroup".meeting_point; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".meeting_point IS 'Điểm tập trung riêng của nhóm.';


--
-- Name: COLUMN "TourGroup".assembly_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".assembly_time IS 'Giờ tập trung nhóm.';


--
-- Name: COLUMN "TourGroup".planned_departure_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".planned_departure_time IS 'Giờ nhóm xuất phát.';


--
-- Name: COLUMN "TourGroup".planned_return_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".planned_return_time IS 'Giờ nhóm dự kiến quay lại.';


--
-- Name: COLUMN "TourGroup".actual_departure_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".actual_departure_time IS 'Giờ xuất phát thực tế.';


--
-- Name: COLUMN "TourGroup".actual_return_time; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".actual_return_time IS 'Giờ quay lại thực tế.';


--
-- Name: COLUMN "TourGroup".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".status IS 'Trạng thái nhóm.';


--
-- Name: COLUMN "TourGroup".notes; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroup".notes IS 'Ghi chú.';


--
-- Name: TourGroupPassenger; Type: TABLE; Schema: public
--

CREATE TABLE public."TourGroupPassenger" (
    tour_group_passenger_id uuid NOT NULL,
    tour_group_id uuid NOT NULL,
    passenger_id uuid NOT NULL,
    assignment_status public."TourGroupPassenger_assignment_status" NOT NULL,
    assigned_at timestamp with time zone NOT NULL,
    checked_in_at timestamp with time zone,
    returned_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL
);


--
-- Name: TABLE "TourGroupPassenger"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."TourGroupPassenger" IS 'OPTIONAL SOURCE TABLE: retain only if this functionality is in project scope.';


--
-- Name: COLUMN "TourGroupPassenger".tour_group_passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".tour_group_passenger_id IS 'Mã phân bổ.';


--
-- Name: COLUMN "TourGroupPassenger".tour_group_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".tour_group_id IS 'Nhóm tour.';


--
-- Name: COLUMN "TourGroupPassenger".passenger_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".passenger_id IS 'Hành khách được phân bổ.';


--
-- Name: COLUMN "TourGroupPassenger".assignment_status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".assignment_status IS 'Trạng thái phân bổ.';


--
-- Name: COLUMN "TourGroupPassenger".assigned_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".assigned_at IS 'Thời điểm phân nhóm.';


--
-- Name: COLUMN "TourGroupPassenger".checked_in_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".checked_in_at IS 'Thời điểm khách có mặt tại nhóm nếu theo dõi.';


--
-- Name: COLUMN "TourGroupPassenger".returned_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".returned_at IS 'Thời điểm xác nhận khách quay lại nếu theo dõi.';


--
-- Name: COLUMN "TourGroupPassenger".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourGroupPassenger".created_at IS 'Thời điểm tạo.';


--
-- Name: TourPackage; Type: TABLE; Schema: public
--

CREATE TABLE public."TourPackage" (
    tour_package_id uuid NOT NULL,
    package_code character varying(50) NOT NULL,
    package_name character varying(200) NOT NULL,
    description character varying(1000),
    package_type public."TourPackage_package_type" NOT NULL,
    price numeric(19,4) NOT NULL,
    currency_code character(3) NOT NULL,
    status public."TourPackage_status" NOT NULL,
    start_date date,
    end_date date,
    created_at timestamp with time zone NOT NULL,
    updated_at timestamp with time zone NOT NULL,
    cabin_selection_policy character varying(30) DEFAULT 'AUTO_ASSIGN'::character varying NOT NULL,
    parent_package_id uuid,
    owner_cruise_id uuid,
    CONSTRAINT "TourPackage_check" CHECK (((end_date IS NULL) OR (start_date IS NULL) OR (end_date >= start_date))),
    CONSTRAINT "TourPackage_price_check" CHECK ((price >= (0)::numeric)),
    CONSTRAINT tour_package_cabin_selection_check CHECK (((cabin_selection_policy)::text = ANY ((ARRAY['AUTO_ASSIGN'::character varying, 'LOCATION_PREFERENCE'::character varying, 'SPECIFIC_CABIN'::character varying, 'PRIORITY_LOCATION'::character varying])::text[]))),
    CONSTRAINT tour_package_not_own_parent_check CHECK (((parent_package_id IS NULL) OR (parent_package_id <> tour_package_id)))
);


--
-- Name: COLUMN "TourPackage".tour_package_id; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".tour_package_id IS 'Mã package.';


--
-- Name: COLUMN "TourPackage".package_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".package_code IS 'Mã nghiệp vụ của package.';


--
-- Name: COLUMN "TourPackage".package_name; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".package_name IS 'Tên package.';


--
-- Name: COLUMN "TourPackage".description; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".description IS 'Mô tả package.';


--
-- Name: COLUMN "TourPackage".package_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".package_type IS 'Phân loại package.';


--
-- Name: COLUMN "TourPackage".price; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".price IS 'Giá package.';


--
-- Name: COLUMN "TourPackage".currency_code; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".currency_code IS 'Đơn vị tiền tệ.';


--
-- Name: COLUMN "TourPackage".status; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".status IS 'Trạng thái package.';


--
-- Name: COLUMN "TourPackage".start_date; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".start_date IS 'Ngày bắt đầu hiệu lực.';


--
-- Name: COLUMN "TourPackage".end_date; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".end_date IS 'Ngày kết thúc hiệu lực.';


--
-- Name: COLUMN "TourPackage".created_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".created_at IS 'Thời điểm tạo.';


--
-- Name: COLUMN "TourPackage".updated_at; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackage".updated_at IS 'Thời điểm cập nhật.';


--
-- Name: TourPackageActivity; Type: TABLE; Schema: public
--

CREATE TABLE public."TourPackageActivity" (
    tour_package_id uuid NOT NULL,
    onboard_activity_id uuid NOT NULL,
    benefit_type public."TourPackageActivity_benefit_type" NOT NULL,
    quantity_limit integer,
    unit_code character varying(30),
    owner_scope character varying(20) DEFAULT 'PASSENGER'::character varying NOT NULL,
    CONSTRAINT tour_package_activity_limit_check CHECK (((quantity_limit IS NULL) OR (quantity_limit > 0))),
    CONSTRAINT tour_package_activity_owner_check CHECK (((owner_scope)::text = ANY ((ARRAY['PASSENGER'::character varying, 'CABIN'::character varying, 'BOOKING'::character varying, 'GROUP'::character varying])::text[])))
);


--
-- Name: TABLE "TourPackageActivity"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."TourPackageActivity" IS 'ADDED: explicit package contents. No discount/usage quota engine is implied.';


--
-- Name: COLUMN "TourPackageActivity".benefit_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackageActivity".benefit_type IS 'INCLUDED or OPTIONAL; OPTIONAL is charged at normal catalogue price.';


--
-- Name: TourPackageExcursion; Type: TABLE; Schema: public
--

CREATE TABLE public."TourPackageExcursion" (
    tour_package_id uuid NOT NULL,
    shore_excursion_id uuid NOT NULL,
    benefit_type public."TourPackageExcursion_benefit_type" NOT NULL,
    quantity_limit integer,
    unit_code character varying(30),
    owner_scope character varying(20) DEFAULT 'PASSENGER'::character varying NOT NULL,
    CONSTRAINT tour_package_excursion_limit_check CHECK (((quantity_limit IS NULL) OR (quantity_limit > 0))),
    CONSTRAINT tour_package_excursion_owner_check CHECK (((owner_scope)::text = ANY ((ARRAY['PASSENGER'::character varying, 'CABIN'::character varying, 'BOOKING'::character varying, 'GROUP'::character varying])::text[])))
);


--
-- Name: TABLE "TourPackageExcursion"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."TourPackageExcursion" IS 'ADDED: explicit package contents. No discount/usage quota engine is implied.';


--
-- Name: COLUMN "TourPackageExcursion".benefit_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackageExcursion".benefit_type IS 'INCLUDED or OPTIONAL; OPTIONAL is charged at normal catalogue price.';


--
-- Name: TourPackageService; Type: TABLE; Schema: public
--

CREATE TABLE public."TourPackageService" (
    tour_package_id uuid NOT NULL,
    service_id uuid NOT NULL,
    benefit_type public."TourPackageService_benefit_type" NOT NULL,
    quantity_limit integer,
    unit_code character varying(30),
    discount_percent numeric(5,2),
    owner_scope character varying(20) DEFAULT 'PASSENGER'::character varying NOT NULL,
    CONSTRAINT package_service_discount_check CHECK (((discount_percent IS NULL) OR ((discount_percent >= (0)::numeric) AND (discount_percent <= (100)::numeric)))),
    CONSTRAINT package_service_owner_scope_check CHECK (((owner_scope)::text = ANY ((ARRAY['PASSENGER'::character varying, 'CABIN'::character varying, 'BOOKING'::character varying, 'GROUP'::character varying])::text[]))),
    CONSTRAINT package_service_quantity_check CHECK (((quantity_limit IS NULL) OR (quantity_limit >= 0)))
);


--
-- Name: TABLE "TourPackageService"; Type: COMMENT; Schema: public
--

COMMENT ON TABLE public."TourPackageService" IS 'ADDED: explicit package contents. No discount/usage quota engine is implied.';


--
-- Name: COLUMN "TourPackageService".benefit_type; Type: COMMENT; Schema: public
--

COMMENT ON COLUMN public."TourPackageService".benefit_type IS 'INCLUDED or OPTIONAL; OPTIONAL is charged at normal catalogue price.';


--
-- Name: Trip; Type: TABLE; Schema: public
--

CREATE TABLE public."Trip" (
    trip_id uuid DEFAULT gen_random_uuid() NOT NULL,
    trip_code character varying(20) NOT NULL,
    name character varying(200) NOT NULL,
    description text,
    duration_days integer NOT NULL,
    duration_nights integer NOT NULL,
    trip_type character varying(50),
    planned_scope character varying(50),
    ship_requirements text,
    candidate_destinations text,
    status character varying(50) DEFAULT 'DRAFT'::character varying NOT NULL,
    structural_locked_at timestamp with time zone,
    revision bigint DEFAULT 1 NOT NULL,
    created_by_user_id uuid,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    duration_group character varying(20) DEFAULT 'SHORT'::character varying,
    domestic_regions text,
    country_codes text,
    earliest_departure time without time zone,
    latest_departure time without time zone,
    CONSTRAINT "Trip_duration_days_check" CHECK ((duration_days > 0)),
    CONSTRAINT "Trip_duration_nights_check" CHECK ((duration_nights >= 0)),
    CONSTRAINT chk_trip_departure_window CHECK ((((earliest_departure IS NULL) AND (latest_departure IS NULL)) OR ((earliest_departure IS NOT NULL) AND (latest_departure IS NOT NULL) AND (earliest_departure <= latest_departure) AND (EXTRACT(second FROM earliest_departure) = (0)::numeric) AND (EXTRACT(second FROM latest_departure) = (0)::numeric))))
);


--
-- Name: TripPlanDay; Type: TABLE; Schema: public
--

CREATE TABLE public."TripPlanDay" (
    day_id uuid DEFAULT gen_random_uuid() NOT NULL,
    version_id uuid NOT NULL,
    day_number integer NOT NULL,
    day_type character varying(50),
    ship_time_zone_id character varying(100) DEFAULT 'Asia/Ho_Chi_Minh'::character varying NOT NULL,
    title character varying(200),
    description text,
    day_role character varying(40) DEFAULT 'REGULAR'::character varying NOT NULL,
    departure_port_id uuid,
    planned_departure_time time without time zone,
    departure_port_facts jsonb,
    CONSTRAINT ck_departure_details_day_one CHECK (((day_number = 1) OR ((departure_port_id IS NULL) AND (planned_departure_time IS NULL)))),
    CONSTRAINT ck_trip_day_role CHECK (((day_role)::text = ANY ((ARRAY['DEPARTURE'::character varying, 'REGULAR'::character varying, 'ARRIVAL'::character varying, 'DEPARTURE_AND_ARRIVAL'::character varying])::text[])))
);


--
-- Name: TripPlanEntry; Type: TABLE; Schema: public
--

CREATE TABLE public."TripPlanEntry" (
    entry_id uuid DEFAULT gen_random_uuid() NOT NULL,
    version_id uuid NOT NULL,
    day_id uuid NOT NULL,
    client_key character varying(100) NOT NULL,
    kind character varying(50) NOT NULL,
    stop_id uuid,
    service_id uuid,
    destination_id uuid,
    title character varying(200) NOT NULL,
    start_day_number integer NOT NULL,
    planned_start_time time without time zone NOT NULL,
    end_day_number integer NOT NULL,
    planned_end_time time without time zone NOT NULL,
    time_zone_id character varying(100),
    location_text character varying(255),
    meeting_point character varying(255),
    notes text,
    source_activity_id uuid,
    source_excursion_id uuid,
    series_client_key character varying(100),
    deck_id uuid,
    cabin_id uuid,
    category character varying(50)
);


--
-- Name: TripPlanStop; Type: TABLE; Schema: public
--

CREATE TABLE public."TripPlanStop" (
    stop_id uuid DEFAULT gen_random_uuid() NOT NULL,
    version_id uuid NOT NULL,
    client_key character varying(100) NOT NULL,
    port_id uuid NOT NULL,
    destination_id uuid,
    stop_order integer NOT NULL,
    arrival_day_number integer NOT NULL,
    planned_arrival_time time without time zone,
    departure_day_number integer NOT NULL,
    planned_departure_time time without time zone,
    call_type character varying(50) DEFAULT 'NORMAL'::character varying,
    arrival_method character varying(50) DEFAULT 'BERTH'::character varying,
    all_aboard_day_number integer,
    all_aboard_time time without time zone,
    is_embarkation boolean DEFAULT false NOT NULL,
    is_disembarkation boolean DEFAULT false NOT NULL,
    port_facts jsonb,
    disembarkation_day_number integer,
    disembarkation_start_time time without time zone,
    disembarkation_minutes integer,
    CONSTRAINT ck_template_disembarkation CHECK ((((disembarkation_day_number IS NULL) AND (disembarkation_start_time IS NULL) AND (disembarkation_minutes IS NULL)) OR (is_disembarkation AND (disembarkation_day_number IS NOT NULL) AND (disembarkation_day_number > 0) AND (disembarkation_start_time IS NOT NULL) AND (disembarkation_minutes IS NOT NULL) AND (disembarkation_minutes > 0) AND ((((((disembarkation_day_number - 1))::bigint * 86400))::numeric + EXTRACT(epoch FROM disembarkation_start_time)) >= (((((arrival_day_number - 1))::bigint * 86400))::numeric + EXTRACT(epoch FROM planned_arrival_time))) AND (((((((disembarkation_day_number - 1))::bigint * 86400))::numeric + EXTRACT(epoch FROM disembarkation_start_time)) + (((disembarkation_minutes)::bigint * 60))::numeric) <= (((((departure_day_number - 1))::bigint * 86400))::numeric + EXTRACT(epoch FROM planned_departure_time))))))
);


--
-- Name: TripScheduleVersion; Type: TABLE; Schema: public
--

CREATE TABLE public."TripScheduleVersion" (
    version_id uuid DEFAULT gen_random_uuid() NOT NULL,
    trip_id uuid NOT NULL,
    version_number integer NOT NULL,
    status character varying(50) DEFAULT 'DRAFT'::character varying NOT NULL,
    revision bigint DEFAULT 1 NOT NULL,
    creator_id uuid,
    submitter_id uuid,
    submitted_revision bigint,
    content_hash character varying(64),
    published_by uuid,
    published_at timestamp with time zone,
    rejection_reason character varying(500),
    source_version_id uuid,
    time_policy_version character varying(50),
    planning_policy_snapshot text,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    submitted_at timestamp with time zone
);


--
-- Name: UsdDisplayRate; Type: TABLE; Schema: public
--

CREATE TABLE public."UsdDisplayRate" (
    effective_on date NOT NULL,
    vnd_per_usd numeric(12,4) NOT NULL,
    source character varying(160) NOT NULL,
    published_by uuid NOT NULL,
    published_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT "UsdDisplayRate_source_check" CHECK ((length(TRIM(BOTH FROM source)) > 0)),
    CONSTRAINT "UsdDisplayRate_vnd_per_usd_check" CHECK ((vnd_per_usd > (0)::numeric))
);


--
-- Name: audit_log; Type: TABLE; Schema: public
--

CREATE TABLE public.audit_log (
    audit_id uuid DEFAULT gen_random_uuid() NOT NULL,
    actor_user_id uuid,
    action character varying(100) NOT NULL,
    entity_type character varying(100),
    entity_id uuid,
    result character varying(50),
    detail text,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: booking_cancellation_case; Type: TABLE; Schema: public
--

CREATE TABLE public.booking_cancellation_case (
    case_id uuid NOT NULL,
    booking_id uuid NOT NULL,
    requested_by uuid NOT NULL,
    idempotency_key character varying(128) NOT NULL,
    reason character varying(1000) NOT NULL,
    scenario character varying(32) NOT NULL,
    issue_id uuid,
    status character varying(24) NOT NULL,
    requested_at timestamp with time zone NOT NULL,
    departure_at timestamp with time zone NOT NULL,
    verified_by uuid,
    verified_at timestamp with time zone,
    decided_by uuid,
    decided_at timestamp with time zone,
    decision_reason character varying(1000),
    revision bigint DEFAULT 0 NOT NULL,
    CONSTRAINT booking_cancellation_case_check CHECK ((((scenario)::text = 'OPERATIONAL_DISRUPTION'::text) = (issue_id IS NOT NULL))),
    CONSTRAINT booking_cancellation_case_reason_check CHECK ((btrim((reason)::text) <> ''::text)),
    CONSTRAINT booking_cancellation_case_scenario_check CHECK (((scenario)::text = ANY ((ARRAY['CUSTOMER'::character varying, 'COMPANY'::character varying, 'OPERATIONAL_DISRUPTION'::character varying])::text[]))),
    CONSTRAINT booking_cancellation_case_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING_OPS'::character varying, 'PENDING_FINANCE'::character varying, 'COMPLETED'::character varying, 'REJECTED'::character varying, 'WITHDRAWN'::character varying])::text[])))
);


--
-- Name: business_code_rule; Type: TABLE; Schema: public
--

CREATE TABLE public.business_code_rule (
    rule_id uuid DEFAULT gen_random_uuid() NOT NULL,
    entity_type character varying(50) NOT NULL,
    pattern character varying(100) NOT NULL,
    scope_strategy character varying(50) DEFAULT 'GLOBAL'::character varying NOT NULL,
    description character varying(255),
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: casms_activity_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_activity_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_booking_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_booking_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_cruise_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_cruise_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_excursion_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_excursion_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_operational_issue_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_operational_issue_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_operational_regulation_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_operational_regulation_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_package_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_package_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_product_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_product_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_service_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_service_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_ship_archive_dependencies; Type: VIEW; Schema: public
--

CREATE VIEW public.casms_ship_archive_dependencies AS
 SELECT (relation)::regclass AS relation,
    field,
    target,
    blocker
   FROM ( VALUES ('"Cruise"'::text,'ship_id'::text,'Ship'::text,'CRUISE_HISTORY'::text), ('"Deck"'::text,'ship_id'::text,'Ship'::text,NULL::text), ('"Cabin"'::text,'ship_id'::text,'Ship'::text,NULL::text), ('"Cabin"'::text,'deck_id'::text,'Deck'::text,NULL::text), ('"ShipModel"'::text,'ship_id'::text,'Ship'::text,NULL::text), ('"ShipModelObject"'::text,'ship_model_id'::text,'ShipModel'::text,NULL::text), ('"ShipModelObject"'::text,'deck_id'::text,'Deck'::text,NULL::text), ('"ShipModelObject"'::text,'cabin_id'::text,'Cabin'::text,NULL::text), ('"ModelImportJob"'::text,'ship_model_id'::text,'ShipModel'::text,'MODEL_IMPORT_RUNNING'::text), ('"OperationalIssue"'::text,'ship_id'::text,'Ship'::text,'OPERATIONAL_HISTORY'::text), ('"OperationalIssue"'::text,'cabin_id'::text,'Cabin'::text,'OPERATIONAL_HISTORY'::text), ('"ShipRegulation"'::text,'ship_id'::text,'Ship'::text,'OPERATIONAL_HISTORY'::text), ('"TripPlanEntry"'::text,'deck_id'::text,'Deck'::text,'TRIP_PLANNING'::text), ('"TripPlanEntry"'::text,'cabin_id'::text,'Cabin'::text,'TRIP_PLANNING'::text), ('"OnboardActivity"'::text,'deck_id'::text,'Deck'::text,'ACTIVITY_CONFIGURATION'::text), ('"OnboardActivity"'::text,'cabin_id'::text,'Cabin'::text,'ACTIVITY_CONFIGURATION'::text), ('"OnboardActivity"'::text,'area_object_id'::text,'ShipModelObject'::text,'ACTIVITY_CONFIGURATION'::text), ('"LocationDevice"'::text,'ship_id'::text,'Ship'::text,'BLE_HISTORY'::text), ('"LocationDevice"'::text,'deck_id'::text,'Deck'::text,'BLE_HISTORY'::text), ('"LocationRecord"'::text,'ship_id'::text,'Ship'::text,'BLE_HISTORY'::text), ('"DeckServiceAssignment"'::text,'deck_id'::text,'Deck'::text,'SERVICE_ASSIGNMENT'::text), ('"AreaServiceAssignment"'::text,'area_object_id'::text,'ShipModelObject'::text,'SERVICE_ASSIGNMENT'::text), ('"AreaActivityAssignment"'::text,'area_object_id'::text,'ShipModelObject'::text,'ACTIVITY_CONFIGURATION'::text), ('"AreaStaffAssignment"'::text,'area_object_id'::text,'ShipModelObject'::text,'STAFFING'::text), ('"PosTerminal"'::text,'ship_id'::text,'Ship'::text,'POS_HISTORY'::text), ('"PosTerminal"'::text,'area_object_id'::text,'ShipModelObject'::text,'POS_HISTORY'::text), ('"PosTerminalArea"'::text,'area_object_id'::text,'ShipModelObject'::text,'POS_HISTORY'::text), ('"PosSale"'::text,'area_object_id'::text,'ShipModelObject'::text,'POS_HISTORY'::text), ('"PosSession"'::text,'area_object_id'::text,'ShipModelObject'::text,'POS_HISTORY'::text), ('"PosAreaActivityPermission"'::text,'area_object_id'::text,'ShipModelObject'::text,'POS_HISTORY'::text), ('"PosAreaServicePermission"'::text,'area_object_id'::text,'ShipModelObject'::text,'POS_HISTORY'::text), ('"CabinAssignment"'::text,'cabin_id'::text,'Cabin'::text,'PASSENGER_ASSIGNMENT'::text), ('"BookingFareSnapshot"'::text,'ship_id'::text,'Ship'::text,'BOOKING'::text), ('"DepartureFarePackage"'::text,'ship_id'::text,'Ship'::text,'CRUISE_PACKAGE'::text), ('"ShipCruisePackageCabinMapping"'::text,'ship_id'::text,'Ship'::text,'CRUISE_PACKAGE'::text), ('"ShipCruisePackageCabinMappingItem"'::text,'cabin_id'::text,'Cabin'::text,'CRUISE_PACKAGE'::text), ('"ShipCruisePackageCabinMappingItem"'::text,'cabin_id_snapshot'::text,'Cabin'::text,'CRUISE_PACKAGE'::text), ('"CruisePackageAddonOffer"'::text,'ship_id'::text,'Ship'::text,'CRUISE_PACKAGE'::text), ('"FarePackageTemplateVersion"'::text,'source_ship_id'::text,'Ship'::text,'CRUISE_PACKAGE'::text), ('"CruisePackageLogicalCategory"'::text,'source_ship_id'::text,'Ship'::text,'CRUISE_PACKAGE'::text), ('"CruiseServiceLocationRequest"'::text,'deck_id'::text,'Deck'::text,'SERVICE_ASSIGNMENT'::text)) refs(relation, field, target, blocker);


--
-- Name: casms_ship_archive_objects; Type: VIEW; Schema: public
--

CREATE VIEW public.casms_ship_archive_objects AS
 SELECT 'Ship'::text AS kind,
    "Ship".ship_id AS id,
    "Ship".ship_id
   FROM public."Ship"
UNION ALL
 SELECT 'Deck'::text AS kind,
    "Deck".deck_id AS id,
    "Deck".ship_id
   FROM public."Deck"
UNION ALL
 SELECT 'Cabin'::text AS kind,
    "Cabin".cabin_id AS id,
    "Cabin".ship_id
   FROM public."Cabin"
UNION ALL
 SELECT 'ShipModel'::text AS kind,
    "ShipModel".ship_model_id AS id,
    "ShipModel".ship_id
   FROM public."ShipModel"
UNION ALL
 SELECT 'ShipModelObject'::text AS kind,
    o.ship_model_object_id AS id,
    m.ship_id
   FROM (public."ShipModelObject" o
     JOIN public."ShipModel" m USING (ship_model_id));


--
-- Name: casms_ship_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_ship_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_tour_group_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_tour_group_code_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: casms_trip_code_seq; Type: SEQUENCE; Schema: public
--

CREATE SEQUENCE public.casms_trip_code_seq
    START WITH 1001
    INCREMENT BY 1
    NO MINVALUE
    MAXVALUE 9999
    CACHE 1;


--
-- Name: code_sequence_tracker; Type: TABLE; Schema: public
--

CREATE TABLE public.code_sequence_tracker (
    sequence_key character varying(100) NOT NULL,
    current_value bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: port_call_window_weekday; Type: TABLE; Schema: public
--

CREATE TABLE public.port_call_window_weekday (
    window_id uuid NOT NULL,
    weekday character varying(255) NOT NULL
);


--
-- Name: ship_classification_expiry_notice; Type: TABLE; Schema: public
--

CREATE TABLE public.ship_classification_expiry_notice (
    ship_id uuid NOT NULL,
    expiry_date date NOT NULL
);


--
-- Name: ship_maintenance_record; Type: TABLE; Schema: public
--

CREATE TABLE public.ship_maintenance_record (
    record_id uuid NOT NULL,
    ship_id uuid NOT NULL,
    work character varying(200) NOT NULL,
    performed_on date NOT NULL,
    result character varying(2000) NOT NULL,
    notes character varying(4000),
    document_references jsonb DEFAULT '[]'::jsonb NOT NULL,
    recorded_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    recorded_by uuid NOT NULL,
    CONSTRAINT ship_maintenance_record_document_references_check CHECK ((jsonb_typeof(document_references) = 'array'::text)),
    CONSTRAINT ship_maintenance_record_result_check CHECK ((length(btrim((result)::text)) > 0)),
    CONSTRAINT ship_maintenance_record_work_check CHECK ((length(btrim((work)::text)) > 0))
);


--
-- Name: ship_operational_profile_history; Type: TABLE; Schema: public
--

CREATE TABLE public.ship_operational_profile_history (
    history_id bigint NOT NULL,
    ship_id uuid NOT NULL,
    previous_profile jsonb,
    profile jsonb,
    changed_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    changed_by uuid
);


--
-- Name: ship_operational_profile_history_history_id_seq; Type: SEQUENCE; Schema: public
--

ALTER TABLE public.ship_operational_profile_history ALTER COLUMN history_id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME public.ship_operational_profile_history_history_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: trip_geography_catalog; Type: TABLE; Schema: public
--

CREATE TABLE public.trip_geography_catalog (
    kind character varying(16) NOT NULL,
    code character varying(20) NOT NULL,
    label character varying(100) NOT NULL,
    description character varying(250),
    display_order integer NOT NULL,
    status character varying(8) DEFAULT 'ACTIVE'::character varying NOT NULL,
    CONSTRAINT trip_geography_catalog_kind_check CHECK (((kind)::text = ANY ((ARRAY['COUNTRY'::character varying, 'REGION'::character varying])::text[]))),
    CONSTRAINT trip_geography_catalog_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);


--
-- Name: ActivityOperationPolicy ActivityOperationPolicy_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ActivityOperationPolicy"
    ADD CONSTRAINT "ActivityOperationPolicy_pkey" PRIMARY KEY (activity_id);


--
-- Name: AreaActivityAssignment AreaActivityAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaActivityAssignment"
    ADD CONSTRAINT "AreaActivityAssignment_pkey" PRIMARY KEY (area_object_id, activity_id);


--
-- Name: AreaServiceAssignment AreaServiceAssignment_area_object_id_service_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaServiceAssignment"
    ADD CONSTRAINT "AreaServiceAssignment_area_object_id_service_id_key" UNIQUE (area_object_id, service_id);


--
-- Name: AreaServiceAssignment AreaServiceAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaServiceAssignment"
    ADD CONSTRAINT "AreaServiceAssignment_pkey" PRIMARY KEY (assignment_id);


--
-- Name: AreaStaffAssignment AreaStaffAssignment_area_object_id_cruise_staff_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaStaffAssignment"
    ADD CONSTRAINT "AreaStaffAssignment_area_object_id_cruise_staff_id_key" UNIQUE (area_object_id, cruise_staff_id);


--
-- Name: AreaStaffAssignment AreaStaffAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaStaffAssignment"
    ADD CONSTRAINT "AreaStaffAssignment_pkey" PRIMARY KEY (assignment_id);


--
-- Name: BookingAccountSetup BookingAccountSetup_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingAccountSetup"
    ADD CONSTRAINT "BookingAccountSetup_pkey" PRIMARY KEY (user_id);


--
-- Name: BookingAccountSetup BookingAccountSetup_token_hash_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingAccountSetup"
    ADD CONSTRAINT "BookingAccountSetup_token_hash_key" UNIQUE (token_hash);


--
-- Name: BookingContract BookingContract_contract_reference_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingContract"
    ADD CONSTRAINT "BookingContract_contract_reference_key" UNIQUE (contract_reference);


--
-- Name: BookingContract BookingContract_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingContract"
    ADD CONSTRAINT "BookingContract_pkey" PRIMARY KEY (booking_contract_id);


--
-- Name: BookingEmailOutbox BookingEmailOutbox_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingEmailOutbox"
    ADD CONSTRAINT "BookingEmailOutbox_pkey" PRIMARY KEY (event_key);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_booking_passenger_id_source_bene_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_booking_passenger_id_source_bene_key" UNIQUE (booking_passenger_id, source_benefit_id);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_pkey" PRIMARY KEY (snapshot_benefit_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_pkey" PRIMARY KEY (booking_passenger_id);


--
-- Name: BookingPassengerPackage BookingPassengerPackage_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassengerPackage"
    ADD CONSTRAINT "BookingPassengerPackage_pkey" PRIMARY KEY (booking_passenger_id);


--
-- Name: BookingPassenger BookingPassenger_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassenger"
    ADD CONSTRAINT "BookingPassenger_pkey" PRIMARY KEY (booking_passenger_id);


--
-- Name: BookingQuote BookingQuote_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingQuote"
    ADD CONSTRAINT "BookingQuote_pkey" PRIMARY KEY (quote_id);


--
-- Name: BookingQuote BookingQuote_quote_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingQuote"
    ADD CONSTRAINT "BookingQuote_quote_code_key" UNIQUE (quote_code);


--
-- Name: Booking Booking_booking_reference_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_booking_reference_key" UNIQUE (booking_reference);


--
-- Name: Booking Booking_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_pkey" PRIMARY KEY (booking_id);


--
-- Name: CabinAssignment CabinAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CabinAssignment"
    ADD CONSTRAINT "CabinAssignment_pkey" PRIMARY KEY (cabin_assignment_id);


--
-- Name: Cabin Cabin_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cabin"
    ADD CONSTRAINT "Cabin_pkey" PRIMARY KEY (cabin_id);


--
-- Name: CatalogTranslation CatalogTranslation_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CatalogTranslation"
    ADD CONSTRAINT "CatalogTranslation_pkey" PRIMARY KEY (entity_kind, entity_code, locale);


--
-- Name: ChargeDispute ChargeDispute_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ChargeDispute"
    ADD CONSTRAINT "ChargeDispute_pkey" PRIMARY KEY (charge_dispute_id);


--
-- Name: Charge Charge_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Charge"
    ADD CONSTRAINT "Charge_pkey" PRIMARY KEY (charge_id);


--
-- Name: Charge Charge_transaction_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Charge"
    ADD CONSTRAINT "Charge_transaction_id_key" UNIQUE (transaction_id);


--
-- Name: CheckinStep CheckinStep_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CheckinStep"
    ADD CONSTRAINT "CheckinStep_pkey" PRIMARY KEY (checkin_step_id);


--
-- Name: CommercialPolicyCatalog CommercialPolicyCatalog_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CommercialPolicyCatalog"
    ADD CONSTRAINT "CommercialPolicyCatalog_pkey" PRIMARY KEY (policy_id);


--
-- Name: CommercialPolicyCatalog CommercialPolicyCatalog_policy_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CommercialPolicyCatalog"
    ADD CONSTRAINT "CommercialPolicyCatalog_policy_code_key" UNIQUE (policy_code);


--
-- Name: CruiseAuditEvent CruiseAuditEvent_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseAuditEvent"
    ADD CONSTRAINT "CruiseAuditEvent_pkey" PRIMARY KEY (event_id);


--
-- Name: CruiseCheckin CruiseCheckin_booking_passenger_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckin"
    ADD CONSTRAINT "CruiseCheckin_booking_passenger_id_key" UNIQUE (booking_passenger_id);


--
-- Name: CruiseCheckin CruiseCheckin_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckin"
    ADD CONSTRAINT "CruiseCheckin_pkey" PRIMARY KEY (cruise_checkin_id);


--
-- Name: CruiseCheckout CruiseCheckout_booking_passenger_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckout"
    ADD CONSTRAINT "CruiseCheckout_booking_passenger_id_key" UNIQUE (booking_passenger_id);


--
-- Name: CruiseCheckout CruiseCheckout_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckout"
    ADD CONSTRAINT "CruiseCheckout_pkey" PRIMARY KEY (cruise_checkout_id);


--
-- Name: CruiseDestinationVisit CruiseDestinationVisit_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseDestinationVisit"
    ADD CONSTRAINT "CruiseDestinationVisit_pkey" PRIMARY KEY (visit_id);


--
-- Name: CruiseImpactTask CruiseImpactTask_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseImpactTask"
    ADD CONSTRAINT "CruiseImpactTask_pkey" PRIMARY KEY (task_id);


--
-- Name: CruiseOperatingBudgetReview CruiseOperatingBudgetReview_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseOperatingBudgetReview"
    ADD CONSTRAINT "CruiseOperatingBudgetReview_pkey" PRIMARY KEY (cruise_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_pkey" PRIMARY KEY (addon_offer_id);


--
-- Name: CruisePackageLogicalCategory CruisePackageLogicalCategory_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageLogicalCategory"
    ADD CONSTRAINT "CruisePackageLogicalCategory_pkey" PRIMARY KEY (logical_category_id);


--
-- Name: CruisePackageVersionCategory CruisePackageVersionCategory_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageVersionCategory"
    ADD CONSTRAINT "CruisePackageVersionCategory_pkey" PRIMARY KEY (logical_category_id, template_version_id);


--
-- Name: CruisePlanEvent CruisePlanEvent_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanEvent"
    ADD CONSTRAINT "CruisePlanEvent_pkey" PRIMARY KEY (event_id);


--
-- Name: CruisePlanPackageSelectionItem CruisePlanPackageSelectionItem_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanPackageSelectionItem"
    ADD CONSTRAINT "CruisePlanPackageSelectionItem_pkey" PRIMARY KEY (cruise_id, offer_id);


--
-- Name: CruisePlanPackageSelection CruisePlanPackageSelection_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanPackageSelection"
    ADD CONSTRAINT "CruisePlanPackageSelection_pkey" PRIMARY KEY (cruise_id);


--
-- Name: CruisePlanReview CruisePlanReview_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanReview"
    ADD CONSTRAINT "CruisePlanReview_pkey" PRIMARY KEY (cruise_id);


--
-- Name: CruisePreparationEvent CruisePreparationEvent_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePreparationEvent"
    ADD CONSTRAINT "CruisePreparationEvent_pkey" PRIMARY KEY (event_id);


--
-- Name: CruisePreparationSection CruisePreparationSection_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePreparationSection"
    ADD CONSTRAINT "CruisePreparationSection_pkey" PRIMARY KEY (preparation_id);


--
-- Name: CruisePricingEvent CruisePricingEvent_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingEvent"
    ADD CONSTRAINT "CruisePricingEvent_pkey" PRIMARY KEY (event_id);


--
-- Name: CruisePricingMaker CruisePricingMaker_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingMaker"
    ADD CONSTRAINT "CruisePricingMaker_pkey" PRIMARY KEY (pricing_policy_id, user_id);


--
-- Name: CruisePricingPolicy CruisePricingPolicy_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingPolicy"
    ADD CONSTRAINT "CruisePricingPolicy_pkey" PRIMARY KEY (pricing_policy_id);


--
-- Name: CruiseRegulation CruiseRegulation_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseRegulation"
    ADD CONSTRAINT "CruiseRegulation_pkey" PRIMARY KEY (cruise_id, regulation_id);


--
-- Name: CruiseSaleTermsRequest CruiseSaleTermsRequest_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseSaleTermsRequest"
    ADD CONSTRAINT "CruiseSaleTermsRequest_pkey" PRIMARY KEY (cruise_id);


--
-- Name: CruiseServiceLocationRequest CruiseServiceLocationRequest_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_pkey" PRIMARY KEY (cruise_id, service_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_pkey" PRIMARY KEY (duty_id);


--
-- Name: CruiseStaff CruiseStaff_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaff"
    ADD CONSTRAINT "CruiseStaff_pkey" PRIMARY KEY (cruise_staff_id);


--
-- Name: CruiseStop CruiseStop_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_pkey" PRIMARY KEY (cruise_stop_id);


--
-- Name: CruiseTourPackage CruiseTourPackage_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseTourPackage"
    ADD CONSTRAINT "CruiseTourPackage_pkey" PRIMARY KEY (cruise_tour_package_id);


--
-- Name: CruiseWorkHandoff CruiseWorkHandoff_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseWorkHandoff"
    ADD CONSTRAINT "CruiseWorkHandoff_pkey" PRIMARY KEY (cruise_id, work_group);


--
-- Name: Cruise Cruise_cruise_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_cruise_code_key" UNIQUE (cruise_code);


--
-- Name: Cruise Cruise_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_pkey" PRIMARY KEY (cruise_id);


--
-- Name: CurrencyExchangeRate CurrencyExchangeRate_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CurrencyExchangeRate"
    ADD CONSTRAINT "CurrencyExchangeRate_pkey" PRIMARY KEY (exchange_rate_id);


--
-- Name: DeckServiceAssignment DeckServiceAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DeckServiceAssignment"
    ADD CONSTRAINT "DeckServiceAssignment_pkey" PRIMARY KEY (assignment_id);


--
-- Name: Deck Deck_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Deck"
    ADD CONSTRAINT "Deck_pkey" PRIMARY KEY (deck_id);


--
-- Name: DepartureFarePackageBenefit DepartureFarePackageBenefit_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackageBenefit"
    ADD CONSTRAINT "DepartureFarePackageBenefit_pkey" PRIMARY KEY (binding_id);


--
-- Name: DepartureFarePackagePrice DepartureFarePackagePrice_offer_id_revision_number_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackagePrice"
    ADD CONSTRAINT "DepartureFarePackagePrice_offer_id_revision_number_key" UNIQUE (offer_id, revision_number);


--
-- Name: DepartureFarePackagePrice DepartureFarePackagePrice_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackagePrice"
    ADD CONSTRAINT "DepartureFarePackagePrice_pkey" PRIMARY KEY (price_revision_id);


--
-- Name: DepartureFarePackagePrice DepartureFarePackagePrice_price_revision_id_offer_id_templa_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackagePrice"
    ADD CONSTRAINT "DepartureFarePackagePrice_price_revision_id_offer_id_templa_key" UNIQUE (price_revision_id, offer_id, template_version_id);


--
-- Name: DepartureFarePackage DepartureFarePackage_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackage"
    ADD CONSTRAINT "DepartureFarePackage_pkey" PRIMARY KEY (offer_id);


--
-- Name: DepartureSaleTerms DepartureSaleTerms_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureSaleTerms"
    ADD CONSTRAINT "DepartureSaleTerms_pkey" PRIMARY KEY (cruise_id);


--
-- Name: DestinationVisit DestinationVisit_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DestinationVisit"
    ADD CONSTRAINT "DestinationVisit_pkey" PRIMARY KEY (visit_id);


--
-- Name: DestinationVisit DestinationVisit_stop_id_client_key_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DestinationVisit"
    ADD CONSTRAINT "DestinationVisit_stop_id_client_key_key" UNIQUE (stop_id, client_key);


--
-- Name: Destination Destination_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Destination"
    ADD CONSTRAINT "Destination_pkey" PRIMARY KEY (destination_id);


--
-- Name: EmployeeActivationOutbox EmployeeActivationOutbox_employee_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeActivationOutbox"
    ADD CONSTRAINT "EmployeeActivationOutbox_employee_id_key" UNIQUE (employee_id);


--
-- Name: EmployeeActivationOutbox EmployeeActivationOutbox_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeActivationOutbox"
    ADD CONSTRAINT "EmployeeActivationOutbox_pkey" PRIMARY KEY (activation_id);


--
-- Name: EmployeeImportBatch EmployeeImportBatch_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeImportBatch"
    ADD CONSTRAINT "EmployeeImportBatch_pkey" PRIMARY KEY (batch_id);


--
-- Name: EmployeeImportRow EmployeeImportRow_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeImportRow"
    ADD CONSTRAINT "EmployeeImportRow_pkey" PRIMARY KEY (batch_id, row_number);


--
-- Name: Employee Employee_employee_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Employee"
    ADD CONSTRAINT "Employee_employee_code_key" UNIQUE (employee_code);


--
-- Name: Employee Employee_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Employee"
    ADD CONSTRAINT "Employee_pkey" PRIMARY KEY (employee_id);


--
-- Name: Employee Employee_user_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Employee"
    ADD CONSTRAINT "Employee_user_id_key" UNIQUE (user_id);


--
-- Name: FarePackageBenefit FarePackageBenefit_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageBenefit"
    ADD CONSTRAINT "FarePackageBenefit_pkey" PRIMARY KEY (benefit_id);


--
-- Name: FarePackageTemplateVersion FarePackageTemplateVersion_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageTemplateVersion"
    ADD CONSTRAINT "FarePackageTemplateVersion_pkey" PRIMARY KEY (template_version_id);


--
-- Name: FarePackageTemplateVersion FarePackageTemplateVersion_template_id_version_number_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageTemplateVersion"
    ADD CONSTRAINT "FarePackageTemplateVersion_template_id_version_number_key" UNIQUE (template_id, version_number);


--
-- Name: FarePackageTemplate FarePackageTemplate_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageTemplate"
    ADD CONSTRAINT "FarePackageTemplate_pkey" PRIMARY KEY (template_id);


--
-- Name: FarePackageTemplate FarePackageTemplate_template_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageTemplate"
    ADD CONSTRAINT "FarePackageTemplate_template_code_key" UNIQUE (template_code);


--
-- Name: Feedback Feedback_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Feedback"
    ADD CONSTRAINT "Feedback_pkey" PRIMARY KEY (feedback_id);


--
-- Name: FinalSettlement FinalSettlement_final_invoice_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FinalSettlement"
    ADD CONSTRAINT "FinalSettlement_final_invoice_id_key" UNIQUE (final_invoice_id);


--
-- Name: FinalSettlement FinalSettlement_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FinalSettlement"
    ADD CONSTRAINT "FinalSettlement_pkey" PRIMARY KEY (final_settlement_id);


--
-- Name: GangwayEvent GangwayEvent_idempotency_key_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GangwayEvent"
    ADD CONSTRAINT "GangwayEvent_idempotency_key_key" UNIQUE (idempotency_key);


--
-- Name: GangwayEvent GangwayEvent_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GangwayEvent"
    ADD CONSTRAINT "GangwayEvent_pkey" PRIMARY KEY (gangway_event_id);


--
-- Name: GuidanceSessionParticipant GuidanceSessionParticipant_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSessionParticipant"
    ADD CONSTRAINT "GuidanceSessionParticipant_pkey" PRIMARY KEY (guidance_session_participant_id);


--
-- Name: GuidanceSession GuidanceSession_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSession"
    ADD CONSTRAINT "GuidanceSession_pkey" PRIMARY KEY (guidance_session_id);


--
-- Name: IdempotencyRecord IdempotencyRecord_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."IdempotencyRecord"
    ADD CONSTRAINT "IdempotencyRecord_pkey" PRIMARY KEY (idempotency_id);


--
-- Name: ImpactNotificationOutbox ImpactNotificationOutbox_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT "ImpactNotificationOutbox_pkey" PRIMARY KEY (outbox_id);


--
-- Name: Installment Installment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Installment"
    ADD CONSTRAINT "Installment_pkey" PRIMARY KEY (installment_id);


--
-- Name: InvoiceLine InvoiceLine_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."InvoiceLine"
    ADD CONSTRAINT "InvoiceLine_pkey" PRIMARY KEY (invoice_line_id);


--
-- Name: Invoice Invoice_invoice_reference_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Invoice"
    ADD CONSTRAINT "Invoice_invoice_reference_key" UNIQUE (invoice_reference);


--
-- Name: Invoice Invoice_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Invoice"
    ADD CONSTRAINT "Invoice_pkey" PRIMARY KEY (invoice_id);


--
-- Name: ItineraryChangeHistory ItineraryChangeHistory_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ItineraryChangeHistory"
    ADD CONSTRAINT "ItineraryChangeHistory_pkey" PRIMARY KEY (change_history_id);


--
-- Name: ItineraryDay ItineraryDay_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ItineraryDay"
    ADD CONSTRAINT "ItineraryDay_pkey" PRIMARY KEY (itinerary_day_id);


--
-- Name: Itinerary Itinerary_cruise_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Itinerary"
    ADD CONSTRAINT "Itinerary_cruise_id_key" UNIQUE (cruise_id);


--
-- Name: Itinerary Itinerary_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Itinerary"
    ADD CONSTRAINT "Itinerary_pkey" PRIMARY KEY (itinerary_id);


--
-- Name: LocationDevice LocationDevice_device_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationDevice"
    ADD CONSTRAINT "LocationDevice_device_code_key" UNIQUE (device_code);


--
-- Name: LocationDevice LocationDevice_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationDevice"
    ADD CONSTRAINT "LocationDevice_pkey" PRIMARY KEY (location_device_id);


--
-- Name: LocationRecord LocationRecord_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationRecord"
    ADD CONSTRAINT "LocationRecord_pkey" PRIMARY KEY (location_record_id);


--
-- Name: ModelImportIssue ModelImportIssue_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ModelImportIssue"
    ADD CONSTRAINT "ModelImportIssue_pkey" PRIMARY KEY (model_import_issue_id);


--
-- Name: ModelImportJob ModelImportJob_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ModelImportJob"
    ADD CONSTRAINT "ModelImportJob_pkey" PRIMARY KEY (model_import_job_id);


--
-- Name: Notification Notification_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Notification"
    ADD CONSTRAINT "Notification_pkey" PRIMARY KEY (notification_id);


--
-- Name: OfflineSyncLog OfflineSyncLog_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OfflineSyncLog"
    ADD CONSTRAINT "OfflineSyncLog_pkey" PRIMARY KEY (sync_log_id);


--
-- Name: OnboardAccountMember OnboardAccountMember_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAccountMember"
    ADD CONSTRAINT "OnboardAccountMember_pkey" PRIMARY KEY (account_member_id);


--
-- Name: OnboardAccount OnboardAccount_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAccount"
    ADD CONSTRAINT "OnboardAccount_pkey" PRIMARY KEY (onboard_account_id);


--
-- Name: OnboardActivity OnboardActivity_activity_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_activity_code_key" UNIQUE (activity_code);


--
-- Name: OnboardActivity OnboardActivity_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_pkey" PRIMARY KEY (onboard_activity_id);


--
-- Name: OnboardAllowanceChange OnboardAllowanceChange_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAllowanceChange"
    ADD CONSTRAINT "OnboardAllowanceChange_pkey" PRIMARY KEY (change_id);


--
-- Name: OnboardTransaction OnboardTransaction_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardTransaction"
    ADD CONSTRAINT "OnboardTransaction_pkey" PRIMARY KEY (transaction_id);


--
-- Name: OperationalIssue OperationalIssue_issue_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_issue_code_key" UNIQUE (issue_code);


--
-- Name: OperationalIssue OperationalIssue_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_pkey" PRIMARY KEY (issue_id);


--
-- Name: OperationalRegulation OperationalRegulation_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalRegulation"
    ADD CONSTRAINT "OperationalRegulation_pkey" PRIMARY KEY (regulation_id);


--
-- Name: OperationalRegulation OperationalRegulation_regulation_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalRegulation"
    ADD CONSTRAINT "OperationalRegulation_regulation_code_key" UNIQUE (regulation_code);


--
-- Name: OperationalSeedEmployee OperationalSeedEmployee_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedEmployee"
    ADD CONSTRAINT "OperationalSeedEmployee_pkey" PRIMARY KEY (employee_code);


--
-- Name: OperationalSeedTour OperationalSeedTour_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedTour"
    ADD CONSTRAINT "OperationalSeedTour_pkey" PRIMARY KEY (tour_code);


--
-- Name: PackageEntitlement PackageEntitlement_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PackageEntitlement"
    ADD CONSTRAINT "PackageEntitlement_pkey" PRIMARY KEY (package_entitlement_id);


--
-- Name: Participation Participation_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Participation"
    ADD CONSTRAINT "Participation_pkey" PRIMARY KEY (participation_id);


--
-- Name: Participation Participation_registration_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Participation"
    ADD CONSTRAINT "Participation_registration_id_key" UNIQUE (registration_id);


--
-- Name: PassengerBleIdentity PassengerBleIdentity_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerBleIdentity"
    ADD CONSTRAINT "PassengerBleIdentity_pkey" PRIMARY KEY (passenger_ble_identity_id);


--
-- Name: PassengerCardClaim PassengerCardClaim_code_hash_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerCardClaim"
    ADD CONSTRAINT "PassengerCardClaim_code_hash_key" UNIQUE (code_hash);


--
-- Name: PassengerCardClaim PassengerCardClaim_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerCardClaim"
    ADD CONSTRAINT "PassengerCardClaim_pkey" PRIMARY KEY (booking_passenger_id);


--
-- Name: PassengerIdentifier PassengerIdentifier_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerIdentifier"
    ADD CONSTRAINT "PassengerIdentifier_pkey" PRIMARY KEY (passenger_identifier_id);


--
-- Name: PassengerIdentifier PassengerIdentifier_secure_token_reference_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerIdentifier"
    ADD CONSTRAINT "PassengerIdentifier_secure_token_reference_key" UNIQUE (secure_token_reference);


--
-- Name: PassengerNfcCard PassengerNfcCard_cruise_id_card_identifier_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerNfcCard"
    ADD CONSTRAINT "PassengerNfcCard_cruise_id_card_identifier_key" UNIQUE (cruise_id, card_identifier);


--
-- Name: PassengerNfcCard PassengerNfcCard_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerNfcCard"
    ADD CONSTRAINT "PassengerNfcCard_pkey" PRIMARY KEY (booking_passenger_id);


--
-- Name: Passenger Passenger_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Passenger"
    ADD CONSTRAINT "Passenger_pkey" PRIMARY KEY (passenger_id);


--
-- Name: Passenger Passenger_user_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Passenger"
    ADD CONSTRAINT "Passenger_user_id_key" UNIQUE (user_id);


--
-- Name: PaymentAttempt PaymentAttempt_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PaymentAttempt"
    ADD CONSTRAINT "PaymentAttempt_pkey" PRIMARY KEY (attempt_id);


--
-- Name: PaymentWebhookEvent PaymentWebhookEvent_external_event_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PaymentWebhookEvent"
    ADD CONSTRAINT "PaymentWebhookEvent_external_event_id_key" UNIQUE (external_event_id);


--
-- Name: PaymentWebhookEvent PaymentWebhookEvent_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PaymentWebhookEvent"
    ADD CONSTRAINT "PaymentWebhookEvent_pkey" PRIMARY KEY (webhook_event_id);


--
-- Name: Payment Payment_idempotency_key_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_idempotency_key_key" UNIQUE (idempotency_key);


--
-- Name: Payment Payment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_pkey" PRIMARY KEY (payment_id);


--
-- Name: PortCallWindowException PortCallWindowException_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortCallWindowException"
    ADD CONSTRAINT "PortCallWindowException_pkey" PRIMARY KEY (exception_id);


--
-- Name: PortCallWindow PortCallWindow_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortCallWindow"
    ADD CONSTRAINT "PortCallWindow_pkey" PRIMARY KEY (window_id);


--
-- Name: PortDestinationAccess PortDestinationAccess_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortDestinationAccess"
    ADD CONSTRAINT "PortDestinationAccess_pkey" PRIMARY KEY (port_id, destination_id);


--
-- Name: Port Port_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Port"
    ADD CONSTRAINT "Port_pkey" PRIMARY KEY (port_id);


--
-- Name: Port Port_port_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Port"
    ADD CONSTRAINT "Port_port_code_key" UNIQUE (port_code);


--
-- Name: PosAreaActivityPermission PosAreaActivityPermission_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosAreaActivityPermission"
    ADD CONSTRAINT "PosAreaActivityPermission_pkey" PRIMARY KEY (terminal_id, area_object_id, activity_id);


--
-- Name: PosAreaServicePermission PosAreaServicePermission_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosAreaServicePermission"
    ADD CONSTRAINT "PosAreaServicePermission_pkey" PRIMARY KEY (terminal_id, area_object_id, service_id);


--
-- Name: PosSale PosSale_charge_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_charge_id_key" UNIQUE (charge_id);


--
-- Name: PosSale PosSale_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_pkey" PRIMARY KEY (sale_id);


--
-- Name: PosSale PosSale_reversal_transaction_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_reversal_transaction_id_key" UNIQUE (reversal_transaction_id);


--
-- Name: PosSale PosSale_service_request_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_service_request_id_key" UNIQUE (service_request_id);


--
-- Name: PosSale PosSale_terminal_id_idempotency_key_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_terminal_id_idempotency_key_key" UNIQUE (terminal_id, idempotency_key);


--
-- Name: PosSession PosSession_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSession"
    ADD CONSTRAINT "PosSession_pkey" PRIMARY KEY (token_hash);


--
-- Name: PosTerminalArea PosTerminalArea_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminalArea"
    ADD CONSTRAINT "PosTerminalArea_pkey" PRIMARY KEY (terminal_id, area_object_id);


--
-- Name: PosTerminal PosTerminal_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminal"
    ADD CONSTRAINT "PosTerminal_pkey" PRIMARY KEY (terminal_id);


--
-- Name: PosTerminal PosTerminal_terminal_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminal"
    ADD CONSTRAINT "PosTerminal_terminal_code_key" UNIQUE (terminal_code);


--
-- Name: Product Product_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Product"
    ADD CONSTRAINT "Product_pkey" PRIMARY KEY (product_id);


--
-- Name: Product Product_product_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Product"
    ADD CONSTRAINT "Product_product_code_key" UNIQUE (product_code);


--
-- Name: RefundLine RefundLine_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RefundLine"
    ADD CONSTRAINT "RefundLine_pkey" PRIMARY KEY (refund_line_id);


--
-- Name: Refund Refund_adjustment_invoice_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_adjustment_invoice_id_key" UNIQUE (adjustment_invoice_id);


--
-- Name: Refund Refund_idempotency_key_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_idempotency_key_key" UNIQUE (idempotency_key);


--
-- Name: Refund Refund_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_pkey" PRIMARY KEY (refund_id);


--
-- Name: RegisteredPaymentMethod RegisteredPaymentMethod_payment_token_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RegisteredPaymentMethod"
    ADD CONSTRAINT "RegisteredPaymentMethod_payment_token_key" UNIQUE (payment_token);


--
-- Name: RegisteredPaymentMethod RegisteredPaymentMethod_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RegisteredPaymentMethod"
    ADD CONSTRAINT "RegisteredPaymentMethod_pkey" PRIMARY KEY (payment_method_id);


--
-- Name: Registration Registration_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Registration"
    ADD CONSTRAINT "Registration_pkey" PRIMARY KEY (registration_id);


--
-- Name: RolePermissionMapping RolePermissionMapping_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RolePermissionMapping"
    ADD CONSTRAINT "RolePermissionMapping_pkey" PRIMARY KEY (role, permission);


--
-- Name: RolePermission RolePermission_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RolePermission"
    ADD CONSTRAINT "RolePermission_pkey" PRIMARY KEY (role);


--
-- Name: SepayReconciliationAudit SepayReconciliationAudit_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SepayReconciliationAudit"
    ADD CONSTRAINT "SepayReconciliationAudit_pkey" PRIMARY KEY (id);


--
-- Name: SepayTransaction SepayTransaction_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SepayTransaction"
    ADD CONSTRAINT "SepayTransaction_pkey" PRIMARY KEY (id);


--
-- Name: SepayTransaction SepayTransaction_sepay_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SepayTransaction"
    ADD CONSTRAINT "SepayTransaction_sepay_id_key" UNIQUE (sepay_id);


--
-- Name: ServiceAdditionalCharge ServiceAdditionalCharge_charge_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceAdditionalCharge"
    ADD CONSTRAINT "ServiceAdditionalCharge_charge_code_key" UNIQUE (charge_code);


--
-- Name: ServiceAdditionalCharge ServiceAdditionalCharge_idempotency_key_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceAdditionalCharge"
    ADD CONSTRAINT "ServiceAdditionalCharge_idempotency_key_key" UNIQUE (idempotency_key);


--
-- Name: ServiceAdditionalCharge ServiceAdditionalCharge_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceAdditionalCharge"
    ADD CONSTRAINT "ServiceAdditionalCharge_pkey" PRIMARY KEY (service_additional_charge_id);


--
-- Name: ServiceCategory ServiceCategory_category_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceCategory"
    ADD CONSTRAINT "ServiceCategory_category_code_key" UNIQUE (category_code);


--
-- Name: ServiceCategory ServiceCategory_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceCategory"
    ADD CONSTRAINT "ServiceCategory_pkey" PRIMARY KEY (service_category_id);


--
-- Name: ServiceOperationPolicy ServiceOperationPolicy_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceOperationPolicy"
    ADD CONSTRAINT "ServiceOperationPolicy_pkey" PRIMARY KEY (service_id);


--
-- Name: ServiceRequest ServiceRequest_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_pkey" PRIMARY KEY (service_request_id);


--
-- Name: ServiceSchedule ServiceSchedule_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_pkey" PRIMARY KEY (service_schedule_id);


--
-- Name: ServiceSchedule ServiceSchedule_schedule_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_schedule_code_key" UNIQUE (schedule_code);


--
-- Name: ServiceUsage ServiceUsage_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceUsage"
    ADD CONSTRAINT "ServiceUsage_pkey" PRIMARY KEY (service_usage_id);


--
-- Name: Service Service_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Service"
    ADD CONSTRAINT "Service_pkey" PRIMARY KEY (service_id);


--
-- Name: Service Service_service_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Service"
    ADD CONSTRAINT "Service_service_code_key" UNIQUE (service_code);


--
-- Name: SettlementItem SettlementItem_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SettlementItem"
    ADD CONSTRAINT "SettlementItem_pkey" PRIMARY KEY (settlement_item_id);


--
-- Name: ShipCruisePackageCabinMappingItem ShipCruisePackageCabinMappingItem_mapping_id_cabin_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMappingItem"
    ADD CONSTRAINT "ShipCruisePackageCabinMappingItem_mapping_id_cabin_id_key" UNIQUE (mapping_id, cabin_id);


--
-- Name: ShipCruisePackageCabinMappingItem ShipCruisePackageCabinMappingItem_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMappingItem"
    ADD CONSTRAINT "ShipCruisePackageCabinMappingItem_pkey" PRIMARY KEY (mapping_id, logical_category_id, cabin_id_snapshot);


--
-- Name: ShipCruisePackageCabinMapping ShipCruisePackageCabinMapping_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMapping"
    ADD CONSTRAINT "ShipCruisePackageCabinMapping_pkey" PRIMARY KEY (mapping_id);


--
-- Name: ShipCruisePackageCabinMapping ShipCruisePackageCabinMapping_ship_id_mapping_revision_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMapping"
    ADD CONSTRAINT "ShipCruisePackageCabinMapping_ship_id_mapping_revision_key" UNIQUE (ship_id, mapping_revision);


--
-- Name: ShipCruiseUsage ShipCruiseUsage_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruiseUsage"
    ADD CONSTRAINT "ShipCruiseUsage_pkey" PRIMARY KEY (ship_id);


--
-- Name: ShipModelAssetBlob ShipModelAssetBlob_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelAssetBlob"
    ADD CONSTRAINT "ShipModelAssetBlob_pkey" PRIMARY KEY (asset_id);


--
-- Name: ShipModelObject ShipModelObject_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelObject"
    ADD CONSTRAINT "ShipModelObject_pkey" PRIMARY KEY (ship_model_object_id);


--
-- Name: ShipModel ShipModel_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModel"
    ADD CONSTRAINT "ShipModel_pkey" PRIMARY KEY (ship_model_id);


--
-- Name: ShipRegulation ShipRegulation_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipRegulation"
    ADD CONSTRAINT "ShipRegulation_pkey" PRIMARY KEY (ship_id, regulation_id);


--
-- Name: ShipType ShipType_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipType"
    ADD CONSTRAINT "ShipType_pkey" PRIMARY KEY (ship_type_id);


--
-- Name: ShipType ShipType_type_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipType"
    ADD CONSTRAINT "ShipType_type_code_key" UNIQUE (type_code);


--
-- Name: Ship Ship_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Ship"
    ADD CONSTRAINT "Ship_pkey" PRIMARY KEY (ship_id);


--
-- Name: Ship Ship_ship_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Ship"
    ADD CONSTRAINT "Ship_ship_code_key" UNIQUE (ship_code);


--
-- Name: ShoreExcursion ShoreExcursion_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShoreExcursion"
    ADD CONSTRAINT "ShoreExcursion_pkey" PRIMARY KEY (shore_excursion_id);


--
-- Name: SpendingLimit SpendingLimit_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SpendingLimit"
    ADD CONSTRAINT "SpendingLimit_pkey" PRIMARY KEY (spending_limit_id);


--
-- Name: StaffActivityAssignment StaffActivityAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityAssignment"
    ADD CONSTRAINT "StaffActivityAssignment_pkey" PRIMARY KEY (assignment_id, activity_id);


--
-- Name: StaffActivityQualification StaffActivityQualification_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityQualification"
    ADD CONSTRAINT "StaffActivityQualification_pkey" PRIMARY KEY (qualification_id);


--
-- Name: StaffAssignmentEmailOutbox StaffAssignmentEmailOutbox_assignment_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailOutbox"
    ADD CONSTRAINT "StaffAssignmentEmailOutbox_assignment_id_key" UNIQUE (assignment_id);


--
-- Name: StaffAssignmentEmailOutbox StaffAssignmentEmailOutbox_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailOutbox"
    ADD CONSTRAINT "StaffAssignmentEmailOutbox_pkey" PRIMARY KEY (outbox_id);


--
-- Name: StaffAssignmentEmailTemplate StaffAssignmentEmailTemplate_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailTemplate"
    ADD CONSTRAINT "StaffAssignmentEmailTemplate_pkey" PRIMARY KEY (version);


--
-- Name: StaffServiceAssignment StaffServiceAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffServiceAssignment"
    ADD CONSTRAINT "StaffServiceAssignment_pkey" PRIMARY KEY (assignment_id, service_id);


--
-- Name: StaffingActiveArea StaffingActiveArea_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingActiveArea"
    ADD CONSTRAINT "StaffingActiveArea_pkey" PRIMARY KEY (request_id, area_id);


--
-- Name: StaffingDecision StaffingDecision_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingDecision"
    ADD CONSTRAINT "StaffingDecision_pkey" PRIMARY KEY (decision_id);


--
-- Name: StaffingNeedAssignment StaffingNeedAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeedAssignment"
    ADD CONSTRAINT "StaffingNeedAssignment_pkey" PRIMARY KEY (request_id, cruise_staff_id);


--
-- Name: StaffingNeed StaffingNeed_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeed"
    ADD CONSTRAINT "StaffingNeed_pkey" PRIMARY KEY (need_id);


--
-- Name: StaffingNeed StaffingNeed_request_id_area_id_position_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeed"
    ADD CONSTRAINT "StaffingNeed_request_id_area_id_position_code_key" UNIQUE (request_id, area_id, position_code);


--
-- Name: StaffingNeed StaffingNeed_request_id_need_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeed"
    ADD CONSTRAINT "StaffingNeed_request_id_need_id_key" UNIQUE (request_id, need_id);


--
-- Name: StaffingRequest StaffingRequest_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_pkey" PRIMARY KEY (request_id);


--
-- Name: StaffingRequirement StaffingRequirement_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequirement"
    ADD CONSTRAINT "StaffingRequirement_pkey" PRIMARY KEY (requirement_id);


--
-- Name: StaffingRequirement StaffingRequirement_request_id_service_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequirement"
    ADD CONSTRAINT "StaffingRequirement_request_id_service_id_key" UNIQUE (request_id, service_id);


--
-- Name: StaffingServiceAssignment StaffingServiceAssignment_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServiceAssignment"
    ADD CONSTRAINT "StaffingServiceAssignment_pkey" PRIMARY KEY (request_id, service_id, cruise_staff_id);


--
-- Name: StaffingServiceAssignment StaffingServiceAssignment_request_id_cruise_staff_id_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServiceAssignment"
    ADD CONSTRAINT "StaffingServiceAssignment_request_id_cruise_staff_id_key" UNIQUE (request_id, cruise_staff_id);


--
-- Name: StaffingServicePlacement StaffingServicePlacement_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServicePlacement"
    ADD CONSTRAINT "StaffingServicePlacement_pkey" PRIMARY KEY (request_id, service_id);


--
-- Name: Supplier Supplier_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Supplier"
    ADD CONSTRAINT "Supplier_pkey" PRIMARY KEY (supplier_id);


--
-- Name: TourGroupPassenger TourGroupPassenger_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourGroupPassenger"
    ADD CONSTRAINT "TourGroupPassenger_pkey" PRIMARY KEY (tour_group_passenger_id);


--
-- Name: TourGroup TourGroup_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourGroup"
    ADD CONSTRAINT "TourGroup_pkey" PRIMARY KEY (tour_group_id);


--
-- Name: TourPackageActivity TourPackageActivity_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageActivity"
    ADD CONSTRAINT "TourPackageActivity_pkey" PRIMARY KEY (tour_package_id, onboard_activity_id);


--
-- Name: TourPackageExcursion TourPackageExcursion_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageExcursion"
    ADD CONSTRAINT "TourPackageExcursion_pkey" PRIMARY KEY (tour_package_id, shore_excursion_id);


--
-- Name: TourPackageService TourPackageService_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageService"
    ADD CONSTRAINT "TourPackageService_pkey" PRIMARY KEY (tour_package_id, service_id);


--
-- Name: TourPackage TourPackage_package_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackage"
    ADD CONSTRAINT "TourPackage_package_code_key" UNIQUE (package_code);


--
-- Name: TourPackage TourPackage_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackage"
    ADD CONSTRAINT "TourPackage_pkey" PRIMARY KEY (tour_package_id);


--
-- Name: TripPlanDay TripPlanDay_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanDay"
    ADD CONSTRAINT "TripPlanDay_pkey" PRIMARY KEY (day_id);


--
-- Name: TripPlanEntry TripPlanEntry_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_pkey" PRIMARY KEY (entry_id);


--
-- Name: TripPlanStop TripPlanStop_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanStop"
    ADD CONSTRAINT "TripPlanStop_pkey" PRIMARY KEY (stop_id);


--
-- Name: TripScheduleVersion TripScheduleVersion_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT "TripScheduleVersion_pkey" PRIMARY KEY (version_id);


--
-- Name: Trip Trip_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Trip"
    ADD CONSTRAINT "Trip_pkey" PRIMARY KEY (trip_id);


--
-- Name: Trip Trip_trip_code_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Trip"
    ADD CONSTRAINT "Trip_trip_code_key" UNIQUE (trip_code);


--
-- Name: UsdDisplayRate UsdDisplayRate_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."UsdDisplayRate"
    ADD CONSTRAINT "UsdDisplayRate_pkey" PRIMARY KEY (effective_on);


--
-- Name: UserRole UserRole_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."UserRole"
    ADD CONSTRAINT "UserRole_pkey" PRIMARY KEY (user_id, role);


--
-- Name: User User_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."User"
    ADD CONSTRAINT "User_pkey" PRIMARY KEY (user_id);


--
-- Name: User User_username_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."User"
    ADD CONSTRAINT "User_username_key" UNIQUE (username);


--
-- Name: audit_log audit_log_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_pkey PRIMARY KEY (audit_id);


--
-- Name: booking_cancellation_case booking_cancellation_case_booking_id_requested_by_idempoten_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_booking_id_requested_by_idempoten_key UNIQUE (booking_id, requested_by, idempotency_key);


--
-- Name: booking_cancellation_case booking_cancellation_case_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_pkey PRIMARY KEY (case_id);


--
-- Name: business_code_rule business_code_rule_entity_type_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.business_code_rule
    ADD CONSTRAINT business_code_rule_entity_type_key UNIQUE (entity_type);


--
-- Name: business_code_rule business_code_rule_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.business_code_rule
    ADD CONSTRAINT business_code_rule_pkey PRIMARY KEY (rule_id);


--
-- Name: code_sequence_tracker code_sequence_tracker_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.code_sequence_tracker
    ADD CONSTRAINT code_sequence_tracker_pkey PRIMARY KEY (sequence_key);


--
-- Name: CruisePackageLogicalCategory cruise_package_category_source_unique; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageLogicalCategory"
    ADD CONSTRAINT cruise_package_category_source_unique UNIQUE (source_ship_id, source_cabin_type);


--
-- Name: port_call_window_weekday port_call_window_weekday_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.port_call_window_weekday
    ADD CONSTRAINT port_call_window_weekday_pkey PRIMARY KEY (window_id, weekday);


--
-- Name: ship_classification_expiry_notice ship_classification_expiry_notice_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_classification_expiry_notice
    ADD CONSTRAINT ship_classification_expiry_notice_pkey PRIMARY KEY (ship_id, expiry_date);


--
-- Name: ship_maintenance_record ship_maintenance_record_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_maintenance_record
    ADD CONSTRAINT ship_maintenance_record_pkey PRIMARY KEY (record_id);


--
-- Name: ship_operational_profile_history ship_operational_profile_history_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_operational_profile_history
    ADD CONSTRAINT ship_operational_profile_history_pkey PRIMARY KEY (history_id);


--
-- Name: StaffingRequest staffing_v2_ship_confirmation_check; Type: CHECK CONSTRAINT; Schema: public
--

ALTER TABLE public."StaffingRequest"
    ADD CONSTRAINT staffing_v2_ship_confirmation_check CHECK ((((workflow_version)::text <> 'V2'::text) OR ((status)::text <> ALL ((ARRAY['SHIP_CONFIRMED'::character varying, 'PLANNER_CONFIRMED'::character varying, 'OPS_APPROVED'::character varying])::text[])) OR ((ship_confirmed_by IS NOT NULL) AND (hr_submitted_by IS NOT NULL) AND (ship_confirmed_by <> hr_submitted_by) AND (ship_confirmed_by <> requested_by)))) NOT VALID;


--
-- Name: trip_geography_catalog trip_geography_catalog_pkey; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.trip_geography_catalog
    ADD CONSTRAINT trip_geography_catalog_pkey PRIMARY KEY (kind, code);


--
-- Name: CruisePreparationSection uk_cruise_section; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePreparationSection"
    ADD CONSTRAINT uk_cruise_section UNIQUE (cruise_id, section_code);


--
-- Name: DeckServiceAssignment uk_deck_service_assignment; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DeckServiceAssignment"
    ADD CONSTRAINT uk_deck_service_assignment UNIQUE (deck_id, service_id);


--
-- Name: ImpactNotificationOutbox uk_impact_notification_outbox_event_booking_type; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT uk_impact_notification_outbox_event_booking_type UNIQUE (event_identity, booking_id, notification_type);


--
-- Name: ImpactNotificationOutbox uk_impact_outbox_notification; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT uk_impact_outbox_notification UNIQUE (notification_id);


--
-- Name: LocationDevice uk_location_device_ship_id; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationDevice"
    ADD CONSTRAINT uk_location_device_ship_id UNIQUE (location_device_id, ship_id);


--
-- Name: LocationDevice uk_location_device_ship_identifier; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationDevice"
    ADD CONSTRAINT uk_location_device_ship_identifier UNIQUE (ship_id, ble_identifier);


--
-- Name: PassengerBleIdentity uk_passenger_ble_active_passenger; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerBleIdentity"
    ADD CONSTRAINT uk_passenger_ble_active_passenger UNIQUE (cruise_id, active_booking_passenger_id);


--
-- Name: PassengerBleIdentity uk_passenger_ble_active_tag; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerBleIdentity"
    ADD CONSTRAINT uk_passenger_ble_active_tag UNIQUE (cruise_id, active_ble_identifier);


--
-- Name: ShipModelAssetBlob uk_ship_model_asset_blob_path; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelAssetBlob"
    ADD CONSTRAINT uk_ship_model_asset_blob_path UNIQUE (model_key, asset_version, asset_path);


--
-- Name: ShipModelObject uk_ship_model_object_node; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelObject"
    ADD CONSTRAINT uk_ship_model_object_node UNIQUE (ship_model_id, node_key);


--
-- Name: ShipModel uk_ship_model_version; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModel"
    ADD CONSTRAINT uk_ship_model_version UNIQUE (ship_id, version);


--
-- Name: CruiseImpactTask uq_cruise_impact_task_code; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseImpactTask"
    ADD CONSTRAINT uq_cruise_impact_task_code UNIQUE (task_code);


--
-- Name: CruisePricingPolicy uq_cruise_pricing_number; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingPolicy"
    ADD CONSTRAINT uq_cruise_pricing_number UNIQUE (cruise_id, policy_number);


--
-- Name: CruiseTourPackage uq_cruise_tour_package; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseTourPackage"
    ADD CONSTRAINT uq_cruise_tour_package UNIQUE (cruise_id, tour_package_id);


--
-- Name: IdempotencyRecord uq_idempotency_actor_op_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."IdempotencyRecord"
    ADD CONSTRAINT uq_idempotency_actor_op_key UNIQUE (actor_id, operation, idempotency_key);


--
-- Name: TripScheduleVersion uq_trip_schedule_version_trip_version; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT uq_trip_schedule_version_trip_version UNIQUE (trip_id, version_id);


--
-- Name: TripScheduleVersion uq_trip_version; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT uq_trip_version UNIQUE (trip_id, version_number);


--
-- Name: TripPlanDay uq_version_day_number; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanDay"
    ADD CONSTRAINT uq_version_day_number UNIQUE (version_id, day_number);


--
-- Name: TripPlanEntry uq_version_entry_client_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT uq_version_entry_client_key UNIQUE (version_id, client_key);


--
-- Name: TripPlanStop uq_version_stop_client_key; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanStop"
    ADD CONSTRAINT uq_version_stop_client_key UNIQUE (version_id, client_key);


--
-- Name: TripPlanStop uq_version_stop_order; Type: CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanStop"
    ADD CONSTRAINT uq_version_stop_order UNIQUE (version_id, stop_order);


--
-- Name: BookingPassenger_booking_id_passenger_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "BookingPassenger_booking_id_passenger_id_idx" ON public."BookingPassenger" USING btree (booking_id, passenger_id);


--
-- Name: BookingPassenger_booking_passenger_id_booking_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "BookingPassenger_booking_passenger_id_booking_id_idx" ON public."BookingPassenger" USING btree (booking_passenger_id, booking_id);


--
-- Name: Cabin_cabin_id_ship_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "Cabin_cabin_id_ship_id_idx" ON public."Cabin" USING btree (cabin_id, ship_id);


--
-- Name: Cabin_ship_id_cabin_number_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "Cabin_ship_id_cabin_number_idx" ON public."Cabin" USING btree (ship_id, cabin_number);


--
-- Name: CheckinStep_cruise_checkin_id_step_code_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "CheckinStep_cruise_checkin_id_step_code_idx" ON public."CheckinStep" USING btree (cruise_checkin_id, step_code);


--
-- Name: CruiseStop_itinerary_id_stop_order_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "CruiseStop_itinerary_id_stop_order_idx" ON public."CruiseStop" USING btree (itinerary_id, stop_order);


--
-- Name: Cruise_cruise_id_ship_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "Cruise_cruise_id_ship_id_idx" ON public."Cruise" USING btree (cruise_id, ship_id);


--
-- Name: Deck_deck_id_ship_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "Deck_deck_id_ship_id_idx" ON public."Deck" USING btree (deck_id, ship_id);


--
-- Name: Deck_ship_id_deck_number_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "Deck_ship_id_deck_number_idx" ON public."Deck" USING btree (ship_id, deck_number);


--
-- Name: GuidanceSessionParticipant_guidance_session_id_booking_pass_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "GuidanceSessionParticipant_guidance_session_id_booking_pass_idx" ON public."GuidanceSessionParticipant" USING btree (guidance_session_id, booking_passenger_id);


--
-- Name: Installment_booking_id_sequence_no_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "Installment_booking_id_sequence_no_idx" ON public."Installment" USING btree (booking_id, sequence_no);


--
-- Name: InvoiceLine_invoice_id_line_no_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "InvoiceLine_invoice_id_line_no_idx" ON public."InvoiceLine" USING btree (invoice_id, line_no);


--
-- Name: ItineraryDay_itinerary_day_id_itinerary_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "ItineraryDay_itinerary_day_id_itinerary_id_idx" ON public."ItineraryDay" USING btree (itinerary_day_id, itinerary_id);


--
-- Name: ItineraryDay_itinerary_id_date_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "ItineraryDay_itinerary_id_date_idx" ON public."ItineraryDay" USING btree (itinerary_id, date);


--
-- Name: ItineraryDay_itinerary_id_day_number_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "ItineraryDay_itinerary_id_day_number_idx" ON public."ItineraryDay" USING btree (itinerary_id, day_number);


--
-- Name: OnboardAccountMember_onboard_account_id_passenger_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "OnboardAccountMember_onboard_account_id_passenger_id_idx" ON public."OnboardAccountMember" USING btree (onboard_account_id, passenger_id);


--
-- Name: RefundLine_refund_id_invoice_line_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "RefundLine_refund_id_invoice_line_id_idx" ON public."RefundLine" USING btree (refund_id, invoice_line_id);


--
-- Name: TourGroupPassenger_tour_group_id_passenger_id_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "TourGroupPassenger_tour_group_id_passenger_id_idx" ON public."TourGroupPassenger" USING btree (tour_group_id, passenger_id);


--
-- Name: TourGroup_shore_excursion_id_group_code_idx; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX "TourGroup_shore_excursion_id_group_code_idx" ON public."TourGroup" USING btree (shore_excursion_id, group_code);


--
-- Name: activity_catalog_idx; Type: INDEX; Schema: public
--

CREATE INDEX activity_catalog_idx ON public."OnboardActivity" USING btree (catalog_entry);


--
-- Name: audit_log_actor_occurred_at_idx; Type: INDEX; Schema: public
--

CREATE INDEX audit_log_actor_occurred_at_idx ON public.audit_log USING btree (actor_user_id, occurred_at);


--
-- Name: audit_log_occurred_at_idx; Type: INDEX; Schema: public
--

CREATE INDEX audit_log_occurred_at_idx ON public.audit_log USING btree (occurred_at);


--
-- Name: booking_fare_benefit_definition; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_benefit_definition ON public."BookingFareBenefitSnapshot" USING btree (source_benefit_id);


--
-- Name: booking_fare_benefit_passenger; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_benefit_passenger ON public."BookingFareBenefitSnapshot" USING btree (booking_passenger_id);


--
-- Name: booking_fare_booking; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_booking ON public."BookingFareSnapshot" USING btree (booking_id);


--
-- Name: booking_fare_offer; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_offer ON public."BookingFareSnapshot" USING btree (offer_id);


--
-- Name: booking_fare_price; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_price ON public."BookingFareSnapshot" USING btree (price_revision_id);


--
-- Name: booking_fare_ship; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_ship ON public."BookingFareSnapshot" USING btree (ship_id);


--
-- Name: booking_fare_version; Type: INDEX; Schema: public
--

CREATE INDEX booking_fare_version ON public."BookingFareSnapshot" USING btree (template_version_id);


--
-- Name: booking_passenger_category_resource; Type: INDEX; Schema: public
--

CREATE INDEX booking_passenger_category_resource ON public."BookingPassenger" USING btree (cabin_selection_mode, fare_cabin_category, booking_id);


--
-- Name: booking_passenger_fare_offer; Type: INDEX; Schema: public
--

CREATE INDEX booking_passenger_fare_offer ON public."BookingPassenger" USING btree (fare_offer_id);


--
-- Name: booking_passenger_fare_price; Type: INDEX; Schema: public
--

CREATE INDEX booking_passenger_fare_price ON public."BookingPassenger" USING btree (fare_price_revision_id);


--
-- Name: cancellation_case_booking_history; Type: INDEX; Schema: public
--

CREATE INDEX cancellation_case_booking_history ON public.booking_cancellation_case USING btree (booking_id, requested_at DESC);


--
-- Name: cancellation_case_review_queue; Type: INDEX; Schema: public
--

CREATE INDEX cancellation_case_review_queue ON public.booking_cancellation_case USING btree (status, requested_at DESC);


--
-- Name: cancellation_one_active_case; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX cancellation_one_active_case ON public.booking_cancellation_case USING btree (booking_id) WHERE ((status)::text = ANY ((ARRAY['PENDING_OPS'::character varying, 'PENDING_FINANCE'::character varying])::text[]));


--
-- Name: catalog_translation_locale_idx; Type: INDEX; Schema: public
--

CREATE INDEX catalog_translation_locale_idx ON public."CatalogTranslation" USING btree (locale, entity_kind);


--
-- Name: cruise_package_addon_cruise; Type: INDEX; Schema: public
--

CREATE INDEX cruise_package_addon_cruise ON public."CruisePackageAddonOffer" USING btree (cruise_id);


--
-- Name: cruise_package_mapping_category; Type: INDEX; Schema: public
--

CREATE INDEX cruise_package_mapping_category ON public."ShipCruisePackageCabinMappingItem" USING btree (logical_category_id, mapping_id);


--
-- Name: cruise_plan_queue_idx; Type: INDEX; Schema: public
--

CREATE INDEX cruise_plan_queue_idx ON public."CruisePlanReview" USING btree (submitted_at) WHERE ((status)::text = 'SUBMITTED'::text);


--
-- Name: cruise_preparation_coordinator_idx; Type: INDEX; Schema: public
--

CREATE INDEX cruise_preparation_coordinator_idx ON public."Cruise" USING btree (preparation_coordinator_id);


--
-- Name: cruise_preparation_event_idx; Type: INDEX; Schema: public
--

CREATE INDEX cruise_preparation_event_idx ON public."CruisePreparationEvent" USING btree (cruise_id, occurred_at, event_id);


--
-- Name: cruise_staff_active_onboard_duty; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX cruise_staff_active_onboard_duty ON public."CruiseStaffDuty" USING btree (cruise_staff_id, onboard_activity_id) WHERE ((ended_at IS NULL) AND (onboard_activity_id IS NOT NULL));


--
-- Name: cruise_staff_active_shore_duty; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX cruise_staff_active_shore_duty ON public."CruiseStaffDuty" USING btree (cruise_staff_id, shore_excursion_id) WHERE ((ended_at IS NULL) AND (shore_excursion_id IS NOT NULL));


--
-- Name: cruise_staff_active_user_lookup; Type: INDEX; Schema: public
--

CREATE INDEX cruise_staff_active_user_lookup ON public."CruiseStaff" USING btree (user_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: cruise_staff_one_active_service; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX cruise_staff_one_active_service ON public."CruiseStaffDuty" USING btree (cruise_staff_id) WHERE ((ended_at IS NULL) AND (service_id IS NOT NULL));


--
-- Name: cruise_visit_parent_idx; Type: INDEX; Schema: public
--

CREATE INDEX cruise_visit_parent_idx ON public."CruiseDestinationVisit" USING btree (cruise_stop_id);


--
-- Name: departure_fare_cruise; Type: INDEX; Schema: public
--

CREATE INDEX departure_fare_cruise ON public."DepartureFarePackage" USING btree (cruise_id);


--
-- Name: departure_fare_price_offer; Type: INDEX; Schema: public
--

CREATE INDEX departure_fare_price_offer ON public."DepartureFarePackagePrice" USING btree (offer_id);


--
-- Name: departure_fare_price_version; Type: INDEX; Schema: public
--

CREATE INDEX departure_fare_price_version ON public."DepartureFarePackagePrice" USING btree (template_version_id);


--
-- Name: departure_fare_ship; Type: INDEX; Schema: public
--

CREATE INDEX departure_fare_ship ON public."DepartureFarePackage" USING btree (ship_id);


--
-- Name: departure_fare_version; Type: INDEX; Schema: public
--

CREATE INDEX departure_fare_version ON public."DepartureFarePackage" USING btree (template_version_id);


--
-- Name: employee_activation_pending; Type: INDEX; Schema: public
--

CREATE INDEX employee_activation_pending ON public."EmployeeActivationOutbox" USING btree (next_attempt_at, activation_id) WHERE ((sent_at IS NULL) AND (consumed_at IS NULL) AND (attempts < 5));


--
-- Name: fare_benefit_version; Type: INDEX; Schema: public
--

CREATE INDEX fare_benefit_version ON public."FarePackageBenefit" USING btree (template_version_id);


--
-- Name: fare_binding_activity; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX fare_binding_activity ON public."DepartureFarePackageBenefit" USING btree (offer_id, benefit_id, onboard_activity_id) WHERE (onboard_activity_id IS NOT NULL);


--
-- Name: fare_binding_benefit; Type: INDEX; Schema: public
--

CREATE INDEX fare_binding_benefit ON public."DepartureFarePackageBenefit" USING btree (benefit_id);


--
-- Name: fare_binding_excursion; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX fare_binding_excursion ON public."DepartureFarePackageBenefit" USING btree (offer_id, benefit_id, shore_excursion_id) WHERE (shore_excursion_id IS NOT NULL);


--
-- Name: fare_binding_service; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX fare_binding_service ON public."DepartureFarePackageBenefit" USING btree (offer_id, benefit_id, service_id) WHERE (service_id IS NOT NULL);


--
-- Name: fare_template_one_published; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX fare_template_one_published ON public."FarePackageTemplateVersion" USING btree (template_id) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: fare_template_published_source_ship; Type: INDEX; Schema: public
--

CREATE INDEX fare_template_published_source_ship ON public."FarePackageTemplateVersion" USING btree (source_ship_id) WHERE ((status)::text = 'PUBLISHED'::text);


--
-- Name: idx_area_staff_crew; Type: INDEX; Schema: public
--

CREATE INDEX idx_area_staff_crew ON public."AreaStaffAssignment" USING btree (cruise_staff_id);


--
-- Name: idx_booking_hold_status_expires; Type: INDEX; Schema: public
--

CREATE INDEX idx_booking_hold_status_expires ON public."Booking" USING btree (booking_status, hold_expires_at);


--
-- Name: idx_booking_quote_code; Type: INDEX; Schema: public
--

CREATE INDEX idx_booking_quote_code ON public."BookingQuote" USING btree (quote_code);


--
-- Name: idx_booking_quote_cruise_expires; Type: INDEX; Schema: public
--

CREATE INDEX idx_booking_quote_cruise_expires ON public."BookingQuote" USING btree (cruise_id, expires_at);


--
-- Name: idx_booking_quote_guest_token; Type: INDEX; Schema: public
--

CREATE INDEX idx_booking_quote_guest_token ON public."BookingQuote" USING btree (guest_token);


--
-- Name: idx_cruise_actual_departure; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_actual_departure ON public."Cruise" USING btree (actual_departure_datetime);


--
-- Name: idx_cruise_audit_event_cruise_time; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_audit_event_cruise_time ON public."CruiseAuditEvent" USING btree (cruise_id, "timestamp" DESC);


--
-- Name: idx_cruise_audit_event_identity; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_audit_event_identity ON public."CruiseAuditEvent" USING btree (event_identity);


--
-- Name: idx_cruise_audit_event_type; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_audit_event_type ON public."CruiseAuditEvent" USING btree (event_type);


--
-- Name: idx_cruise_impact_task_cruise; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_impact_task_cruise ON public."CruiseImpactTask" USING btree (cruise_id);


--
-- Name: idx_cruise_impact_task_event; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_impact_task_event ON public."CruiseImpactTask" USING btree (event_identity);


--
-- Name: idx_cruise_impact_task_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_impact_task_status ON public."CruiseImpactTask" USING btree (status);


--
-- Name: idx_cruise_impact_task_target; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_impact_task_target ON public."CruiseImpactTask" USING btree (target_type, target_id);


--
-- Name: idx_cruise_pricing_policy_cruise_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_pricing_policy_cruise_id ON public."CruisePricingPolicy" USING btree (cruise_id);


--
-- Name: idx_cruise_pricing_policy_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_pricing_policy_status ON public."CruisePricingPolicy" USING btree (status);


--
-- Name: idx_cruise_source_trip; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_source_trip ON public."Cruise" USING btree (source_trip_id);


--
-- Name: idx_cruise_source_version; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_source_version ON public."Cruise" USING btree (source_version_id);


--
-- Name: idx_cruise_source_version_departure; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_source_version_departure ON public."Cruise" USING btree (source_version_id, departure_datetime, cruise_id);


--
-- Name: idx_cruise_staff_cruise_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_staff_cruise_id ON public."CruiseStaff" USING btree (cruise_id);


--
-- Name: idx_cruise_staff_user_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_staff_user_id ON public."CruiseStaff" USING btree (user_id);


--
-- Name: idx_cruise_stop_coordination_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_stop_coordination_status ON public."CruiseStop" USING btree (coordination_status);


--
-- Name: idx_cruise_tour_package_cruise_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_cruise_tour_package_cruise_id ON public."CruiseTourPackage" USING btree (cruise_id);


--
-- Name: idx_deck_service_assignment_service; Type: INDEX; Schema: public
--

CREATE INDEX idx_deck_service_assignment_service ON public."DeckServiceAssignment" USING btree (service_id);


--
-- Name: idx_fx_rate_lookup; Type: INDEX; Schema: public
--

CREATE INDEX idx_fx_rate_lookup ON public."CurrencyExchangeRate" USING btree (base_currency, target_currency, effective_from DESC);


--
-- Name: idx_impact_outbox_cruise; Type: INDEX; Schema: public
--

CREATE INDEX idx_impact_outbox_cruise ON public."ImpactNotificationOutbox" USING btree (cruise_id);


--
-- Name: idx_impact_outbox_recipient; Type: INDEX; Schema: public
--

CREATE INDEX idx_impact_outbox_recipient ON public."ImpactNotificationOutbox" USING btree (recipient_user_id);


--
-- Name: idx_impact_outbox_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_impact_outbox_status ON public."ImpactNotificationOutbox" USING btree (status);


--
-- Name: idx_location_device_ship_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_location_device_ship_status ON public."LocationDevice" USING btree (ship_id, status);


--
-- Name: idx_location_record_ble_latest; Type: INDEX; Schema: public
--

CREATE INDEX idx_location_record_ble_latest ON public."LocationRecord" USING btree (location_device_id, ble_identifier, recorded_at DESC);


--
-- Name: idx_location_record_device_time; Type: INDEX; Schema: public
--

CREATE INDEX idx_location_record_device_time ON public."LocationRecord" USING btree (location_device_id, recorded_at);


--
-- Name: idx_location_record_ship_time; Type: INDEX; Schema: public
--

CREATE INDEX idx_location_record_ship_time ON public."LocationRecord" USING btree (ship_id, recorded_at);


--
-- Name: idx_model_import_issue_job; Type: INDEX; Schema: public
--

CREATE INDEX idx_model_import_issue_job ON public."ModelImportIssue" USING btree (model_import_job_id, created_at);


--
-- Name: idx_model_import_job_model_created; Type: INDEX; Schema: public
--

CREATE INDEX idx_model_import_job_model_created ON public."ModelImportJob" USING btree (ship_model_id, started_at DESC);


--
-- Name: idx_offline_sync_log_account; Type: INDEX; Schema: public
--

CREATE INDEX idx_offline_sync_log_account ON public."OfflineSyncLog" USING btree (onboard_account_id, sync_outcome);


--
-- Name: idx_offline_sync_log_batch; Type: INDEX; Schema: public
--

CREATE INDEX idx_offline_sync_log_batch ON public."OfflineSyncLog" USING btree (batch_id);


--
-- Name: idx_onboard_account_cruise_passenger; Type: INDEX; Schema: public
--

CREATE INDEX idx_onboard_account_cruise_passenger ON public."OnboardAccount" USING btree (cruise_id, primary_passenger_id);


--
-- Name: idx_onboard_tx_account_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_onboard_tx_account_status ON public."OnboardTransaction" USING btree (onboard_account_id, status, transaction_type);


--
-- Name: idx_operational_issue_verified_by; Type: INDEX; Schema: public
--

CREATE INDEX idx_operational_issue_verified_by ON public."OperationalIssue" USING btree (verified_by);


--
-- Name: idx_passenger_ble_history; Type: INDEX; Schema: public
--

CREATE INDEX idx_passenger_ble_history ON public."PassengerBleIdentity" USING btree (cruise_id, booking_passenger_id, assigned_at DESC);


--
-- Name: idx_payment_attempt_payment; Type: INDEX; Schema: public
--

CREATE INDEX idx_payment_attempt_payment ON public."PaymentAttempt" USING btree (payment_id, attempt_no);


--
-- Name: idx_pos_sale_account; Type: INDEX; Schema: public
--

CREATE INDEX idx_pos_sale_account ON public."PosSale" USING btree (onboard_account_id, created_at);


--
-- Name: idx_pos_session_staff_assignment; Type: INDEX; Schema: public
--

CREATE INDEX idx_pos_session_staff_assignment ON public."PosSession" USING btree (area_staff_assignment_id);


--
-- Name: idx_pos_session_terminal; Type: INDEX; Schema: public
--

CREATE INDEX idx_pos_session_terminal ON public."PosSession" USING btree (terminal_id);


--
-- Name: idx_pos_terminal_area; Type: INDEX; Schema: public
--

CREATE INDEX idx_pos_terminal_area ON public."PosTerminal" USING btree (area_object_id);


--
-- Name: idx_preparation_cruise_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_preparation_cruise_id ON public."CruisePreparationSection" USING btree (cruise_id);


--
-- Name: idx_registered_pm_passenger; Type: INDEX; Schema: public
--

CREATE INDEX idx_registered_pm_passenger ON public."RegisteredPaymentMethod" USING btree (passenger_id, status);


--
-- Name: idx_sepay_recon_audit_tx; Type: INDEX; Schema: public
--

CREATE INDEX idx_sepay_recon_audit_tx ON public."SepayReconciliationAudit" USING btree (sepay_transaction_id, created_at);


--
-- Name: idx_sepay_transaction_booking_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_sepay_transaction_booking_id ON public."SepayTransaction" USING btree (booking_id);


--
-- Name: idx_sepay_transaction_payment_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_sepay_transaction_payment_id ON public."SepayTransaction" USING btree (payment_id);


--
-- Name: idx_sepay_transaction_reference; Type: INDEX; Schema: public
--

CREATE INDEX idx_sepay_transaction_reference ON public."SepayTransaction" USING btree (reference_code);


--
-- Name: idx_sepay_tx_reconciliation_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_sepay_tx_reconciliation_status ON public."SepayTransaction" USING btree (reconciliation_status, created_at DESC);


--
-- Name: idx_sepay_tx_status_created; Type: INDEX; Schema: public
--

CREATE INDEX idx_sepay_tx_status_created ON public."SepayTransaction" USING btree (status, created_at DESC);


--
-- Name: idx_settlement_item_settlement; Type: INDEX; Schema: public
--

CREATE INDEX idx_settlement_item_settlement ON public."SettlementItem" USING btree (final_settlement_id);


--
-- Name: idx_ship_created_by_ship_manager; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_created_by_ship_manager ON public."Ship" USING btree (created_by_ship_manager_id);


--
-- Name: idx_ship_maintenance_record; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_maintenance_record ON public.ship_maintenance_record USING btree (ship_id, recorded_at DESC);


--
-- Name: idx_ship_manifest_model_id; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_manifest_model_id ON public."Ship" USING btree (manifest_model_id) WHERE (manifest_model_id IS NOT NULL);


--
-- Name: idx_ship_model_asset_blob_bundle; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_model_asset_blob_bundle ON public."ShipModelAssetBlob" USING btree (model_key, asset_version);


--
-- Name: idx_ship_model_asset_blob_sha256; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_model_asset_blob_sha256 ON public."ShipModelAssetBlob" USING btree (sha256);


--
-- Name: idx_ship_model_object_cabin; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_model_object_cabin ON public."ShipModelObject" USING btree (cabin_id);


--
-- Name: idx_ship_model_object_deck; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_model_object_deck ON public."ShipModelObject" USING btree (deck_id);


--
-- Name: idx_ship_model_ship_status; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_model_ship_status ON public."ShipModel" USING btree (ship_id, status);


--
-- Name: idx_ship_profile_history; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_profile_history ON public.ship_operational_profile_history USING btree (ship_id, history_id DESC);


--
-- Name: idx_ship_ship_type; Type: INDEX; Schema: public
--

CREATE INDEX idx_ship_ship_type ON public."Ship" USING btree (ship_type_id);


--
-- Name: idx_supplier_verified_by; Type: INDEX; Schema: public
--

CREATE INDEX idx_supplier_verified_by ON public."Supplier" USING btree (verified_by);


--
-- Name: idx_webhook_event_payment; Type: INDEX; Schema: public
--

CREATE INDEX idx_webhook_event_payment ON public."PaymentWebhookEvent" USING btree (payment_id);


--
-- Name: ix_activity_area; Type: INDEX; Schema: public
--

CREATE INDEX ix_activity_area ON public."OnboardActivity" USING btree (area_object_id) WHERE (area_object_id IS NOT NULL);


--
-- Name: ix_booking_email_pending; Type: INDEX; Schema: public
--

CREATE INDEX ix_booking_email_pending ON public."BookingEmailOutbox" USING btree (next_attempt_at) WHERE (sent_at IS NULL);


--
-- Name: ix_private_regulation_cruise; Type: INDEX; Schema: public
--

CREATE INDEX ix_private_regulation_cruise ON public."OperationalRegulation" USING btree (owning_cruise_id) WHERE (owning_cruise_id IS NOT NULL);


--
-- Name: operational_seed_tour_status; Type: INDEX; Schema: public
--

CREATE INDEX operational_seed_tour_status ON public."OperationalSeedTour" USING btree (status, port_region, tour_code);


--
-- Name: package_entitlement_category_unique; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX package_entitlement_category_unique ON public."PackageEntitlement" USING btree (tour_package_id, service_category_id);


--
-- Name: package_entitlement_package_idx; Type: INDEX; Schema: public
--

CREATE INDEX package_entitlement_package_idx ON public."PackageEntitlement" USING btree (tour_package_id);


--
-- Name: port_call_closure_port_idx; Type: INDEX; Schema: public
--

CREATE INDEX port_call_closure_port_idx ON public."PortCallWindowException" USING btree (port_id, valid_from, valid_to);


--
-- Name: port_call_window_port_idx; Type: INDEX; Schema: public
--

CREATE INDEX port_call_window_port_idx ON public."PortCallWindow" USING btree (port_id, valid_from, valid_to);


--
-- Name: port_destination_access_destination_idx; Type: INDEX; Schema: public
--

CREATE INDEX port_destination_access_destination_idx ON public."PortDestinationAccess" USING btree (destination_id, port_id);


--
-- Name: port_destination_idx; Type: INDEX; Schema: public
--

CREATE INDEX port_destination_idx ON public."Port" USING btree (destination_id);


--
-- Name: registration_fare_grant; Type: INDEX; Schema: public
--

CREATE INDEX registration_fare_grant ON public."Registration" USING btree (fare_benefit_snapshot_id);


--
-- Name: service_additional_charge_request_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_additional_charge_request_idx ON public."ServiceAdditionalCharge" USING btree (service_request_id, status);


--
-- Name: service_catalog_category_status_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_catalog_category_status_idx ON public."Service" USING btree (service_category_id, status);


--
-- Name: service_request_fare_grant; Type: INDEX; Schema: public
--

CREATE INDEX service_request_fare_grant ON public."ServiceRequest" USING btree (fare_benefit_snapshot_id);


--
-- Name: service_request_idempotency_unique; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX service_request_idempotency_unique ON public."ServiceRequest" USING btree (idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: service_request_quota_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_request_quota_idx ON public."ServiceRequest" USING btree (booking_passenger_id, service_id, usage_mode);


--
-- Name: service_request_schedule_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_request_schedule_idx ON public."ServiceRequest" USING btree (service_schedule_id, status);


--
-- Name: service_schedule_cruise_time_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_schedule_cruise_time_idx ON public."ServiceSchedule" USING btree (cruise_id, starts_at);


--
-- Name: service_schedule_service_time_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_schedule_service_time_idx ON public."ServiceSchedule" USING btree (service_id, starts_at, status);


--
-- Name: service_usage_completion_identity; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX service_usage_completion_identity ON public."ServiceUsage" USING btree (operation_identity) WHERE ((operation_identity)::text ~~ 'SERVICE_COMPLETE:%'::text);


--
-- Name: service_usage_fare_grant; Type: INDEX; Schema: public
--

CREATE INDEX service_usage_fare_grant ON public."ServiceUsage" USING btree (fare_benefit_snapshot_id);


--
-- Name: service_usage_fare_operation; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX service_usage_fare_operation ON public."ServiceUsage" USING btree (operation_identity) WHERE (fare_benefit_snapshot_id IS NOT NULL);


--
-- Name: service_usage_fare_request; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX service_usage_fare_request ON public."ServiceUsage" USING btree (service_request_id) WHERE (fare_benefit_snapshot_id IS NOT NULL);


--
-- Name: service_usage_request_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_usage_request_idx ON public."ServiceUsage" USING btree (service_request_id, used_at);


--
-- Name: service_usage_request_time_idx; Type: INDEX; Schema: public
--

CREATE INDEX service_usage_request_time_idx ON public."ServiceUsage" USING btree (service_request_id, used_at);


--
-- Name: staff_assignment_email_pending; Type: INDEX; Schema: public
--

CREATE INDEX staff_assignment_email_pending ON public."StaffAssignmentEmailOutbox" USING btree (next_attempt_at, outbox_id) WHERE ((sent_at IS NULL) AND (recipient IS NOT NULL) AND (attempts < 5));


--
-- Name: staff_qualification_active_onboard; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX staff_qualification_active_onboard ON public."StaffActivityQualification" USING btree (user_id, onboard_activity_id) WHERE ((ended_at IS NULL) AND (onboard_activity_id IS NOT NULL));


--
-- Name: staff_qualification_active_shore; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX staff_qualification_active_shore ON public."StaffActivityQualification" USING btree (user_id, shore_excursion_id) WHERE ((ended_at IS NULL) AND (shore_excursion_id IS NOT NULL));


--
-- Name: staffing_decision_request_idx; Type: INDEX; Schema: public
--

CREATE INDEX staffing_decision_request_idx ON public."StaffingDecision" USING btree (request_id, created_at);


--
-- Name: staffing_one_open_request_per_cruise; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX staffing_one_open_request_per_cruise ON public."StaffingRequest" USING btree (cruise_id) WHERE ((status)::text <> ALL ((ARRAY['CANCELLED'::character varying, 'RETURNED'::character varying])::text[]));


--
-- Name: staffing_request_status_idx; Type: INDEX; Schema: public
--

CREATE INDEX staffing_request_status_idx ON public."StaffingRequest" USING btree (status, requested_at);


--
-- Name: staffing_service_assignment_req_svc_idx; Type: INDEX; Schema: public
--

CREATE INDEX staffing_service_assignment_req_svc_idx ON public."StaffingServiceAssignment" USING btree (request_id, service_id);


--
-- Name: tour_package_owner_idx; Type: INDEX; Schema: public
--

CREATE INDEX tour_package_owner_idx ON public."TourPackage" USING btree (owner_cruise_id);


--
-- Name: uk_notification_port_call_alert; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_notification_port_call_alert ON public."Notification" USING btree (recipient_user_id, port_call_alert_key);


--
-- Name: uk_onboard_tx_idempotency_key; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_onboard_tx_idempotency_key ON public."OnboardTransaction" USING btree (idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: uk_payment_active_sepay_vietqr_booking; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_payment_active_sepay_vietqr_booking ON public."Payment" USING btree (booking_id) WHERE ((booking_id IS NOT NULL) AND (status = 'Pending'::public."Payment_status") AND (payment_method = 'Sepay'::public."Payment_payment_method") AND ((provider)::text = 'SEPAY_VIETQR'::text));


--
-- Name: uk_pos_terminal_device_user; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_pos_terminal_device_user ON public."PosTerminal" USING btree (device_user_id) WHERE (device_user_id IS NOT NULL);


--
-- Name: uk_ship_model_asset_key_version; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_ship_model_asset_key_version ON public."ShipModel" USING btree (ship_id, model_key, asset_version) WHERE ((model_key IS NOT NULL) AND (asset_version IS NOT NULL));


--
-- Name: uk_ship_model_single_active_asset; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_ship_model_single_active_asset ON public."ShipModel" USING btree (ship_id) WHERE ((model_key IS NOT NULL) AND ((status)::text = 'READY'::text));


--
-- Name: uk_ship_profile_imo; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_ship_profile_imo ON public."Ship" USING btree (((operational_profile ->> 'imoNumber'::text)));


--
-- Name: uk_ship_profile_registration; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_ship_profile_registration ON public."Ship" USING btree (((operational_profile ->> 'registrationCountry'::text)), ((operational_profile ->> 'registrationNumber'::text)));


--
-- Name: uq_cruise_staff_one_active_per_cruise_user; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uq_cruise_staff_one_active_per_cruise_user ON public."CruiseStaff" USING btree (cruise_id, user_id) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: uq_guest_booking_idempotency; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uq_guest_booking_idempotency ON public."IdempotencyRecord" USING btree (operation, idempotency_key) WHERE ((actor_id IS NULL) AND ((operation)::text = 'CREATE_BOOKING'::text));


--
-- Name: uq_user_normalized_email; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uq_user_normalized_email ON public."User" USING btree (lower(btrim((email)::text))) WHERE ((email IS NOT NULL) AND (btrim((email)::text) <> ''::text));


--
-- Name: Booking booking_commercial_terms_snapshot_immutable; Type: TRIGGER; Schema: public
--

CREATE TRIGGER booking_commercial_terms_snapshot_immutable BEFORE UPDATE OF commercial_terms_snapshot ON public."Booking" FOR EACH ROW EXECUTE FUNCTION public.protect_booking_commercial_terms_snapshot();


--
-- Name: AreaActivityAssignment casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."AreaActivityAssignment" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: AreaServiceAssignment casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."AreaServiceAssignment" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: AreaStaffAssignment casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."AreaStaffAssignment" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: OnboardActivity casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."OnboardActivity" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: PosAreaActivityPermission casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosAreaActivityPermission" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: PosAreaServicePermission casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosAreaServicePermission" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: PosSale casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosSale" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: PosSession casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosSession" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: PosTerminal casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosTerminal" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: PosTerminalArea casms_archive_area_object_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_area_object_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosTerminalArea" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('area_object_id', 'ShipModelObject');


--
-- Name: CabinAssignment casms_archive_cabin_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id BEFORE INSERT OR DELETE OR UPDATE ON public."CabinAssignment" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id', 'Cabin');


--
-- Name: OnboardActivity casms_archive_cabin_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id BEFORE INSERT OR DELETE OR UPDATE ON public."OnboardActivity" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id', 'Cabin');


--
-- Name: OperationalIssue casms_archive_cabin_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id BEFORE INSERT OR DELETE OR UPDATE ON public."OperationalIssue" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id', 'Cabin');


--
-- Name: ShipCruisePackageCabinMappingItem casms_archive_cabin_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipCruisePackageCabinMappingItem" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id', 'Cabin');


--
-- Name: ShipModelObject casms_archive_cabin_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipModelObject" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id', 'Cabin');


--
-- Name: TripPlanEntry casms_archive_cabin_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id BEFORE INSERT OR DELETE OR UPDATE ON public."TripPlanEntry" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id', 'Cabin');


--
-- Name: ShipCruisePackageCabinMappingItem casms_archive_cabin_id_snapshot; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_cabin_id_snapshot BEFORE INSERT OR DELETE OR UPDATE ON public."ShipCruisePackageCabinMappingItem" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('cabin_id_snapshot', 'Cabin');


--
-- Name: Cabin casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."Cabin" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: CruiseServiceLocationRequest casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."CruiseServiceLocationRequest" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: DeckServiceAssignment casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."DeckServiceAssignment" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: LocationDevice casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."LocationDevice" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: OnboardActivity casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."OnboardActivity" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: ShipModelObject casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipModelObject" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: TripPlanEntry casms_archive_deck_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_deck_id BEFORE INSERT OR DELETE OR UPDATE ON public."TripPlanEntry" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('deck_id', 'Deck');


--
-- Name: BookingFareSnapshot casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."BookingFareSnapshot" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: Cabin casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."Cabin" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: Cruise casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."Cruise" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: CruisePackageAddonOffer casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."CruisePackageAddonOffer" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: Deck casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."Deck" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: DepartureFarePackage casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."DepartureFarePackage" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: LocationDevice casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."LocationDevice" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: LocationRecord casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."LocationRecord" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: OperationalIssue casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."OperationalIssue" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: PosTerminal casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."PosTerminal" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: ShipCruisePackageCabinMapping casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipCruisePackageCabinMapping" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: ShipModel casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipModel" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: ShipRegulation casms_archive_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipRegulation" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_id', 'Ship');


--
-- Name: ModelImportJob casms_archive_ship_model_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_model_id BEFORE INSERT OR DELETE OR UPDATE ON public."ModelImportJob" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_model_id', 'ShipModel');


--
-- Name: ShipModelObject casms_archive_ship_model_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_ship_model_id BEFORE INSERT OR DELETE OR UPDATE ON public."ShipModelObject" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('ship_model_id', 'ShipModel');


--
-- Name: CruisePackageLogicalCategory casms_archive_source_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_source_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."CruisePackageLogicalCategory" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('source_ship_id', 'Ship');


--
-- Name: FarePackageTemplateVersion casms_archive_source_ship_id; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_source_ship_id BEFORE INSERT OR DELETE OR UPDATE ON public."FarePackageTemplateVersion" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_reference('source_ship_id', 'Ship');


--
-- Name: Ship casms_archive_vessel; Type: TRIGGER; Schema: public
--

CREATE TRIGGER casms_archive_vessel BEFORE DELETE OR UPDATE ON public."Ship" FOR EACH ROW EXECUTE FUNCTION public.casms_ship_archive_guard_vessel();


--
-- Name: OnboardActivity check_onboard_staff_work_window; Type: TRIGGER; Schema: public
--

CREATE TRIGGER check_onboard_staff_work_window AFTER UPDATE OF start_time, end_time, status, cruise_id ON public."OnboardActivity" FOR EACH ROW EXECUTE FUNCTION public.check_staff_work_window();


--
-- Name: ServiceSchedule check_service_staff_work_window; Type: TRIGGER; Schema: public
--

CREATE TRIGGER check_service_staff_work_window AFTER INSERT OR UPDATE OF starts_at, ends_at, status, service_id, cruise_id ON public."ServiceSchedule" FOR EACH ROW EXECUTE FUNCTION public.check_staff_work_window();


--
-- Name: ShoreExcursion check_shore_staff_work_window; Type: TRIGGER; Schema: public
--

CREATE TRIGGER check_shore_staff_work_window AFTER UPDATE OF start_time, planned_return_time, status, cruise_stop_id ON public."ShoreExcursion" FOR EACH ROW EXECUTE FUNCTION public.check_staff_work_window();


--
-- Name: Cruise enforce_cruise_schedule_staff_windows; Type: TRIGGER; Schema: public
--

CREATE TRIGGER enforce_cruise_schedule_staff_windows BEFORE UPDATE OF departure_datetime, return_datetime, status ON public."Cruise" FOR EACH ROW WHEN (((old.departure_datetime IS DISTINCT FROM new.departure_datetime) OR (old.return_datetime IS DISTINCT FROM new.return_datetime) OR (old.status IS DISTINCT FROM new.status))) EXECUTE FUNCTION public.enforce_cruise_schedule_staff_windows();


--
-- Name: CruiseStaff enforce_cruise_staff_lifecycle; Type: TRIGGER; Schema: public
--

CREATE TRIGGER enforce_cruise_staff_lifecycle BEFORE INSERT OR UPDATE OF status, cruise_id ON public."CruiseStaff" FOR EACH ROW EXECUTE FUNCTION public.ensure_active_cruise_staff_has_open_cruise();


--
-- Name: CruiseStaff enforce_cruise_staff_window; Type: TRIGGER; Schema: public
--

CREATE TRIGGER enforce_cruise_staff_window BEFORE INSERT OR UPDATE OF status, cruise_id, user_id ON public."CruiseStaff" FOR EACH ROW EXECUTE FUNCTION public.enforce_cruise_staff_window();


--
-- Name: Cruise finish_cruise_staff_after_cruise_closes; Type: TRIGGER; Schema: public
--

CREATE TRIGGER finish_cruise_staff_after_cruise_closes AFTER UPDATE OF status ON public."Cruise" FOR EACH ROW WHEN (((old.status IS DISTINCT FROM new.status) AND (new.status = ANY (ARRAY['COMPLETED'::public."Cruise_status", 'CANCELLED'::public."Cruise_status"])))) EXECUTE FUNCTION public.finish_cruise_staff_assignments();


--
-- Name: ShipModelObject guard_activity_space_usage; Type: TRIGGER; Schema: public
--

CREATE TRIGGER guard_activity_space_usage BEFORE UPDATE OF area_usage ON public."ShipModelObject" FOR EACH ROW EXECUTE FUNCTION public.guard_activity_space_reclassification();


--
-- Name: AreaActivityAssignment guard_area_activity; Type: TRIGGER; Schema: public
--

CREATE TRIGGER guard_area_activity BEFORE INSERT OR UPDATE ON public."AreaActivityAssignment" FOR EACH ROW EXECUTE FUNCTION public.guard_program_area_assignment();


--
-- Name: AreaServiceAssignment guard_area_service; Type: TRIGGER; Schema: public
--

CREATE TRIGGER guard_area_service BEFORE INSERT OR UPDATE ON public."AreaServiceAssignment" FOR EACH ROW EXECUTE FUNCTION public.guard_program_area_assignment();


--
-- Name: AreaStaffAssignment invalidate_staffing_on_area_crew_change; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_area_crew_change AFTER INSERT OR DELETE OR UPDATE OF enabled, starts_at, ends_at, area_object_id, cruise_staff_id ON public."AreaStaffAssignment" FOR EACH ROW EXECUTE FUNCTION public.invalidate_staffing_on_area_crew_change();


--
-- Name: Cruise invalidate_staffing_on_cruise_plan_change; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_cruise_plan_change AFTER UPDATE ON public."Cruise" FOR EACH ROW WHEN (((old.departure_datetime IS DISTINCT FROM new.departure_datetime) OR (old.return_datetime IS DISTINCT FROM new.return_datetime) OR (old.ship_id IS DISTINCT FROM new.ship_id) OR (old.preparation_coordinator_id IS DISTINCT FROM new.preparation_coordinator_id) OR ((old.status IS DISTINCT FROM new.status) AND (new.status = ANY (ARRAY['COMPLETED'::public."Cruise_status", 'CANCELLED'::public."Cruise_status"]))))) EXECUTE FUNCTION public.invalidate_staffing_on_cruise_plan_change();


--
-- Name: CruiseStaffDuty invalidate_staffing_on_duty_change; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_duty_change AFTER INSERT OR DELETE OR UPDATE OF ended_at, cruise_staff_id, service_id, onboard_activity_id, shore_excursion_id ON public."CruiseStaffDuty" FOR EACH ROW EXECUTE FUNCTION public.invalidate_staffing_on_duty_change();


--
-- Name: CruiseStaff invalidate_staffing_on_membership_insert_delete; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_membership_insert_delete AFTER INSERT OR DELETE ON public."CruiseStaff" FOR EACH ROW EXECUTE FUNCTION public.invalidate_staffing_on_membership_change();


--
-- Name: CruiseStaff invalidate_staffing_on_membership_update; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_membership_update AFTER UPDATE ON public."CruiseStaff" FOR EACH ROW WHEN ((((old.status)::text IS DISTINCT FROM (new.status)::text) OR ((old.role_in_cruise)::text IS DISTINCT FROM (new.role_in_cruise)::text) OR (old.cruise_id IS DISTINCT FROM new.cruise_id) OR (old.user_id IS DISTINCT FROM new.user_id))) EXECUTE FUNCTION public.invalidate_staffing_on_membership_change();


--
-- Name: Service invalidate_staffing_on_service_status; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_service_status AFTER UPDATE OF status ON public."Service" FOR EACH ROW WHEN ((old.status IS DISTINCT FROM new.status)) EXECUTE FUNCTION public.invalidate_staffing_on_service_status();


--
-- Name: UserRole invalidate_staffing_on_user_role; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_user_role AFTER INSERT OR DELETE ON public."UserRole" FOR EACH ROW EXECUTE FUNCTION public.invalidate_staffing_on_user_change();


--
-- Name: User invalidate_staffing_on_user_status; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invalidate_staffing_on_user_status AFTER UPDATE OF status ON public."User" FOR EACH ROW WHEN ((old.status IS DISTINCT FROM new.status)) EXECUTE FUNCTION public.invalidate_staffing_on_user_change();


--
-- Name: InvoiceLine invoice_line_reversal_document_guard; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invoice_line_reversal_document_guard BEFORE INSERT OR UPDATE ON public."InvoiceLine" FOR EACH ROW EXECUTE FUNCTION public.validate_invoice_reversal_document();


--
-- Name: Invoice invoice_reversal_document_type_guard; Type: TRIGGER; Schema: public
--

CREATE TRIGGER invoice_reversal_document_type_guard BEFORE UPDATE OF document_type ON public."Invoice" FOR EACH ROW EXECUTE FUNCTION public.protect_invoice_reversal_document_type();


--
-- Name: CruiseRegulation trg_private_regulation_owner; Type: TRIGGER; Schema: public
--

CREATE TRIGGER trg_private_regulation_owner BEFORE INSERT OR UPDATE ON public."CruiseRegulation" FOR EACH ROW EXECUTE FUNCTION public.casms_guard_private_regulation_assignment();


--
-- Name: ShipModelAssetBlob trg_ship_model_asset_blob_unlink; Type: TRIGGER; Schema: public
--

CREATE TRIGGER trg_ship_model_asset_blob_unlink AFTER DELETE ON public."ShipModelAssetBlob" FOR EACH ROW EXECUTE FUNCTION public.casms_unlink_ship_model_asset_blob();


--
-- Name: Ship trg_ship_operational_dates; Type: TRIGGER; Schema: public
--

CREATE TRIGGER trg_ship_operational_dates BEFORE INSERT OR UPDATE ON public."Ship" FOR EACH ROW EXECUTE FUNCTION public.casms_normalize_ship_profile_dates();


--
-- Name: Ship trg_ship_operational_profile; Type: TRIGGER; Schema: public
--

CREATE TRIGGER trg_ship_operational_profile BEFORE INSERT OR UPDATE ON public."Ship" FOR EACH ROW EXECUTE FUNCTION public.casms_validate_ship_operational_profile();


--
-- Name: Ship trg_ship_profile_history; Type: TRIGGER; Schema: public
--

CREATE TRIGGER trg_ship_profile_history AFTER UPDATE ON public."Ship" FOR EACH ROW EXECUTE FUNCTION public.casms_record_ship_profile_history();


--
-- Name: ActivityOperationPolicy ActivityOperationPolicy_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ActivityOperationPolicy"
    ADD CONSTRAINT "ActivityOperationPolicy_activity_id_fkey" FOREIGN KEY (activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id) ON DELETE CASCADE;


--
-- Name: ActivityOperationPolicy ActivityOperationPolicy_updated_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ActivityOperationPolicy"
    ADD CONSTRAINT "ActivityOperationPolicy_updated_by_user_id_fkey" FOREIGN KEY (updated_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: AreaActivityAssignment AreaActivityAssignment_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaActivityAssignment"
    ADD CONSTRAINT "AreaActivityAssignment_activity_id_fkey" FOREIGN KEY (activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id) ON DELETE CASCADE;


--
-- Name: AreaActivityAssignment AreaActivityAssignment_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaActivityAssignment"
    ADD CONSTRAINT "AreaActivityAssignment_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: AreaServiceAssignment AreaServiceAssignment_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaServiceAssignment"
    ADD CONSTRAINT "AreaServiceAssignment_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: AreaServiceAssignment AreaServiceAssignment_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaServiceAssignment"
    ADD CONSTRAINT "AreaServiceAssignment_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: AreaStaffAssignment AreaStaffAssignment_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaStaffAssignment"
    ADD CONSTRAINT "AreaStaffAssignment_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: AreaStaffAssignment AreaStaffAssignment_assigned_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaStaffAssignment"
    ADD CONSTRAINT "AreaStaffAssignment_assigned_by_user_id_fkey" FOREIGN KEY (assigned_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: AreaStaffAssignment AreaStaffAssignment_cruise_staff_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."AreaStaffAssignment"
    ADD CONSTRAINT "AreaStaffAssignment_cruise_staff_id_fkey" FOREIGN KEY (cruise_staff_id) REFERENCES public."CruiseStaff"(cruise_staff_id);


--
-- Name: BookingAccountSetup BookingAccountSetup_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingAccountSetup"
    ADD CONSTRAINT "BookingAccountSetup_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id);


--
-- Name: BookingContract BookingContract_accepted_by_booking_passenger_id_booking_i_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingContract"
    ADD CONSTRAINT "BookingContract_accepted_by_booking_passenger_id_booking_i_fkey" FOREIGN KEY (accepted_by_booking_passenger_id, booking_id) REFERENCES public."BookingPassenger"(booking_passenger_id, booking_id) DEFERRABLE;


--
-- Name: BookingContract BookingContract_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingContract"
    ADD CONSTRAINT "BookingContract_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) DEFERRABLE;


--
-- Name: BookingEmailOutbox BookingEmailOutbox_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingEmailOutbox"
    ADD CONSTRAINT "BookingEmailOutbox_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingFareSnapshot"(booking_passenger_id);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: BookingFareBenefitSnapshot BookingFareBenefitSnapshot_source_benefit_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareBenefitSnapshot"
    ADD CONSTRAINT "BookingFareBenefitSnapshot_source_benefit_id_fkey" FOREIGN KEY (source_benefit_id) REFERENCES public."FarePackageBenefit"(benefit_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_booking_passenger_id_booking_id_fkey" FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES public."BookingPassenger"(booking_passenger_id, booking_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_cabin_mapping_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_cabin_mapping_id_fkey" FOREIGN KEY (cabin_mapping_id) REFERENCES public."ShipCruisePackageCabinMapping"(mapping_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_offer_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_offer_id_fkey" FOREIGN KEY (offer_id) REFERENCES public."DepartureFarePackage"(offer_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_price_revision_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_price_revision_id_fkey" FOREIGN KEY (price_revision_id) REFERENCES public."DepartureFarePackagePrice"(price_revision_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_price_revision_id_offer_id_template_ve_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_price_revision_id_offer_id_template_ve_fkey" FOREIGN KEY (price_revision_id, offer_id, template_version_id) REFERENCES public."DepartureFarePackagePrice"(price_revision_id, offer_id, template_version_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: BookingFareSnapshot BookingFareSnapshot_template_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT "BookingFareSnapshot_template_version_id_fkey" FOREIGN KEY (template_version_id) REFERENCES public."FarePackageTemplateVersion"(template_version_id);


--
-- Name: BookingPassengerPackage BookingPassengerPackage_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassengerPackage"
    ADD CONSTRAINT "BookingPassengerPackage_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: BookingPassengerPackage BookingPassengerPackage_tour_package_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassengerPackage"
    ADD CONSTRAINT "BookingPassengerPackage_tour_package_id_fkey" FOREIGN KEY (tour_package_id) REFERENCES public."TourPackage"(tour_package_id) DEFERRABLE;


--
-- Name: BookingPassenger BookingPassenger_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassenger"
    ADD CONSTRAINT "BookingPassenger_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) DEFERRABLE;


--
-- Name: BookingPassenger BookingPassenger_fare_offer_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassenger"
    ADD CONSTRAINT "BookingPassenger_fare_offer_id_fkey" FOREIGN KEY (fare_offer_id) REFERENCES public."DepartureFarePackage"(offer_id);


--
-- Name: BookingPassenger BookingPassenger_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassenger"
    ADD CONSTRAINT "BookingPassenger_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: BookingQuote BookingQuote_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingQuote"
    ADD CONSTRAINT "BookingQuote_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: BookingQuote BookingQuote_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingQuote"
    ADD CONSTRAINT "BookingQuote_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: Booking Booking_booked_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_booked_by_user_id_fkey" FOREIGN KEY (booked_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: Booking Booking_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) DEFERRABLE;


--
-- Name: Booking Booking_quote_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_quote_id_fkey" FOREIGN KEY (quote_id) REFERENCES public."BookingQuote"(quote_id) ON DELETE SET NULL;


--
-- Name: Booking Booking_representative_booking_passenger_id_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_representative_booking_passenger_id_booking_id_fkey" FOREIGN KEY (representative_booking_passenger_id, booking_id) REFERENCES public."BookingPassenger"(booking_passenger_id, booking_id) DEFERRABLE;


--
-- Name: Booking Booking_settlement_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Booking"
    ADD CONSTRAINT "Booking_settlement_onboard_account_id_fkey" FOREIGN KEY (settlement_onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) DEFERRABLE;


--
-- Name: CabinAssignment CabinAssignment_assigned_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CabinAssignment"
    ADD CONSTRAINT "CabinAssignment_assigned_by_user_id_fkey" FOREIGN KEY (assigned_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: CabinAssignment CabinAssignment_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CabinAssignment"
    ADD CONSTRAINT "CabinAssignment_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: Cabin Cabin_deck_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cabin"
    ADD CONSTRAINT "Cabin_deck_id_ship_id_fkey" FOREIGN KEY (deck_id, ship_id) REFERENCES public."Deck"(deck_id, ship_id) DEFERRABLE;


--
-- Name: Cabin Cabin_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cabin"
    ADD CONSTRAINT "Cabin_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id) DEFERRABLE;


--
-- Name: ChargeDispute ChargeDispute_assigned_to_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ChargeDispute"
    ADD CONSTRAINT "ChargeDispute_assigned_to_user_id_fkey" FOREIGN KEY (assigned_to_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: ChargeDispute ChargeDispute_charge_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ChargeDispute"
    ADD CONSTRAINT "ChargeDispute_charge_id_fkey" FOREIGN KEY (charge_id) REFERENCES public."Charge"(charge_id) DEFERRABLE;


--
-- Name: ChargeDispute ChargeDispute_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ChargeDispute"
    ADD CONSTRAINT "ChargeDispute_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: ChargeDispute ChargeDispute_resolution_transaction_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ChargeDispute"
    ADD CONSTRAINT "ChargeDispute_resolution_transaction_id_fkey" FOREIGN KEY (resolution_transaction_id) REFERENCES public."OnboardTransaction"(transaction_id) DEFERRABLE;


--
-- Name: ChargeDispute ChargeDispute_resolved_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ChargeDispute"
    ADD CONSTRAINT "ChargeDispute_resolved_by_user_id_fkey" FOREIGN KEY (resolved_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: Charge Charge_created_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Charge"
    ADD CONSTRAINT "Charge_created_by_user_id_fkey" FOREIGN KEY (created_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: Charge Charge_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Charge"
    ADD CONSTRAINT "Charge_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: Charge Charge_transaction_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Charge"
    ADD CONSTRAINT "Charge_transaction_id_fkey" FOREIGN KEY (transaction_id) REFERENCES public."OnboardTransaction"(transaction_id) DEFERRABLE;


--
-- Name: CheckinStep CheckinStep_checked_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CheckinStep"
    ADD CONSTRAINT "CheckinStep_checked_by_user_id_fkey" FOREIGN KEY (checked_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: CheckinStep CheckinStep_cruise_checkin_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CheckinStep"
    ADD CONSTRAINT "CheckinStep_cruise_checkin_id_fkey" FOREIGN KEY (cruise_checkin_id) REFERENCES public."CruiseCheckin"(cruise_checkin_id) DEFERRABLE;


--
-- Name: CommercialPolicyCatalog CommercialPolicyCatalog_approved_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CommercialPolicyCatalog"
    ADD CONSTRAINT "CommercialPolicyCatalog_approved_by_fkey" FOREIGN KEY (approved_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseCheckin CruiseCheckin_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckin"
    ADD CONSTRAINT "CruiseCheckin_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: CruiseCheckout CruiseCheckout_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckout"
    ADD CONSTRAINT "CruiseCheckout_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: CruiseCheckout CruiseCheckout_exit_verified_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckout"
    ADD CONSTRAINT "CruiseCheckout_exit_verified_by_user_id_fkey" FOREIGN KEY (exit_verified_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: CruiseCheckout CruiseCheckout_final_settlement_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseCheckout"
    ADD CONSTRAINT "CruiseCheckout_final_settlement_id_fkey" FOREIGN KEY (final_settlement_id) REFERENCES public."FinalSettlement"(final_settlement_id) DEFERRABLE;


--
-- Name: CruiseDestinationVisit CruiseDestinationVisit_cruise_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseDestinationVisit"
    ADD CONSTRAINT "CruiseDestinationVisit_cruise_stop_id_fkey" FOREIGN KEY (cruise_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id);


--
-- Name: CruiseDestinationVisit CruiseDestinationVisit_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseDestinationVisit"
    ADD CONSTRAINT "CruiseDestinationVisit_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: CruiseDestinationVisit CruiseDestinationVisit_source_visit_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseDestinationVisit"
    ADD CONSTRAINT "CruiseDestinationVisit_source_visit_id_fkey" FOREIGN KEY (source_visit_id) REFERENCES public."DestinationVisit"(visit_id);


--
-- Name: CruiseOperatingBudgetReview CruiseOperatingBudgetReview_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseOperatingBudgetReview"
    ADD CONSTRAINT "CruiseOperatingBudgetReview_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseOperatingBudgetReview CruiseOperatingBudgetReview_submitted_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseOperatingBudgetReview"
    ADD CONSTRAINT "CruiseOperatingBudgetReview_submitted_by_fkey" FOREIGN KEY (submitted_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_created_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_created_by_fkey" FOREIGN KEY (created_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_published_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_published_by_fkey" FOREIGN KEY (published_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: CruisePackageAddonOffer CruisePackageAddonOffer_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageAddonOffer"
    ADD CONSTRAINT "CruisePackageAddonOffer_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: CruisePackageLogicalCategory CruisePackageLogicalCategory_origin_template_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageLogicalCategory"
    ADD CONSTRAINT "CruisePackageLogicalCategory_origin_template_id_fkey" FOREIGN KEY (origin_template_id) REFERENCES public."FarePackageTemplate"(template_id);


--
-- Name: CruisePackageLogicalCategory CruisePackageLogicalCategory_source_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageLogicalCategory"
    ADD CONSTRAINT "CruisePackageLogicalCategory_source_ship_id_fkey" FOREIGN KEY (source_ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: CruisePackageVersionCategory CruisePackageVersionCategory_logical_category_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageVersionCategory"
    ADD CONSTRAINT "CruisePackageVersionCategory_logical_category_id_fkey" FOREIGN KEY (logical_category_id) REFERENCES public."CruisePackageLogicalCategory"(logical_category_id);


--
-- Name: CruisePackageVersionCategory CruisePackageVersionCategory_template_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePackageVersionCategory"
    ADD CONSTRAINT "CruisePackageVersionCategory_template_version_id_fkey" FOREIGN KEY (template_version_id) REFERENCES public."FarePackageTemplateVersion"(template_version_id);


--
-- Name: CruisePlanEvent CruisePlanEvent_actor_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanEvent"
    ADD CONSTRAINT "CruisePlanEvent_actor_id_fkey" FOREIGN KEY (actor_id) REFERENCES public."User"(user_id);


--
-- Name: CruisePlanEvent CruisePlanEvent_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanEvent"
    ADD CONSTRAINT "CruisePlanEvent_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruisePlanPackageSelectionItem CruisePlanPackageSelectionIte_price_revision_id_offer_id_t_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanPackageSelectionItem"
    ADD CONSTRAINT "CruisePlanPackageSelectionIte_price_revision_id_offer_id_t_fkey" FOREIGN KEY (price_revision_id, offer_id, template_version_id) REFERENCES public."DepartureFarePackagePrice"(price_revision_id, offer_id, template_version_id);


--
-- Name: CruisePlanPackageSelectionItem CruisePlanPackageSelectionItem_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanPackageSelectionItem"
    ADD CONSTRAINT "CruisePlanPackageSelectionItem_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."CruisePlanPackageSelection"(cruise_id);


--
-- Name: CruisePlanPackageSelection CruisePlanPackageSelection_changed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanPackageSelection"
    ADD CONSTRAINT "CruisePlanPackageSelection_changed_by_fkey" FOREIGN KEY (changed_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePlanPackageSelection CruisePlanPackageSelection_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanPackageSelection"
    ADD CONSTRAINT "CruisePlanPackageSelection_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruisePlanReview CruisePlanReview_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanReview"
    ADD CONSTRAINT "CruisePlanReview_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruisePlanReview CruisePlanReview_ready_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanReview"
    ADD CONSTRAINT "CruisePlanReview_ready_by_fkey" FOREIGN KEY (ready_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePlanReview CruisePlanReview_reviewed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanReview"
    ADD CONSTRAINT "CruisePlanReview_reviewed_by_fkey" FOREIGN KEY (reviewed_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePlanReview CruisePlanReview_submitted_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePlanReview"
    ADD CONSTRAINT "CruisePlanReview_submitted_by_fkey" FOREIGN KEY (submitted_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePreparationEvent CruisePreparationEvent_actor_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePreparationEvent"
    ADD CONSTRAINT "CruisePreparationEvent_actor_id_fkey" FOREIGN KEY (actor_id) REFERENCES public."User"(user_id);


--
-- Name: CruisePreparationEvent CruisePreparationEvent_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePreparationEvent"
    ADD CONSTRAINT "CruisePreparationEvent_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruisePricingEvent CruisePricingEvent_actor_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingEvent"
    ADD CONSTRAINT "CruisePricingEvent_actor_id_fkey" FOREIGN KEY (actor_id) REFERENCES public."User"(user_id);


--
-- Name: CruisePricingEvent CruisePricingEvent_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingEvent"
    ADD CONSTRAINT "CruisePricingEvent_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruisePricingEvent CruisePricingEvent_pricing_policy_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingEvent"
    ADD CONSTRAINT "CruisePricingEvent_pricing_policy_id_fkey" FOREIGN KEY (pricing_policy_id) REFERENCES public."CruisePricingPolicy"(pricing_policy_id);


--
-- Name: CruisePricingMaker CruisePricingMaker_pricing_policy_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingMaker"
    ADD CONSTRAINT "CruisePricingMaker_pricing_policy_id_fkey" FOREIGN KEY (pricing_policy_id) REFERENCES public."CruisePricingPolicy"(pricing_policy_id);


--
-- Name: CruisePricingMaker CruisePricingMaker_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingMaker"
    ADD CONSTRAINT "CruisePricingMaker_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id);


--
-- Name: CruisePricingPolicy CruisePricingPolicy_approved_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingPolicy"
    ADD CONSTRAINT "CruisePricingPolicy_approved_by_fkey" FOREIGN KEY (approved_by) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: CruisePricingPolicy CruisePricingPolicy_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingPolicy"
    ADD CONSTRAINT "CruisePricingPolicy_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruisePricingPolicy CruisePricingPolicy_reviewed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingPolicy"
    ADD CONSTRAINT "CruisePricingPolicy_reviewed_by_fkey" FOREIGN KEY (reviewed_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePricingPolicy CruisePricingPolicy_submitted_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePricingPolicy"
    ADD CONSTRAINT "CruisePricingPolicy_submitted_by_fkey" FOREIGN KEY (submitted_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseRegulation CruiseRegulation_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseRegulation"
    ADD CONSTRAINT "CruiseRegulation_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) DEFERRABLE;


--
-- Name: CruiseRegulation CruiseRegulation_regulation_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseRegulation"
    ADD CONSTRAINT "CruiseRegulation_regulation_id_fkey" FOREIGN KEY (regulation_id) REFERENCES public."OperationalRegulation"(regulation_id) DEFERRABLE;


--
-- Name: CruiseSaleTermsRequest CruiseSaleTermsRequest_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseSaleTermsRequest"
    ADD CONSTRAINT "CruiseSaleTermsRequest_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseSaleTermsRequest CruiseSaleTermsRequest_requested_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseSaleTermsRequest"
    ADD CONSTRAINT "CruiseSaleTermsRequest_requested_by_fkey" FOREIGN KEY (requested_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseServiceLocationRequest CruiseServiceLocationRequest_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseServiceLocationRequest CruiseServiceLocationRequest_deck_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_deck_id_fkey" FOREIGN KEY (deck_id) REFERENCES public."Deck"(deck_id);


--
-- Name: CruiseServiceLocationRequest CruiseServiceLocationRequest_requested_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_requested_by_fkey" FOREIGN KEY (requested_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseServiceLocationRequest CruiseServiceLocationRequest_reviewed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_reviewed_by_fkey" FOREIGN KEY (reviewed_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseServiceLocationRequest CruiseServiceLocationRequest_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseServiceLocationRequest"
    ADD CONSTRAINT "CruiseServiceLocationRequest_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_assigned_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_assigned_by_fkey" FOREIGN KEY (assigned_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_cruise_staff_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_cruise_staff_id_fkey" FOREIGN KEY (cruise_staff_id) REFERENCES public."CruiseStaff"(cruise_staff_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_ended_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_ended_by_fkey" FOREIGN KEY (ended_by) REFERENCES public."User"(user_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: CruiseStaffDuty CruiseStaffDuty_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaffDuty"
    ADD CONSTRAINT "CruiseStaffDuty_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: CruiseStop CruiseStop_arrival_itinerary_day_id_itinerary_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_arrival_itinerary_day_id_itinerary_id_fkey" FOREIGN KEY (arrival_itinerary_day_id, itinerary_id) REFERENCES public."ItineraryDay"(itinerary_day_id, itinerary_id) DEFERRABLE;


--
-- Name: CruiseStop CruiseStop_departure_itinerary_day_id_itinerary_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_departure_itinerary_day_id_itinerary_id_fkey" FOREIGN KEY (departure_itinerary_day_id, itinerary_id) REFERENCES public."ItineraryDay"(itinerary_day_id, itinerary_id) DEFERRABLE;


--
-- Name: CruiseStop CruiseStop_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id) DEFERRABLE;


--
-- Name: CruiseStop CruiseStop_itinerary_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_itinerary_id_fkey" FOREIGN KEY (itinerary_id) REFERENCES public."Itinerary"(itinerary_id) DEFERRABLE;


--
-- Name: CruiseStop CruiseStop_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_port_id_fkey" FOREIGN KEY (port_id) REFERENCES public."Port"(port_id) DEFERRABLE;


--
-- Name: CruiseStop CruiseStop_source_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_source_stop_id_fkey" FOREIGN KEY (source_stop_id) REFERENCES public."TripPlanStop"(stop_id);


--
-- Name: CruiseStop CruiseStop_substituted_by_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStop"
    ADD CONSTRAINT "CruiseStop_substituted_by_stop_id_fkey" FOREIGN KEY (substituted_by_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id) DEFERRABLE;


--
-- Name: CruiseWorkHandoff CruiseWorkHandoff_assignee_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseWorkHandoff"
    ADD CONSTRAINT "CruiseWorkHandoff_assignee_id_fkey" FOREIGN KEY (assignee_id) REFERENCES public."User"(user_id);


--
-- Name: CruiseWorkHandoff CruiseWorkHandoff_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseWorkHandoff"
    ADD CONSTRAINT "CruiseWorkHandoff_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseWorkHandoff CruiseWorkHandoff_requested_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseWorkHandoff"
    ADD CONSTRAINT "CruiseWorkHandoff_requested_by_fkey" FOREIGN KEY (requested_by) REFERENCES public."User"(user_id);


--
-- Name: Cruise Cruise_completion_actor_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_completion_actor_id_fkey" FOREIGN KEY (completion_actor_id) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: Cruise Cruise_departure_actor_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_departure_actor_id_fkey" FOREIGN KEY (departure_actor_id) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: Cruise Cruise_departure_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_departure_port_id_fkey" FOREIGN KEY (departure_port_id) REFERENCES public."Port"(port_id) DEFERRABLE;


--
-- Name: Cruise Cruise_opened_for_sale_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_opened_for_sale_by_fkey" FOREIGN KEY (opened_for_sale_by) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: Cruise Cruise_preparation_coordinator_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_preparation_coordinator_id_fkey" FOREIGN KEY (preparation_coordinator_id) REFERENCES public."User"(user_id);


--
-- Name: Cruise Cruise_return_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_return_port_id_fkey" FOREIGN KEY (return_port_id) REFERENCES public."Port"(port_id) DEFERRABLE;


--
-- Name: Cruise Cruise_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id) DEFERRABLE;


--
-- Name: Cruise Cruise_source_trip_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_source_trip_id_fkey" FOREIGN KEY (source_trip_id) REFERENCES public."Trip"(trip_id);


--
-- Name: Cruise Cruise_source_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT "Cruise_source_version_id_fkey" FOREIGN KEY (source_version_id) REFERENCES public."TripScheduleVersion"(version_id);


--
-- Name: DeckServiceAssignment DeckServiceAssignment_deck_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DeckServiceAssignment"
    ADD CONSTRAINT "DeckServiceAssignment_deck_id_fkey" FOREIGN KEY (deck_id) REFERENCES public."Deck"(deck_id);


--
-- Name: DeckServiceAssignment DeckServiceAssignment_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DeckServiceAssignment"
    ADD CONSTRAINT "DeckServiceAssignment_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: Deck Deck_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Deck"
    ADD CONSTRAINT "Deck_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id) DEFERRABLE;


--
-- Name: DepartureFarePackageBenefit DepartureFarePackageBenefit_benefit_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackageBenefit"
    ADD CONSTRAINT "DepartureFarePackageBenefit_benefit_id_fkey" FOREIGN KEY (benefit_id) REFERENCES public."FarePackageBenefit"(benefit_id);


--
-- Name: DepartureFarePackageBenefit DepartureFarePackageBenefit_offer_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackageBenefit"
    ADD CONSTRAINT "DepartureFarePackageBenefit_offer_id_fkey" FOREIGN KEY (offer_id) REFERENCES public."DepartureFarePackage"(offer_id);


--
-- Name: DepartureFarePackageBenefit DepartureFarePackageBenefit_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackageBenefit"
    ADD CONSTRAINT "DepartureFarePackageBenefit_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: DepartureFarePackageBenefit DepartureFarePackageBenefit_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackageBenefit"
    ADD CONSTRAINT "DepartureFarePackageBenefit_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: DepartureFarePackageBenefit DepartureFarePackageBenefit_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackageBenefit"
    ADD CONSTRAINT "DepartureFarePackageBenefit_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: DepartureFarePackagePrice DepartureFarePackagePrice_offer_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackagePrice"
    ADD CONSTRAINT "DepartureFarePackagePrice_offer_id_fkey" FOREIGN KEY (offer_id) REFERENCES public."DepartureFarePackage"(offer_id);


--
-- Name: DepartureFarePackagePrice DepartureFarePackagePrice_template_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackagePrice"
    ADD CONSTRAINT "DepartureFarePackagePrice_template_version_id_fkey" FOREIGN KEY (template_version_id) REFERENCES public."FarePackageTemplateVersion"(template_version_id);


--
-- Name: DepartureFarePackage DepartureFarePackage_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackage"
    ADD CONSTRAINT "DepartureFarePackage_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: DepartureFarePackage DepartureFarePackage_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackage"
    ADD CONSTRAINT "DepartureFarePackage_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: DepartureFarePackage DepartureFarePackage_template_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackage"
    ADD CONSTRAINT "DepartureFarePackage_template_version_id_fkey" FOREIGN KEY (template_version_id) REFERENCES public."FarePackageTemplateVersion"(template_version_id);


--
-- Name: DepartureSaleTerms DepartureSaleTerms_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureSaleTerms"
    ADD CONSTRAINT "DepartureSaleTerms_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: DepartureSaleTerms DepartureSaleTerms_reviewed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureSaleTerms"
    ADD CONSTRAINT "DepartureSaleTerms_reviewed_by_fkey" FOREIGN KEY (reviewed_by) REFERENCES public."User"(user_id);


--
-- Name: DepartureSaleTerms DepartureSaleTerms_submitted_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureSaleTerms"
    ADD CONSTRAINT "DepartureSaleTerms_submitted_by_fkey" FOREIGN KEY (submitted_by) REFERENCES public."User"(user_id);


--
-- Name: DestinationVisit DestinationVisit_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DestinationVisit"
    ADD CONSTRAINT "DestinationVisit_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: DestinationVisit DestinationVisit_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DestinationVisit"
    ADD CONSTRAINT "DestinationVisit_stop_id_fkey" FOREIGN KEY (stop_id) REFERENCES public."TripPlanStop"(stop_id);


--
-- Name: EmployeeActivationOutbox EmployeeActivationOutbox_employee_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeActivationOutbox"
    ADD CONSTRAINT "EmployeeActivationOutbox_employee_id_fkey" FOREIGN KEY (employee_id) REFERENCES public."Employee"(employee_id);


--
-- Name: EmployeeActivationOutbox EmployeeActivationOutbox_last_retry_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeActivationOutbox"
    ADD CONSTRAINT "EmployeeActivationOutbox_last_retry_by_fkey" FOREIGN KEY (last_retry_by) REFERENCES public."User"(user_id);


--
-- Name: EmployeeImportBatch EmployeeImportBatch_confirmed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeImportBatch"
    ADD CONSTRAINT "EmployeeImportBatch_confirmed_by_fkey" FOREIGN KEY (confirmed_by) REFERENCES public."User"(user_id);


--
-- Name: EmployeeImportBatch EmployeeImportBatch_created_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeImportBatch"
    ADD CONSTRAINT "EmployeeImportBatch_created_by_fkey" FOREIGN KEY (created_by) REFERENCES public."User"(user_id);


--
-- Name: EmployeeImportRow EmployeeImportRow_batch_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeImportRow"
    ADD CONSTRAINT "EmployeeImportRow_batch_id_fkey" FOREIGN KEY (batch_id) REFERENCES public."EmployeeImportBatch"(batch_id);


--
-- Name: EmployeeImportRow EmployeeImportRow_employee_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."EmployeeImportRow"
    ADD CONSTRAINT "EmployeeImportRow_employee_id_fkey" FOREIGN KEY (employee_id) REFERENCES public."Employee"(employee_id);


--
-- Name: Employee Employee_created_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Employee"
    ADD CONSTRAINT "Employee_created_by_fkey" FOREIGN KEY (created_by) REFERENCES public."User"(user_id);


--
-- Name: Employee Employee_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Employee"
    ADD CONSTRAINT "Employee_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id);


--
-- Name: FarePackageBenefit FarePackageBenefit_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageBenefit"
    ADD CONSTRAINT "FarePackageBenefit_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: FarePackageBenefit FarePackageBenefit_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageBenefit"
    ADD CONSTRAINT "FarePackageBenefit_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: FarePackageBenefit FarePackageBenefit_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageBenefit"
    ADD CONSTRAINT "FarePackageBenefit_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: FarePackageBenefit FarePackageBenefit_template_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageBenefit"
    ADD CONSTRAINT "FarePackageBenefit_template_version_id_fkey" FOREIGN KEY (template_version_id) REFERENCES public."FarePackageTemplateVersion"(template_version_id);


--
-- Name: FarePackageTemplateVersion FarePackageTemplateVersion_source_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageTemplateVersion"
    ADD CONSTRAINT "FarePackageTemplateVersion_source_ship_id_fkey" FOREIGN KEY (source_ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: FarePackageTemplateVersion FarePackageTemplateVersion_template_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FarePackageTemplateVersion"
    ADD CONSTRAINT "FarePackageTemplateVersion_template_id_fkey" FOREIGN KEY (template_id) REFERENCES public."FarePackageTemplate"(template_id);


--
-- Name: Feedback Feedback_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Feedback"
    ADD CONSTRAINT "Feedback_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: Feedback Feedback_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Feedback"
    ADD CONSTRAINT "Feedback_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: Feedback Feedback_registration_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Feedback"
    ADD CONSTRAINT "Feedback_registration_id_fkey" FOREIGN KEY (registration_id) REFERENCES public."Registration"(registration_id) DEFERRABLE;


--
-- Name: Feedback Feedback_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Feedback"
    ADD CONSTRAINT "Feedback_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id) DEFERRABLE;


--
-- Name: FinalSettlement FinalSettlement_final_invoice_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FinalSettlement"
    ADD CONSTRAINT "FinalSettlement_final_invoice_id_fkey" FOREIGN KEY (final_invoice_id) REFERENCES public."Invoice"(invoice_id) DEFERRABLE;


--
-- Name: FinalSettlement FinalSettlement_handled_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FinalSettlement"
    ADD CONSTRAINT "FinalSettlement_handled_by_user_id_fkey" FOREIGN KEY (handled_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: FinalSettlement FinalSettlement_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."FinalSettlement"
    ADD CONSTRAINT "FinalSettlement_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) DEFERRABLE;


--
-- Name: GangwayEvent GangwayEvent_cruise_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GangwayEvent"
    ADD CONSTRAINT "GangwayEvent_cruise_stop_id_fkey" FOREIGN KEY (cruise_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id) DEFERRABLE;


--
-- Name: GangwayEvent GangwayEvent_passenger_identifier_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GangwayEvent"
    ADD CONSTRAINT "GangwayEvent_passenger_identifier_id_fkey" FOREIGN KEY (passenger_identifier_id) REFERENCES public."PassengerIdentifier"(passenger_identifier_id) DEFERRABLE;


--
-- Name: GuidanceSessionParticipant GuidanceSessionParticipant_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSessionParticipant"
    ADD CONSTRAINT "GuidanceSessionParticipant_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: GuidanceSessionParticipant GuidanceSessionParticipant_guidance_session_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSessionParticipant"
    ADD CONSTRAINT "GuidanceSessionParticipant_guidance_session_id_fkey" FOREIGN KEY (guidance_session_id) REFERENCES public."GuidanceSession"(guidance_session_id) DEFERRABLE;


--
-- Name: GuidanceSession GuidanceSession_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSession"
    ADD CONSTRAINT "GuidanceSession_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) DEFERRABLE;


--
-- Name: GuidanceSession GuidanceSession_instructor_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSession"
    ADD CONSTRAINT "GuidanceSession_instructor_user_id_fkey" FOREIGN KEY (instructor_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: GuidanceSession GuidanceSession_published_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."GuidanceSession"
    ADD CONSTRAINT "GuidanceSession_published_by_fkey" FOREIGN KEY (published_by) REFERENCES public."User"(user_id);


--
-- Name: ImpactNotificationOutbox ImpactNotificationOutbox_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT "ImpactNotificationOutbox_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) ON DELETE CASCADE;


--
-- Name: ImpactNotificationOutbox ImpactNotificationOutbox_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT "ImpactNotificationOutbox_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: ImpactNotificationOutbox ImpactNotificationOutbox_notification_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT "ImpactNotificationOutbox_notification_id_fkey" FOREIGN KEY (notification_id) REFERENCES public."Notification"(notification_id);


--
-- Name: ImpactNotificationOutbox ImpactNotificationOutbox_recipient_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT "ImpactNotificationOutbox_recipient_user_id_fkey" FOREIGN KEY (recipient_user_id) REFERENCES public."User"(user_id) ON DELETE CASCADE;


--
-- Name: ImpactNotificationOutbox ImpactNotificationOutbox_task_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ImpactNotificationOutbox"
    ADD CONSTRAINT "ImpactNotificationOutbox_task_id_fkey" FOREIGN KEY (task_id) REFERENCES public."CruiseImpactTask"(task_id) ON DELETE SET NULL;


--
-- Name: Installment Installment_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Installment"
    ADD CONSTRAINT "Installment_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) DEFERRABLE;


--
-- Name: InvoiceLine InvoiceLine_invoice_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."InvoiceLine"
    ADD CONSTRAINT "InvoiceLine_invoice_id_fkey" FOREIGN KEY (invoice_id) REFERENCES public."Invoice"(invoice_id) DEFERRABLE;


--
-- Name: InvoiceLine InvoiceLine_source_charge_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."InvoiceLine"
    ADD CONSTRAINT "InvoiceLine_source_charge_id_fkey" FOREIGN KEY (source_charge_id) REFERENCES public."Charge"(charge_id) DEFERRABLE;


--
-- Name: Invoice Invoice_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Invoice"
    ADD CONSTRAINT "Invoice_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) DEFERRABLE;


--
-- Name: Invoice Invoice_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Invoice"
    ADD CONSTRAINT "Invoice_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) DEFERRABLE;


--
-- Name: ItineraryChangeHistory ItineraryChangeHistory_changed_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ItineraryChangeHistory"
    ADD CONSTRAINT "ItineraryChangeHistory_changed_by_user_id_fkey" FOREIGN KEY (changed_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: ItineraryChangeHistory ItineraryChangeHistory_cruise_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ItineraryChangeHistory"
    ADD CONSTRAINT "ItineraryChangeHistory_cruise_stop_id_fkey" FOREIGN KEY (cruise_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id) DEFERRABLE;


--
-- Name: ItineraryChangeHistory ItineraryChangeHistory_itinerary_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ItineraryChangeHistory"
    ADD CONSTRAINT "ItineraryChangeHistory_itinerary_id_fkey" FOREIGN KEY (itinerary_id) REFERENCES public."Itinerary"(itinerary_id) DEFERRABLE;


--
-- Name: ItineraryDay ItineraryDay_itinerary_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ItineraryDay"
    ADD CONSTRAINT "ItineraryDay_itinerary_id_fkey" FOREIGN KEY (itinerary_id) REFERENCES public."Itinerary"(itinerary_id) DEFERRABLE;


--
-- Name: Itinerary Itinerary_approved_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Itinerary"
    ADD CONSTRAINT "Itinerary_approved_by_user_id_fkey" FOREIGN KEY (approved_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: Itinerary Itinerary_created_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Itinerary"
    ADD CONSTRAINT "Itinerary_created_by_user_id_fkey" FOREIGN KEY (created_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: Itinerary Itinerary_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Itinerary"
    ADD CONSTRAINT "Itinerary_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) DEFERRABLE;


--
-- Name: LocationDevice LocationDevice_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationDevice"
    ADD CONSTRAINT "LocationDevice_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: ModelImportIssue ModelImportIssue_model_import_job_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ModelImportIssue"
    ADD CONSTRAINT "ModelImportIssue_model_import_job_id_fkey" FOREIGN KEY (model_import_job_id) REFERENCES public."ModelImportJob"(model_import_job_id) ON DELETE CASCADE;


--
-- Name: ModelImportJob ModelImportJob_ship_model_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ModelImportJob"
    ADD CONSTRAINT "ModelImportJob_ship_model_id_fkey" FOREIGN KEY (ship_model_id) REFERENCES public."ShipModel"(ship_model_id);


--
-- Name: Notification Notification_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Notification"
    ADD CONSTRAINT "Notification_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: Notification Notification_recipient_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Notification"
    ADD CONSTRAINT "Notification_recipient_user_id_fkey" FOREIGN KEY (recipient_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: OfflineSyncLog OfflineSyncLog_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OfflineSyncLog"
    ADD CONSTRAINT "OfflineSyncLog_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) ON DELETE SET NULL;


--
-- Name: OfflineSyncLog OfflineSyncLog_pos_terminal_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OfflineSyncLog"
    ADD CONSTRAINT "OfflineSyncLog_pos_terminal_id_fkey" FOREIGN KEY (pos_terminal_id) REFERENCES public."PosTerminal"(terminal_id);


--
-- Name: OfflineSyncLog OfflineSyncLog_transaction_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OfflineSyncLog"
    ADD CONSTRAINT "OfflineSyncLog_transaction_id_fkey" FOREIGN KEY (transaction_id) REFERENCES public."OnboardTransaction"(transaction_id) ON DELETE SET NULL;


--
-- Name: OnboardAccountMember OnboardAccountMember_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAccountMember"
    ADD CONSTRAINT "OnboardAccountMember_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) DEFERRABLE;


--
-- Name: OnboardAccountMember OnboardAccountMember_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAccountMember"
    ADD CONSTRAINT "OnboardAccountMember_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: OnboardAccount OnboardAccount_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAccount"
    ADD CONSTRAINT "OnboardAccount_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) DEFERRABLE;


--
-- Name: OnboardAccount OnboardAccount_primary_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAccount"
    ADD CONSTRAINT "OnboardAccount_primary_passenger_id_fkey" FOREIGN KEY (primary_passenger_id) REFERENCES public."Passenger"(passenger_id);


--
-- Name: OnboardActivity OnboardActivity_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: OnboardActivity OnboardActivity_cabin_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_cabin_id_fkey" FOREIGN KEY (cabin_id) REFERENCES public."Cabin"(cabin_id);


--
-- Name: OnboardActivity OnboardActivity_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) DEFERRABLE;


--
-- Name: OnboardActivity OnboardActivity_deck_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_deck_id_fkey" FOREIGN KEY (deck_id) REFERENCES public."Deck"(deck_id);


--
-- Name: OnboardActivity OnboardActivity_responsible_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_responsible_user_id_fkey" FOREIGN KEY (responsible_user_id) REFERENCES public."User"(user_id);


--
-- Name: OnboardActivity OnboardActivity_source_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardActivity"
    ADD CONSTRAINT "OnboardActivity_source_activity_id_fkey" FOREIGN KEY (source_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: OnboardAllowanceChange OnboardAllowanceChange_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAllowanceChange"
    ADD CONSTRAINT "OnboardAllowanceChange_actor_user_id_fkey" FOREIGN KEY (actor_user_id) REFERENCES public."User"(user_id);


--
-- Name: OnboardAllowanceChange OnboardAllowanceChange_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardAllowanceChange"
    ADD CONSTRAINT "OnboardAllowanceChange_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id);


--
-- Name: OnboardTransaction OnboardTransaction_created_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardTransaction"
    ADD CONSTRAINT "OnboardTransaction_created_by_user_id_fkey" FOREIGN KEY (created_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: OnboardTransaction OnboardTransaction_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardTransaction"
    ADD CONSTRAINT "OnboardTransaction_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) DEFERRABLE;


--
-- Name: OnboardTransaction OnboardTransaction_original_transaction_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardTransaction"
    ADD CONSTRAINT "OnboardTransaction_original_transaction_id_fkey" FOREIGN KEY (original_transaction_id) REFERENCES public."OnboardTransaction"(transaction_id) DEFERRABLE;


--
-- Name: OnboardTransaction OnboardTransaction_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardTransaction"
    ADD CONSTRAINT "OnboardTransaction_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: OnboardTransaction OnboardTransaction_pos_terminal_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OnboardTransaction"
    ADD CONSTRAINT "OnboardTransaction_pos_terminal_id_fkey" FOREIGN KEY (pos_terminal_id) REFERENCES public."PosTerminal"(terminal_id);


--
-- Name: OperationalIssue OperationalIssue_assigned_to_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_assigned_to_fkey" FOREIGN KEY (assigned_to) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: OperationalIssue OperationalIssue_cabin_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_cabin_id_ship_id_fkey" FOREIGN KEY (cabin_id, ship_id) REFERENCES public."Cabin"(cabin_id, ship_id) DEFERRABLE;


--
-- Name: OperationalIssue OperationalIssue_cruise_id_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_cruise_id_ship_id_fkey" FOREIGN KEY (cruise_id, ship_id) REFERENCES public."Cruise"(cruise_id, ship_id) DEFERRABLE;


--
-- Name: OperationalIssue OperationalIssue_reported_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_reported_by_fkey" FOREIGN KEY (reported_by) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: OperationalIssue OperationalIssue_resolved_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_resolved_by_fkey" FOREIGN KEY (resolved_by) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: OperationalIssue OperationalIssue_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT "OperationalIssue_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id) DEFERRABLE;


--
-- Name: OperationalRegulation OperationalRegulation_owning_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalRegulation"
    ADD CONSTRAINT "OperationalRegulation_owning_cruise_id_fkey" FOREIGN KEY (owning_cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: OperationalSeedTour OperationalSeedTour_reviewed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedTour"
    ADD CONSTRAINT "OperationalSeedTour_reviewed_by_fkey" FOREIGN KEY (reviewed_by) REFERENCES public."User"(user_id);


--
-- Name: OperationalSeedTour OperationalSeedTour_verified_cruise_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedTour"
    ADD CONSTRAINT "OperationalSeedTour_verified_cruise_stop_id_fkey" FOREIGN KEY (verified_cruise_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id);


--
-- Name: OperationalSeedTour OperationalSeedTour_verified_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedTour"
    ADD CONSTRAINT "OperationalSeedTour_verified_destination_id_fkey" FOREIGN KEY (verified_destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: OperationalSeedTour OperationalSeedTour_verified_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedTour"
    ADD CONSTRAINT "OperationalSeedTour_verified_port_id_fkey" FOREIGN KEY (verified_port_id) REFERENCES public."Port"(port_id);


--
-- Name: OperationalSeedTour OperationalSeedTour_verified_supplier_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalSeedTour"
    ADD CONSTRAINT "OperationalSeedTour_verified_supplier_id_fkey" FOREIGN KEY (verified_supplier_id) REFERENCES public."Supplier"(supplier_id);


--
-- Name: PackageEntitlement PackageEntitlement_service_category_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PackageEntitlement"
    ADD CONSTRAINT "PackageEntitlement_service_category_id_fkey" FOREIGN KEY (service_category_id) REFERENCES public."ServiceCategory"(service_category_id);


--
-- Name: PackageEntitlement PackageEntitlement_tour_package_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PackageEntitlement"
    ADD CONSTRAINT "PackageEntitlement_tour_package_id_fkey" FOREIGN KEY (tour_package_id) REFERENCES public."TourPackage"(tour_package_id) ON DELETE CASCADE;


--
-- Name: Participation Participation_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Participation"
    ADD CONSTRAINT "Participation_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id) DEFERRABLE;


--
-- Name: Participation Participation_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Participation"
    ADD CONSTRAINT "Participation_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: Participation Participation_registration_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Participation"
    ADD CONSTRAINT "Participation_registration_id_fkey" FOREIGN KEY (registration_id) REFERENCES public."Registration"(registration_id) DEFERRABLE;


--
-- Name: Participation Participation_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Participation"
    ADD CONSTRAINT "Participation_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id) DEFERRABLE;


--
-- Name: PassengerBleIdentity PassengerBleIdentity_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerBleIdentity"
    ADD CONSTRAINT "PassengerBleIdentity_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id);


--
-- Name: PassengerBleIdentity PassengerBleIdentity_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerBleIdentity"
    ADD CONSTRAINT "PassengerBleIdentity_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: PassengerCardClaim PassengerCardClaim_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerCardClaim"
    ADD CONSTRAINT "PassengerCardClaim_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id);


--
-- Name: PassengerIdentifier PassengerIdentifier_cruise_checkin_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerIdentifier"
    ADD CONSTRAINT "PassengerIdentifier_cruise_checkin_id_fkey" FOREIGN KEY (cruise_checkin_id) REFERENCES public."CruiseCheckin"(cruise_checkin_id) DEFERRABLE;


--
-- Name: PassengerIdentifier PassengerIdentifier_previous_identifier_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerIdentifier"
    ADD CONSTRAINT "PassengerIdentifier_previous_identifier_id_fkey" FOREIGN KEY (previous_identifier_id) REFERENCES public."PassengerIdentifier"(passenger_identifier_id) DEFERRABLE;


--
-- Name: PassengerNfcCard PassengerNfcCard_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerNfcCard"
    ADD CONSTRAINT "PassengerNfcCard_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id);


--
-- Name: PassengerNfcCard PassengerNfcCard_confirmed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerNfcCard"
    ADD CONSTRAINT "PassengerNfcCard_confirmed_by_fkey" FOREIGN KEY (confirmed_by) REFERENCES public."User"(user_id);


--
-- Name: PassengerNfcCard PassengerNfcCard_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PassengerNfcCard"
    ADD CONSTRAINT "PassengerNfcCard_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: Passenger Passenger_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Passenger"
    ADD CONSTRAINT "Passenger_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: PaymentAttempt PaymentAttempt_payment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PaymentAttempt"
    ADD CONSTRAINT "PaymentAttempt_payment_id_fkey" FOREIGN KEY (payment_id) REFERENCES public."Payment"(payment_id) ON DELETE CASCADE;


--
-- Name: PaymentWebhookEvent PaymentWebhookEvent_payment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PaymentWebhookEvent"
    ADD CONSTRAINT "PaymentWebhookEvent_payment_id_fkey" FOREIGN KEY (payment_id) REFERENCES public."Payment"(payment_id) ON DELETE SET NULL;


--
-- Name: Payment Payment_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) DEFERRABLE;


--
-- Name: Payment Payment_final_settlement_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_final_settlement_id_fkey" FOREIGN KEY (final_settlement_id) REFERENCES public."FinalSettlement"(final_settlement_id) DEFERRABLE;


--
-- Name: Payment Payment_installment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_installment_id_fkey" FOREIGN KEY (installment_id) REFERENCES public."Installment"(installment_id) DEFERRABLE;


--
-- Name: Payment Payment_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id) DEFERRABLE;


--
-- Name: Payment Payment_parent_operation_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_parent_operation_id_fkey" FOREIGN KEY (parent_operation_id) REFERENCES public."Payment"(payment_id) DEFERRABLE;


--
-- Name: Payment Payment_registered_payment_method_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_registered_payment_method_id_fkey" FOREIGN KEY (registered_payment_method_id) REFERENCES public."RegisteredPaymentMethod"(payment_method_id);


--
-- Name: Payment Payment_retry_of_payment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Payment"
    ADD CONSTRAINT "Payment_retry_of_payment_id_fkey" FOREIGN KEY (retry_of_payment_id) REFERENCES public."Payment"(payment_id) DEFERRABLE;


--
-- Name: PortCallWindowException PortCallWindowException_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortCallWindowException"
    ADD CONSTRAINT "PortCallWindowException_port_id_fkey" FOREIGN KEY (port_id) REFERENCES public."Port"(port_id);


--
-- Name: PortCallWindowException PortCallWindowException_verified_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortCallWindowException"
    ADD CONSTRAINT "PortCallWindowException_verified_by_fkey" FOREIGN KEY (verified_by) REFERENCES public."User"(user_id);


--
-- Name: PortCallWindow PortCallWindow_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortCallWindow"
    ADD CONSTRAINT "PortCallWindow_port_id_fkey" FOREIGN KEY (port_id) REFERENCES public."Port"(port_id);


--
-- Name: PortCallWindow PortCallWindow_verified_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortCallWindow"
    ADD CONSTRAINT "PortCallWindow_verified_by_fkey" FOREIGN KEY (verified_by) REFERENCES public."User"(user_id);


--
-- Name: PortDestinationAccess PortDestinationAccess_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortDestinationAccess"
    ADD CONSTRAINT "PortDestinationAccess_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id) ON DELETE RESTRICT;


--
-- Name: PortDestinationAccess PortDestinationAccess_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PortDestinationAccess"
    ADD CONSTRAINT "PortDestinationAccess_port_id_fkey" FOREIGN KEY (port_id) REFERENCES public."Port"(port_id) ON DELETE RESTRICT;


--
-- Name: PosAreaActivityPermission PosAreaActivityPermission_area_object_id_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosAreaActivityPermission"
    ADD CONSTRAINT "PosAreaActivityPermission_area_object_id_activity_id_fkey" FOREIGN KEY (area_object_id, activity_id) REFERENCES public."AreaActivityAssignment"(area_object_id, activity_id) ON DELETE CASCADE;


--
-- Name: PosAreaActivityPermission PosAreaActivityPermission_terminal_id_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosAreaActivityPermission"
    ADD CONSTRAINT "PosAreaActivityPermission_terminal_id_area_object_id_fkey" FOREIGN KEY (terminal_id, area_object_id) REFERENCES public."PosTerminalArea"(terminal_id, area_object_id);


--
-- Name: PosAreaServicePermission PosAreaServicePermission_area_object_id_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosAreaServicePermission"
    ADD CONSTRAINT "PosAreaServicePermission_area_object_id_service_id_fkey" FOREIGN KEY (area_object_id, service_id) REFERENCES public."AreaServiceAssignment"(area_object_id, service_id) ON DELETE CASCADE;


--
-- Name: PosAreaServicePermission PosAreaServicePermission_terminal_id_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosAreaServicePermission"
    ADD CONSTRAINT "PosAreaServicePermission_terminal_id_area_object_id_fkey" FOREIGN KEY (terminal_id, area_object_id) REFERENCES public."PosTerminalArea"(terminal_id, area_object_id);


--
-- Name: PosSale PosSale_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: PosSale PosSale_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id);


--
-- Name: PosSale PosSale_charge_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_charge_id_fkey" FOREIGN KEY (charge_id) REFERENCES public."Charge"(charge_id);


--
-- Name: PosSale PosSale_created_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_created_by_user_id_fkey" FOREIGN KEY (created_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: PosSale PosSale_onboard_account_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_onboard_account_id_fkey" FOREIGN KEY (onboard_account_id) REFERENCES public."OnboardAccount"(onboard_account_id);


--
-- Name: PosSale PosSale_reversal_transaction_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_reversal_transaction_id_fkey" FOREIGN KEY (reversal_transaction_id) REFERENCES public."OnboardTransaction"(transaction_id);


--
-- Name: PosSale PosSale_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: PosSale PosSale_service_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_service_request_id_fkey" FOREIGN KEY (service_request_id) REFERENCES public."ServiceRequest"(service_request_id);


--
-- Name: PosSale PosSale_terminal_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSale"
    ADD CONSTRAINT "PosSale_terminal_id_fkey" FOREIGN KEY (terminal_id) REFERENCES public."PosTerminal"(terminal_id);


--
-- Name: PosSession PosSession_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSession"
    ADD CONSTRAINT "PosSession_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: PosSession PosSession_area_staff_assignment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSession"
    ADD CONSTRAINT "PosSession_area_staff_assignment_id_fkey" FOREIGN KEY (area_staff_assignment_id) REFERENCES public."AreaStaffAssignment"(assignment_id);


--
-- Name: PosSession PosSession_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSession"
    ADD CONSTRAINT "PosSession_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: PosSession PosSession_terminal_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSession"
    ADD CONSTRAINT "PosSession_terminal_id_fkey" FOREIGN KEY (terminal_id) REFERENCES public."PosTerminal"(terminal_id);


--
-- Name: PosSession PosSession_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosSession"
    ADD CONSTRAINT "PosSession_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id);


--
-- Name: PosTerminalArea PosTerminalArea_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminalArea"
    ADD CONSTRAINT "PosTerminalArea_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: PosTerminalArea PosTerminalArea_terminal_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminalArea"
    ADD CONSTRAINT "PosTerminalArea_terminal_id_fkey" FOREIGN KEY (terminal_id) REFERENCES public."PosTerminal"(terminal_id);


--
-- Name: PosTerminal PosTerminal_area_object_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminal"
    ADD CONSTRAINT "PosTerminal_area_object_id_fkey" FOREIGN KEY (area_object_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: PosTerminal PosTerminal_device_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminal"
    ADD CONSTRAINT "PosTerminal_device_user_id_fkey" FOREIGN KEY (device_user_id) REFERENCES public."User"(user_id);


--
-- Name: PosTerminal PosTerminal_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."PosTerminal"
    ADD CONSTRAINT "PosTerminal_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: RefundLine RefundLine_invoice_line_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RefundLine"
    ADD CONSTRAINT "RefundLine_invoice_line_id_fkey" FOREIGN KEY (invoice_line_id) REFERENCES public."InvoiceLine"(invoice_line_id) DEFERRABLE;


--
-- Name: RefundLine RefundLine_reversal_charge_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RefundLine"
    ADD CONSTRAINT "RefundLine_reversal_charge_id_fkey" FOREIGN KEY (reversal_charge_id) REFERENCES public."Charge"(charge_id) DEFERRABLE;


--
-- Name: Refund Refund_adjustment_invoice_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_adjustment_invoice_id_fkey" FOREIGN KEY (adjustment_invoice_id) REFERENCES public."Invoice"(invoice_id);


--
-- Name: Refund Refund_approved_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_approved_by_user_id_fkey" FOREIGN KEY (approved_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: Refund Refund_final_settlement_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_final_settlement_id_fkey" FOREIGN KEY (final_settlement_id) REFERENCES public."FinalSettlement"(final_settlement_id) DEFERRABLE;


--
-- Name: Refund Refund_original_payment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_original_payment_id_fkey" FOREIGN KEY (original_payment_id) REFERENCES public."Payment"(payment_id) DEFERRABLE;


--
-- Name: Refund Refund_rejected_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Refund"
    ADD CONSTRAINT "Refund_rejected_by_user_id_fkey" FOREIGN KEY (rejected_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: RegisteredPaymentMethod RegisteredPaymentMethod_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RegisteredPaymentMethod"
    ADD CONSTRAINT "RegisteredPaymentMethod_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id);


--
-- Name: Registration Registration_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Registration"
    ADD CONSTRAINT "Registration_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: Registration Registration_fare_benefit_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Registration"
    ADD CONSTRAINT "Registration_fare_benefit_snapshot_id_fkey" FOREIGN KEY (fare_benefit_snapshot_id) REFERENCES public."BookingFareBenefitSnapshot"(snapshot_benefit_id);


--
-- Name: Registration Registration_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Registration"
    ADD CONSTRAINT "Registration_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id) DEFERRABLE;


--
-- Name: Registration Registration_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Registration"
    ADD CONSTRAINT "Registration_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: Registration Registration_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Registration"
    ADD CONSTRAINT "Registration_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id) DEFERRABLE;


--
-- Name: ServiceAdditionalCharge ServiceAdditionalCharge_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceAdditionalCharge"
    ADD CONSTRAINT "ServiceAdditionalCharge_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id);


--
-- Name: ServiceAdditionalCharge ServiceAdditionalCharge_charge_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceAdditionalCharge"
    ADD CONSTRAINT "ServiceAdditionalCharge_charge_id_fkey" FOREIGN KEY (charge_id) REFERENCES public."Charge"(charge_id);


--
-- Name: ServiceAdditionalCharge ServiceAdditionalCharge_service_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceAdditionalCharge"
    ADD CONSTRAINT "ServiceAdditionalCharge_service_request_id_fkey" FOREIGN KEY (service_request_id) REFERENCES public."ServiceRequest"(service_request_id);


--
-- Name: ServiceCategory ServiceCategory_parent_category_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceCategory"
    ADD CONSTRAINT "ServiceCategory_parent_category_id_fkey" FOREIGN KEY (parent_category_id) REFERENCES public."ServiceCategory"(service_category_id);


--
-- Name: ServiceOperationPolicy ServiceOperationPolicy_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceOperationPolicy"
    ADD CONSTRAINT "ServiceOperationPolicy_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id) ON DELETE CASCADE;


--
-- Name: ServiceOperationPolicy ServiceOperationPolicy_updated_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceOperationPolicy"
    ADD CONSTRAINT "ServiceOperationPolicy_updated_by_user_id_fkey" FOREIGN KEY (updated_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: ServiceRequest ServiceRequest_assigned_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_assigned_user_id_fkey" FOREIGN KEY (assigned_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: ServiceRequest ServiceRequest_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_booking_id_fkey" FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) DEFERRABLE;


--
-- Name: ServiceRequest ServiceRequest_booking_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_booking_passenger_id_fkey" FOREIGN KEY (booking_passenger_id) REFERENCES public."BookingPassenger"(booking_passenger_id) DEFERRABLE;


--
-- Name: ServiceRequest ServiceRequest_fare_benefit_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_fare_benefit_snapshot_id_fkey" FOREIGN KEY (fare_benefit_snapshot_id) REFERENCES public."BookingFareBenefitSnapshot"(snapshot_benefit_id);


--
-- Name: ServiceRequest ServiceRequest_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: ServiceRequest ServiceRequest_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id) DEFERRABLE;


--
-- Name: ServiceRequest ServiceRequest_service_schedule_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceRequest"
    ADD CONSTRAINT "ServiceRequest_service_schedule_id_fkey" FOREIGN KEY (service_schedule_id) REFERENCES public."ServiceSchedule"(service_schedule_id);


--
-- Name: ServiceSchedule ServiceSchedule_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: ServiceSchedule ServiceSchedule_cruise_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_cruise_stop_id_fkey" FOREIGN KEY (cruise_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id);


--
-- Name: ServiceSchedule ServiceSchedule_responsible_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_responsible_user_id_fkey" FOREIGN KEY (responsible_user_id) REFERENCES public."User"(user_id);


--
-- Name: ServiceSchedule ServiceSchedule_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: ServiceSchedule ServiceSchedule_supplier_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceSchedule"
    ADD CONSTRAINT "ServiceSchedule_supplier_id_fkey" FOREIGN KEY (supplier_id) REFERENCES public."Supplier"(supplier_id);


--
-- Name: ServiceUsage ServiceUsage_fare_benefit_snapshot_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceUsage"
    ADD CONSTRAINT "ServiceUsage_fare_benefit_snapshot_id_fkey" FOREIGN KEY (fare_benefit_snapshot_id) REFERENCES public."BookingFareBenefitSnapshot"(snapshot_benefit_id);


--
-- Name: ServiceUsage ServiceUsage_recorded_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceUsage"
    ADD CONSTRAINT "ServiceUsage_recorded_by_user_id_fkey" FOREIGN KEY (recorded_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: ServiceUsage ServiceUsage_service_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ServiceUsage"
    ADD CONSTRAINT "ServiceUsage_service_request_id_fkey" FOREIGN KEY (service_request_id) REFERENCES public."ServiceRequest"(service_request_id);


--
-- Name: Service Service_service_category_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Service"
    ADD CONSTRAINT "Service_service_category_id_fkey" FOREIGN KEY (service_category_id) REFERENCES public."ServiceCategory"(service_category_id);


--
-- Name: SettlementItem SettlementItem_final_settlement_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SettlementItem"
    ADD CONSTRAINT "SettlementItem_final_settlement_id_fkey" FOREIGN KEY (final_settlement_id) REFERENCES public."FinalSettlement"(final_settlement_id) ON DELETE CASCADE;


--
-- Name: SettlementItem SettlementItem_source_payment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SettlementItem"
    ADD CONSTRAINT "SettlementItem_source_payment_id_fkey" FOREIGN KEY (source_payment_id) REFERENCES public."Payment"(payment_id);


--
-- Name: SettlementItem SettlementItem_source_transaction_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SettlementItem"
    ADD CONSTRAINT "SettlementItem_source_transaction_id_fkey" FOREIGN KEY (source_transaction_id) REFERENCES public."OnboardTransaction"(transaction_id);


--
-- Name: ShipCruisePackageCabinMappingItem ShipCruisePackageCabinMappingItem_cabin_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMappingItem"
    ADD CONSTRAINT "ShipCruisePackageCabinMappingItem_cabin_id_fkey" FOREIGN KEY (cabin_id) REFERENCES public."Cabin"(cabin_id) ON DELETE SET NULL;


--
-- Name: ShipCruisePackageCabinMappingItem ShipCruisePackageCabinMappingItem_logical_category_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMappingItem"
    ADD CONSTRAINT "ShipCruisePackageCabinMappingItem_logical_category_id_fkey" FOREIGN KEY (logical_category_id) REFERENCES public."CruisePackageLogicalCategory"(logical_category_id);


--
-- Name: ShipCruisePackageCabinMappingItem ShipCruisePackageCabinMappingItem_mapping_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMappingItem"
    ADD CONSTRAINT "ShipCruisePackageCabinMappingItem_mapping_id_fkey" FOREIGN KEY (mapping_id) REFERENCES public."ShipCruisePackageCabinMapping"(mapping_id);


--
-- Name: ShipCruisePackageCabinMapping ShipCruisePackageCabinMapping_confirmed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMapping"
    ADD CONSTRAINT "ShipCruisePackageCabinMapping_confirmed_by_fkey" FOREIGN KEY (confirmed_by) REFERENCES public."User"(user_id);


--
-- Name: ShipCruisePackageCabinMapping ShipCruisePackageCabinMapping_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruisePackageCabinMapping"
    ADD CONSTRAINT "ShipCruisePackageCabinMapping_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: ShipCruiseUsage ShipCruiseUsage_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipCruiseUsage"
    ADD CONSTRAINT "ShipCruiseUsage_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: ShipModelObject ShipModelObject_cabin_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelObject"
    ADD CONSTRAINT "ShipModelObject_cabin_id_fkey" FOREIGN KEY (cabin_id) REFERENCES public."Cabin"(cabin_id);


--
-- Name: ShipModelObject ShipModelObject_deck_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelObject"
    ADD CONSTRAINT "ShipModelObject_deck_id_fkey" FOREIGN KEY (deck_id) REFERENCES public."Deck"(deck_id);


--
-- Name: ShipModelObject ShipModelObject_ship_model_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModelObject"
    ADD CONSTRAINT "ShipModelObject_ship_model_id_fkey" FOREIGN KEY (ship_model_id) REFERENCES public."ShipModel"(ship_model_id);


--
-- Name: ShipModel ShipModel_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipModel"
    ADD CONSTRAINT "ShipModel_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: ShipRegulation ShipRegulation_regulation_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipRegulation"
    ADD CONSTRAINT "ShipRegulation_regulation_id_fkey" FOREIGN KEY (regulation_id) REFERENCES public."OperationalRegulation"(regulation_id) DEFERRABLE;


--
-- Name: ShipRegulation ShipRegulation_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipRegulation"
    ADD CONSTRAINT "ShipRegulation_ship_id_fkey" FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id) DEFERRABLE;


--
-- Name: Ship Ship_archived_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Ship"
    ADD CONSTRAINT "Ship_archived_by_fkey" FOREIGN KEY (archived_by) REFERENCES public."User"(user_id);


--
-- Name: Ship Ship_created_by_ship_manager_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Ship"
    ADD CONSTRAINT "Ship_created_by_ship_manager_id_fkey" FOREIGN KEY (created_by_ship_manager_id) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: Ship Ship_ship_type_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Ship"
    ADD CONSTRAINT "Ship_ship_type_id_fkey" FOREIGN KEY (ship_type_id) REFERENCES public."ShipType"(ship_type_id);


--
-- Name: ShoreExcursion ShoreExcursion_cruise_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShoreExcursion"
    ADD CONSTRAINT "ShoreExcursion_cruise_stop_id_fkey" FOREIGN KEY (cruise_stop_id) REFERENCES public."CruiseStop"(cruise_stop_id) DEFERRABLE;


--
-- Name: ShoreExcursion ShoreExcursion_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShoreExcursion"
    ADD CONSTRAINT "ShoreExcursion_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: ShoreExcursion ShoreExcursion_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShoreExcursion"
    ADD CONSTRAINT "ShoreExcursion_port_id_fkey" FOREIGN KEY (port_id) REFERENCES public."Port"(port_id);


--
-- Name: ShoreExcursion ShoreExcursion_source_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShoreExcursion"
    ADD CONSTRAINT "ShoreExcursion_source_excursion_id_fkey" FOREIGN KEY (source_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: ShoreExcursion ShoreExcursion_supplier_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShoreExcursion"
    ADD CONSTRAINT "ShoreExcursion_supplier_id_fkey" FOREIGN KEY (supplier_id) REFERENCES public."Supplier"(supplier_id) DEFERRABLE;


--
-- Name: SpendingLimit SpendingLimit_account_member_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SpendingLimit"
    ADD CONSTRAINT "SpendingLimit_account_member_id_fkey" FOREIGN KEY (account_member_id) REFERENCES public."OnboardAccountMember"(account_member_id) DEFERRABLE;


--
-- Name: SpendingLimit SpendingLimit_set_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SpendingLimit"
    ADD CONSTRAINT "SpendingLimit_set_by_user_id_fkey" FOREIGN KEY (set_by_user_id) REFERENCES public."User"(user_id) DEFERRABLE;


--
-- Name: StaffActivityAssignment StaffActivityAssignment_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityAssignment"
    ADD CONSTRAINT "StaffActivityAssignment_activity_id_fkey" FOREIGN KEY (activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: StaffActivityAssignment StaffActivityAssignment_assignment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityAssignment"
    ADD CONSTRAINT "StaffActivityAssignment_assignment_id_fkey" FOREIGN KEY (assignment_id) REFERENCES public."AreaStaffAssignment"(assignment_id) ON DELETE CASCADE;


--
-- Name: StaffActivityQualification StaffActivityQualification_assigned_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityQualification"
    ADD CONSTRAINT "StaffActivityQualification_assigned_by_fkey" FOREIGN KEY (assigned_by) REFERENCES public."User"(user_id);


--
-- Name: StaffActivityQualification StaffActivityQualification_ended_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityQualification"
    ADD CONSTRAINT "StaffActivityQualification_ended_by_fkey" FOREIGN KEY (ended_by) REFERENCES public."User"(user_id);


--
-- Name: StaffActivityQualification StaffActivityQualification_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityQualification"
    ADD CONSTRAINT "StaffActivityQualification_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id);


--
-- Name: StaffActivityQualification StaffActivityQualification_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityQualification"
    ADD CONSTRAINT "StaffActivityQualification_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id);


--
-- Name: StaffActivityQualification StaffActivityQualification_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffActivityQualification"
    ADD CONSTRAINT "StaffActivityQualification_user_id_fkey" FOREIGN KEY (user_id) REFERENCES public."User"(user_id);


--
-- Name: StaffAssignmentEmailOutbox StaffAssignmentEmailOutbox_assignment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailOutbox"
    ADD CONSTRAINT "StaffAssignmentEmailOutbox_assignment_id_fkey" FOREIGN KEY (assignment_id) REFERENCES public."CruiseStaff"(cruise_staff_id) ON DELETE SET NULL;


--
-- Name: StaffAssignmentEmailOutbox StaffAssignmentEmailOutbox_last_retry_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailOutbox"
    ADD CONSTRAINT "StaffAssignmentEmailOutbox_last_retry_by_fkey" FOREIGN KEY (last_retry_by) REFERENCES public."User"(user_id);


--
-- Name: StaffAssignmentEmailOutbox StaffAssignmentEmailOutbox_template_version_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailOutbox"
    ADD CONSTRAINT "StaffAssignmentEmailOutbox_template_version_fkey" FOREIGN KEY (template_version) REFERENCES public."StaffAssignmentEmailTemplate"(version);


--
-- Name: StaffAssignmentEmailTemplate StaffAssignmentEmailTemplate_published_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffAssignmentEmailTemplate"
    ADD CONSTRAINT "StaffAssignmentEmailTemplate_published_by_fkey" FOREIGN KEY (published_by) REFERENCES public."User"(user_id);


--
-- Name: StaffServiceAssignment StaffServiceAssignment_assignment_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffServiceAssignment"
    ADD CONSTRAINT "StaffServiceAssignment_assignment_id_fkey" FOREIGN KEY (assignment_id) REFERENCES public."AreaStaffAssignment"(assignment_id) ON DELETE CASCADE;


--
-- Name: StaffServiceAssignment StaffServiceAssignment_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffServiceAssignment"
    ADD CONSTRAINT "StaffServiceAssignment_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: StaffingActiveArea StaffingActiveArea_area_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingActiveArea"
    ADD CONSTRAINT "StaffingActiveArea_area_id_fkey" FOREIGN KEY (area_id) REFERENCES public."ShipModelObject"(ship_model_object_id);


--
-- Name: StaffingActiveArea StaffingActiveArea_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingActiveArea"
    ADD CONSTRAINT "StaffingActiveArea_request_id_fkey" FOREIGN KEY (request_id) REFERENCES public."StaffingRequest"(request_id) ON DELETE CASCADE;


--
-- Name: StaffingActiveArea StaffingActiveArea_terminal_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingActiveArea"
    ADD CONSTRAINT "StaffingActiveArea_terminal_id_fkey" FOREIGN KEY (terminal_id) REFERENCES public."PosTerminal"(terminal_id);


--
-- Name: StaffingDecision StaffingDecision_actor_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingDecision"
    ADD CONSTRAINT "StaffingDecision_actor_id_fkey" FOREIGN KEY (actor_id) REFERENCES public."User"(user_id);


--
-- Name: StaffingDecision StaffingDecision_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingDecision"
    ADD CONSTRAINT "StaffingDecision_request_id_fkey" FOREIGN KEY (request_id) REFERENCES public."StaffingRequest"(request_id);


--
-- Name: StaffingNeedAssignment StaffingNeedAssignment_cruise_staff_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeedAssignment"
    ADD CONSTRAINT "StaffingNeedAssignment_cruise_staff_id_fkey" FOREIGN KEY (cruise_staff_id) REFERENCES public."CruiseStaff"(cruise_staff_id) ON DELETE CASCADE;


--
-- Name: StaffingNeedAssignment StaffingNeedAssignment_request_id_need_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeedAssignment"
    ADD CONSTRAINT "StaffingNeedAssignment_request_id_need_id_fkey" FOREIGN KEY (request_id, need_id) REFERENCES public."StaffingNeed"(request_id, need_id) ON DELETE CASCADE;


--
-- Name: StaffingNeed StaffingNeed_request_id_area_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingNeed"
    ADD CONSTRAINT "StaffingNeed_request_id_area_id_fkey" FOREIGN KEY (request_id, area_id) REFERENCES public."StaffingActiveArea"(request_id, area_id) ON DELETE CASCADE;


--
-- Name: StaffingRequest StaffingRequest_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_cruise_id_fkey" FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: StaffingRequest StaffingRequest_dispatched_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_dispatched_by_fkey" FOREIGN KEY (dispatched_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_hr_approved_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_hr_approved_by_fkey" FOREIGN KEY (hr_approved_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_hr_submitted_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_hr_submitted_by_fkey" FOREIGN KEY (hr_submitted_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_ops_approved_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_ops_approved_by_fkey" FOREIGN KEY (ops_approved_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_planner_confirmed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_planner_confirmed_by_fkey" FOREIGN KEY (planner_confirmed_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_requested_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_requested_by_fkey" FOREIGN KEY (requested_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_ship_confirmed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_ship_confirmed_by_fkey" FOREIGN KEY (ship_confirmed_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequest StaffingRequest_ship_reviewed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequest"
    ADD CONSTRAINT "StaffingRequest_ship_reviewed_by_fkey" FOREIGN KEY (ship_reviewed_by) REFERENCES public."User"(user_id);


--
-- Name: StaffingRequirement StaffingRequirement_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequirement"
    ADD CONSTRAINT "StaffingRequirement_request_id_fkey" FOREIGN KEY (request_id) REFERENCES public."StaffingRequest"(request_id) ON DELETE CASCADE;


--
-- Name: StaffingRequirement StaffingRequirement_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingRequirement"
    ADD CONSTRAINT "StaffingRequirement_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: StaffingServiceAssignment StaffingServiceAssignment_cruise_staff_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServiceAssignment"
    ADD CONSTRAINT "StaffingServiceAssignment_cruise_staff_id_fkey" FOREIGN KEY (cruise_staff_id) REFERENCES public."CruiseStaff"(cruise_staff_id) ON DELETE CASCADE;


--
-- Name: StaffingServiceAssignment StaffingServiceAssignment_request_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServiceAssignment"
    ADD CONSTRAINT "StaffingServiceAssignment_request_id_fkey" FOREIGN KEY (request_id) REFERENCES public."StaffingRequest"(request_id) ON DELETE CASCADE;


--
-- Name: StaffingServiceAssignment StaffingServiceAssignment_request_id_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServiceAssignment"
    ADD CONSTRAINT "StaffingServiceAssignment_request_id_service_id_fkey" FOREIGN KEY (request_id, service_id) REFERENCES public."StaffingServicePlacement"(request_id, service_id) ON DELETE CASCADE;


--
-- Name: StaffingServiceAssignment StaffingServiceAssignment_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServiceAssignment"
    ADD CONSTRAINT "StaffingServiceAssignment_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: StaffingServicePlacement StaffingServicePlacement_request_id_area_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServicePlacement"
    ADD CONSTRAINT "StaffingServicePlacement_request_id_area_id_fkey" FOREIGN KEY (request_id, area_id) REFERENCES public."StaffingActiveArea"(request_id, area_id) ON DELETE CASCADE;


--
-- Name: StaffingServicePlacement StaffingServicePlacement_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."StaffingServicePlacement"
    ADD CONSTRAINT "StaffingServicePlacement_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id);


--
-- Name: TourGroupPassenger TourGroupPassenger_passenger_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourGroupPassenger"
    ADD CONSTRAINT "TourGroupPassenger_passenger_id_fkey" FOREIGN KEY (passenger_id) REFERENCES public."Passenger"(passenger_id) DEFERRABLE;


--
-- Name: TourGroupPassenger TourGroupPassenger_tour_group_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourGroupPassenger"
    ADD CONSTRAINT "TourGroupPassenger_tour_group_id_fkey" FOREIGN KEY (tour_group_id) REFERENCES public."TourGroup"(tour_group_id) DEFERRABLE;


--
-- Name: TourGroup TourGroup_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourGroup"
    ADD CONSTRAINT "TourGroup_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id) DEFERRABLE;


--
-- Name: TourPackageActivity TourPackageActivity_onboard_activity_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageActivity"
    ADD CONSTRAINT "TourPackageActivity_onboard_activity_id_fkey" FOREIGN KEY (onboard_activity_id) REFERENCES public."OnboardActivity"(onboard_activity_id) DEFERRABLE;


--
-- Name: TourPackageActivity TourPackageActivity_tour_package_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageActivity"
    ADD CONSTRAINT "TourPackageActivity_tour_package_id_fkey" FOREIGN KEY (tour_package_id) REFERENCES public."TourPackage"(tour_package_id) DEFERRABLE;


--
-- Name: TourPackageExcursion TourPackageExcursion_shore_excursion_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageExcursion"
    ADD CONSTRAINT "TourPackageExcursion_shore_excursion_id_fkey" FOREIGN KEY (shore_excursion_id) REFERENCES public."ShoreExcursion"(shore_excursion_id) DEFERRABLE;


--
-- Name: TourPackageExcursion TourPackageExcursion_tour_package_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageExcursion"
    ADD CONSTRAINT "TourPackageExcursion_tour_package_id_fkey" FOREIGN KEY (tour_package_id) REFERENCES public."TourPackage"(tour_package_id) DEFERRABLE;


--
-- Name: TourPackageService TourPackageService_service_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageService"
    ADD CONSTRAINT "TourPackageService_service_id_fkey" FOREIGN KEY (service_id) REFERENCES public."Service"(service_id) DEFERRABLE;


--
-- Name: TourPackageService TourPackageService_tour_package_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackageService"
    ADD CONSTRAINT "TourPackageService_tour_package_id_fkey" FOREIGN KEY (tour_package_id) REFERENCES public."TourPackage"(tour_package_id) DEFERRABLE;


--
-- Name: TourPackage TourPackage_owner_cruise_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackage"
    ADD CONSTRAINT "TourPackage_owner_cruise_id_fkey" FOREIGN KEY (owner_cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: TourPackage TourPackage_parent_package_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TourPackage"
    ADD CONSTRAINT "TourPackage_parent_package_id_fkey" FOREIGN KEY (parent_package_id) REFERENCES public."TourPackage"(tour_package_id);


--
-- Name: TripPlanDay TripPlanDay_departure_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanDay"
    ADD CONSTRAINT "TripPlanDay_departure_port_id_fkey" FOREIGN KEY (departure_port_id) REFERENCES public."Port"(port_id);


--
-- Name: TripPlanDay TripPlanDay_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanDay"
    ADD CONSTRAINT "TripPlanDay_version_id_fkey" FOREIGN KEY (version_id) REFERENCES public."TripScheduleVersion"(version_id) ON DELETE CASCADE;


--
-- Name: TripPlanEntry TripPlanEntry_cabin_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_cabin_id_fkey" FOREIGN KEY (cabin_id) REFERENCES public."Cabin"(cabin_id);


--
-- Name: TripPlanEntry TripPlanEntry_day_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_day_id_fkey" FOREIGN KEY (day_id) REFERENCES public."TripPlanDay"(day_id) ON DELETE CASCADE;


--
-- Name: TripPlanEntry TripPlanEntry_deck_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_deck_id_fkey" FOREIGN KEY (deck_id) REFERENCES public."Deck"(deck_id);


--
-- Name: TripPlanEntry TripPlanEntry_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: TripPlanEntry TripPlanEntry_stop_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_stop_id_fkey" FOREIGN KEY (stop_id) REFERENCES public."TripPlanStop"(stop_id) ON DELETE RESTRICT;


--
-- Name: TripPlanEntry TripPlanEntry_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanEntry"
    ADD CONSTRAINT "TripPlanEntry_version_id_fkey" FOREIGN KEY (version_id) REFERENCES public."TripScheduleVersion"(version_id) ON DELETE CASCADE;


--
-- Name: TripPlanStop TripPlanStop_destination_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanStop"
    ADD CONSTRAINT "TripPlanStop_destination_id_fkey" FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: TripPlanStop TripPlanStop_port_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanStop"
    ADD CONSTRAINT "TripPlanStop_port_id_fkey" FOREIGN KEY (port_id) REFERENCES public."Port"(port_id);


--
-- Name: TripPlanStop TripPlanStop_version_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripPlanStop"
    ADD CONSTRAINT "TripPlanStop_version_id_fkey" FOREIGN KEY (version_id) REFERENCES public."TripScheduleVersion"(version_id) ON DELETE CASCADE;


--
-- Name: TripScheduleVersion TripScheduleVersion_creator_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT "TripScheduleVersion_creator_id_fkey" FOREIGN KEY (creator_id) REFERENCES public."User"(user_id);


--
-- Name: TripScheduleVersion TripScheduleVersion_published_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT "TripScheduleVersion_published_by_fkey" FOREIGN KEY (published_by) REFERENCES public."User"(user_id);


--
-- Name: TripScheduleVersion TripScheduleVersion_submitter_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT "TripScheduleVersion_submitter_id_fkey" FOREIGN KEY (submitter_id) REFERENCES public."User"(user_id);


--
-- Name: TripScheduleVersion TripScheduleVersion_trip_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."TripScheduleVersion"
    ADD CONSTRAINT "TripScheduleVersion_trip_id_fkey" FOREIGN KEY (trip_id) REFERENCES public."Trip"(trip_id) ON DELETE CASCADE;


--
-- Name: Trip Trip_created_by_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Trip"
    ADD CONSTRAINT "Trip_created_by_user_id_fkey" FOREIGN KEY (created_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: UsdDisplayRate UsdDisplayRate_published_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."UsdDisplayRate"
    ADD CONSTRAINT "UsdDisplayRate_published_by_fkey" FOREIGN KEY (published_by) REFERENCES public."User"(user_id);


--
-- Name: audit_log audit_log_actor_user_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.audit_log
    ADD CONSTRAINT audit_log_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES public."User"(user_id);


--
-- Name: booking_cancellation_case booking_cancellation_case_booking_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_booking_id_fkey FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id);


--
-- Name: booking_cancellation_case booking_cancellation_case_decided_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_decided_by_fkey FOREIGN KEY (decided_by) REFERENCES public."User"(user_id);


--
-- Name: booking_cancellation_case booking_cancellation_case_issue_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_issue_id_fkey FOREIGN KEY (issue_id) REFERENCES public."OperationalIssue"(issue_id);


--
-- Name: booking_cancellation_case booking_cancellation_case_requested_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_requested_by_fkey FOREIGN KEY (requested_by) REFERENCES public."User"(user_id);


--
-- Name: booking_cancellation_case booking_cancellation_case_verified_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.booking_cancellation_case
    ADD CONSTRAINT booking_cancellation_case_verified_by_fkey FOREIGN KEY (verified_by) REFERENCES public."User"(user_id);


--
-- Name: BookingFareSnapshot booking_cruise_package_category_version; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingFareSnapshot"
    ADD CONSTRAINT booking_cruise_package_category_version FOREIGN KEY (logical_category_id, template_version_id) REFERENCES public."CruisePackageVersionCategory"(logical_category_id, template_version_id);


--
-- Name: BookingPassenger booking_passenger_fare_price_identity; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."BookingPassenger"
    ADD CONSTRAINT booking_passenger_fare_price_identity FOREIGN KEY (fare_price_revision_id, fare_offer_id, fare_template_version_id) REFERENCES public."DepartureFarePackagePrice"(price_revision_id, offer_id, template_version_id);


--
-- Name: DepartureFarePackage departure_cruise_package_category_version; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."DepartureFarePackage"
    ADD CONSTRAINT departure_cruise_package_category_version FOREIGN KEY (logical_category_id, template_version_id) REFERENCES public."CruisePackageVersionCategory"(logical_category_id, template_version_id);


--
-- Name: CruiseAuditEvent fk_cruise_audit_event_cruise; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseAuditEvent"
    ADD CONSTRAINT fk_cruise_audit_event_cruise FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseImpactTask fk_cruise_impact_task_cruise; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseImpactTask"
    ADD CONSTRAINT fk_cruise_impact_task_cruise FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseImpactTask fk_cruise_impact_task_resolved_by; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseImpactTask"
    ADD CONSTRAINT fk_cruise_impact_task_resolved_by FOREIGN KEY (resolved_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: CruiseImpactTask fk_cruise_impact_task_user; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseImpactTask"
    ADD CONSTRAINT fk_cruise_impact_task_user FOREIGN KEY (assigned_to_user_id) REFERENCES public."User"(user_id);


--
-- Name: Cruise fk_cruise_source_trip_version; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT fk_cruise_source_trip_version FOREIGN KEY (source_trip_id, source_version_id) REFERENCES public."TripScheduleVersion"(trip_id, version_id);


--
-- Name: CruiseStaff fk_cruise_staff_assigned_by; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaff"
    ADD CONSTRAINT fk_cruise_staff_assigned_by FOREIGN KEY (assigned_by_user_id) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: CruiseStaff fk_cruise_staff_cruise; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaff"
    ADD CONSTRAINT fk_cruise_staff_cruise FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id);


--
-- Name: CruiseStaff fk_cruise_staff_ended_by; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaff"
    ADD CONSTRAINT fk_cruise_staff_ended_by FOREIGN KEY (ended_by_user_id) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: CruiseStaff fk_cruise_staff_user; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseStaff"
    ADD CONSTRAINT fk_cruise_staff_user FOREIGN KEY (user_id) REFERENCES public."User"(user_id);


--
-- Name: Cruise fk_cruise_stopped_by; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Cruise"
    ADD CONSTRAINT fk_cruise_stopped_by FOREIGN KEY (stopped_by_user_id) REFERENCES public."User"(user_id);


--
-- Name: CruiseTourPackage fk_cruise_tour_package_cruise; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseTourPackage"
    ADD CONSTRAINT fk_cruise_tour_package_cruise FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: CruiseTourPackage fk_cruise_tour_package_package; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruiseTourPackage"
    ADD CONSTRAINT fk_cruise_tour_package_package FOREIGN KEY (tour_package_id) REFERENCES public."TourPackage"(tour_package_id) ON DELETE CASCADE;


--
-- Name: LocationDevice fk_location_device_deck_ship; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationDevice"
    ADD CONSTRAINT fk_location_device_deck_ship FOREIGN KEY (deck_id, ship_id) REFERENCES public."Deck"(deck_id, ship_id);


--
-- Name: LocationRecord fk_location_record_device_ship; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."LocationRecord"
    ADD CONSTRAINT fk_location_record_device_ship FOREIGN KEY (location_device_id, ship_id) REFERENCES public."LocationDevice"(location_device_id, ship_id);


--
-- Name: OperationalIssue fk_operational_issue_verified_by; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."OperationalIssue"
    ADD CONSTRAINT fk_operational_issue_verified_by FOREIGN KEY (verified_by) REFERENCES public."User"(user_id);


--
-- Name: CruisePreparationSection fk_preparation_cruise; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."CruisePreparationSection"
    ADD CONSTRAINT fk_preparation_cruise FOREIGN KEY (cruise_id) REFERENCES public."Cruise"(cruise_id) ON DELETE CASCADE;


--
-- Name: RolePermissionMapping fk_role_permission_mapping_role; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."RolePermissionMapping"
    ADD CONSTRAINT fk_role_permission_mapping_role FOREIGN KEY (role) REFERENCES public."RolePermission"(role) ON DELETE CASCADE;


--
-- Name: SepayTransaction fk_sepay_booking; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SepayTransaction"
    ADD CONSTRAINT fk_sepay_booking FOREIGN KEY (booking_id) REFERENCES public."Booking"(booking_id) ON DELETE SET NULL;


--
-- Name: SepayTransaction fk_sepay_payment; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SepayTransaction"
    ADD CONSTRAINT fk_sepay_payment FOREIGN KEY (payment_id) REFERENCES public."Payment"(payment_id) ON DELETE SET NULL;


--
-- Name: SepayReconciliationAudit fk_sepay_recon_audit_tx; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."SepayReconciliationAudit"
    ADD CONSTRAINT fk_sepay_recon_audit_tx FOREIGN KEY (sepay_transaction_id) REFERENCES public."SepayTransaction"(id) ON DELETE CASCADE;


--
-- Name: Ship fk_ship_design_manifest; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Ship"
    ADD CONSTRAINT fk_ship_design_manifest FOREIGN KEY (design_model_key, design_asset_version, design_manifest_path) REFERENCES public."ShipModelAssetBlob"(model_key, asset_version, asset_path);


--
-- Name: ShipType fk_ship_type_model_manifest; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."ShipType"
    ADD CONSTRAINT fk_ship_type_model_manifest FOREIGN KEY (model_key, asset_version, manifest_path) REFERENCES public."ShipModelAssetBlob"(model_key, asset_version, asset_path);


--
-- Name: Supplier fk_supplier_verified_by; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Supplier"
    ADD CONSTRAINT fk_supplier_verified_by FOREIGN KEY (verified_by) REFERENCES public."User"(user_id);


--
-- Name: UserRole fk_user_role_user_id; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."UserRole"
    ADD CONSTRAINT fk_user_role_user_id FOREIGN KEY (user_id) REFERENCES public."User"(user_id) ON DELETE CASCADE;


--
-- Name: port_call_window_weekday port_call_window_weekday_window_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.port_call_window_weekday
    ADD CONSTRAINT port_call_window_weekday_window_id_fkey FOREIGN KEY (window_id) REFERENCES public."PortCallWindow"(window_id);


--
-- Name: Port port_destination_fk; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public."Port"
    ADD CONSTRAINT port_destination_fk FOREIGN KEY (destination_id) REFERENCES public."Destination"(destination_id);


--
-- Name: ship_classification_expiry_notice ship_classification_expiry_notice_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_classification_expiry_notice
    ADD CONSTRAINT ship_classification_expiry_notice_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id) ON DELETE CASCADE;


--
-- Name: ship_maintenance_record ship_maintenance_record_recorded_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_maintenance_record
    ADD CONSTRAINT ship_maintenance_record_recorded_by_fkey FOREIGN KEY (recorded_by) REFERENCES public."User"(user_id);


--
-- Name: ship_maintenance_record ship_maintenance_record_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_maintenance_record
    ADD CONSTRAINT ship_maintenance_record_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);


--
-- Name: ship_operational_profile_history ship_operational_profile_history_changed_by_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_operational_profile_history
    ADD CONSTRAINT ship_operational_profile_history_changed_by_fkey FOREIGN KEY (changed_by) REFERENCES public."User"(user_id) ON DELETE SET NULL;


--
-- Name: ship_operational_profile_history ship_operational_profile_history_ship_id_fkey; Type: FK CONSTRAINT; Schema: public
--

ALTER TABLE ONLY public.ship_operational_profile_history
    ADD CONSTRAINT ship_operational_profile_history_ship_id_fkey FOREIGN KEY (ship_id) REFERENCES public."Ship"(ship_id);
