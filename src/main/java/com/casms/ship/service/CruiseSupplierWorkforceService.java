package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.security.principal.CasmsPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseSupplierWorkforceService {
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;

    public enum Duty { CAPTAIN, SHIP_CREW, HOUSEKEEPING }
    public record Assignment(UUID assignmentId, UUID offeringId, Duty duty, List<UUID> memberIds) {}

    @Transactional
    public Assignment select(UUID cruise, UUID offering, Duty duty, Set<UUID> members, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruise,actor)) throw forbidden();
        if (jdbc.queryForList("""
                SELECT cruise_id FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, UUID.class, cruise).isEmpty() || !handoffs.canChange(cruise)) throw forbidden();
        if (duty==Duty.CAPTAIN && members.size()!=1) {
            throw invalid("CRUISE_WORKFORCE_CAPTAIN_COUNT", "Một chuyến cần đúng một thuyền trưởng.");
        }
        var supplier = jdbc.queryForList("""
                SELECT k.supplier_id FROM "SupplierContractOffering" o JOIN "SupplierContract" k USING(contract_id)
                JOIN "Supplier" s USING(supplier_id) JOIN "Cruise" c ON c.cruise_id=?
                WHERE o.offering_id=? AND o.workforce_position IS NOT NULL AND o.cost_component IS NOT NULL
                  AND (o.max_quantity IS NULL OR o.max_quantity>=?)
                  AND k.status='ACTIVE' AND k.engagement_type IS NOT NULL AND s.status='ACTIVE'
                  AND s.verification_status='VERIFIED'
                  AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                  AND EXISTS (SELECT FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id AND p.capability=?)
                  AND (o.ship_id IS NULL OR o.ship_id=c.ship_id) AND o.area_id IS NULL
                  AND k.valid_from<=(c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND k.valid_to>=((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                FOR SHARE OF s,k,o
                """, UUID.class, cruise,offering,members.size(), duty==Duty.HOUSEKEEPING ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY")
                .stream().findFirst().orElseThrow(() -> invalid("CRUISE_WORKFORCE_OFFERING_INVALID",
                        "Hợp đồng cung ứng nhân sự không phù hợp với chuyến."));
        var ordered = members.stream().sorted().toList();
        for (UUID member : ordered) {
            boolean matching = !jdbc.queryForList("""
                    SELECT m.member_id FROM "SupplierWorkforceMember" m
                    JOIN "SupplierContractOffering" o ON o.offering_id=?
                    JOIN "Cruise" c ON c.cruise_id=?
                    WHERE m.member_id=? AND m.supplier_id=? AND m.status='ACTIVE'
                      AND upper(m.position_code)=upper(o.workforce_position)
                      AND (?='CAPTAIN')=(upper(m.position_code)='CAPTAIN')
                      AND (?='HOUSEKEEPING' OR (nullif(btrim(m.credential_reference),'') IS NOT NULL
                           AND m.credential_valid_until>=((c.return_datetime - interval '1 microsecond')
                               AT TIME ZONE 'Asia/Ho_Chi_Minh')::date))
                    FOR UPDATE OF m
                    """, UUID.class, offering,cruise,member,supplier,duty.name(),duty.name()).isEmpty();
            if (!matching) throw invalid("CRUISE_WORKFORCE_MEMBER_INVALID",
                    "Thành viên không đúng nhà cung cấp, chức danh hoặc thời hạn chứng chỉ.");
        }
        for (UUID member : ordered) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT FROM "CruiseSupplierWorkforceMember" m
                        JOIN "Cruise" c ON c.cruise_id=?
                        WHERE m.member_id=? AND m.status='ASSIGNED'
                          AND m.starts_at<c.return_datetime AND c.departure_datetime<m.ends_at)
                    """, Boolean.class, cruise, member))) throw conflict("CRUISE_WORKFORCE_OVERLAP");
        }
        if (duty==Duty.CAPTAIN && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "CruiseSupplierWorkforceMember" m
                    JOIN "CruiseSupplyAssignment" a USING(assignment_id)
                    WHERE a.cruise_id=? AND a.status<>'CANCELLED' AND m.status='ASSIGNED' AND m.duty_role='CAPTAIN')
                """, Boolean.class,cruise))) throw conflict("CRUISE_WORKFORCE_CAPTAIN_COUNT");
        UUID assignment = jdbc.queryForObject("""
                INSERT INTO "CruiseSupplyAssignment" (cruise_id,workforce_position,source_type,offering_id,supplier_id,
                    quantity,unit_cost_snapshot,currency,unit_snapshot,cost_component_snapshot,engagement_type_snapshot,
                    starts_at,ends_at,created_by)
                SELECT c.cruise_id,o.workforce_position,'OUTSOURCED',o.offering_id,k.supplier_id,?,o.unit_cost,
                    o.currency,o.unit,o.cost_component,k.engagement_type,c.departure_datetime,c.return_datetime,?
                FROM "Cruise" c CROSS JOIN "SupplierContractOffering" o JOIN "SupplierContract" k USING(contract_id)
                WHERE c.cruise_id=? AND o.offering_id=? RETURNING assignment_id
                """, UUID.class, members.size(),actor.getUserId(),cruise,offering);
        try {
            for (UUID member : ordered) {
                jdbc.update("""
                        INSERT INTO "CruiseSupplierWorkforceMember" (assignment_id,member_id,duty_role,starts_at,ends_at)
                        SELECT assignment_id,?,?,starts_at,ends_at FROM "CruiseSupplyAssignment" WHERE assignment_id=?
                        """, member,duty.name(),assignment);
            }
        } catch (DataIntegrityViolationException e) {
            if (e.getMostSpecificCause() instanceof java.sql.SQLException sql && "23P01".equals(sql.getSQLState())) {
                throw conflict("CRUISE_WORKFORCE_OVERLAP");
            }
            throw e;
        }
        return new Assignment(assignment,offering,duty,ordered);
    }

    @Transactional
    public void cancel(UUID cruise, UUID assignment, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruise,actor)) throw forbidden();
        jdbc.queryForList("""
                SELECT cruise_id FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, UUID.class,cruise);
        if (!handoffs.canChange(cruise)) throw forbidden();
        if (jdbc.update("""
                UPDATE "CruiseSupplyAssignment" SET status='CANCELLED',revision=revision+1
                WHERE cruise_id=? AND assignment_id=? AND workforce_position IS NOT NULL AND status='DRAFT'
                """,cruise,assignment)!=1) throw new ResourceNotFoundException("Draft workforce assignment",assignment);
        jdbc.update("""
                UPDATE "CruiseSupplierWorkforceMember" SET status='CANCELLED'
                WHERE assignment_id=? AND status='ASSIGNED'
                """,assignment);
    }

    private BusinessException forbidden() {
        return new BusinessException(HttpStatus.FORBIDDEN,"CRUISE_WORKFORCE_SCOPE_FORBIDDEN",
                "Chỉ người phụ trách chuyến đang chuẩn bị được chọn đội cung ứng.");
    }
    private BusinessException invalid(String code,String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,code,message);
    }
    private BusinessException conflict(String code) {
        return new BusinessException(HttpStatus.CONFLICT,code,"Phân công đội cung ứng bị xung đột.");
    }
}
