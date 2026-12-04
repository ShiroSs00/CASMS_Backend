-- Shared financial catalogs. Dates use half-open intervals; rates are fractions.
CREATE TABLE public."TaxRateCatalog" (
    tax_rate_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tax_code varchar(80) NOT NULL,
    country_code varchar(2) NOT NULL,
    name_vi varchar(200) NOT NULL,
    name_en varchar(200) NOT NULL,
    rate numeric(7,6) NOT NULL CHECK (rate BETWEEN 0 AND 1),
    effective_from date NOT NULL,
    effective_to date,
    active boolean NOT NULL DEFAULT true,
    source_ref text NOT NULL CHECK (btrim(source_ref) <> ''),
    source_url text NOT NULL CHECK (btrim(source_url) <> ''),
    applicability_note text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (country_code, tax_code, effective_from),
    CHECK (effective_to IS NULL OR effective_to > effective_from)
);

CREATE TABLE public."PortPassengerFeeCatalog" (
    port_fee_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    port_id uuid NOT NULL REFERENCES public."Port"(port_id),
    fee_code varchar(80) NOT NULL,
    name_vi varchar(200) NOT NULL,
    name_en varchar(200) NOT NULL,
    traffic_scope varchar(20) NOT NULL CHECK (traffic_scope IN ('DOMESTIC','INTERNATIONAL')),
    passenger_scope varchar(40) NOT NULL CHECK (passenger_scope IN ('CRUISE_PASSENGER','LOCAL_TOURIST_PASSAGE')),
    charge_event varchar(20) NOT NULL CHECK (charge_event IN ('ARRIVAL','DEPARTURE')),
    amount numeric(19,4) NOT NULL CHECK (amount >= 0),
    currency_code varchar(3) NOT NULL CHECK (currency_code IN ('VND','USD')),
    vat_included boolean NOT NULL,
    effective_from date NOT NULL,
    effective_to date,
    active boolean NOT NULL DEFAULT true,
    source_ref text NOT NULL CHECK (btrim(source_ref) <> ''),
    source_url text NOT NULL CHECK (btrim(source_url) <> ''),
    applicability_note text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (port_id, traffic_scope, passenger_scope, charge_event, effective_from),
    CHECK (effective_to IS NULL OR effective_to > effective_from),
    CHECK (currency_code <> 'VND' OR amount = trunc(amount))
);
CREATE EXTENSION IF NOT EXISTS btree_gist;

ALTER TABLE public."TaxRateCatalog"
    ADD CONSTRAINT tax_rate_catalog_active_period_excl
    EXCLUDE USING gist (
        country_code WITH =, tax_code WITH =,
        daterange(effective_from, effective_to, '[)') WITH &&
    ) WHERE (active);

ALTER TABLE public."PortPassengerFeeCatalog"
    ADD CONSTRAINT port_passenger_fee_active_period_excl
    EXCLUDE USING gist (
        port_id WITH =, traffic_scope WITH =, passenger_scope WITH =, charge_event WITH =,
        daterange(effective_from, effective_to, '[)') WITH &&
    ) WHERE (active);

ALTER TABLE public."DepartureSaleTerms"
    ADD COLUMN catalog_snapshot jsonb;

CREATE INDEX tax_rate_catalog_lookup ON public."TaxRateCatalog"(country_code,tax_code,effective_from) WHERE active;
CREATE INDEX port_passenger_fee_lookup ON public."PortPassengerFeeCatalog"(port_id,traffic_scope,passenger_scope,charge_event,effective_from) WHERE active;

INSERT INTO public."TaxRateCatalog"
(tax_code,country_code,name_vi,name_en,rate,effective_from,effective_to,source_ref,source_url,applicability_note)
VALUES
('VAT_STANDARD','VN','Thuế GTGT mức chuẩn','Standard VAT',0.10,DATE '2025-07-01',NULL,
 'Luật 48/2024/QH15, Điều 9(3), và văn bản sửa đổi hiện hành',
 'https://vanban.chinhphu.vn/?docid=212476&pageid=27160',
 'Mức chuẩn cho hàng hóa/dịch vụ thuộc khoản 3; không áp dụng nếu thuộc mức khác hoặc được giảm thuế. Đối với nhóm được giảm, kiểm tra hiệu lực NQ 204 trước khi dùng.'),
