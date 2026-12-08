package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.staffing.AssignedCruiseManagers;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseInsuranceService {
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CruiseServiceSupply serviceSupply;
    private final CruiseWorkHandoffService handoffs;

    public enum Risk { LOW, MEDIUM, HIGH }
    public record Confirmation(String expectedFingerprint, int expectedRevision, UUID supplierId, Risk riskLevel, String assessmentNote,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd, OffsetDateTime validFrom,
            OffsetDateTime validTo, String policyReference, String coverageTerms, String exclusions) {}
    public record View(String programFingerprint, UUID selectionId, boolean current, int revision,
            UUID supplierId, String supplierName, String riskLevel, String assessmentNote,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
            OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
            String coverageTerms, String exclusions, String status,
            List<OptionalAddonView> optionalAddons) {
        public View(String programFingerprint, UUID selectionId, boolean current, int revision) {
            this(programFingerprint, selectionId, current, revision,
                    null, null, null, null, null, null, null, null, null, null, null, null, List.of());
        }
    }
    private record Window(OffsetDateTime start, OffsetDateTime end) {}

    @Transactional(readOnly=true)
    public View current(UUID cruise, CasmsPrincipal actor) {
        requireReadAccess(cruise, actor);
        return view(cruise, fingerprint(cruise));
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
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3'
                    AND status NOT IN ('PENDING_FINANCE','CANCELLED','RETURNED'))
                """,Boolean.class,cruise))) {
            throw new BusinessException(HttpStatus.CONFLICT,"INSURANCE_PROGRAM_NOT_READY",
                    "Yêu cầu V3 phải đang chờ Finance xác nhận.");
        }
        var eligible = jdbc.queryForList("""
                SELECT s.supplier_id FROM "Supplier" s WHERE s.supplier_id=?
                  AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                  AND EXISTS (SELECT FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                FOR SHARE OF s
                """, UUID.class, input.supplierId());
        if (eligible.isEmpty() || window.start()==null || window.end()==null
                || input.validFrom().isAfter(window.start()) || input.validTo().isBefore(window.end())
                || !input.validTo().isAfter(input.validFrom())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"INSURANCE_COVERAGE_INVALID",
                    "Nhà bảo hiểm và thời hạn phải phù hợp với toàn bộ chuyến.");
        }
        int revision = jdbc.queryForObject("""
                SELECT COALESCE(max(revision),0)+1 FROM "CruiseInsuranceSelection" WHERE cruise_id=?
                """, Integer.class, cruise);
        jdbc.update("""
                UPDATE "CruiseInsuranceSelection" SET status='SUPERSEDED'
                WHERE cruise_id=? AND coverage_kind='BASELINE' AND status='CONFIRMED'
                """, cruise);
        jdbc.update("""
                INSERT INTO "CruiseInsuranceSelection" (cruise_id,revision,supplier_id,risk_level,program_fingerprint,
                    assessment_note,premium_per_person_day_vnd,sum_insured_vnd,valid_from,valid_to,policy_reference,
                    coverage_terms,exclusions,status,actor_id,coverage_kind)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'CONFIRMED',?,'BASELINE')
                """, cruise, revision, input.supplierId(), input.riskLevel().name(), fingerprint, input.assessmentNote(),
                input.premiumPerPersonDayVnd(), input.sumInsuredVnd(), input.validFrom(), input.validTo(),
                input.policyReference(), input.coverageTerms(), input.exclusions(), actor.getUserId());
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
        return view(cruise,fingerprint);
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

    private View view(UUID cruise, String hash) {
        List<OptionalAddonView> addons = listAllOptionalAddonsInternal(cruise);
        return jdbc.query("""
                SELECT i.selection_id, i.program_fingerprint, i.revision,
                       i.supplier_id, s.supplier_name, i.risk_level, i.assessment_note,
                       i.premium_per_person_day_vnd, i.sum_insured_vnd,
                       i.valid_from, i.valid_to, i.policy_reference,
                       i.coverage_terms, i.exclusions, i.status
                FROM "CruiseInsuranceSelection" i
                LEFT JOIN "Supplier" s ON s.supplier_id = i.supplier_id
                WHERE i.cruise_id=? AND i.coverage_kind='BASELINE' AND i.status='CONFIRMED'
                ORDER BY i.revision DESC LIMIT 1
                """, (rs, row) -> new View(
                        hash,
                        rs.getObject(1, UUID.class),
                        hash.equals(rs.getString(2)),
                        rs.getInt(3),
                        rs.getObject(4, UUID.class),
                        rs.getString(5),
                        rs.getString(6),
                        rs.getString(7),
                        rs.getBigDecimal(8),
                        rs.getBigDecimal(9),
                        rs.getObject(10, OffsetDateTime.class),
                        rs.getObject(11, OffsetDateTime.class),
                        rs.getString(12),
                        rs.getString(13),
                        rs.getString(14),
                        rs.getString(15),
                        addons),
                cruise).stream().findFirst().orElse(new View(
                        hash, null, false, 0,
                        null, null, null, null, null, null, null, null, null, null, null, null,
                        addons));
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
            UUID supplierId, String planCode, BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
            OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
            String coverageTerms, String exclusions) {}
    public record OptionalAddonView(
            UUID selectionId, UUID cruiseId, UUID supplierId, String planCode,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
            OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
            String coverageTerms, String exclusions, String status, int revision) {
        public OptionalAddonView(
                UUID selectionId, UUID cruiseId, UUID supplierId, String planCode,
                BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd,
                OffsetDateTime validFrom, OffsetDateTime validTo, String policyReference,
                String coverageTerms, String exclusions, String status) {
            this(selectionId, cruiseId, supplierId, planCode, premiumPerPersonDayVnd, sumInsuredVnd,
                    validFrom, validTo, policyReference, coverageTerms, exclusions, status, 1);
        }
    }

    private Window lockCruiseWindow(UUID cruise) {
        return jdbc.query("""
                SELECT departure_datetime, return_datetime FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, (rs, row) -> new Window(rs.getObject(1, OffsetDateTime.class), rs.getObject(2, OffsetDateTime.class)), cruise)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Cruise", cruise));
    }

    private void validateOptionalAddonCoverage(Window window, OptionalAddonInput input) {
        if (input == null || input.supplierId() == null || input.planCode() == null || input.planCode().isBlank()
                || input.premiumPerPersonDayVnd() == null || input.premiumPerPersonDayVnd().signum() <= 0
                || input.sumInsuredVnd() == null || input.sumInsuredVnd().signum() <= 0
                || input.validFrom() == null || input.validTo() == null || !input.validTo().isAfter(input.validFrom())
                || input.policyReference() == null || input.policyReference().isBlank()
                || input.coverageTerms() == null || input.coverageTerms().isBlank()
                || input.exclusions() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "OPTIONAL_INSURANCE_INVALID",
                    "Thông tin gói bảo hiểm bổ sung không hợp lệ hoặc thiếu điều khoản.");
        }
        var eligible = jdbc.queryForList("""
                SELECT s.supplier_id FROM "Supplier" s WHERE s.supplier_id=?
                  AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                  AND EXISTS (SELECT FROM "SupplierCapability" c WHERE c.supplier_id=s.supplier_id AND c.capability='INSURANCE')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                FOR SHARE OF s
                """, UUID.class, input.supplierId());
        if (eligible.isEmpty() || window.start() == null || window.end() == null
                || input.validFrom().isAfter(window.start()) || input.validTo().isBefore(window.end())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "INSURANCE_COVERAGE_INVALID",
                    "Nhà bảo hiểm bổ sung và thời hạn phải phù hợp và phủ toàn bộ chuyến.");
        }
    }

    @Transactional
    public OptionalAddonView createOptionalAddon(UUID cruise, OptionalAddonInput input, CasmsPrincipal actor) {
        Window window = lockCruiseWindow(cruise);
        requireAssigned(cruise, actor);
        validateOptionalAddonCoverage(window, input);
        String normalizedPlanCode = input.planCode().trim().toUpperCase(java.util.Locale.ROOT);
        boolean refPlanExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"InsuranceReferencePlan\" WHERE plan_code=?)",
                Boolean.class, normalizedPlanCode));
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
                ) VALUES (?, ?, ?, ?, ?, 'LOW', ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED', ?, now(), 'OPTIONAL_ADDON')
                """,
                selectionId, cruise, nextRevision, refPlanExists ? normalizedPlanCode : null,
                input.supplierId(), fingerprint(cruise), normalizedPlanCode, input.premiumPerPersonDayVnd(), input.sumInsuredVnd(),
                java.sql.Timestamp.from(input.validFrom().toInstant()),
                java.sql.Timestamp.from(input.validTo().toInstant()),
                input.policyReference().trim(), input.coverageTerms().trim(), input.exclusions(), actor.getUserId());
        return findOptionalAddonById(cruise, selectionId);
    }

    @Transactional
    public OptionalAddonView updateOptionalAddon(UUID cruise, UUID selectionId, int expectedRevision,
                                                 OptionalAddonInput input, CasmsPrincipal actor) {
        Window window = lockCruiseWindow(cruise);
        requireAssigned(cruise, actor);
        validateOptionalAddonCoverage(window, input);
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
        // Always supersede old selection & create a new revision so historical quotes/coverages remain immutable
        jdbc.update("""
                UPDATE "CruiseInsuranceSelection" SET status='SUPERSEDED'
                WHERE selection_id=? AND cruise_id=? AND coverage_kind='OPTIONAL_ADDON' AND status='CONFIRMED'
                """, selectionId, cruise);
        String normalizedPlanCode = input.planCode().trim().toUpperCase(java.util.Locale.ROOT);
        boolean refPlanExists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"InsuranceReferencePlan\" WHERE plan_code=?)",
                Boolean.class, normalizedPlanCode));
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
                ) VALUES (?, ?, ?, ?, ?, 'LOW', ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CONFIRMED', ?, now(), 'OPTIONAL_ADDON')
                """,
                newSelectionId, cruise, nextRevision, refPlanExists ? normalizedPlanCode : null,
                input.supplierId(), fingerprint(cruise), normalizedPlanCode, input.premiumPerPersonDayVnd(), input.sumInsuredVnd(),
                java.sql.Timestamp.from(input.validFrom().toInstant()),
                java.sql.Timestamp.from(input.validTo().toInstant()),
                input.policyReference().trim(), input.coverageTerms().trim(), input.exclusions(), actor.getUserId());
        return findOptionalAddonById(cruise, newSelectionId);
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
        return findOptionalAddonById(cruise, selectionId);
    }

    @Transactional(readOnly = true)
    public List<OptionalAddonView> listOptionalAddonsForManagement(UUID cruise, CasmsPrincipal actor) {
        requireReadAccess(cruise, actor);
        return listAllOptionalAddonsInternal(cruise);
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
