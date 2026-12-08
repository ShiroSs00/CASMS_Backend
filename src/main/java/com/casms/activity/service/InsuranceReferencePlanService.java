package com.casms.activity.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Supplier master catalogue only; confirmed cruise insurance snapshots are never modified here. */
@Service
@RequiredArgsConstructor
@Transactional
public class InsuranceReferencePlanService {
    private final JdbcTemplate jdbc;
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String FIELDS = """
        plan_code,supplier_id,name_vi,name_en,scope,risk_level,coverage_kind,
        premium_per_person_day_vnd,target_sum_insured_vnd,effective_from,effective_to,
        source_url,coverage_note,exclusions,status,revision,updated_at
        """;
    private static final String EXTERNAL_INSURER = """
        AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
        AND NOT EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
        AND EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
        AND NOT EXISTS (SELECT 1 FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability<>'INSURANCE')
        """;
    public record Plan(String planCode, UUID supplierId, String nameVi, String nameEn, String scope,
                       String riskLevel, String coverageKind, BigDecimal premiumPerPersonDayVnd,
                       BigDecimal targetSumInsuredVnd, LocalDate effectiveFrom, LocalDate effectiveTo,
                       String sourceUrl, String coverageNote, String exclusions, String status,
                       int revision, OffsetDateTime updatedAt) {}
    public record Input(String planCode, String nameVi, String nameEn, String scope, String riskLevel,
                        String coverageKind, BigDecimal premiumPerPersonDayVnd, BigDecimal targetSumInsuredVnd,
                        LocalDate effectiveFrom, LocalDate effectiveTo, String sourceUrl,
                        String coverageNote, String exclusions, Integer expectedRevision) {}
    private record CruiseWindow(String scope, LocalDate start, LocalDate end) {}
    private final RowMapper<Plan> mapper = (rs, n) -> new Plan(rs.getString("plan_code"),
            rs.getObject("supplier_id", UUID.class), rs.getString("name_vi"), rs.getString("name_en"),
            rs.getString("scope"), rs.getString("risk_level"), rs.getString("coverage_kind"),
            rs.getBigDecimal("premium_per_person_day_vnd"), rs.getBigDecimal("target_sum_insured_vnd"),
            rs.getObject("effective_from", LocalDate.class), rs.getObject("effective_to", LocalDate.class),
            rs.getString("source_url"), rs.getString("coverage_note"), rs.getString("exclusions"),
            rs.getString("status"), rs.getInt("revision"), rs.getObject("updated_at", OffsetDateTime.class));

    @Transactional(readOnly=true)
    public List<Plan> list(UUID supplier) {
        requireSupplier(supplier, false, false);
        return jdbc.query("SELECT " + FIELDS + " FROM \"InsuranceReferencePlan\" WHERE supplier_id=? ORDER BY status,scope,risk_level,coverage_kind,plan_code", mapper, supplier);
    }
    @Transactional(readOnly=true)
    public Plan detail(UUID supplier, String code) {
        requireSupplier(supplier, false, false);
        return find(supplier, code, false);
    }
    public Plan create(UUID supplier, Input in) {
        requireSupplier(supplier, false, true);
        validate(in);
        String code = normalizeCode(in.planCode());
        return jdbc.query("""
            INSERT INTO "InsuranceReferencePlan"(plan_code,supplier_id,name_vi,name_en,scope,risk_level,coverage_kind,
                premium_per_person_day_vnd,target_sum_insured_vnd,effective_from,effective_to,source_url,coverage_note,exclusions,status)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,'ESTIMATE') ON CONFLICT(plan_code) DO NOTHING RETURNING
            """ + FIELDS, mapper, code,supplier,in.nameVi().strip(),in.nameEn().strip(),in.scope(),in.riskLevel(),
                in.coverageKind(),in.premiumPerPersonDayVnd(),in.targetSumInsuredVnd(),in.effectiveFrom(),in.effectiveTo(),
                nullable(in.sourceUrl()),in.coverageNote().strip(),in.exclusions().strip()).stream().findFirst()
                .orElseThrow(() -> conflict("INSURANCE_PLAN_CODE_EXISTS","Mã gói bảo hiểm đã tồn tại."));
    }
    public Plan update(UUID supplier, String code, Input in) {
        requireSupplier(supplier,false,true);
        validate(in);
        Plan p=find(supplier,code,true);
        checkRevision(p,in.expectedRevision());
        if (!p.planCode().equalsIgnoreCase(normalizeCode(in.planCode())))
            throw invalid("INSURANCE_PLAN_CODE_IMMUTABLE","Không đổi mã gói; hãy tạo mã mới.");
        if (!"ESTIMATE".equals(p.status()) || referenced(p.planCode()))
            throw conflict("INSURANCE_PLAN_IMMUTABLE","Gói đã ngừng áp dụng hoặc có lịch sử. Tạo gói mới để thay đổi điều khoản.");
        return jdbc.queryForObject("""
            UPDATE "InsuranceReferencePlan" SET name_vi=?,name_en=?,scope=?,risk_level=?,coverage_kind=?,
              premium_per_person_day_vnd=?,target_sum_insured_vnd=?,effective_from=?,effective_to=?,source_url=?,coverage_note=?,exclusions=?,
              revision=revision+1,updated_at=now() WHERE supplier_id=? AND plan_code=? RETURNING
            """ + FIELDS,mapper,in.nameVi().strip(),in.nameEn().strip(),in.scope(),in.riskLevel(),in.coverageKind(),
                in.premiumPerPersonDayVnd(),in.targetSumInsuredVnd(),in.effectiveFrom(),in.effectiveTo(),nullable(in.sourceUrl()),
                in.coverageNote().strip(),in.exclusions().strip(),supplier,p.planCode());
    }
    public Plan retire(UUID supplier,String code,int expectedRevision) {
        requireSupplier(supplier,false,true);
        Plan p=find(supplier,code,true); checkRevision(p,expectedRevision);
        if ("RETIRED".equals(p.status())) return p;
        return jdbc.queryForObject("""
            UPDATE "InsuranceReferencePlan" SET status='RETIRED',revision=revision+1,updated_at=now()
            WHERE supplier_id=? AND plan_code=? RETURNING
            """ + FIELDS,mapper,supplier,p.planCode());
    }
    public void deleteUnused(UUID supplier,String code,int expectedRevision) {
        requireSupplier(supplier,false,true);
        Plan p=find(supplier,code,true); checkRevision(p,expectedRevision);
        if (referenced(p.planCode())) throw conflict("INSURANCE_PLAN_IN_USE","Gói có lịch sử sử dụng; chỉ được ngừng áp dụng.");
        jdbc.update("DELETE FROM \"InsuranceReferencePlan\" WHERE supplier_id=? AND plan_code=?",supplier,p.planCode());
    }