('VAT_REDUCED_ELIGIBLE','VN','Thuế GTGT giảm 2%','Reduced VAT for eligible supplies',0.08,DATE '2025-07-01',DATE '2027-01-01',
 'NQ 204/2025/QH15; NĐ 174/2025/NĐ-CP',
 'https://vanban.chinhphu.vn/?docid=214209&pageid=27160',
 'Chỉ hàng hóa/dịch vụ thuộc mức 10% và đủ điều kiện giảm; loại trừ các nhóm theo văn bản. Không áp dụng 8% cho tất cả gói du thuyền. Xác định thời điểm tính thuế theo quy định; kiểm tra lại nếu có gia hạn.'),
('VAT_INTL_TRANSPORT_ELIGIBLE','VN','Thuế GTGT vận tải quốc tế đủ điều kiện','Eligible international transport VAT',0.00,DATE '2025-07-01',NULL,
 'Luật 48/2024/QH15 Điều 9(1)(c), NĐ 181/2025/NĐ-CP và văn bản sửa đổi',
 'https://vanban.chinhphu.vn/?docid=212476&pageid=27160',
 'Chỉ vận tải quốc tế đáp ứng điều kiện áp dụng 0%; không suy ra từ quốc tịch khách hoặc chỉ vì chuyến có cảng nước ngoài; không tự áp cho toàn bộ gói.')
ON CONFLICT (country_code,tax_code,effective_from) DO NOTHING;

-- The published Ha Long rate covers local tourist passenger passage. It is NOT
-- a verified international cruise tariff or a universal domestic cruise tariff.
-- Arrival/departure represent one-way chargeable passenger movements; the
-- published round-trip total is 80,000 VND. Do not add a round-trip row as well.
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM public."Port" WHERE port_code='VNHLG') THEN
        RAISE EXCEPTION 'CASMS port VNHLG is missing; resolve the existing port catalog before applying this seed';
    END IF;
END $$;
INSERT INTO public."PortPassengerFeeCatalog"
(port_id,fee_code,name_vi,name_en,traffic_scope,passenger_scope,charge_event,amount,currency_code,vat_included,effective_from,effective_to,source_ref,source_url,applicability_note)
SELECT p.port_id, v.fee_code, v.name_vi, v.name_en,'DOMESTIC','LOCAL_TOURIST_PASSAGE',v.charge_event,40000,'VND',true,DATE '2026-07-01',NULL,
 'Thông báo 03/2026/TB-HLP ngày 01/03/2026; thông tin công bố ngày 04/03/2026',
 'https://halongbay.com.vn/vi/p/523-dieu-chinh-gia-ve-hanh-khach-qua-cang-tau-khach-quoc-te-ha-long-tu-ngay-0172026',
 'Vé qua cảng một chiều 40.000 VND đã gồm VAT, khứ hồi 80.000 VND. Chỉ áp dụng đúng đối tượng vé công bố; cần xác nhận hợp đồng nếu dùng cho khách cruise khác.'
FROM public."Port" p CROSS JOIN (VALUES
 ('VNHLG-LOCAL-IN','Vé qua cảng một chiều - lượt vào','One-way passenger passage - arrival','ARRIVAL'),
 ('VNHLG-LOCAL-OUT','Vé qua cảng một chiều - lượt rời','One-way passenger passage - departure','DEPARTURE')
) v(fee_code,name_vi,name_en,charge_event)
WHERE p.port_code='VNHLG'
ON CONFLICT (port_id,traffic_scope,passenger_scope,charge_event,effective_from) DO NOTHING;
