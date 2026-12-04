CREATE TABLE IF NOT EXISTS public."RegulationDocumentVersion" (
 document_version_id uuid PRIMARY KEY DEFAULT gen_random_uuid(), document_code varchar(60) NOT NULL, version integer NOT NULL CHECK(version>0),
 title_vi varchar(250) NOT NULL,title_en varchar(250), scope varchar(20) NOT NULL CHECK(scope IN ('ALL','DOMESTIC','INTERNATIONAL')),
 content_vi text NOT NULL,content_en text,content_format varchar(15) NOT NULL DEFAULT 'MARKDOWN' CHECK(content_format IN ('MARKDOWN','HTML')),
 effective_from date NOT NULL,effective_to date CHECK(effective_to>effective_from), status varchar(20) NOT NULL DEFAULT 'DRAFT' CHECK(status IN ('DRAFT','PUBLISHED','RETIRED')),
 created_by uuid REFERENCES public."User"(user_id), published_by uuid REFERENCES public."User"(user_id),published_at timestamptz,
 revision bigint NOT NULL DEFAULT 0 CHECK(revision>=0),
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(document_code,version),
 CHECK(status<>'PUBLISHED' OR (published_by IS NOT NULL AND published_at IS NOT NULL)),CHECK(nullif(btrim(content_vi),'') IS NOT NULL)
);
-- btree_gist is installed by the tax and port-fee catalogue migration.
ALTER TABLE public."RegulationDocumentVersion"
 ADD CONSTRAINT regulation_document_published_period
 EXCLUDE USING gist (document_code WITH =, daterange(effective_from,effective_to,'[)') WITH &&)
 WHERE (status='PUBLISHED');

CREATE TABLE IF NOT EXISTS public."CruiseRegulationDocument" (
 cruise_id uuid NOT NULL REFERENCES public."Cruise"(cruise_id), document_version_id uuid NOT NULL REFERENCES public."RegulationDocumentVersion"(document_version_id),
 display_order integer NOT NULL CHECK(display_order>0), PRIMARY KEY(cruise_id,document_version_id),UNIQUE(cruise_id,display_order)
);
ALTER TABLE public."Cruise" ADD COLUMN IF NOT EXISTS private_regulation_content text;
ALTER TABLE public."Cruise" ADD COLUMN IF NOT EXISTS private_regulation_revision bigint NOT NULL DEFAULT 0 CHECK(private_regulation_revision>=0);
ALTER TABLE public."Booking" ADD COLUMN IF NOT EXISTS regulation_acceptance_snapshot jsonb CHECK(regulation_acceptance_snapshot IS NULL OR jsonb_typeof(regulation_acceptance_snapshot)='object');
-- These drafts need OPS review; never override an approved existing booking contract.
INSERT INTO public."RegulationDocumentVersion"(document_code,version,title_vi,title_en,scope,content_vi,content_en,effective_from) VALUES
('POL-GUEST',1,'Bộ quy định chung dành cho hành khách','General passenger regulations','ALL',E'# Chương I. Quy định chung\n## Điều 1. Thông tin hành khách\nHành khách cung cấp thông tin chính xác khi đặt vé và tuân thủ hướng dẫn nhận phòng.\n## Điều 2. An toàn và hành lý\nTuân thủ hướng dẫn của thuyền viên, quy định hành lý, biển báo và điểm tập trung khẩn cấp.\n## Điều 3. Sử dụng dịch vụ\nSử dụng đúng quyền lợi, thời gian và sức chứa đã công bố.\n## Điều 4. Quay lại tàu\nTuân thủ giờ tập trung và giờ quay lại tàu ở từng điểm dừng.',E'# General passenger regulations\nProvide accurate passenger details, comply with crew safety and baggage instructions, use services within published entitlements and return to the ship by the notified time.','2026-12-04'),
('POL-DOMESTIC',1,'Bộ quy định du lịch nội địa','Domestic travel regulations','DOMESTIC',E'# Du lịch nội địa\n## Điều 1. Giấy tờ\nChuẩn bị giấy tờ tùy thân hợp lệ theo thông báo của đơn vị tổ chức.\n## Điều 2. Điểm dừng\nTuân thủ quy định của cảng và địa điểm tham quan.\n## Điều 3. Bảo hiểm\nXác nhận phạm vi bảo hiểm cơ bản hoặc bằng chứng bảo hiểm phù hợp; bảo hiểm bổ sung là lựa chọn riêng.',E'# Domestic travel\nPrepare valid identity documents, follow port and destination instructions, and confirm applicable baseline insurance or equivalent coverage.','2026-12-04'),
('POL-INTERNATIONAL',1,'Bộ quy định du lịch quốc tế','International travel regulations','INTERNATIONAL',E'# Du lịch quốc tế\n## Điều 1. Giấy tờ và xuất nhập cảnh\nChuẩn bị hộ chiếu, thị thực và giấy tờ theo yêu cầu từng quốc gia.\n## Điều 2. Hành lý\nTuân thủ quy định của hãng tàu và cơ quan sở tại.\n## Điều 3. An toàn\nThực hiện hướng dẫn của thuyền viên và thời hạn trở lại tàu.',E'# International travel\nPrepare passports, visas and required documents; follow baggage, immigration, safety and all-aboard instructions.','2026-12-04'),
('POL-BOOKING',1,'Quy định đặt vé, hủy vé và hoàn tiền','Booking, cancellation and refunds','ALL',E'# Đặt vé và thanh toán\n## Điều 1. Giá vé\nBáo giá thể hiện giá gói, phí cảng, bảo hiểm lựa chọn và thuế áp dụng.\n## Điều 2. Hủy và hoàn tiền\nÁp dụng điều khoản thương mại và phiên bản chính sách đã chấp nhận khi đặt vé; phân biệt khách hủy và doanh nghiệp hủy.\n## Điều 3. Thay đổi\nThông báo thay đổi và xử lý quyền lợi theo hợp đồng và pháp luật.',E'# Booking and refunds\nThe quote itemizes fare, port fees, optional insurance and applicable taxes. Cancellation and refunds follow the accepted commercial terms and applicable law.','2026-12-04') ON CONFLICT(document_code,version) DO NOTHING;
-- Preserve previous private regulations as a reviewable draft. Do not auto-publish or modify historical bookings.
UPDATE public."Cruise" c SET private_regulation_content=q.body,private_regulation_revision=1
FROM (SELECT owning_cruise_id,string_agg('## '||name||E'\n'||coalesce(description,'')||E'\nGiá trị: '||value||coalesce(' '||unit::text,''),E'\n\n' ORDER BY regulation_code,regulation_id) body FROM public."OperationalRegulation" WHERE owning_cruise_id IS NOT NULL GROUP BY owning_cruise_id) q
WHERE c.cruise_id=q.owning_cruise_id AND c.status='DRAFT' AND c.opened_for_sale_at IS NULL AND c.private_regulation_content IS NULL;