    /** Call only after CruiseInsuranceService has verified actor assignment/read access. */
    @Transactional(readOnly=true)
    public List<Plan> optionsForCruise(UUID cruise,UUID supplier,String kind,String risk) {
        requireSupplier(supplier,true,false);
        checkSelectionKind(kind,risk);
        CruiseWindow w=window(cruise);
        return eligible(supplier,kind,risk,w,null,false);
    }
    /** Call inside the existing cruise mutation transaction after locking the cruise and checking actor. */
    public Plan requireForCruise(UUID cruise,UUID supplier,String code,String kind,String risk) {
        requireSupplierForSelection(supplier);
        checkSelectionKind(kind,risk);
        CruiseWindow w=window(cruise);
        return eligible(supplier,kind,risk,w,normalizeCode(code),true).stream().findFirst()
            .orElseThrow(() -> invalid("INSURANCE_PLAN_NOT_ELIGIBLE","Gói không thuộc nhà bảo hiểm, không phù hợp mục đích/rủi ro/phạm vi, hết hiệu lực hoặc thiếu điều khoản."));
    }
    private List<Plan> eligible(UUID supplier,String kind,String risk,CruiseWindow w,String code,boolean lock) {
        LocalDate today=LocalDate.now(VN);
        return jdbc.query("SELECT " + FIELDS + " FROM \"InsuranceReferencePlan\" WHERE supplier_id=? AND scope=? AND risk_level=?"
                + " AND coverage_kind IN (?, 'BOTH') AND status='ESTIMATE'"
                + " AND effective_from<=? AND effective_from<=? AND (effective_to IS NULL OR (effective_to>=? AND effective_to>=?))"
                + " AND NULLIF(btrim(coverage_note),'') IS NOT NULL AND NULLIF(btrim(exclusions),'') IS NOT NULL"
                + " AND (?='BASELINE' OR premium_per_person_day_vnd>0)"
                + " AND (CAST(? AS varchar) IS NULL OR upper(plan_code)=?) ORDER BY premium_per_person_day_vnd,plan_code"
                + (lock ? " FOR SHARE" : ""), mapper,supplier,w.scope(),risk,kind,today,w.start(),today,w.end(),kind,code,code);
    }
    private CruiseWindow window(UUID cruise) {
        CruiseWindow w=jdbc.query("""
            SELECT planned_scope,(departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep,
             (return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret FROM "Cruise" WHERE cruise_id=?
            """,(rs,n)->new CruiseWindow(rs.getString("planned_scope"),rs.getObject("dep",LocalDate.class),rs.getObject("ret",LocalDate.class)),cruise)
                .stream().findFirst().orElseThrow(()->new ResourceNotFoundException("Cruise",cruise));
        if (w.scope()==null || !Set.of("DOMESTIC","INTERNATIONAL").contains(w.scope()) || w.start()==null || w.end()==null || w.end().isBefore(w.start()))
            throw invalid("INSURANCE_CRUISE_SCOPE_INVALID","Chuyến chưa có phạm vi và thời hạn hợp lệ.");
        return w;
    }
    private void requireSupplier(UUID supplier,boolean eligible,boolean lock) {
        String sql="SELECT s.supplier_id FROM \"Supplier\" s WHERE s.supplier_id=? " + EXTERNAL_INSURER
            + (eligible ? " AND s.status='ACTIVE' AND s.verification_status='VERIFIED'" : "")
            + (lock ? " FOR UPDATE OF s" : "");
        if(jdbc.queryForList(sql,UUID.class,supplier).isEmpty())
            throw invalid("INSURANCE_SUPPLIER_INELIGIBLE","Chỉ nhà cung cấp thuộc nhóm bảo hiểm mới được quản lý/chọn gói bảo hiểm; khi chọn cho chuyến phải hoạt động và đã xác minh.");
    }
    private void requireSupplierForSelection(UUID supplier) {
        // Share lock is compatible with concurrent cruises; avoids upgrading an existing share lock.
        String sql="SELECT s.supplier_id FROM \"Supplier\" s WHERE s.supplier_id=? " + EXTERNAL_INSURER
            + " AND s.status='ACTIVE' AND s.verification_status='VERIFIED' FOR SHARE OF s";
        if(jdbc.queryForList(sql,UUID.class,supplier).isEmpty())
            throw invalid("INSURANCE_SUPPLIER_INELIGIBLE","Nhà bảo hiểm chưa đủ điều kiện lựa chọn.");
    }
    public Plan requireForCruise(UUID cruise,UUID supplier,String code,String kind,String risk,int expectedRevision) {
        Plan plan=requireForCruise(cruise,supplier,code,kind,risk);
        checkRevision(plan,expectedRevision);
        return plan;
    }
    private Plan find(UUID supplier,String code,boolean lock) {
        return jdbc.query("SELECT " + FIELDS + " FROM \"InsuranceReferencePlan\" WHERE supplier_id=? AND upper(plan_code)=?"+(lock?" FOR UPDATE":""),mapper,supplier,normalizeCode(code))
            .stream().findFirst().orElseThrow(()->new BusinessException(HttpStatus.NOT_FOUND,"INSURANCE_PLAN_NOT_FOUND","Không tìm thấy gói của nhà bảo hiểm này."));
    }
    private boolean referenced(String code) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"CruiseInsuranceSelection\" WHERE plan_code=?)",Boolean.class,code));
    }
    private static void checkRevision(Plan p,Integer expected) {
        if(expected==null || expected!=p.revision()) throw conflict("INSURANCE_PLAN_REVISION_STALE","Gói bảo hiểm đã thay đổi. Hãy tải lại.");
    }
    private static void checkSelectionKind(String kind,String risk) {
        if(kind==null || risk==null || !Set.of("BASELINE","OPTIONAL_ADDON").contains(kind) || !Set.of("LOW","MEDIUM","HIGH").contains(risk))
            throw invalid("INSURANCE_PLAN_FILTER_INVALID","Mục đích hoặc mức rủi ro không hợp lệ.");
    }
    private static String normalizeCode(String s) {
        String code=s==null?"":s.strip().toUpperCase(Locale.ROOT);
        if(!code.matches("[A-Z0-9][A-Z0-9_-]{0,59}")) throw invalid("INSURANCE_PLAN_CODE_INVALID","Mã gói từ 1 đến 60 ký tự, chỉ gồm chữ, số, gạch nối hoặc gạch dưới.");
        return code;
    }
    private static String nullable(String s){return s==null||s.isBlank()?null:s.strip();}
    private static boolean nonblank(String s,int max){return s!=null&&!s.isBlank()&&s.strip().length()<=max;}
    private static boolean money(BigDecimal n){return n!=null&&n.signum()>=0&&n.scale()<=4&&n.precision()-n.scale()<=15;}
    private static void validate(Input in) {
        if(in==null || !nonblank(in.nameVi(),200) || !nonblank(in.nameEn(),200)
            || in.scope()==null || !Set.of("DOMESTIC","INTERNATIONAL").contains(in.scope())
            || in.riskLevel()==null || !Set.of("LOW","MEDIUM","HIGH").contains(in.riskLevel())
            || in.coverageKind()==null || !Set.of("BASELINE","OPTIONAL_ADDON","BOTH").contains(in.coverageKind())
            || !money(in.premiumPerPersonDayVnd()) || !money(in.targetSumInsuredVnd()) || in.targetSumInsuredVnd().signum()<=0
            || (!"BASELINE".equals(in.coverageKind())&&in.premiumPerPersonDayVnd().signum()<=0)
            || in.effectiveFrom()==null || (in.effectiveTo()!=null&&in.effectiveTo().isBefore(in.effectiveFrom()))
            || !nonblank(in.coverageNote(),20000)||!nonblank(in.exclusions(),20000)
            || (in.sourceUrl()!=null&&in.sourceUrl().length()>2000))
            throw invalid("INSURANCE_PLAN_INVALID","Kiểm tra tên, phạm vi, rủi ro, phí, quyền lợi, ngày hiệu lực và loại trừ.");
        normalizeCode(in.planCode());
    }
    private static BusinessException invalid(String code,String msg){return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,code,msg);}
    private static BusinessException conflict(String code,String msg){return new BusinessException(HttpStatus.CONFLICT,code,msg);}
}
