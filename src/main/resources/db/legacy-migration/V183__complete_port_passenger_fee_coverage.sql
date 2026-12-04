-- Enrich verified tariffs and default all ports without changing historical bookings.
ALTER TABLE public."PortPassengerFeeCatalog"
    ADD COLUMN source_kind varchar(20) NOT NULL DEFAULT 'PUBLISHED'
    CHECK (source_kind IN ('PUBLISHED','CONTRACT','INTERNAL_POLICY')),
    ALTER COLUMN source_url DROP NOT NULL;

ALTER TABLE public."PortPassengerFeeCatalog"
    ADD CONSTRAINT port_fee_published_source_url_check
    CHECK (source_kind <> 'PUBLISHED' OR (source_url IS NOT NULL AND btrim(source_url) <> ''));

CREATE FUNCTION public.casms_seed_internal_port_fees(target_port uuid, start_on date)
RETURNS void LANGUAGE sql SET search_path = public, pg_temp AS $seed$
WITH candidates AS (
    SELECT p.port_id,p.port_code,p.country_code,s.traffic_scope,e.charge_event,
           CASE WHEN p.country_code='VN' AND s.traffic_scope='DOMESTIC' THEN 40000
                WHEN p.country_code='VN' AND s.traffic_scope='INTERNATIONAL' THEN 80000
                WHEN s.traffic_scope='DOMESTIC' THEN 80000
                ELSE 120000 END AS amount,
           (SELECT min(f.effective_from) FROM public."PortPassengerFeeCatalog" f
            WHERE f.port_id=p.port_id AND f.traffic_scope=s.traffic_scope
              AND f.passenger_scope='CRUISE_PASSENGER' AND f.charge_event=e.charge_event
              AND f.active AND f.effective_from>start_on) AS next_effective_from
    FROM public."Port" p
    CROSS JOIN (VALUES ('DOMESTIC'),('INTERNATIONAL')) s(traffic_scope)
    CROSS JOIN (VALUES ('ARRIVAL'),('DEPARTURE')) e(charge_event)
    WHERE (target_port IS NULL OR p.port_id=target_port) AND NOT EXISTS (
        SELECT 1 FROM public."PortPassengerFeeCatalog" f
        WHERE f.port_id=p.port_id AND f.traffic_scope=s.traffic_scope
          AND f.passenger_scope='CRUISE_PASSENGER' AND f.charge_event=e.charge_event
          AND f.active AND f.effective_from<=start_on
          AND (f.effective_to IS NULL OR start_on<f.effective_to)
    )
)
INSERT INTO public."PortPassengerFeeCatalog"
(port_id,fee_code,name_vi,name_en,traffic_scope,passenger_scope,charge_event,
 amount,currency_code,vat_included,effective_from,effective_to,active,
 source_kind,source_ref,source_url,applicability_note)
SELECT port_id, left(port_code,50)||'-'||CASE traffic_scope WHEN 'DOMESTIC' THEN 'DOM' ELSE 'INT' END||'-'||CASE charge_event WHEN 'ARRIVAL' THEN 'IN' ELSE 'OUT' END,
       CASE charge_event WHEN 'ARRIVAL' THEN 'Phí hành khách nội bộ - lượt vào' ELSE 'Phí hành khách nội bộ - lượt rời' END,
       CASE charge_event WHEN 'ARRIVAL' THEN 'Internal passenger charge - arrival' ELSE 'Internal passenger charge - departure' END,
       traffic_scope,'CRUISE_PASSENGER',charge_event,amount,'VND',false,
       start_on,next_effective_from,true,'INTERNAL_POLICY',
       'CASMS-PORT-FEE-POLICY-V1 (2026-12-04)',NULL,
       'Mức quy ước nội bộ CASMS, không phải biểu phí công bố của cảng; chưa gồm thuế áp dụng. Không cộng trùng với biểu phí thay thế cùng lượt. OPS được cập nhật theo biểu giá thực tế; không tự thu dưới danh nghĩa phí cảng chính thức.'
FROM candidates
ON CONFLICT (port_id,traffic_scope,passenger_scope,charge_event,effective_from) DO NOTHING;
$seed$;

SELECT public.casms_seed_internal_port_fees(NULL, DATE '2026-12-04');

CREATE FUNCTION public.casms_seed_new_port_fees()
RETURNS trigger LANGUAGE plpgsql SET search_path = public, pg_temp AS $trigger$
BEGIN
    PERFORM public.casms_seed_internal_port_fees(NEW.port_id,
        greatest(DATE '2026-12-04', (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date));
    RETURN NEW;
END
$trigger$;

CREATE TRIGGER casms_seed_new_port_fees
AFTER INSERT ON public."Port" FOR EACH ROW EXECUTE FUNCTION public.casms_seed_new_port_fees();

-- Fail if any existing port lacks an unambiguous active fee at the policy date.
-- This intentionally does not overwrite an existing inactive or conflicting row.
DO $$
DECLARE invalid_count bigint;
BEGIN
    SELECT count(*) INTO invalid_count FROM (
        SELECT p.port_id,s.traffic_scope,e.charge_event
        FROM public."Port" p
        CROSS JOIN (VALUES ('DOMESTIC'),('INTERNATIONAL')) s(traffic_scope)
        CROSS JOIN (VALUES ('ARRIVAL'),('DEPARTURE')) e(charge_event)
        LEFT JOIN public."PortPassengerFeeCatalog" f ON f.port_id=p.port_id
            AND f.traffic_scope=s.traffic_scope AND f.charge_event=e.charge_event
            AND f.passenger_scope='CRUISE_PASSENGER' AND f.active
            AND f.effective_from<=DATE '2026-12-04'
            AND (f.effective_to IS NULL OR DATE '2026-12-04'<f.effective_to)
        GROUP BY p.port_id,s.traffic_scope,e.charge_event
        HAVING count(f.port_fee_id)<>1
    ) invalid;
    IF invalid_count<>0 THEN
        RAISE EXCEPTION 'CASMS port fee coverage failed: % missing or ambiguous port/scope/event combinations',invalid_count;
    END IF;
END $$;
