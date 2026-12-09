package com.casms.ship.service;

import com.casms.activity.service.InsuranceReferencePlanService;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.staffing.AssignedCruiseManagers;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseInsuranceService {
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CruiseServiceSupply serviceSupply;
    private final CruiseWorkHandoffService handoffs;
    private final InsuranceReferencePlanService insurancePlans;

    public enum Risk { LOW, MEDIUM, HIGH }
    public record Confirmation(
            String expectedFingerprint, int expectedRevision, UUID supplierId,
            String planCode, Integer expectedPlanRevision,
            Risk riskLevel, String assessmentNote,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd, OffsetDateTime validFrom,
            OffsetDateTime validTo, String policyReference, String coverageTerms, String exclusions) {
        public Confirmation(String expectedFingerprint, int expectedRevision, UUID supplierId, Risk riskLevel, String assessmentNote,
                BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd, OffsetDateTime validFrom,
                OffsetDateTime validTo, String policyReference, String coverageTerms, String exclusions) {
            this(expectedFingerprint, expectedRevision, supplierId, null, null, riskLevel, assessmentNote,
                    premiumPerPersonDayVnd, sumInsuredVnd, validFrom, validTo, policyReference, coverageTerms, exclusions);
        }
    }
    @Schema(description = "Ngữ cảnh chuyến tối thiểu phục vụ Finance kiểm tra bảo hiểm và đọc lại trạng thái workflow.")
    public record CruiseContext(
            @Schema(description = "Mã định danh chuyến (UUID).") UUID cruiseId,
            @Schema(description = "Mã nghiệp vụ chuyến.") String cruiseCode,
            @Schema(description = "Tên chuyến khởi hành.") String cruiseName,
            @Schema(description = "Phạm vi chuyến dự kiến (DOMESTIC / INTERNATIONAL). Có thể null nếu chưa xác định.") String plannedScope,
            @Schema(description = "Trạng thái chuyến (DRAFT, PUBLISHED, IN_PROGRESS, COMPLETED, CANCELLED).") String cruiseStatus,
            @Schema(description = "Thời điểm khởi hành (ISO-8601 kèm offset múi giờ).") OffsetDateTime departureAt,
            @Schema(description = "Thời điểm kết thúc chuyến (ISO-8601 kèm offset múi giờ).") OffsetDateTime returnAt,
            @Schema(description = "ID StaffingRequest hiện hành (ưu tiên V3 đang hoạt động). Null nếu chưa tạo workflow.") UUID staffingRequestId,
            @Schema(description = "Phiên bản workflow của StaffingRequest hiện hành (ví dụ V3). Null nếu chưa tạo.") String workflowVersion,
            @Schema(description = "Trạng thái workflow StaffingRequest hiện hành (ví dụ PENDING_FINANCE, PENDING_SHIP_REVIEW). Null nếu chưa tạo.") String workflowStatus,
            @Schema(description = "Revision của StaffingRequest (tách biệt với revision của bảo hiểm và gói tham chiếu). Null nếu chưa tạo.") Long workflowRevision,
            @Schema(description = "Trạng thái bàn giao ASM (PENDING, IN_PROGRESS, COMPLETED, RETURNED). Null nếu chưa bàn giao ASM.") String asmHandoffStatus) {}

    @Schema(description = "Khả năng thao tác và danh sách blocker cho Finance trên bảo hiểm chuyến.")
    public record Capabilities(
            @Schema(description = "Có được phép xác nhận bảo hiểm cơ sở (PUT baseline) hay không.") boolean canConfirmBaseline,
            @Schema(description = "Danh sách mã blocker chặn xác nhận baseline.") List<String> baselineBlockers,
            @Schema(description = "Có được phép thêm gói bảo hiểm bổ sung (POST optional-addons) hay không.") boolean canCreateOptionalAddon,
            @Schema(description = "Danh sách mã blocker chặn tạo gói bổ sung.") List<String> optionalAddonBlockers) {}

    @Schema(description = "Bản ghi trong hộp thư công việc bảo hiểm của Finance Officer.")
    public record InboxItem(
            @Schema(description = "Mã định danh chuyến (UUID).") UUID cruiseId,
            @Schema(description = "Mã nghiệp vụ chuyến.") String cruiseCode,
            @Schema(description = "Tên chuyến khởi hành.") String cruiseName,
            @Schema(description = "Phạm vi chuyến dự kiến (DOMESTIC / INTERNATIONAL).") String plannedScope,
            @Schema(description = "Trạng thái chuyến.") String cruiseStatus,
            @Schema(description = "Thời điểm khởi hành (ISO-8601 kèm offset múi giờ).") OffsetDateTime departureAt,
            @Schema(description = "Thời điểm kết thúc chuyến (ISO-8601 kèm offset múi giờ).") OffsetDateTime returnAt,
            @Schema(description = "ID StaffingRequest hiện hành (ưu tiên V3). Null nếu chưa tạo.") UUID staffingRequestId,
            @Schema(description = "Phiên bản workflow StaffingRequest (V3/...). Null nếu chưa tạo.") String workflowVersion,
            @Schema(description = "Trạng thái workflow StaffingRequest hiện hành. Null nếu chưa tạo.") String workflowStatus,
            @Schema(description = "Revision của StaffingRequest. Null nếu chưa tạo.") Long workflowRevision,
            @Schema(description = "Trạng thái bàn giao ASM. Null nếu chưa có.") String asmHandoffStatus,
            @Schema(description = "ID lựa chọn bảo hiểm cơ sở đang CONFIRMED. Null nếu chưa xác nhận.") UUID baselineSelectionId,
            @Schema(description = "Trạng thái bảo hiểm cơ sở hiện tại (CONFIRMED hoặc null).") String baselineStatus,
            @Schema(description = "Bảo hiểm cơ sở hiện có còn khớp programFingerprint hiện hành hay không.") boolean baselineCurrent,
            @Schema(description = "Revision của lựa chọn bảo hiểm cơ sở hiện tại (0 nếu chưa có).") int baselineRevision,
            @Schema(description = "Mức rủi ro của bảo hiểm cơ sở hiện tại (LOW/MEDIUM/HIGH).") String baselineRiskLevel,
            @Schema(description = "Mã gói bảo hiểm cơ sở đã chọn.") String baselinePlanCode,
            @Schema(description = "Số lượng gói bảo hiểm bổ sung đang mở bán (CONFIRMED).") int activeOptionalAddonCount,
            @Schema(description = "Finance có thể xác nhận baseline lúc này hay không.") boolean canConfirmBaseline,
            @Schema(description = "Finance có thể tạo gói bảo hiểm bổ sung lúc này hay không.") boolean canCreateOptionalAddon,
            @Schema(description = "True nếu chuyến hiện chỉ đọc với Finance (không thể xác nhận baseline, không thể tạo mới và không có gói bổ sung đang hoạt động).") boolean readOnly,
            @Schema(description = "Danh sách mã blocker liên quan tới thao tác bảo hiểm.") List<String> blockers) {}

    public record View(String programFingerprint, UUID selectionId, boolean current, int revision,
            UUID supplierId, String supplierName, String planCode, String riskLevel, String assessmentNote,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
            OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
            String coverageTerms, String exclusions, String status,
            List<OptionalAddonView> optionalAddons,
            CruiseContext context,
            Capabilities capabilities) {
        public View(String programFingerprint, UUID selectionId, boolean current, int revision,
                UUID supplierId, String supplierName, String planCode, String riskLevel, String assessmentNote,
                BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
                OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
                String coverageTerms, String exclusions, String status,
                List<OptionalAddonView> optionalAddons) {
            this(programFingerprint, selectionId, current, revision,
                    supplierId, supplierName, planCode, riskLevel, assessmentNote,
                    premiumPerPersonDayVnd, sumInsuredVnd, validFrom, validTo, policyReference,
                    coverageTerms, exclusions, status, optionalAddons, null, null);
        }

        public View(String programFingerprint, UUID selectionId, boolean current, int revision) {
            this(programFingerprint, selectionId, current, revision,
                    null, null, null, null, null, null, null, null, null, null, null, null, null, List.of(), null, null);
        }
    }
    private record Window(OffsetDateTime start, OffsetDateTime end) {}
    record WorkflowEligibility(boolean v3PendingFinance, boolean v3OtherActive, boolean anyV3, boolean legacyActive) {
        boolean readyForBaseline() {
            if (v3PendingFinance && !v3OtherActive) return true;
            if (anyV3) return false;
            return legacyActive;
        }
    }

    @Transactional(readOnly=true)
    public List<InsuranceReferencePlanService.Plan> planOptions(UUID cruise, UUID supplier,
            String kind, String risk, CasmsPrincipal actor) {
        requireAssigned(cruise, actor);
        if ("OPTIONAL_ADDON".equals(kind)) {
            String baselineRisk = requireCurrentBaselineRisk(cruise);
            if (!baselineRisk.equals(risk)) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INSURANCE_OPTIONAL_RISK_MISMATCH",
                        "Mức rủi ro của gói bảo hiểm bổ sung phải khớp bảo hiểm cơ sở hiện hành (" + baselineRisk + ").");
            }
        }
        return insurancePlans.optionsForCruise(cruise, supplier, kind, risk);
    }

    private String requireCurrentBaselineRisk(UUID cruise) {
        String fp = fingerprint(cruise);
        var rows = jdbc.queryForList("""
                SELECT risk_level, program_fingerprint
                FROM "CruiseInsuranceSelection"
                WHERE cruise_id=? AND coverage_kind='BASELINE' AND status='CONFIRMED'
                ORDER BY revision DESC LIMIT 1
                """, cruise);
        if (rows.isEmpty() || !fp.equals(rows.getFirst().get("program_fingerprint"))) {
            throw new BusinessException(HttpStatus.CONFLICT, "INSURANCE_BASELINE_REQUIRED",
                    "Cần xác nhận bảo hiểm cơ sở (BASELINE) khớp chương trình hiện hành trước khi cấu hình gói bổ sung.");
        }
        return String.valueOf(rows.getFirst().get("risk_level"));
    }

    private static void verifyOptionalClientTermsMatch(
            InsuranceReferencePlanService.Plan plan,
            BigDecimal clientPremium, BigDecimal clientSumInsured,
            String clientTerms, String clientExclusions) {
        if (clientPremium != null && clientPremium.compareTo(plan.premiumPerPersonDayVnd()) != 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "INSURANCE_PLAN_TERMS_CHANGED",
                    "Phí bảo hiểm gửi lên không khớp danh mục gói bảo hiểm hiện hành. Hãy tải lại gói.");
        }
        if (clientSumInsured != null && clientSumInsured.compareTo(plan.targetSumInsuredVnd()) != 0) {
            throw new BusinessException(HttpStatus.CONFLICT, "INSURANCE_PLAN_TERMS_CHANGED",
                    "Mức bảo hiểm gửi lên không khớp danh mục gói bảo hiểm hiện hành. Hãy tải lại gói.");
        }
        if (clientTerms != null && !clientTerms.isBlank() && !clientTerms.strip().equals(plan.coverageNote().strip())) {
            throw new BusinessException(HttpStatus.CONFLICT, "INSURANCE_PLAN_TERMS_CHANGED",
                    "Quyền lợi bảo hiểm gửi lên không khớp danh mục gói bảo hiểm hiện hành. Hãy tải lại gói.");
        }
        if (clientExclusions != null && !clientExclusions.isBlank() && !clientExclusions.strip().equals(plan.exclusions().strip())) {
            throw new BusinessException(HttpStatus.CONFLICT, "INSURANCE_PLAN_TERMS_CHANGED",
                    "Điều khoản loại trừ gửi lên không khớp danh mục gói bảo hiểm hiện hành. Hãy tải lại gói.");
        }
    }

    @Transactional(readOnly = true)
    public List<InboxItem> financeInbox(CasmsPrincipal actor) {
        if (actor == null || !actor.hasRole(Role.FINANCE_OFFICER)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "INSURANCE_FINANCE_SCOPE_FORBIDDEN",
                    "Chỉ Finance Officer được phân công mới được xem hộp thư bảo hiểm.");
        }
        String assignedPredicate = AssignedCruiseManagers.exists("c.cruise_id", "?", "FINANCE_OFFICER");
        return jdbc.query("""
                SELECT c.cruise_id, c.cruise_code, c.cruise_name, c.planned_scope, c.status::text AS cruise_status,
                       c.departure_datetime, c.return_datetime,
                       sr.request_id, sr.workflow_version, sr.status AS workflow_status, sr.revision AS workflow_revision,
                       asm_h.status AS asm_handoff_status,
                       (c.status = 'DRAFT' AND coalesce(cpr.status, 'DRAFT') IN ('DRAFT','WITHDRAWN','REVISION_REQUESTED')) AS can_change,
                       EXISTS (SELECT 1 FROM "StaffingRequest" s1 WHERE s1.cruise_id=c.cruise_id AND s1.workflow_version='V3' AND s1.status='PENDING_FINANCE') AS has_v3_pending_finance,
                       EXISTS (SELECT 1 FROM "StaffingRequest" s2 WHERE s2.cruise_id=c.cruise_id AND s2.workflow_version='V3' AND s2.status NOT IN ('PENDING_FINANCE','CANCELLED','RETURNED')) AS has_v3_other_active,
                       EXISTS (SELECT 1 FROM "StaffingRequest" s3 WHERE s3.cruise_id=c.cruise_id AND s3.workflow_version='V3') AS has_any_v3,
                       EXISTS (SELECT 1 FROM "StaffingRequest" s4 WHERE s4.cruise_id=c.cruise_id AND s4.workflow_version<>'V3' AND s4.status NOT IN ('CANCELLED','RETURNED')) AS has_legacy_active,
                       base.selection_id AS base_selection_id, base.status AS base_status,
                       base.program_fingerprint AS base_fingerprint, COALESCE(base.revision, 0) AS base_revision,
                       base.risk_level AS base_risk_level, base.plan_code AS base_plan_code,
                       (SELECT count(*) FROM "CruiseInsuranceSelection" opt
                        WHERE opt.cruise_id=c.cruise_id AND opt.coverage_kind='OPTIONAL_ADDON' AND opt.status='CONFIRMED') AS active_optional_count
                FROM "Cruise" c
                LEFT JOIN LATERAL (
                    SELECT r.request_id, r.workflow_version, r.status, r.revision
                    FROM "StaffingRequest" r
                    WHERE r.cruise_id = c.cruise_id
                    ORDER BY
                        (r.workflow_version = 'V3' AND r.status NOT IN ('CANCELLED','RETURNED')) DESC,
                        (r.workflow_version = 'V3') DESC,
                        (r.status NOT IN ('CANCELLED','RETURNED')) DESC,
                        r.requested_at DESC,
                        r.request_id DESC
                    LIMIT 1
                ) sr ON true
                LEFT JOIN "CruiseWorkHandoff" asm_h ON asm_h.cruise_id = c.cruise_id AND asm_h.work_group = 'ASM'
                LEFT JOIN "CruisePlanReview" cpr ON cpr.cruise_id = c.cruise_id
                LEFT JOIN LATERAL (
                    SELECT i.selection_id, i.status, i.program_fingerprint, i.revision, i.risk_level, i.plan_code
                    FROM "CruiseInsuranceSelection" i
                    WHERE i.cruise_id = c.cruise_id AND i.coverage_kind = 'BASELINE' AND i.status = 'CONFIRMED'
                    ORDER BY i.revision DESC
                    LIMIT 1
                ) base ON true
                WHERE %s
                ORDER BY
                    (sr.workflow_version = 'V3' AND sr.status = 'PENDING_FINANCE') DESC,
                    (c.status NOT IN ('CANCELLED','COMPLETED')) DESC,
                    c.departure_datetime ASC NULLS LAST,
                    c.cruise_id
                """.formatted(assignedPredicate), (rs, rowNum) -> {
            UUID cruiseId = rs.getObject("cruise_id", UUID.class);
            OffsetDateTime dep = rs.getObject("departure_datetime", OffsetDateTime.class);
            OffsetDateTime ret = rs.getObject("return_datetime", OffsetDateTime.class);
            String asmStatus = rs.getString("asm_handoff_status");
            boolean canChange = rs.getBoolean("can_change");
            WorkflowEligibility wf = new WorkflowEligibility(
                    rs.getBoolean("has_v3_pending_finance"),
                    rs.getBoolean("has_v3_other_active"),
                    rs.getBoolean("has_any_v3"),
                    rs.getBoolean("has_legacy_active"));
            UUID baseSelId = rs.getObject("base_selection_id", UUID.class);
            String baseFp = rs.getString("base_fingerprint");
            boolean baselineCurrent = baseSelId != null && baseFp != null && fingerprint(cruiseId).equals(baseFp);
            int activeOptionalCount = rs.getInt("active_optional_count");
            Capabilities caps = evaluateCapabilities(
                    true, "COMPLETED".equals(asmStatus), canChange, wf, dep, ret, baselineCurrent);
            boolean readOnly = !caps.canConfirmBaseline() && !caps.canCreateOptionalAddon() && activeOptionalCount == 0;
            Set<String> blockers = new LinkedHashSet<>();
            if (!baselineCurrent) {
                blockers.addAll(caps.baselineBlockers());
                blockers.addAll(caps.optionalAddonBlockers());
            } else if (!caps.canCreateOptionalAddon()) {
                blockers.addAll(caps.optionalAddonBlockers());
            }
            Long wfRev = rs.getObject("workflow_revision") != null ? rs.getLong("workflow_revision") : null;
            return new InboxItem(
                    cruiseId,
                    rs.getString("cruise_code"),
                    rs.getString("cruise_name"),
                    rs.getString("planned_scope"),
                    rs.getString("cruise_status"),
                    dep,
                    ret,
                    rs.getObject("request_id", UUID.class),
                    rs.getString("workflow_version"),
                    rs.getString("workflow_status"),
                    wfRev,
                    asmStatus,
                    baseSelId,
                    rs.getString("base_status"),
                    baselineCurrent,
                    rs.getInt("base_revision"),
                    rs.getString("base_risk_level"),
                    rs.getString("base_plan_code"),
                    activeOptionalCount,
                    caps.canConfirmBaseline(),
                    caps.canCreateOptionalAddon(),
                    readOnly,
                    List.copyOf(blockers));
        }, actor.getUserId());
    }

    @Transactional(readOnly=true)
    public View current(UUID cruise, CasmsPrincipal actor) {
        requireReadAccess(cruise, actor);
        return view(cruise, fingerprint(cruise), actor);
    }

    @Transactional
    public View confirm(UUID cruise, Confirmation input, CasmsPrincipal actor) {
        Window window = jdbc.query("""
                SELECT departure_datetime,return_datetime FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, (rs,row) -> new Window(rs.getObject(1,OffsetDateTime.class),rs.getObject(2,OffsetDateTime.class)), cruise)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Cruise",cruise));
        requireAssigned(cruise, actor);
        if (!handoffs.asmHandoffCompleted(cruise) || !handoffs.canChange(cruise)) {
            throw new BusinessException(HttpStatus.CONFLICT,"INSURANCE_PROGRAM_NOT_READY",
                    "Chương trình cần hoàn tất ASM và hồ sơ còn trong giai đoạn chuẩn bị.");
        }
        String fingerprint = fingerprint(cruise);
        if (!fingerprint.equals(input.expectedFingerprint()) || view(cruise,fingerprint).revision()!=input.expectedRevision()) {
            throw new BusinessException(HttpStatus.CONFLICT,"INSURANCE_PROGRAM_STALE",
                    "Chương trình đã đổi. Tải lại trước khi xác nhận bảo hiểm.");
        }
        if (!workflowEligibility(cruise).readyForBaseline()) {
            throw new BusinessException(HttpStatus.CONFLICT, "INSURANCE_PROGRAM_NOT_READY",
                    "Chuyến phải có yêu cầu workflow V3 đang ở trạng thái PENDING_FINANCE (hoặc workflow legacy còn hiệu lực) trước khi xác nhận bảo hiểm cơ sở.");
        }
        if (window.start()==null || window.end()==null
                || input.validFrom()==null || input.validTo()==null
                || input.validFrom().isAfter(window.start()) || input.validTo().isBefore(window.end())
                || !input.validTo().isAfter(input.validFrom())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"INSURANCE_COVERAGE_INVALID",
                    "Thời hạn bảo hiểm phải bao phủ toàn bộ chuyến.");
        }
        if (input.planCode() == null || input.planCode().isBlank() || input.expectedPlanRevision() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INSURANCE_PLAN_REQUIRED",
                    "Cần chọn mã gói bảo hiểm (planCode) và phiên bản gói (expectedPlanRevision) từ danh mục.");
        }
        var plan = insurancePlans.requireForCruise(
                cruise, input.supplierId(), input.planCode(),
                "BASELINE", input.riskLevel().name(), input.expectedPlanRevision());
        verifyOptionalClientTermsMatch(plan, input.premiumPerPersonDayVnd(), input.sumInsuredVnd(),
                input.coverageTerms(), input.exclusions());

        int revision = jdbc.queryForObject("""
                SELECT COALESCE(max(revision),0)+1 FROM "CruiseInsuranceSelection" WHERE cruise_id=?
                """, Integer.class, cruise);
        jdbc.update("""
                UPDATE "CruiseInsuranceSelection" SET status='SUPERSEDED'
                WHERE cruise_id=? AND coverage_kind='BASELINE' AND status='CONFIRMED'
                """, cruise);
        jdbc.update("""
                INSERT INTO "CruiseInsuranceSelection" (cruise_id,revision,supplier_id,plan_code,risk_level,program_fingerprint,
                    assessment_note,premium_per_person_day_vnd,sum_insured_vnd,valid_from,valid_to,policy_reference,
                    coverage_terms,exclusions,status,actor_id,coverage_kind)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,'CONFIRMED',?,'BASELINE')
                """, cruise, revision, plan.supplierId(), plan.planCode(), plan.riskLevel(), fingerprint, input.assessmentNote(),
                plan.premiumPerPersonDayVnd(), plan.targetSumInsuredVnd(), input.validFrom(), input.validTo(),
                input.policyReference().strip(), plan.coverageNote(), plan.exclusions(), actor.getUserId());
        jdbc.update("""
                WITH promoted AS (
                    UPDATE "StaffingRequest" SET status='PENDING_SHIP_REVIEW',revision=revision+1,updated_at=now()
                    WHERE cruise_id=? AND workflow_version='V3' AND status='PENDING_FINANCE'
                    RETURNING request_id,revision
                ), decision AS (
                    INSERT INTO "StaffingDecision" (request_id,revision,action,actor_id)
                    SELECT request_id,revision,'FINANCE_INSURANCE_CONFIRMED',? FROM promoted
                )
                INSERT INTO "Notification" (notification_id,recipient_user_id,notification_type,title,content,created_at)
                SELECT gen_random_uuid(),u.user_id,'STAFFING_WORKFLOW',
                       'Rà soát phương án tàu','Bảo hiểm chuyến đã xác nhận. Vui lòng rà soát phương án tàu.',now()
                FROM "User" u WHERE %s AND EXISTS (SELECT FROM promoted)
                """.formatted(AssignedCruiseManagers.exists("?", "u.user_id", "SHIP_MANAGER")),
                cruise, actor.getUserId(), cruise);
        if (serviceSupply != null) {
            jdbc.queryForList("SELECT request_id FROM \"StaffingRequest\" WHERE cruise_id=? AND workflow_version='V3' AND status='PENDING_SHIP_REVIEW'",
                    UUID.class, cruise).forEach(reqId -> serviceSupply.inheritLongTermStations(reqId, cruise));
        }
        return view(cruise, fingerprint, actor);
    }

    public boolean hasCurrentEvidence(UUID cruise) {
        return view(cruise, fingerprint(cruise)).current();
    }

    public void requireCurrentEvidence(UUID cruise) {
        if (!hasCurrentEvidence(cruise)) {
            throw new BusinessException(HttpStatus.CONFLICT,"INSURANCE_PROGRAM_STALE",
                    "Cần xác nhận bảo hiểm theo chương trình hiện tại.");
        }
    }

    private void requireReadAccess(UUID cruise, CasmsPrincipal actor) {
        boolean finance = actor.hasRole(com.casms.identity.enums.Role.FINANCE_OFFICER)
                && Boolean.TRUE.equals(jdbc.queryForObject("SELECT " +
                        AssignedCruiseManagers.exists("?", "?", "FINANCE_OFFICER"),
                        Boolean.class, cruise, actor.getUserId()));
        boolean crm = actor.hasRole(com.casms.identity.enums.Role.CRUISE_MANAGER)
                && AssignedCruiseManagers.isCruiseCoordinator(jdbc, cruise, actor.getUserId());
        boolean ops = actor.hasRole(com.casms.identity.enums.Role.OPERATIONS_MANAGER)
                && (AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruise, actor.getUserId())
                        || Boolean.TRUE.equals(jdbc.queryForObject("SELECT " +
                                AssignedCruiseManagers.exists("?", "?", "OPERATIONS_MANAGER"),
                                Boolean.class, cruise, actor.getUserId())));
        if (!finance && !crm && !ops) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "INSURANCE_READ_SCOPE_FORBIDDEN",
                    "Chỉ Finance, CRM coordinator hoặc OPS được phân công mới được xem bảo hiểm chuyến.");
        }
    }

    private void requireAssigned(UUID cruise, CasmsPrincipal actor) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT " +
                AssignedCruiseManagers.exists("?","?","FINANCE_OFFICER"),
                Boolean.class, cruise, actor.getUserId()))) {
            throw new BusinessException(HttpStatus.FORBIDDEN,"INSURANCE_FINANCE_SCOPE_FORBIDDEN",
                    "Chỉ Finance được phân công mới xử lý bảo hiểm chuyến.");
        }
    }

    private boolean isAssignedFinance(UUID cruise, CasmsPrincipal actor) {
        if (actor == null || !actor.hasRole(Role.FINANCE_OFFICER)) {
            return false;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT " +
                AssignedCruiseManagers.exists("?", "?", "FINANCE_OFFICER"),
                Boolean.class, cruise, actor.getUserId()));
    }

    private WorkflowEligibility workflowEligibility(UUID cruise) {
        return jdbc.queryForObject("""
                SELECT
                    EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3' AND status='PENDING_FINANCE') AS has_v3_pending_finance,
                    EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3' AND status NOT IN ('PENDING_FINANCE','CANCELLED','RETURNED')) AS has_v3_other_active,
                    EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3') AS has_any_v3,
                    EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version<>'V3' AND status NOT IN ('CANCELLED','RETURNED')) AS has_legacy_active
                """, (rs, rowNum) -> new WorkflowEligibility(
                rs.getBoolean("has_v3_pending_finance"),
                rs.getBoolean("has_v3_other_active"),
                rs.getBoolean("has_any_v3"),
                rs.getBoolean("has_legacy_active")), cruise, cruise, cruise, cruise);
    }

    private CruiseContext loadCruiseContext(UUID cruise) {
        return jdbc.query("""
                SELECT c.cruise_id, c.cruise_code, c.cruise_name, c.planned_scope, c.status::text AS cruise_status,
                       c.departure_datetime, c.return_datetime,
                       sr.request_id, sr.workflow_version, sr.status AS workflow_status, sr.revision AS workflow_revision,
                       asm_h.status AS asm_handoff_status
                FROM "Cruise" c
                LEFT JOIN LATERAL (
                    SELECT r.request_id, r.workflow_version, r.status, r.revision
                    FROM "StaffingRequest" r
                    WHERE r.cruise_id = c.cruise_id
                    ORDER BY
                        (r.workflow_version = 'V3' AND r.status NOT IN ('CANCELLED','RETURNED')) DESC,
                        (r.workflow_version = 'V3') DESC,
                        (r.status NOT IN ('CANCELLED','RETURNED')) DESC,
                        r.requested_at DESC,
                        r.request_id DESC
                    LIMIT 1
                ) sr ON true
                LEFT JOIN "CruiseWorkHandoff" asm_h ON asm_h.cruise_id = c.cruise_id AND asm_h.work_group = 'ASM'
                WHERE c.cruise_id = ?
                """, (rs, rowNum) -> new CruiseContext(
                rs.getObject("cruise_id", UUID.class),
                rs.getString("cruise_code"),
                rs.getString("cruise_name"),
                rs.getString("planned_scope"),
                rs.getString("cruise_status"),
                rs.getObject("departure_datetime", OffsetDateTime.class),
                rs.getObject("return_datetime", OffsetDateTime.class),
                rs.getObject("request_id", UUID.class),
                rs.getString("workflow_version"),
                rs.getString("workflow_status"),
                rs.getObject("workflow_revision") != null ? rs.getLong("workflow_revision") : null,
                rs.getString("asm_handoff_status")), cruise)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Cruise", cruise));
    }

    Capabilities evaluateCapabilities(
            boolean assignedFinance, boolean asmCompleted, boolean canChange,
            WorkflowEligibility workflow, OffsetDateTime departureAt, OffsetDateTime returnAt,
            boolean baselineCurrent) {
        Set<String> baselineBlockers = new LinkedHashSet<>();
        if (!assignedFinance) {
            baselineBlockers.add("INSURANCE_FINANCE_SCOPE_FORBIDDEN");
        }
        if (!asmCompleted || !canChange || workflow == null || !workflow.readyForBaseline()) {
            baselineBlockers.add("INSURANCE_PROGRAM_NOT_READY");
        }
        boolean validWindow = departureAt != null && returnAt != null && returnAt.isAfter(departureAt);
        if (!validWindow) {
            baselineBlockers.add("INSURANCE_COVERAGE_INVALID");
        }

        Set<String> optionalBlockers = new LinkedHashSet<>();
        if (!assignedFinance) {
            optionalBlockers.add("INSURANCE_FINANCE_SCOPE_FORBIDDEN");
        }
        if (!baselineCurrent) {
            optionalBlockers.add("INSURANCE_BASELINE_REQUIRED");
        }
        if (!validWindow) {
            optionalBlockers.add("INSURANCE_COVERAGE_INVALID");
        }
        return new Capabilities(
                baselineBlockers.isEmpty(), List.copyOf(baselineBlockers),
                optionalBlockers.isEmpty(), List.copyOf(optionalBlockers));
    }

    OptionalAddonView withOptionalCapabilities(
            OptionalAddonView raw, boolean assignedFinance, boolean baselineCurrent, boolean validWindow) {
        boolean active = "CONFIRMED".equals(raw.status());
        Set<String> blockers = new LinkedHashSet<>();
        if (!assignedFinance) {
            blockers.add("INSURANCE_FINANCE_SCOPE_FORBIDDEN");
        }
        if (!active) {
            blockers.add("OPTIONAL_INSURANCE_NOT_ACTIVE");
        }
        if (!baselineCurrent) {
            blockers.add("INSURANCE_BASELINE_REQUIRED");
        }
        if (!validWindow) {
            blockers.add("INSURANCE_COVERAGE_INVALID");
        }
        boolean canUpdate = assignedFinance && active && baselineCurrent && validWindow;
        boolean canRetire = assignedFinance && active;
        if (canUpdate && canRetire) {
            blockers.clear();
        }
        return new OptionalAddonView(
                raw.selectionId(), raw.cruiseId(), raw.supplierId(), raw.planCode(),
                raw.premiumPerPersonDayVnd(), raw.sumInsuredVnd(),
                raw.validFrom(), raw.validTo(), raw.policyReference(),
                raw.coverageTerms(), raw.exclusions(), raw.status(), raw.revision(),
                canUpdate, canRetire, List.copyOf(blockers));
    }

    private View view(UUID cruise, String hash) {
        return view(cruise, hash, null);
    }

    private View view(UUID cruise, String hash, CasmsPrincipal actor) {
        CruiseContext context = loadCruiseContext(cruise);
        boolean assignedFinance = isAssignedFinance(cruise, actor);
        boolean validWindow = context.departureAt() != null && context.returnAt() != null
                && context.returnAt().isAfter(context.departureAt());

        var baselineRow = jdbc.query("""
                SELECT i.selection_id, i.program_fingerprint, i.revision,
                       i.supplier_id, s.supplier_name, i.plan_code, i.risk_level, i.assessment_note,
                       i.premium_per_person_day_vnd, i.sum_insured_vnd,
                       i.valid_from, i.valid_to, i.policy_reference,
                       i.coverage_terms, i.exclusions, i.status
                FROM "CruiseInsuranceSelection" i
                LEFT JOIN "Supplier" s ON s.supplier_id = i.supplier_id
                WHERE i.cruise_id=? AND i.coverage_kind='BASELINE' AND i.status='CONFIRMED'
                ORDER BY i.revision DESC LIMIT 1
                """, (rs, row) -> new View(
                        hash,
                        rs.getObject("selection_id", UUID.class),
                        hash.equals(rs.getString("program_fingerprint")),
                        rs.getInt("revision"),
                        rs.getObject("supplier_id", UUID.class),
                        rs.getString("supplier_name"),
                        rs.getString("plan_code"),
                        rs.getString("risk_level"),
                        rs.getString("assessment_note"),
                        rs.getBigDecimal("premium_per_person_day_vnd"),
                        rs.getBigDecimal("sum_insured_vnd"),
                        rs.getObject("valid_from", OffsetDateTime.class),
                        rs.getObject("valid_to", OffsetDateTime.class),
                        rs.getString("policy_reference"),
                        rs.getString("coverage_terms"),
                        rs.getString("exclusions"),
                        rs.getString("status"),
                        List.of(),
                        context,
                        null),
                cruise).stream().findFirst().orElse(new View(
                        hash, null, false, 0,
                        null, null, null, null, null, null, null, null, null, null, null, null, null,
                        List.of(), context, null));

        boolean baselineCurrent = baselineRow.current();
        Capabilities capabilities = evaluateCapabilities(
                assignedFinance,
                "COMPLETED".equals(context.asmHandoffStatus()),
                handoffs.canChange(cruise),
                workflowEligibility(cruise),
                context.departureAt(),
                context.returnAt(),
                baselineCurrent);
        List<OptionalAddonView> addons = listAllOptionalAddonsInternal(cruise).stream()
                .map(item -> withOptionalCapabilities(item, assignedFinance, baselineCurrent, validWindow))
                .toList();

        return new View(
                baselineRow.programFingerprint(), baselineRow.selectionId(), baselineRow.current(), baselineRow.revision(),
                baselineRow.supplierId(), baselineRow.supplierName(), baselineRow.planCode(), baselineRow.riskLevel(),
                baselineRow.assessmentNote(), baselineRow.premiumPerPersonDayVnd(), baselineRow.sumInsuredVnd(),
                baselineRow.validFrom(), baselineRow.validTo(), baselineRow.policyReference(),
                baselineRow.coverageTerms(), baselineRow.exclusions(), baselineRow.status(),
                addons, context, capabilities);
    }

    private String fingerprint(UUID cruise) {
        String evidence = jdbc.queryForObject("""
                SELECT jsonb_build_array(c.departure_datetime,c.return_datetime,c.planned_scope,c.ship_id,
                    (SELECT jsonb_agg(jsonb_build_array(s.cruise_stop_id,s.port_id,s.destination_id,s.planned_arrival,
                         s.planned_departure,s.status) ORDER BY s.cruise_stop_id)
                     FROM "CruiseStop" s JOIN "Itinerary" i USING(itinerary_id) WHERE i.cruise_id=c.cruise_id),
                    (SELECT jsonb_agg(to_jsonb(a)-CASE WHEN EXISTS (
                         SELECT FROM "StaffingRequest" r WHERE r.cruise_id=c.cruise_id AND r.workflow_version='V3'
                            AND r.status NOT IN ('CANCELLED','RETURNED')
                     ) THEN ARRAY['updated_at','created_at','area_object_id','deck_id','cabin_id']
                       ELSE ARRAY['updated_at','created_at'] END ORDER BY a.onboard_activity_id)
                     FROM "OnboardActivity" a WHERE a.cruise_id=c.cruise_id AND a.status<>'CANCELLED'),
                    (SELECT jsonb_agg(to_jsonb(e)-ARRAY['updated_at','created_at'] ORDER BY e.shore_excursion_id)
                     FROM "ShoreExcursion" e JOIN "CruiseStop" s USING(cruise_stop_id)
                     JOIN "Itinerary" i USING(itinerary_id) WHERE i.cruise_id=c.cruise_id AND e.status<>'CANCELLED'),
                    (SELECT jsonb_agg(to_jsonb(x)-ARRAY['area_id','terminal_id','revision'] ORDER BY x.assignment_id)
                     FROM "CruiseSupplyAssignment" x WHERE x.cruise_id=c.cruise_id AND x.status<>'CANCELLED'),
                    (SELECT jsonb_agg(to_jsonb(mi) ORDER BY mi.selection_id)
                     FROM "CruiseSupplierMenuItem" mi JOIN "CruiseSupplyAssignment" xa ON xa.assignment_id=mi.supply_assignment_id
                     WHERE xa.cruise_id=c.cruise_id AND xa.status<>'CANCELLED' AND mi.status<>'CANCELLED'))::text
                FROM "Cruise" c WHERE c.cruise_id=?
                """, String.class, cruise);
        return CruiseMainflowService.hash(evidence);
    }

    public record OptionalAddonInput(
            UUID supplierId, String planCode, Integer expectedPlanRevision,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
            OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
            String coverageTerms, String exclusions) {
        public OptionalAddonInput(
                UUID supplierId, String planCode, BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
                OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
                String coverageTerms, String exclusions) {
            this(supplierId, planCode, null, premiumPerPersonDayVnd, sumInsuredVnd,
                    validFrom, validTo, policyReference, coverageTerms, exclusions);
        }
    }
    public record OptionalAddonView(
            UUID selectionId, UUID cruiseId, UUID supplierId, String planCode,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
            OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
            String coverageTerms, String exclusions, String status, int revision,
            boolean canUpdate, boolean canRetire, List<String> blockers) {
        public OptionalAddonView(
                UUID selectionId, UUID cruiseId, UUID supplierId, String planCode,
                BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
                OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
                String coverageTerms, String exclusions, String status, int revision) {
            this(selectionId, cruiseId, supplierId, planCode, premiumPerPersonDayVnd, sumInsuredVnd,
                    validFrom, validTo, policyReference, coverageTerms, exclusions, status, revision,
                    false, false, List.of());
        }

        public OptionalAddonView(
                UUID selectionId, UUID cruiseId, UUID supplierId, String planCode,
                BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
                OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
                String coverageTerms, String exclusions, String status) {
            this(selectionId, cruiseId, supplierId, planCode, premiumPerPersonDayVnd, sumInsuredVnd,
                    validFrom, validTo, policyReference, coverageTerms, exclusions, status, 1,
                    false, false, List.of());
        }
    }

    private Window lockCruiseWindow(UUID cruise) {
        return jdbc.query("""
                SELECT departure_datetime, return_datetime FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, (rs, row) -> new Window(rs.getObject(1, OffsetDateTime.class), rs.getObject(2, OffsetDateTime.class)), cruise)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Cruise", cruise));
    }

    private InsuranceReferencePlanService.Plan validateAndRequireOptionalPlan(UUID cruise, Window window, OptionalAddonInput input) {
        if (input == null || input.supplierId() == null || input.planCode() == null || input.planCode().isBlank()
                || input.expectedPlanRevision() == null
                || input.validFrom() == null || input.validTo() == null || !input.validTo().isAfter(input.validFrom())
                || input.policyReference() == null || input.policyReference().isBlank()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "OPTIONAL_INSURANCE_INVALID",
                    "Thông tin gói bảo hiểm bổ sung không hợp lệ hoặc thiếu mã gói/phiên bản/chứng từ.");
        }
        if (window.start() == null || window.end() == null
                || input.validFrom().isAfter(window.start()) || input.validTo().isBefore(window.end())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INSURANCE_COVERAGE_INVALID",
                    "Thời hạn bảo hiểm bổ sung phải phủ toàn bộ chuyến.");
        }
        String baselineRisk = requireCurrentBaselineRisk(cruise);
        var plan = insurancePlans.requireForCruise(
                cruise, input.supplierId(), input.planCode(),
                "OPTIONAL_ADDON", baselineRisk, input.expectedPlanRevision());
        verifyOptionalClientTermsMatch(plan, input.premiumPerPersonDayVnd(), input.sumInsuredVnd(),
                input.coverageTerms(), input.exclusions());
        return plan;
    }

    @Transactional
    public OptionalAddonView createOptionalAddon(UUID cruise, OptionalAddonInput input, CasmsPrincipal actor) {
        Window window = lockCruiseWindow(cruise);
        requireAssigned(cruise, actor);
        var plan = validateAndRequireOptionalPlan(cruise, window, input);
        int nextRevision = jdbc.queryForObject(
                "SELECT COALESCE(max(revision),0)+1 FROM \"CruiseInsuranceSelection\" WHERE cruise_id=?",
                Integer.class, cruise);
        UUID selectionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseInsuranceSelection" (
                    selection_id, cruise_id, revision, plan_code, supplier_id, risk_level,
                    program_fingerprint, assessment_note, premium_per_person_day_vnd, sum_insured_vnd,
                    valid_from, valid_to, policy_reference, coverage_terms, exclusions,
                    status, actor_id, created_at, coverage_kind
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED', ?, now(), 'OPTIONAL_ADDON')
                """,
                selectionId, cruise, nextRevision, plan.planCode(), plan.supplierId(), plan.riskLevel(),
                fingerprint(cruise), plan.planCode(), plan.premiumPerPersonDayVnd(), plan.targetSumInsuredVnd(),
                java.sql.Timestamp.from(input.validFrom().toInstant()),
                java.sql.Timestamp.from(input.validTo().toInstant()),
                input.policyReference().trim(), plan.coverageNote(), plan.exclusions(), actor.getUserId());
        return withOptionalCapabilities(findOptionalAddonById(cruise, selectionId), true, true, true);
    }

    @Transactional
    public OptionalAddonView updateOptionalAddon(UUID cruise, UUID selectionId, int expectedRevision,
                                                 OptionalAddonInput input, CasmsPrincipal actor) {
        Window window = lockCruiseWindow(cruise);
        requireAssigned(cruise, actor);
        var currentRows = jdbc.queryForList("""
                SELECT selection_id, revision, status FROM "CruiseInsuranceSelection"
                WHERE selection_id=? AND cruise_id=? AND coverage_kind='OPTIONAL_ADDON'
                FOR UPDATE
                """, selectionId, cruise);
        if (currentRows.isEmpty()) {
            throw new ResourceNotFoundException("Optional insurance selection", selectionId);
        }
        var cur = currentRows.getFirst();
        if (!"CONFIRMED".equals(String.valueOf(cur.get("status")))) {
            throw new BusinessException(HttpStatus.CONFLICT, "OPTIONAL_INSURANCE_NOT_ACTIVE",
                    "Gói bảo hiểm bổ sung đã ngừng bán hoặc đã được thay thế.");
        }
        if (((Number) cur.get("revision")).intValue() != expectedRevision) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Phiên bản gói bảo hiểm bổ sung đã thay đổi. Vui lòng tải lại.");
        }
        var plan = validateAndRequireOptionalPlan(cruise, window, input);
        // Always supersede old selection & create a new revision so historical quotes/coverages remain immutable
        jdbc.update("""
                UPDATE "CruiseInsuranceSelection" SET status='SUPERSEDED'
                WHERE selection_id=? AND cruise_id=? AND coverage_kind='OPTIONAL_ADDON' AND status='CONFIRMED'
                """, selectionId, cruise);
        int nextRevision = jdbc.queryForObject(
                "SELECT COALESCE(max(revision),0)+1 FROM \"CruiseInsuranceSelection\" WHERE cruise_id=?",
                Integer.class, cruise);
        UUID newSelectionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO "CruiseInsuranceSelection" (
                    selection_id, cruise_id, revision, plan_code, supplier_id, risk_level,
                    program_fingerprint, assessment_note, premium_per_person_day_vnd, sum_insured_vnd,
                    valid_from, valid_to, policy_reference, coverage_terms, exclusions,
                    status, actor_id, created_at, coverage_kind
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED', ?, now(), 'OPTIONAL_ADDON')
                """,
                newSelectionId, cruise, nextRevision, plan.planCode(), plan.supplierId(), plan.riskLevel(),
                fingerprint(cruise), plan.planCode(), plan.premiumPerPersonDayVnd(), plan.targetSumInsuredVnd(),
                java.sql.Timestamp.from(input.validFrom().toInstant()),
                java.sql.Timestamp.from(input.validTo().toInstant()),
                input.policyReference().trim(), plan.coverageNote(), plan.exclusions(), actor.getUserId());
        return withOptionalCapabilities(findOptionalAddonById(cruise, newSelectionId), true, true, true);
    }

    @Transactional
    public OptionalAddonView retireOptionalAddon(UUID cruise, UUID selectionId, int expectedRevision, CasmsPrincipal actor) {
        lockCruiseWindow(cruise);
        requireAssigned(cruise, actor);
        var currentRows = jdbc.queryForList("""
                SELECT selection_id, revision, status FROM "CruiseInsuranceSelection"
                WHERE selection_id=? AND cruise_id=? AND coverage_kind='OPTIONAL_ADDON'
                FOR UPDATE
                """, selectionId, cruise);
        if (currentRows.isEmpty()) {
            throw new ResourceNotFoundException("Optional insurance selection", selectionId);
        }
        var cur = currentRows.getFirst();
        if (!"CONFIRMED".equals(String.valueOf(cur.get("status")))) {
            throw new BusinessException(HttpStatus.CONFLICT, "OPTIONAL_INSURANCE_ALREADY_RETIRED",
                    "Gói bảo hiểm bổ sung đã ngừng bán.");
        }
        if (((Number) cur.get("revision")).intValue() != expectedRevision) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Phiên bản gói bảo hiểm bổ sung đã thay đổi. Vui lòng tải lại.");
        }
        jdbc.update("""
                UPDATE "CruiseInsuranceSelection" SET status='SUPERSEDED'
                WHERE selection_id=? AND cruise_id=? AND coverage_kind='OPTIONAL_ADDON' AND status='CONFIRMED'
                """, selectionId, cruise);
        return withOptionalCapabilities(findOptionalAddonById(cruise, selectionId), true, hasCurrentEvidence(cruise), true);
    }

    @Transactional(readOnly = true)
    public List<OptionalAddonView> listOptionalAddonsForManagement(UUID cruise, CasmsPrincipal actor) {
        requireReadAccess(cruise, actor);
        CruiseContext context = loadCruiseContext(cruise);
        boolean assignedFinance = isAssignedFinance(cruise, actor);
        boolean baselineCurrent = hasCurrentEvidence(cruise);
        boolean validWindow = context.departureAt() != null && context.returnAt() != null
                && context.returnAt().isAfter(context.departureAt());
        return listAllOptionalAddonsInternal(cruise).stream()
                .map(item -> withOptionalCapabilities(item, assignedFinance, baselineCurrent, validWindow))
                .toList();
    }

    private List<OptionalAddonView> listAllOptionalAddonsInternal(UUID cruise) {
        return jdbc.query("""
                SELECT selection_id, cruise_id, supplier_id, COALESCE(plan_code, assessment_note) AS plan_code,
                       premium_per_person_day_vnd, sum_insured_vnd,
                       valid_from, valid_to, policy_reference, coverage_terms, exclusions, status, revision
                FROM "CruiseInsuranceSelection"
                WHERE cruise_id=? AND coverage_kind='OPTIONAL_ADDON'
                ORDER BY (status='CONFIRMED') DESC, revision DESC, selection_id
                """, (rs, i) -> new OptionalAddonView(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                rs.getObject(7, OffsetDateTime.class), rs.getObject(8, OffsetDateTime.class),
                rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getInt(13)), cruise);
    }

    private OptionalAddonView findOptionalAddonById(UUID cruise, UUID selectionId) {
        return listAllOptionalAddonsInternal(cruise).stream()
                .filter(item -> selectionId.equals(item.selectionId()))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Optional insurance selection", selectionId));
    }

    @Transactional(readOnly = true)
    public List<OptionalAddonView> listOptionalAddons(UUID cruise) {
        return jdbc.query("""
                SELECT s.selection_id, s.cruise_id, s.supplier_id, COALESCE(s.plan_code, s.assessment_note) AS plan_code,
                       s.premium_per_person_day_vnd, s.sum_insured_vnd,
                       s.valid_from, s.valid_to, s.policy_reference, s.coverage_terms, s.exclusions, s.status, s.revision
                FROM "CruiseInsuranceSelection" s
                JOIN "Cruise" c ON c.cruise_id=s.cruise_id
                WHERE s.cruise_id=? AND s.coverage_kind='OPTIONAL_ADDON' AND s.status='CONFIRMED'
                  AND c.opened_for_sale_at IS NOT NULL
                  AND c.status::text NOT IN ('DRAFT','CANCELLED','COMPLETED')
                  AND s.valid_from <= c.departure_datetime
                  AND s.valid_to >= c.return_datetime
                ORDER BY s.created_at, s.selection_id
                """, (rs, i) -> new OptionalAddonView(
                rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getString(4), rs.getBigDecimal(5), rs.getBigDecimal(6),
                rs.getObject(7, OffsetDateTime.class), rs.getObject(8, OffsetDateTime.class),
                rs.getString(9), rs.getString(10), rs.getString(11), rs.getString(12), rs.getInt(13)), cruise);
    }
}
