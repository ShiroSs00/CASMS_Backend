package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.response.CruiseStaffResponse;
import com.casms.staffing.AssignedCruiseManagers;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseSupplierWorkforceService {
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;
    @Autowired(required = false)
    @Lazy
    private CruiseStaffService cruiseStaff;

    public enum Duty { CAPTAIN, SHIP_CREW, HOUSEKEEPING }
    public record Assignment(UUID assignmentId, UUID offeringId, Duty duty, List<UUID> memberIds) {}

    public record PersonOption(UUID userId, String fullName) {}
    public record ManagersOptions(List<PersonOption> finance, List<PersonOption> ship, List<PersonOption> operations) {}
    public record CompanyStaffOption(UUID userId, String fullName, List<String> allowedRoles) {}
    public record MemberOption(UUID memberId, String memberCode, String fullName, String positionCode,
                               LocalDate credentialValidUntil, boolean selectable, List<String> blockers) {}
    public record OfferingOption(UUID offeringId, UUID supplierId, String supplierName, Duty duty,
                                 BigDecimal unitCost, String currency, String unit, Integer maxQuantity,
                                 List<MemberOption> members) {}
    public record Options(ManagersOptions managers, List<CompanyStaffOption> companyStaff,
                          List<OfferingOption> offerings) {}

    public record AssignmentDetail(UUID assignmentId, UUID offeringId, UUID supplierId, Duty duty,
                                   List<UUID> memberIds, String status) {}
    public record AssignedManagers(UUID financeOfficerId, UUID shipManagerId, UUID operationsManagerId) {}
    public record AssignedCompanyStaff(UUID userId, String roleInCruise) {}
    public record WorkforceSummary(List<AssignmentDetail> assignments, AssignedManagers managers,
                                   List<AssignedCompanyStaff> companyStaff, List<String> blockers) {}

    @Transactional(readOnly = true)
    public Options options(UUID cruiseId, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        if (jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId).isEmpty()) {
            throw new ResourceNotFoundException("Cruise", cruiseId);
        }
        var managers = new ManagersOptions(
                managerCandidates(cruiseId, "FINANCE_OFFICER"),
                managerCandidates(cruiseId, "SHIP_MANAGER"),
                managerCandidates(cruiseId, "OPERATIONS_MANAGER"));
        var companyStaff = companyStaffCandidates(cruiseId);
        var offerings = offeringCandidates(cruiseId);
        return new Options(managers, companyStaff, offerings);
    }

    @Transactional(readOnly = true)
    public WorkforceSummary summary(UUID cruiseId, CasmsPrincipal actor) {
        if (!canReadSummary(cruiseId, actor)) throw forbidden();
        if (jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId).isEmpty()) {
            throw new ResourceNotFoundException("Cruise", cruiseId);
        }
        Map<UUID, AssignmentDetail> assignmentMap = new LinkedHashMap<>();
        Map<UUID, List<UUID>> membersByAssignment = new LinkedHashMap<>();
        jdbc.query("""
                SELECT a.assignment_id, a.offering_id, a.supplier_id, a.status,
                       m.member_id, m.duty_role
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "CruiseSupplierWorkforceMember" m
                    ON m.assignment_id=a.assignment_id AND (a.status='CANCELLED' OR m.status='ASSIGNED')
                WHERE a.cruise_id=? AND a.workforce_position IS NOT NULL
                ORDER BY a.created_at, a.assignment_id, m.member_id
                """, rs -> {
            UUID aid = rs.getObject(1, UUID.class);
            UUID oid = rs.getObject(2, UUID.class);
            UUID sid = rs.getObject(3, UUID.class);
            String status = rs.getString(4);
            UUID mid = rs.getObject(5, UUID.class);
            String dutyStr = rs.getString(6);
            Duty duty = dutyStr != null && Set.of("CAPTAIN", "SHIP_CREW", "HOUSEKEEPING").contains(dutyStr)
                    ? Duty.valueOf(dutyStr) : null;
            membersByAssignment.computeIfAbsent(aid, k -> new ArrayList<>());
            if (mid != null) membersByAssignment.get(aid).add(mid);
            assignmentMap.putIfAbsent(aid, new AssignmentDetail(aid, oid, sid, duty, membersByAssignment.get(aid), status));
        }, cruiseId);

        Map<String, UUID> managerIds = new LinkedHashMap<>();
        List<AssignedCompanyStaff> staffList = new ArrayList<>();
        jdbc.query("""
                SELECT cs.user_id, cs.role_in_cruise
                FROM "CruiseStaff" cs
                JOIN "User" u ON u.user_id=cs.user_id AND u.status='ACTIVE'
                WHERE cs.cruise_id=? AND cs.status='ACTIVE'
                ORDER BY cs.assigned_at, cs.user_id
                """, rs -> {
            UUID uid = rs.getObject(1, UUID.class);
            String role = rs.getString(2);
            if (Set.of("FINANCE_OFFICER", "SHIP_MANAGER", "OPERATIONS_MANAGER").contains(role)) {
                managerIds.putIfAbsent(role, uid);
            } else {
                staffList.add(new AssignedCompanyStaff(uid, role));
            }
        }, cruiseId);

        var managers = new AssignedManagers(
                managerIds.get("FINANCE_OFFICER"),
                managerIds.get("SHIP_MANAGER"),
                managerIds.get("OPERATIONS_MANAGER"));
        return new WorkforceSummary(
                new ArrayList<>(assignmentMap.values()),
                managers,
                staffList,
                readinessBlockers(cruiseId));
    }

    @Transactional
    public WorkforceSummary updateManagers(UUID cruiseId, UUID financeOfficerId, UUID shipManagerId,
                                           UUID operationsManagerId, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        if (cruiseStaff == null) throw new IllegalStateException("CruiseStaffService unavailable");
        if (financeOfficerId == null || shipManagerId == null || operationsManagerId == null
                || Set.of(financeOfficerId, shipManagerId, operationsManagerId).size() != 3) {
            throw invalid("STAFFING_ASSIGNED_MANAGER_REQUIRED",
                    "Cần chọn 3 người phụ trách khác nhau cho Tài chính, Quản lý tàu và Quản lý vận hành.");
        }
        List.of(
                Map.entry("FINANCE_OFFICER", financeOfficerId),
                Map.entry("SHIP_MANAGER", shipManagerId),
                Map.entry("OPERATIONS_MANAGER", operationsManagerId)
        ).stream().sorted(Map.Entry.comparingByValue())
                .forEach(entry -> cruiseStaff.selectV3Manager(cruiseId, entry.getKey(), entry.getValue(), actor));
        return summary(cruiseId, actor);
    }

    @Transactional
    public CruiseStaffResponse selectCompanyStaff(UUID cruiseId, UUID userId, String roleInCruise, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        if (cruiseStaff == null) throw new IllegalStateException("CruiseStaffService unavailable");
        return cruiseStaff.selectV3CompanyStaff(cruiseId, userId, roleInCruise, actor);
    }

    @Transactional
    public void removeCompanyStaff(UUID cruiseId, UUID userId, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        if (cruiseStaff == null) throw new IllegalStateException("CruiseStaffService unavailable");
        cruiseStaff.removeV3CompanyStaff(cruiseId, userId, actor);
    }

    @Transactional(readOnly = true)
    public List<String> readinessBlockers(UUID cruiseId) {
        return readinessBlockers(jdbc, cruiseId, true);
    }

    @Transactional(readOnly = true)
    public boolean workforceReady(UUID cruiseId) {
        return isWorkforceReady(jdbc, cruiseId);
    }

    public static boolean isWorkforceReady(JdbcTemplate jdbc, UUID cruiseId) {
        return readinessBlockers(jdbc, cruiseId, false).isEmpty();
    }

    public static List<String> readinessBlockers(JdbcTemplate jdbc, UUID cruiseId, boolean includeManagers) {
        List<String> blockers = new ArrayList<>();
        if (includeManagers) {
            for (var entry : List.of(
                    Map.entry("FINANCE_OFFICER", "V3_FINANCE_OFFICER_REQUIRED"),
                    Map.entry("SHIP_MANAGER", "V3_SHIP_MANAGER_REQUIRED"),
                    Map.entry("OPERATIONS_MANAGER", "V3_OPERATIONS_MANAGER_REQUIRED"))) {
                Long count = jdbc.queryForObject("""
                        SELECT count(DISTINCT u.user_id) FROM "User" u WHERE %s
                        """.formatted(AssignedCruiseManagers.exists("?", "u.user_id", entry.getKey())),
                        Long.class, cruiseId);
                if (count == null || count != 1L) blockers.add(entry.getValue());
            }
        }
        var counts = jdbc.queryForMap("""
                SELECT
                    count(*) FILTER (WHERE m.duty_role='CAPTAIN') AS captain_count,
                    count(*) FILTER (WHERE m.duty_role='SHIP_CREW') AS crew_count,
                    count(*) FILTER (WHERE m.duty_role='HOUSEKEEPING') AS hk_count
                FROM "Cruise" c
                JOIN "CruiseSupplyAssignment" a USING (cruise_id)
                JOIN "CruiseSupplierWorkforceMember" m USING (assignment_id)
                JOIN "SupplierWorkforceMember" member ON member.member_id=m.member_id
                JOIN "SupplierContractOffering" offering ON offering.offering_id=a.offering_id
                JOIN "SupplierContract" contract ON contract.contract_id=offering.contract_id
                JOIN "Supplier" supplier ON supplier.supplier_id=contract.supplier_id
                WHERE c.cruise_id=? AND a.source_type='OUTSOURCED' AND a.status<>'CANCELLED'
                  AND m.status='ASSIGNED' AND member.status='ACTIVE' AND contract.status='ACTIVE'
                  AND member.supplier_id=supplier.supplier_id AND supplier.supplier_id=a.supplier_id
                  AND supplier.status='ACTIVE' AND supplier.verification_status='VERIFIED'
                  AND COALESCE(supplier.supplier_type,'') NOT IN
                      ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" internal WHERE internal.supplier_id=supplier.supplier_id)
                  AND EXISTS (SELECT FROM "SupplierCapability" capability WHERE capability.supplier_id=supplier.supplier_id
                      AND capability.capability=CASE WHEN m.duty_role='HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END)
                  AND upper(member.position_code)=upper(offering.workforce_position)
                  AND (m.duty_role='CAPTAIN')=(upper(member.position_code)='CAPTAIN')
                  AND (offering.ship_id IS NULL OR offering.ship_id=c.ship_id) AND offering.area_id IS NULL
                  AND m.starts_at<=c.departure_datetime AND m.ends_at>=c.return_datetime
                  AND contract.valid_from<=(c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND contract.valid_to>=((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND (m.duty_role='HOUSEKEEPING' OR (nullif(btrim(member.credential_reference),'') IS NOT NULL
                      AND member.credential_valid_until>=((c.return_datetime - interval '1 microsecond')
                          AT TIME ZONE 'Asia/Ho_Chi_Minh')::date))
                """, cruiseId);
        long captains = ((Number) counts.get("captain_count")).longValue();
        long crew = ((Number) counts.get("crew_count")).longValue();
        long hk = ((Number) counts.get("hk_count")).longValue();
        if (captains != 1L) blockers.add("V3_CAPTAIN_REQUIRED");
        if (crew <= 0L) blockers.add("V3_SHIP_CREW_REQUIRED");
        if (hk <= 0L) blockers.add("V3_HOUSEKEEPING_REQUIRED");
        return blockers;
    }

    private boolean canReadSummary(UUID cruiseId, CasmsPrincipal actor) {
        if (actor == null) return false;
        if (handoffs.coordinator(cruiseId, actor)) return true;
        if (actor.hasRole(Role.OPERATIONS_MANAGER)
                && AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId())) return true;
        if (actor.hasRole(Role.SHIP_MANAGER)
                && Boolean.TRUE.equals(jdbc.queryForObject("SELECT " + AssignedCruiseManagers.exists("?", "?", "SHIP_MANAGER"),
                        Boolean.class, cruiseId, actor.getUserId()))) return true;
        if (actor.hasRole(Role.FINANCE_OFFICER)
                && Boolean.TRUE.equals(jdbc.queryForObject("SELECT " + AssignedCruiseManagers.exists("?", "?", "FINANCE_OFFICER"),
                        Boolean.class, cruiseId, actor.getUserId()))) return true;
        return false;
    }

    private List<PersonOption> managerCandidates(UUID cruiseId, String roleName) {
        return jdbc.query("""
                SELECT u.user_id, COALESCE(NULLIF(btrim(e.full_name), ''), u.username) AS display_name
                FROM "User" u
                JOIN "UserRole" ur ON ur.user_id=u.user_id AND ur.role=?
                LEFT JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                JOIN "Cruise" c ON c.cruise_id=?
                WHERE u.status='ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                  AND (c.preparation_coordinator_id IS NULL OR u.user_id<>c.preparation_coordinator_id)
                  AND NOT EXISTS (
                      SELECT 1 FROM "CruiseStaff" cs
                      JOIN "Cruise" oc ON oc.cruise_id=cs.cruise_id
                      WHERE cs.user_id=u.user_id AND cs.status='ACTIVE'
                        AND cs.cruise_id<>c.cruise_id
                        AND oc.status NOT IN ('COMPLETED','CANCELLED')
                        AND oc.departure_datetime < c.return_datetime
                        AND c.departure_datetime < oc.return_datetime
                  )
                ORDER BY display_name, u.user_id
                """, (rs, i) -> new PersonOption(rs.getObject(1, UUID.class), rs.getString(2)),
                roleName, cruiseId);
    }

    private List<CompanyStaffOption> companyStaffCandidates(UUID cruiseId) {
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, List<String>> rolesByUser = new LinkedHashMap<>();
        jdbc.query("""
                SELECT u.user_id,
                       COALESCE(NULLIF(btrim(e.full_name), ''), u.username) AS display_name,
                       ur.role
                FROM "User" u
                JOIN "UserRole" ur ON ur.user_id=u.user_id
                    AND ur.role IN ('ONBOARD_STAFF','BOOKING_AGENT','ACTIVITY_SERVICE_MANAGER',
                                    'FINANCE_OFFICER','SHIP_MANAGER','OPERATIONS_MANAGER')
                LEFT JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                JOIN "Cruise" c ON c.cruise_id=?
                WHERE u.status='ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                  AND NOT EXISTS (
                      SELECT 1 FROM "CruiseStaff" cs
                      JOIN "Cruise" oc ON oc.cruise_id=cs.cruise_id
                      WHERE cs.user_id=u.user_id AND cs.status='ACTIVE'
                        AND cs.cruise_id<>c.cruise_id
                        AND oc.status NOT IN ('COMPLETED','CANCELLED')
                        AND oc.departure_datetime < c.return_datetime
                        AND c.departure_datetime < oc.return_datetime
                  )
                ORDER BY display_name, u.user_id, ur.role
                """, rs -> {
            UUID uid = rs.getObject(1, UUID.class);
            names.putIfAbsent(uid, rs.getString(2));
            String accountRole = rs.getString(3);
            var allowed = rolesByUser.computeIfAbsent(uid, k -> new ArrayList<>());
            if (!allowed.contains(accountRole)) allowed.add(accountRole);
            if ("ONBOARD_STAFF".equals(accountRole)) {
                if (!allowed.contains("TOUR_GUIDE")) allowed.add("TOUR_GUIDE");
                if (!allowed.contains("PORT_COORDINATOR")) allowed.add("PORT_COORDINATOR");
            }
        }, cruiseId);
        return names.entrySet().stream()
                .map(e -> new CompanyStaffOption(e.getKey(), e.getValue(), rolesByUser.getOrDefault(e.getKey(), List.of())))
                .toList();
    }

    private List<OfferingOption> offeringCandidates(UUID cruiseId) {
        List<Map<String, Object>> offeringRows = jdbc.queryForList("""
                SELECT o.offering_id, k.supplier_id, s.supplier_name, o.workforce_position,
                       o.unit_cost, o.currency, o.unit, o.max_quantity,
                       EXISTS (SELECT 1 FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id AND p.capability='CREW_SUPPLY') AS has_crew,
                       EXISTS (SELECT 1 FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id AND p.capability='HOUSEKEEPING_CREW') AS has_hk
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k USING (contract_id)
                JOIN "Supplier" s USING (supplier_id)
                JOIN "Cruise" c ON c.cruise_id=?
                WHERE o.workforce_position IS NOT NULL AND o.cost_component IS NOT NULL
                  AND k.status='ACTIVE' AND k.engagement_type IS NOT NULL
                  AND s.status='ACTIVE' AND s.verification_status='VERIFIED'
                  AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                  AND (o.ship_id IS NULL OR o.ship_id=c.ship_id) AND o.area_id IS NULL
                  AND k.valid_from<=(c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND k.valid_to>=((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                ORDER BY s.supplier_name, o.offering_id
                """, cruiseId);

        List<OfferingOption> result = new ArrayList<>();
        for (var row : offeringRows) {
            UUID offeringId = (UUID) row.get("offering_id");
            UUID supplierId = (UUID) row.get("supplier_id");
            String supplierName = (String) row.get("supplier_name");
            String pos = String.valueOf(row.get("workforce_position")).trim().toUpperCase();
            boolean hasCrew = Boolean.TRUE.equals(row.get("has_crew"));
            boolean hasHk = Boolean.TRUE.equals(row.get("has_hk"));
            Duty duty;
            if ("CAPTAIN".equals(pos)) {
                if (!hasCrew) continue;
                duty = Duty.CAPTAIN;
            } else if (pos.contains("HOUSEKEEP")) {
                if (!hasHk) continue;
                duty = Duty.HOUSEKEEPING;
            } else {
                if (hasCrew) duty = Duty.SHIP_CREW;
                else if (hasHk) duty = Duty.HOUSEKEEPING;
                else continue;
            }
            List<MemberOption> members = jdbc.query("""
                    SELECT m.member_id, m.member_code, m.full_name, m.position_code,
                           m.credential_valid_until, m.status,
                           (nullif(btrim(m.credential_reference),'') IS NOT NULL
                               AND m.credential_valid_until >= ((c.return_datetime - interval '1 microsecond')
                                   AT TIME ZONE 'Asia/Ho_Chi_Minh')::date) AS cred_valid,
                           EXISTS (
                               SELECT 1 FROM "CruiseSupplierWorkforceMember" wm
                               WHERE wm.member_id=m.member_id AND wm.status='ASSIGNED'
                                 AND wm.starts_at < c.return_datetime AND c.departure_datetime < wm.ends_at
                           ) AS has_overlap
                    FROM "SupplierWorkforceMember" m
                    JOIN "Cruise" c ON c.cruise_id=?
                    WHERE m.supplier_id=? AND upper(m.position_code)=?
                    ORDER BY m.full_name, m.member_code
                    """, (rs, i) -> {
                List<String> blockers = new ArrayList<>();
                String status = rs.getString(6);
                boolean credValid = rs.getBoolean(7);
                boolean overlap = rs.getBoolean(8);
                if (!"ACTIVE".equals(status)) blockers.add("MEMBER_INACTIVE");
                if (duty != Duty.HOUSEKEEPING && !credValid) blockers.add("CREDENTIAL_INVALID_OR_EXPIRED");
                if (overlap) blockers.add("SCHEDULE_OVERLAP");
                return new MemberOption(
                        rs.getObject(1, UUID.class),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getObject(5, LocalDate.class),
                        blockers.isEmpty(),
                        blockers);
            }, cruiseId, supplierId, pos);

            result.add(new OfferingOption(
                    offeringId,
                    supplierId,
                    supplierName,
                    duty,
                    (BigDecimal) row.get("unit_cost"),
                    (String) row.get("currency"),
                    (String) row.get("unit"),
                    (Integer) row.get("max_quantity"),
                    members));
        }
        return result;
    }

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
