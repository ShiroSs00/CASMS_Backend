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
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseInsuranceService {
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;

    public enum Risk { LOW, MEDIUM, HIGH }
    public record Confirmation(String expectedFingerprint, int expectedRevision, UUID supplierId, Risk riskLevel, String assessmentNote,
            BigDecimal premiumPerPersonDayVnd, BigDecimal sumInsuredVnd, OffsetDateTime validFrom,
            OffsetDateTime validTo, String policyReference, String coverageTerms, String exclusions) {}
    public record View(String programFingerprint, UUID selectionId, boolean current, int revision) {}
    private record Window(OffsetDateTime start, OffsetDateTime end) {}

    @Transactional(readOnly=true)
    public View current(UUID cruise, CasmsPrincipal actor) {
        requireAssigned(cruise, actor);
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

    private void requireAssigned(UUID cruise, CasmsPrincipal actor) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT " +
                AssignedCruiseManagers.exists("?","?","FINANCE_OFFICER"),
                Boolean.class, cruise, actor.getUserId()))) {
            throw new BusinessException(HttpStatus.FORBIDDEN,"INSURANCE_FINANCE_SCOPE_FORBIDDEN",
                    "Chỉ Finance được phân công mới xử lý bảo hiểm chuyến.");
        }
    }

    private View view(UUID cruise, String hash) {
        return jdbc.query("""
                SELECT selection_id,program_fingerprint,revision FROM "CruiseInsuranceSelection"
                WHERE cruise_id=? AND coverage_kind='BASELINE' AND status='CONFIRMED'
                ORDER BY revision DESC LIMIT 1
                """, (rs,row) -> new View(hash,rs.getObject(1,UUID.class),hash.equals(rs.getString(2)),rs.getInt(3)),
                cruise).stream().findFirst().orElse(new View(hash,null,false,0));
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
                    (SELECT jsonb_agg(to_jsonb(x) ORDER BY x.assignment_id)
                     FROM "CruiseSupplyAssignment" x WHERE x.cruise_id=c.cruise_id AND x.status<>'CANCELLED'))::text
                FROM "Cruise" c WHERE c.cruise_id=?
                """, String.class, cruise);
        return CruiseMainflowService.hash(evidence);
    }
}
