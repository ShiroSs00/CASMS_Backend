package com.casms.ship.service;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.response.CruiseStaffResponse;
import com.casms.staffing.AssignedCruiseManagers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseSupplierWorkforceService {
    private static final ZoneId CONTRACT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final ObjectMapper STATIC_MAPPER = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;
    @Autowired(required = false)
    @Lazy
    private CruiseStaffService cruiseStaff;

    public enum Duty { CAPTAIN, SHIP_CREW, HOUSEKEEPING }

    public record Assignment(UUID assignmentId, UUID offeringId, Duty duty, List<UUID> memberIds,
                             UUID teamId, Long teamRevision, Integer headcount, Integer billableDays,
                             String pricingUnit, Integer billableQuantity, BigDecimal unitCostVnd,
                             BigDecimal totalCostVnd, String currency,
                             Integer orderedQuantity, Integer headcountPerPackage,
                             Map<String, Integer> roleCounts, String workforceGroup,
                             String supplyStatus) {
        public Assignment(UUID assignmentId, UUID offeringId, Duty duty, List<UUID> memberIds,
                          UUID teamId, Long teamRevision, Integer headcount, Integer billableDays,
                          String pricingUnit, Integer billableQuantity, BigDecimal unitCostVnd,
                          BigDecimal totalCostVnd, String currency) {
            this(assignmentId, offeringId, duty, memberIds, teamId, teamRevision, headcount, billableDays,
                    pricingUnit, billableQuantity, unitCostVnd, totalCostVnd, currency,
                    1, headcount, Map.of(), duty == Duty.HOUSEKEEPING ? "HOUSEKEEPING" : "SHIP_CREW",
                    "PENDING_HANDOVER");
        }
        public Assignment(UUID assignmentId, UUID offeringId, Duty duty, List<UUID> memberIds) {
            this(assignmentId, offeringId, duty, memberIds, null, null, null, null, null, null, null, null, null);
        }
    }

    public record PersonOption(UUID userId, String fullName) {}
    public record ManagersOptions(List<PersonOption> finance, List<PersonOption> ship, List<PersonOption> operations) {}
    public record CompanyStaffOption(UUID userId, String fullName, List<String> allowedRoles) {}
    public record MemberOption(UUID memberId, String memberCode, String fullName, String positionCode,
                               String credentialType, LocalDate credentialValidUntil, boolean selectable,
                               List<String> blockers) {}
    public record OfferingOption(UUID offeringId, UUID supplierId, String supplierName, Duty duty,
                                 BigDecimal unitCost, String currency, String unit, Integer maxQuantity,
                                 List<MemberOption> members) {}
    public record TeamOption(UUID teamId, String teamCode, String teamName, String teamType, long revision,
                             UUID supplierId, String supplierName, UUID offeringId,
                             String pricingUnit, BigDecimal unitCostVnd, String currency, String costComponent,
                             String status, int plannedHeadcount, int actualRosterCount,
                             Map<String, Integer> roleCounts,
                             int minPassengers, int maxPassengers, Integer maxCabins,
                             int minTripDays, int maxTripDays, String trafficScope,
                             int billableDays, int billableQuantity, BigDecimal estimatedTotalCostVnd,
                             List<MemberOption> members, boolean selectable, List<String> blockers,
                             boolean planningReady, boolean operationalReady, String dataOrigin,
                             List<String> planningBlockers, List<String> operationalBlockers) {
        public TeamOption(UUID teamId, String teamCode, String teamName, String teamType, long revision,
                          UUID supplierId, String supplierName, UUID offeringId,
                          String pricingUnit, BigDecimal unitCostVnd, String currency, String costComponent,
                          String status, int plannedHeadcount, int actualRosterCount,
                          Map<String, Integer> roleCounts,
                          int minPassengers, int maxPassengers, Integer maxCabins,
                          int minTripDays, int maxTripDays, String trafficScope,
                          int billableDays, int billableQuantity, BigDecimal estimatedTotalCostVnd,
                          List<MemberOption> members, boolean selectable, List<String> blockers,
                          boolean planningReady, boolean operationalReady, String dataOrigin) {
            this(teamId, teamCode, teamName, teamType, revision, supplierId, supplierName, offeringId,
                    pricingUnit, unitCostVnd, currency, costComponent, status, plannedHeadcount, actualRosterCount,
                    roleCounts, minPassengers, maxPassengers, maxCabins, minTripDays, maxTripDays, trafficScope,
                    billableDays, billableQuantity, estimatedTotalCostVnd, members, selectable, blockers,
                    planningReady, operationalReady, dataOrigin, List.of(), blockers);
        }
        public TeamOption(UUID teamId, String teamCode, String teamName, String teamType, long revision,
                          UUID supplierId, String supplierName, UUID offeringId,
                          String pricingUnit, BigDecimal unitCostVnd, String currency, String costComponent,
                          String status, int plannedHeadcount, int actualRosterCount,
                          Map<String, Integer> roleCounts,
                          int minPassengers, int maxPassengers, Integer maxCabins,
                          int minTripDays, int maxTripDays, String trafficScope,
                          int billableDays, int billableQuantity, BigDecimal estimatedTotalCostVnd,
                          List<MemberOption> members, boolean selectable, List<String> blockers) {
            this(teamId, teamCode, teamName, teamType, revision, supplierId, supplierName, offeringId,
                    pricingUnit, unitCostVnd, currency, costComponent, status, plannedHeadcount, actualRosterCount,
                    roleCounts, minPassengers, maxPassengers, maxCabins, minTripDays, maxTripDays, trafficScope,
                    billableDays, billableQuantity, estimatedTotalCostVnd, members, selectable, blockers,
                    selectable, selectable, "ESTIMATE".equals(status) ? "ESTIMATE" : "OPERATIONAL",
                    selectable ? List.of() : blockers, blockers);
        }
    }
    public record ResolvedRequirement(UUID requirementId, String requirementCode, long revision,
                                      UUID shipId, UUID shipTypeId, String trafficScope,
                                      int maxServicePassengers, int minCrew, int minHousekeeping,
                                      Map<String, Integer> minimumRoleCounts,
                                      Map<String, Object> credentialRequirements, String evidence,
                                      boolean planningReady, boolean operationalReady, String dataOrigin,
                                      Integer businessVersion, UUID predecessorId) {
        public ResolvedRequirement(UUID requirementId, String requirementCode, long revision,
                                   UUID shipId, UUID shipTypeId, String trafficScope,
                                   int maxServicePassengers, int minCrew, int minHousekeeping,
                                   Map<String,Integer> minimumRoleCounts, Map<String,Object> credentialRequirements,
                                   String evidence, boolean planningReady, boolean operationalReady, String dataOrigin) {
            this(requirementId,requirementCode,revision,shipId,shipTypeId,trafficScope,maxServicePassengers,
                    minCrew,minHousekeeping,minimumRoleCounts,credentialRequirements,evidence,
                    planningReady,operationalReady,dataOrigin,null,null);
        }
        public ResolvedRequirement(UUID requirementId, String requirementCode, long revision,
                                   UUID shipId, UUID shipTypeId, String trafficScope,
                                   int maxServicePassengers, int minCrew, int minHousekeeping,
                                   Map<String, Integer> minimumRoleCounts,
                                   Map<String, Object> credentialRequirements, String evidence) {
            this(requirementId, requirementCode, revision, shipId, shipTypeId, trafficScope,
                    maxServicePassengers, minCrew, minHousekeeping, minimumRoleCounts,
                    credentialRequirements, evidence, true, true, "OPERATIONAL");
        }
    }
    public record Options(ManagersOptions managers, List<CompanyStaffOption> companyStaff,
                          List<OfferingOption> offerings, List<TeamOption> teams,
                          ResolvedRequirement requirement, List<String> requirementBlockers) {
        public Options(ManagersOptions managers, List<CompanyStaffOption> companyStaff, List<OfferingOption> offerings) {
            this(managers, companyStaff, offerings, List.of(), null, List.of());
        }
    }

    public record AssignmentDetail(UUID assignmentId, UUID offeringId, UUID supplierId, Duty duty,
                                   List<UUID> memberIds, String status,
                                   UUID teamId, String teamCode, String teamName, Long teamRevisionSnapshot,
                                   Integer headcountSnapshot, Integer billableDaysSnapshot,
                                   String pricingUnit, Integer quantity, BigDecimal unitCostVnd,
                                   BigDecimal totalCostVnd, String currency,
                                   Integer orderedQuantity, Integer headcountPerPackage,
                                   Map<String, Integer> roleCounts, String workforceGroup,
                                   String supplyStatus, String supplierName) {
        public AssignmentDetail(UUID assignmentId, UUID offeringId, UUID supplierId, Duty duty,
                                List<UUID> memberIds, String status,
                                UUID teamId, String teamCode, String teamName, Long teamRevisionSnapshot,
                                Integer headcountSnapshot, Integer billableDaysSnapshot,
                                String pricingUnit, Integer quantity, BigDecimal unitCostVnd,
                                BigDecimal totalCostVnd, String currency) {
            this(assignmentId, offeringId, supplierId, duty, memberIds, status,
                    teamId, teamCode, teamName, teamRevisionSnapshot, headcountSnapshot, billableDaysSnapshot,
                    pricingUnit, quantity, unitCostVnd, totalCostVnd, currency,
                    1, headcountSnapshot, Map.of(),
                    duty == Duty.HOUSEKEEPING ? "HOUSEKEEPING" : "SHIP_CREW",
                    "PENDING_HANDOVER", null);
        }
        public AssignmentDetail(UUID assignmentId, UUID offeringId, UUID supplierId, Duty duty,
                                List<UUID> memberIds, String status) {
            this(assignmentId, offeringId, supplierId, duty, memberIds, status,
                    null, null, null, null, null, null, null, null, null, null, null);
        }
    }
    public record AssignedManagers(UUID financeOfficerId, UUID shipManagerId, UUID operationsManagerId) {}
    public record AssignedCompanyStaff(UUID userId, String roleInCruise) {}
    public record WorkforceSummary(List<AssignmentDetail> assignments, AssignedManagers managers,
                                   List<AssignedCompanyStaff> companyStaff, List<String> blockers,
                                   ResolvedRequirement requirement,
                                   boolean canEditManagers, List<String> managerEditBlockers, String readinessStage) {
        public WorkforceSummary(List<AssignmentDetail> assignments, AssignedManagers managers,
                                List<AssignedCompanyStaff> companyStaff, List<String> blockers,
                                ResolvedRequirement requirement, boolean canEditManagers, List<String> managerEditBlockers) {
            this(assignments,managers,companyStaff,blockers,requirement,canEditManagers,managerEditBlockers,null);
        }
        public WorkforceSummary(List<AssignmentDetail> assignments, AssignedManagers managers,
                                List<AssignedCompanyStaff> companyStaff, List<String> blockers,
                                ResolvedRequirement requirement) {
            this(assignments, managers, companyStaff, blockers, requirement, false, List.of());
        }
        public WorkforceSummary(List<AssignmentDetail> assignments, AssignedManagers managers,
                                List<AssignedCompanyStaff> companyStaff, List<String> blockers) {
            this(assignments, managers, companyStaff, blockers, null, false, List.of());
        }
    }

    private record CruiseContext(UUID cruiseId, UUID shipId, UUID shipTypeId, String plannedScope,
                                 OffsetDateTime departure, OffsetDateTime returnAt,
                                 LocalDate depDate, LocalDate retDate, int chargeableDays,
                                 int maxSellablePassengers, int shipCabins) {}

    private record RequirementLookup(ResolvedRequirement requirement, String errorCode) {}

    public static int computeChargeableDays(OffsetDateTime departure, OffsetDateTime returnAt) {
        if (departure == null || returnAt == null || !returnAt.isAfter(departure)) return 1;
        LocalDate depDate = departure.atZoneSameInstant(CONTRACT_ZONE).toLocalDate();
        LocalDate retDate = returnAt.minusNanos(1000).atZoneSameInstant(CONTRACT_ZONE).toLocalDate();
        long days = ChronoUnit.DAYS.between(depDate, retDate) + 1;
        return (int) Math.max(1L, days);
    }

    public static int computeBillableQuantity(String pricingUnit, int headcount, int chargeableDays) {
        return computeBillableQuantity(pricingUnit, 1, headcount, chargeableDays);
    }

    public static int computeBillableQuantity(
            String pricingUnit, int orderedQuantity, int headcountPerPackage, int chargeableDays) {
        if (orderedQuantity <= 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKFORCE_QUANTITY_INVALID",
                    "Số lượng gói đặt mua phải là số nguyên dương.");
        }
        String unit = pricingUnit == null ? "" : pricingUnit.trim().toUpperCase(Locale.ROOT);
        int days = Math.max(1, chargeableDays);
        int totalHeadcount = Math.max(1, headcountPerPackage) * orderedQuantity;
        return switch (unit) {
            case "TEAM_TRIP", "TRIP" -> orderedQuantity;
            case "TEAM_DAY", "DAY" -> orderedQuantity * days;
            case "PERSON_TRIP", "PERSON" -> totalHeadcount;
            case "PERSON_DAY" -> totalHeadcount * days;
            default -> throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKFORCE_PRICING_UNIT_INVALID",
                    "Đơn vị tính phí nhân lực không được hỗ trợ: " + pricingUnit);
        };
    }

    /**
     * Recalculates DRAFT workforce supply assignments (billable days, billable quantity, starts_at/ends_at)
     * when a DRAFT cruise's departure/return dates change. Never mutates CONFIRMED/historical assignments.
     */
    public static void syncDraftWorkforceForCruiseDates(
            JdbcTemplate jdbc, UUID cruiseId, java.time.Instant departure, java.time.Instant returnAt) {
        if (jdbc == null || cruiseId == null || departure == null || returnAt == null || !returnAt.isAfter(departure)) {
            return;
        }
        OffsetDateTime dep = departure.atOffset(java.time.ZoneOffset.UTC);
        OffsetDateTime ret = returnAt.atOffset(java.time.ZoneOffset.UTC);
        int newDays = computeChargeableDays(dep, ret);
        var rows = jdbc.queryForList("""
                SELECT assignment_id,
                       COALESCE(workforce_pricing_unit_snapshot, unit_snapshot) AS unit_snapshot,
                       workforce_ordered_quantity,
                       workforce_headcount_per_package_snapshot,
                       workforce_headcount_snapshot,
                       quantity
                FROM "CruiseSupplyAssignment"
                WHERE cruise_id=? AND status='DRAFT'
                  AND (workforce_team_id IS NOT NULL OR workforce_position IS NOT NULL)
                """, cruiseId);
        for (var r : rows) {
            UUID aid = (UUID) r.get("assignment_id");
            String unit = r.get("unit_snapshot") == null ? "" : String.valueOf(r.get("unit_snapshot"));
            int orderedQty = r.get("workforce_ordered_quantity") != null
                    ? ((Number) r.get("workforce_ordered_quantity")).intValue() : 1;
            int hcPerPkg = r.get("workforce_headcount_per_package_snapshot") != null
                    ? ((Number) r.get("workforce_headcount_per_package_snapshot")).intValue()
                    : (r.get("workforce_headcount_snapshot") != null
                            ? Math.max(1, ((Number) r.get("workforce_headcount_snapshot")).intValue() / Math.max(1, orderedQty))
                            : 1);
            int newQty = computeBillableQuantity(unit, orderedQty, hcPerPkg, newDays);
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment"
                    SET starts_at=?, ends_at=?,
                        workforce_billable_days_snapshot=?,
                        quantity=?,
                        revision=revision+1
                    WHERE assignment_id=? AND status='DRAFT'
                    """, java.sql.Timestamp.from(departure), java.sql.Timestamp.from(returnAt), newDays, newQty, aid);
            jdbc.update("""
                    UPDATE "CruiseSupplierWorkforceMember"
                    SET starts_at=?, ends_at=?
                    WHERE assignment_id=? AND status='ASSIGNED'
                    """, java.sql.Timestamp.from(departure), java.sql.Timestamp.from(returnAt), aid);
        }
    }

    @Transactional(readOnly = true)
    public Options options(UUID cruiseId, CasmsPrincipal actor) {
        return options(cruiseId, false, actor);
    }

    @Transactional(readOnly = true)
    public Options options(UUID cruiseId, boolean includePlanning, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        CruiseContext ctx = loadCruiseContext(jdbc, cruiseId);
        var managers = new ManagersOptions(
                managerCandidates(cruiseId, "FINANCE_OFFICER"),
                managerCandidates(cruiseId, "SHIP_MANAGER"),
                managerCandidates(cruiseId, "OPERATIONS_MANAGER"));
        var companyStaff = companyStaffCandidates(cruiseId);
        var offerings = offeringCandidates(cruiseId);
        boolean allowPlanning = includePlanning && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"Cruise\" WHERE cruise_id=? AND status='DRAFT')",
                Boolean.class, cruiseId));
        var teams = teamCandidates(ctx, allowPlanning);
        RequirementLookup req = resolveEffectiveRequirement(jdbc, ctx);
        ResolvedRequirement resolved = req.requirement();
        List<String> reqBlockers = req.errorCode() == null ? List.of() : new ArrayList<>(List.of(req.errorCode()));
        if (resolved == null && allowPlanning && !"WORKFORCE_REQUIREMENT_AMBIGUOUS".equals(req.errorCode())) {
            resolved = resolvePlanningRequirementFallback(jdbc, ctx);
        }
        return new Options(managers, companyStaff, offerings, teams, resolved, List.copyOf(reqBlockers));
    }

    private ResolvedRequirement resolvePlanningRequirementFallback(JdbcTemplate jdbc, CruiseContext ctx) {
        var rows = jdbc.queryForList("""
                SELECT r.requirement_id, r.requirement_code, r.revision, r.ship_id, r.ship_type_id,
                       r.traffic_scope, r.max_service_passengers, r.min_crew, r.min_housekeeping,
                       r.minimum_role_counts::text AS min_roles, r.credential_requirements::text AS cred_req,
                       r.evidence
                FROM "ShipWorkforceRequirement" r
                JOIN "MasterDataSourceEvidence" e
                    ON e.entity_kind='PLAN_REQUIREMENT' AND e.source_kind='ESTIMATE' AND e.entity_code=r.requirement_code
                WHERE r.status='ESTIMATE'
                  AND r.max_service_passengers >= ?
                  AND (r.traffic_scope='ALL' OR r.traffic_scope=?)
                ORDER BY r.max_service_passengers ASC, r.requirement_code ASC
                LIMIT 1
                """, ctx.maxSellablePassengers(), ctx.plannedScope());
        if (rows.isEmpty()) return null;
        var r = rows.getFirst();
        return new ResolvedRequirement(
                (UUID) r.get("requirement_id"), String.valueOf(r.get("requirement_code")),
                ((Number) r.get("revision")).longValue(), (UUID) r.get("ship_id"), (UUID) r.get("ship_type_id"),
                String.valueOf(r.get("traffic_scope")), ((Number) r.get("max_service_passengers")).intValue(),
                ((Number) r.get("min_crew")).intValue(), ((Number) r.get("min_housekeeping")).intValue(),
                parseRoleCountsStatic(String.valueOf(r.get("min_roles"))),
                parseMapStatic(r.get("cred_req") == null ? null : String.valueOf(r.get("cred_req"))),
                String.valueOf(r.get("evidence")), true, false, "ESTIMATE");
    }

    @Transactional(readOnly = true)
    public WorkforceSummary summary(UUID cruiseId, CasmsPrincipal actor) {
        if (!canReadSummary(cruiseId, actor)) throw forbidden();
        CruiseContext ctx = loadCruiseContext(jdbc, cruiseId);
        Map<UUID, AssignmentDetail> assignmentMap = new LinkedHashMap<>();
        Map<UUID, List<UUID>> membersByAssignment = new LinkedHashMap<>();
        jdbc.query("""
                SELECT a.assignment_id, a.offering_id, a.supplier_id, a.status,
                       m.member_id, m.duty_role,
                       a.workforce_team_id,
                       COALESCE(a.workforce_package_code_snapshot, t.team_code, o.offering_code) AS pkg_code,
                       COALESCE(a.workforce_package_name_snapshot, t.team_name, o.workforce_package_name, o.offering_code) AS pkg_name,
                       COALESCE(a.workforce_team_revision_snapshot, o.package_revision) AS pkg_rev,
                       COALESCE(a.workforce_headcount_snapshot, t.planned_headcount, o.headcount_per_package, 1) AS total_hc,
                       a.workforce_billable_days_snapshot,
                       COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS pricing_unit,
                       a.quantity, a.unit_cost_snapshot, a.currency,
                       COALESCE(a.workforce_ordered_quantity, 1) AS ordered_qty,
                       COALESCE(a.workforce_headcount_per_package_snapshot, t.planned_headcount, o.headcount_per_package, 1) AS hc_per_pkg,
                       COALESCE(a.workforce_role_counts_snapshot::text, t.role_counts::text, o.role_counts::text) AS role_counts_json,
                       COALESCE(a.workforce_group_snapshot, t.team_type, o.workforce_group) AS wf_group,
                       COALESCE(a.supply_confirmation_status, 'PENDING_HANDOVER') AS supply_status,
                       s.supplier_name
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "SupplierWorkforceTeam" t ON t.team_id=a.workforce_team_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                LEFT JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                LEFT JOIN "CruiseSupplierWorkforceMember" m
                    ON m.assignment_id=a.assignment_id AND (a.status='CANCELLED' OR m.status='ASSIGNED')
                WHERE a.cruise_id=? AND (a.workforce_position IS NOT NULL OR a.workforce_team_id IS NOT NULL)
                ORDER BY a.created_at, a.assignment_id, m.member_id
                """, rs -> {
            UUID aid = rs.getObject(1, UUID.class);
            UUID oid = rs.getObject(2, UUID.class);
            UUID sid = rs.getObject(3, UUID.class);
            String status = rs.getString(4);
            UUID mid = rs.getObject(5, UUID.class);
            String dutyStr = rs.getString(6);
            String wfGroup = rs.getString(20);
            Duty duty = dutyStr != null && Set.of("CAPTAIN", "SHIP_CREW", "HOUSEKEEPING").contains(dutyStr)
                    ? Duty.valueOf(dutyStr)
                    : ("HOUSEKEEPING".equalsIgnoreCase(wfGroup) ? Duty.HOUSEKEEPING : Duty.SHIP_CREW);
            membersByAssignment.computeIfAbsent(aid, k -> new ArrayList<>());
            if (mid != null) membersByAssignment.get(aid).add(mid);
            UUID teamId = rs.getObject(7, UUID.class);
            String teamCode = rs.getString(8);
            String teamName = rs.getString(9);
            Long teamRev = rs.getObject(10, Long.class);
            Integer headcount = rs.getObject(11, Integer.class);
            Integer billableDays = rs.getObject(12, Integer.class);
            String unit = rs.getString(13);
            BigDecimal qtyBd = rs.getBigDecimal(14);
            Integer qty = qtyBd == null ? null : qtyBd.intValue();
            BigDecimal unitCost = rs.getBigDecimal(15);
            String currency = rs.getString(16);
            Integer orderedQty = rs.getObject(17, Integer.class);
            Integer hcPerPkg = rs.getObject(18, Integer.class);
            Map<String, Integer> roleCounts = parseRoleCountsStatic(rs.getString(19));
            String supplyStatus = rs.getString(21);
            String supplierName = rs.getString(22);
            BigDecimal totalCost = (qty != null && unitCost != null) ? unitCost.multiply(BigDecimal.valueOf(qty)) : null;
            assignmentMap.putIfAbsent(aid, new AssignmentDetail(
                    aid, oid, sid, duty, membersByAssignment.get(aid), status,
                    teamId, teamCode, teamName, teamRev, headcount, billableDays,
                    unit, qty, unitCost, totalCost, currency,
                    orderedQty, hcPerPkg, roleCounts, wfGroup, supplyStatus, supplierName));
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
        List<String> managerEditBlockers = new ArrayList<>();
        if (!handoffs.coordinator(cruiseId, actor)) {
            managerEditBlockers.add("MANAGER_EDIT_COORDINATOR_REQUIRED");
        }
        String cruiseStatus = jdbc.queryForObject("SELECT status FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId);
        if (!"DRAFT".equals(cruiseStatus)) {
            managerEditBlockers.add("CRUISE_NOT_DRAFT");
        }
        boolean hasDispatchedStaffing = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=?
                    AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId));
        if (hasDispatchedStaffing) {
            managerEditBlockers.add("CRUISE_STAFFING_ALREADY_DISPATCHED");
        }
        RequirementLookup req = resolveEffectiveRequirement(jdbc, ctx);
        // BR-01 / BR-06: Before preparation request is dispatched on a DRAFT cruise, return preparation-stage blockers
        // (managers + validity of any already-selected packages + ambiguous config) without blocking on missing
        // OPS-approved requirement or incomplete operational safety handover that happens in later stages.
        boolean preparationStage = "DRAFT".equals(cruiseStatus) && !hasDispatchedStaffing;
        List<String> stageBlockers = preparationStage
                ? preparationBlockers(jdbc, cruiseId, true)
                : readinessBlockers(cruiseId);
        return new WorkforceSummary(
                new ArrayList<>(assignmentMap.values()),
                managers,
                staffList,
                stageBlockers,
                req.requirement(),
                managerEditBlockers.isEmpty(),
                List.copyOf(managerEditBlockers), preparationStage ? "PREPARATION" : "OPERATIONAL");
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
        Map<String, UUID> desired = new LinkedHashMap<>();
        desired.put("FINANCE_OFFICER", financeOfficerId);
        desired.put("SHIP_MANAGER", shipManagerId);
        desired.put("OPERATIONS_MANAGER", operationsManagerId);

        Map<String, UUID> current = new LinkedHashMap<>();
        jdbc.query("""
                SELECT role_in_cruise, user_id FROM "CruiseStaff"
                WHERE cruise_id=? AND status='ACTIVE'
                  AND role_in_cruise IN ('FINANCE_OFFICER','SHIP_MANAGER','OPERATIONS_MANAGER')
                """, rs -> {
            current.put(rs.getString(1), rs.getObject(2, UUID.class));
        }, cruiseId);

        // Saving the exact same current managers is a pure no-op and must not fail even after staffing dispatch.
        if (desired.equals(current)) {
            return summary(cruiseId, actor);
        }

        desired.entrySet().stream()
                .filter(entry -> !java.util.Objects.equals(current.get(entry.getKey()), entry.getValue()))
                .sorted(Map.Entry.comparingByValue())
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

    /**
     * BR-01 / BR-06: Preparation-submission stage validation (before dispatching preparation tasks to departments).
     * Does NOT require an OPS-approved ShipWorkforceRequirement, does NOT require external roster, and does NOT
     * require full operational package coverage or departure safety evidence upfront.
     * Still validates assigned managers (when includeManagers=true), rejects ambiguous requirement configs,
     * and validates any outsourced workforce packages that CRM has already selected.
     */
    public static List<String> preparationBlockers(JdbcTemplate jdbc, UUID cruiseId, boolean includeManagers) {
        return evaluateWorkforceBlockers(jdbc, cruiseId, includeManagers, false);
    }

    @Transactional(readOnly = true)
    public boolean workforceReady(UUID cruiseId) {
        return isWorkforceReady(jdbc, cruiseId);
    }

    public static boolean isWorkforceReady(JdbcTemplate jdbc, UUID cruiseId) {
        return readinessBlockers(jdbc, cruiseId, false).isEmpty();
    }

    public static List<String> readinessBlockers(JdbcTemplate jdbc, UUID cruiseId, boolean includeManagers) {
        return evaluateWorkforceBlockers(jdbc, cruiseId, includeManagers, true);
    }

    private static List<String> evaluateWorkforceBlockers(
            JdbcTemplate jdbc, UUID cruiseId, boolean includeManagers, boolean enforceOperationalReadiness) {
        List<String> blockers = new ArrayList<>();
        if (includeManagers) {
            if (enforceOperationalReadiness && InternalStaffingStage.isV3(jdbc, cruiseId) && InternalStaffingStage.hasUncoveredWork(jdbc, cruiseId))
                blockers.add("STAFF_INTERNAL_ASSIGNMENT_INCOMPLETE");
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
        CruiseContext ctx = loadCruiseContextOrNull(jdbc, cruiseId);
        if (ctx == null) {
            blockers.add("CRUISE_NOT_FOUND");
            return blockers;
        }
        // WF-R05 / BR-02: Evaluate commercial readiness from active eligible workforce service package assignments
        // (no external personnel roster required).
        var packageAssignments = jdbc.queryForList("""
                SELECT a.assignment_id, a.offering_id, a.workforce_team_id,
                       COALESCE(a.workforce_package_code_snapshot, t.team_code, o.offering_code) AS pkg_code,
                       COALESCE(a.workforce_group_snapshot, t.team_type, o.workforce_group,
                           CASE WHEN upper(coalesce(a.workforce_position,'')) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY')
                                THEN 'HOUSEKEEPING' ELSE 'SHIP_CREW' END) AS wf_group,
                       COALESCE(a.workforce_ordered_quantity, 1) AS ordered_qty,
                       COALESCE(a.workforce_headcount_per_package_snapshot, t.planned_headcount, o.headcount_per_package, 1) AS hc_per_pkg,
                       COALESCE(a.workforce_headcount_snapshot,
                           COALESCE(a.workforce_ordered_quantity, 1) * COALESCE(a.workforce_headcount_per_package_snapshot, t.planned_headcount, o.headcount_per_package, 1)) AS total_hc,
                       COALESCE(a.workforce_role_counts_snapshot::text, t.role_counts::text, o.role_counts::text) AS role_counts_json,
                       a.workforce_team_revision_snapshot,
                       a.workforce_billable_days_snapshot,
                       a.quantity,
                       COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS pricing_unit,
                       a.starts_at, a.ends_at,
                       COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) AS is_plan_estimate,
                       t.status AS team_status, t.revision AS live_team_rev,
                       t.ship_id AS team_ship_id, t.ship_type_id AS team_ship_type_id, t.traffic_scope AS team_scope,
                       t.min_passengers, t.max_passengers, t.max_cabins, t.min_trip_days, t.max_trip_days,
                       o.retired_at, o.ship_id AS offering_ship_id, o.area_id AS offering_area_id,
                       o.package_status, o.package_revision,
                       k.status AS contract_status, k.valid_from, k.valid_to,
                       s.status AS supplier_status, s.verification_status, COALESCE(s.supplier_type,'') AS supplier_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) AS is_internal_ship,
                       EXISTS (SELECT 1 FROM "SupplierCapability" cap WHERE cap.supplier_id=s.supplier_id
                           AND cap.capability=CASE WHEN COALESCE(a.workforce_group_snapshot, t.team_type, o.workforce_group,
                               CASE WHEN upper(coalesce(a.workforce_position,'')) IN ('HOUSEKEEPING','HOUSEKEEPING_SUPERVISOR','LAUNDRY')
                                    THEN 'HOUSEKEEPING' ELSE 'SHIP_CREW' END)='HOUSEKEEPING'
                               THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END) AS has_cap
                FROM "CruiseSupplyAssignment" a
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                LEFT JOIN "SupplierWorkforceTeam" t ON t.team_id=a.workforce_team_id
                WHERE a.cruise_id=? AND a.source_type='OUTSOURCED' AND a.status<>'CANCELLED'
                  AND (a.workforce_team_id IS NOT NULL OR a.workforce_position IS NOT NULL)
                ORDER BY a.assignment_id
                """, cruiseId);

        long captains = 0;
        long crew = 0;
        long hk = 0;
        Map<String, Integer> roleCounts = new LinkedHashMap<>();

        for (var pa : packageAssignments) {
            String code = String.valueOf(pa.get("pkg_code"));
            String wfGroup = String.valueOf(pa.get("wf_group"));
            boolean isPlanEstimate = Boolean.TRUE.equals(pa.get("is_plan_estimate"));
            if (isPlanEstimate) {
                if (enforceOperationalReadiness) {
                    blockers.add("WORKFORCE_PLANNING_ESTIMATE_NOT_APPROVED:" + code);
                }
                continue;
            }
            boolean supplierValid = "ACTIVE".equals(pa.get("supplier_status"))
                    && "VERIFIED".equals(pa.get("verification_status"))
                    && !Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                            .contains(String.valueOf(pa.get("supplier_type")))
                    && !Boolean.TRUE.equals(pa.get("is_internal_ship"))
                    && Boolean.TRUE.equals(pa.get("has_cap"));
            if (!supplierValid) {
                blockers.add("WORKFORCE_SUPPLIER_NOT_ELIGIBLE:" + code);
                continue;
            }
            LocalDate vf = toLocalDate(pa.get("valid_from"));
            LocalDate vt = toLocalDate(pa.get("valid_to"));
            if (!"ACTIVE".equals(pa.get("contract_status"))
                    || vf == null || vt == null || vf.isAfter(ctx.depDate()) || vt.isBefore(ctx.retDate())) {
                blockers.add("WORKFORCE_CONTRACT_INVALID:" + code);
                continue;
            }
            if (pa.get("retired_at") != null || pa.get("offering_area_id") != null) {
                blockers.add("WORKFORCE_PACKAGE_RETIRED:" + code);
                continue;
            }
            UUID oShip = (UUID) pa.get("offering_ship_id");
            if (oShip != null && !oShip.equals(ctx.shipId())) {
                blockers.add("WORKFORCE_PACKAGE_SHIP_MISMATCH:" + code);
                continue;
            }

            // Revalidate optional team/profile metadata constraints
            if (pa.get("workforce_team_id") != null) {
                if (!"ACTIVE".equals(pa.get("team_status"))) blockers.add("WORKFORCE_TEAM_NOT_ACTIVE:" + code);
                Long snapRev = pa.get("workforce_team_revision_snapshot") == null ? null : ((Number) pa.get("workforce_team_revision_snapshot")).longValue();
                Long liveRev = pa.get("live_team_rev") == null ? null : ((Number) pa.get("live_team_rev")).longValue();
                if (snapRev != null && liveRev != null && !snapRev.equals(liveRev)) {
                    blockers.add("WORKFORCE_TEAM_REVISION_STALE:" + code);
                }
                UUID tShip = (UUID) pa.get("team_ship_id");
                UUID tShipType = (UUID) pa.get("team_ship_type_id");
                if (tShip != null && !tShip.equals(ctx.shipId())) blockers.add("WORKFORCE_TEAM_SHIP_MISMATCH:" + code);
                if (tShipType != null && !tShipType.equals(ctx.shipTypeId())) blockers.add("WORKFORCE_TEAM_SHIP_TYPE_MISMATCH:" + code);
                String scope = pa.get("team_scope") == null ? "ALL" : String.valueOf(pa.get("team_scope"));
                if (!"ALL".equals(scope) && !scope.equals(ctx.plannedScope())) blockers.add("WORKFORCE_TEAM_SCOPE_MISMATCH:" + code);
                if (pa.get("min_passengers") != null && pa.get("max_passengers") != null) {
                    int minPax = ((Number) pa.get("min_passengers")).intValue();
                    int maxPax = ((Number) pa.get("max_passengers")).intValue();
                    if (ctx.maxSellablePassengers() < minPax || ctx.maxSellablePassengers() > maxPax) {
                        blockers.add("WORKFORCE_TEAM_PASSENGER_CAPACITY_EXCEEDED:" + code);
                    }
                }
                Integer maxCabins = pa.get("max_cabins") == null ? null : ((Number) pa.get("max_cabins")).intValue();
                if (maxCabins != null && ctx.shipCabins() > maxCabins) {
                    blockers.add("WORKFORCE_TEAM_CABIN_CAPACITY_EXCEEDED:" + code);
                }
                if (pa.get("min_trip_days") != null && pa.get("max_trip_days") != null) {
                    int minDays = ((Number) pa.get("min_trip_days")).intValue();
                    int maxDays = ((Number) pa.get("max_trip_days")).intValue();
                    if (ctx.chargeableDays() < minDays || ctx.chargeableDays() > maxDays) {
                        blockers.add("WORKFORCE_TEAM_DAYS_OUT_OF_RANGE:" + code);
                    }
                }
            }

            int orderedQty = ((Number) pa.get("ordered_qty")).intValue();
            int hcPerPkg = ((Number) pa.get("hc_per_pkg")).intValue();
            int totalHc = ((Number) pa.get("total_hc")).intValue();
            Integer snapDays = pa.get("workforce_billable_days_snapshot") == null ? null : ((Number) pa.get("workforce_billable_days_snapshot")).intValue();
            Integer qty = pa.get("quantity") == null ? null : ((Number) pa.get("quantity")).intValue();
            String unitSnap = pa.get("pricing_unit") == null ? "" : String.valueOf(pa.get("pricing_unit"));
            try {
                int expectedQty = computeBillableQuantity(unitSnap, orderedQty, hcPerPkg, ctx.chargeableDays());
                if ((snapDays != null && snapDays != ctx.chargeableDays()) || (qty != null && qty != expectedQty)) {
                    blockers.add("WORKFORCE_DATES_OR_COST_STALE:" + code);
                }
            } catch (BusinessException invalidUnit) {
                blockers.add("WORKFORCE_PRICING_UNIT_INVALID:" + code);
            }

            Map<String, Integer> pkgRoles = parseRoleCountsStatic(
                    pa.get("role_counts_json") == null ? null : String.valueOf(pa.get("role_counts_json")));
            if (!pkgRoles.isEmpty()) {
                for (var entry : pkgRoles.entrySet()) {
                    String roleKey = entry.getKey().toUpperCase(Locale.ROOT);
                    int scaled = (entry.getValue() == null ? 0 : entry.getValue()) * orderedQty;
                    roleCounts.merge(roleKey, scaled, Integer::sum);
                    if ("CAPTAIN".equals(roleKey)) {
                        if ("HOUSEKEEPING".equals(wfGroup)) {
                            if (scaled > 0) {
                                blockers.add("HOUSEKEEPING_CAPTAIN_FORBIDDEN:" + code);
                            }
                        } else {
                            captains += scaled;
                        }
                    }
                }
            }
            if ("HOUSEKEEPING".equals(wfGroup)) {
                hk += totalHc;
            } else {
                crew += totalHc;
            }
        }

        // Revalidate date-change staleness for all workforce assignments
        long staleWindowCount = jdbc.queryForObject("""
                SELECT count(*) FROM "CruiseSupplyAssignment" a
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                WHERE a.cruise_id=? AND a.status<>'CANCELLED'
                  AND (a.workforce_position IS NOT NULL OR a.workforce_team_id IS NOT NULL)
                  AND (a.starts_at > c.departure_datetime OR a.ends_at < c.return_datetime)
                """, Long.class, cruiseId);
        if (staleWindowCount > 0) blockers.add("WORKFORCE_SCHEDULE_WINDOW_STALE");

        RequirementLookup reqLookup = resolveEffectiveRequirement(jdbc, ctx);
        if ("WORKFORCE_REQUIREMENT_AMBIGUOUS".equals(reqLookup.errorCode())) {
            blockers.add("WORKFORCE_REQUIREMENT_AMBIGUOUS");
        }

        if (!enforceOperationalReadiness) {
            // Preparation-submission stage: do NOT block on missing OPS-approved requirement or incomplete
            // outsourced package coverage / safety evidence yet.
            return blockers;
        }

        if (captains != 1L) blockers.add("V3_CAPTAIN_REQUIRED");
        if (crew <= 0L) blockers.add("V3_SHIP_CREW_REQUIRED");
        if (hk <= 0L) blockers.add("V3_HOUSEKEEPING_REQUIRED");

        // Preserve already-approved pre-V55 dossiers that are PUBLISHED/IN_PROGRESS/COMPLETED (not re-opened/edited).
        boolean preV55ApprovedDossier = packageAssignments.isEmpty() && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruisePlanReview" r
                    JOIN "Cruise" c ON c.cruise_id=r.cruise_id
                    WHERE r.cruise_id=? AND r.status='APPROVED'
                      AND r.revision = (SELECT MAX(revision) FROM "CruisePlanReview" WHERE cruise_id=r.cruise_id)
                      AND c.status IN ('PUBLISHED','IN_PROGRESS','COMPLETED')
                      AND r.snapshot IS NOT NULL
                      AND r.snapshot -> 'workforceRequirementV3' IS NULL
                      AND r.snapshot -> 'workforceTeamsV3' IS NULL
                )
                """, Boolean.class, cruiseId));

        // No approved alternate safety basis exists for new voyages without an effective requirement.
        // Preserve the permissive preparation gate, but fail closed at final operational gates.
        if (!preV55ApprovedDossier && reqLookup.errorCode() != null && !blockers.contains(reqLookup.errorCode())) {
            blockers.add(reqLookup.errorCode());
        }
        if (!preV55ApprovedDossier && reqLookup.requirement() != null) {
            ResolvedRequirement req = reqLookup.requirement();
            if (crew < req.minCrew()) {
                blockers.add("WORKFORCE_CREW_BELOW_REQUIREMENT:required=" + req.minCrew() + ",actual=" + crew);
            }
            if (hk < req.minHousekeeping()) {
                blockers.add("WORKFORCE_HOUSEKEEPING_BELOW_REQUIREMENT:required=" + req.minHousekeeping() + ",actual=" + hk);
            }
            for (var e : req.minimumRoleCounts().entrySet()) {
                String role = e.getKey().toUpperCase(Locale.ROOT);
                int required = e.getValue() == null ? 0 : e.getValue();
                int actual = roleCounts.getOrDefault(role, 0);
                if (actual < required) {
                    blockers.add("WORKFORCE_ROLE_SHORTAGE:" + role + ":required=" + required + ",actual=" + actual);
                }
            }
        }

        // BR-05 Mandatory Operational Safety Boundary:
        // Removing OPS approval of ShipWorkforceRequirement NEVER removes operational safety evidence verification
        // at readiness/approval/departure. Require verified CruiseWorkforceSafetyEvidence (or legacy verified credentials).
        if (!preV55ApprovedDossier) {
            boolean currentV3 = InternalStaffingStage.isV3(jdbc, cruiseId);
            boolean requireSafetyEvidence = currentV3 || reqLookup.requirement() == null
                    || !reqLookup.requirement().credentialRequirements().isEmpty();
            if (requireSafetyEvidence) {
                boolean hasVerifiedSafetyEvidence = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM "CruiseWorkforceSafetyEvidence"
                            WHERE cruise_id=? AND workforce_group='SHIP_CREW'
                              AND handover_status='VERIFIED'
                              AND captain_confirmed = true
                              AND safety_certificates_verified = true
                              AND COALESCE((certificate_evidence->>'simulationMode')::boolean, false) = false
                              AND COALESCE(certificate_evidence->>'scope', '') NOT LIKE 'SIMULATED%'
                              AND COALESCE(certificate_evidence->>'evidenceSourceId', '') NOT LIKE 'SIM-SAFETY:%'
                        )
                        """, Boolean.class, cruiseId));
                if (!hasVerifiedSafetyEvidence) {
                    boolean legacyCompatibility = !currentV3 && reqLookup.requirement() != null;
                    Long legacyValidCrewCreds = legacyCompatibility ? jdbc.queryForObject("""
                            SELECT COUNT(DISTINCT m.member_id)
                            FROM "CruiseSupplyAssignment" a
                            JOIN "CruiseSupplierWorkforceMember" cm ON cm.assignment_id=a.assignment_id AND cm.status='ASSIGNED'
                            JOIN "SupplierWorkforceMember" m ON m.member_id=cm.member_id AND m.status='ACTIVE'
                            JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                            WHERE a.cruise_id=? AND a.status<>'CANCELLED'
                              AND cm.duty_role IN ('CAPTAIN','SHIP_CREW')
                              AND nullif(btrim(m.credential_reference),'') IS NOT NULL
                              AND m.credential_valid_until >= ((c.return_datetime - interval '1 microsecond')
                                  AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                            """, Long.class, cruiseId) : null;
                    if (!legacyCompatibility || legacyValidCrewCreds == null || legacyValidCrewCreds < reqLookup.requirement().minCrew()) {
                        blockers.add("WORKFORCE_OPERATIONAL_SAFETY_EVIDENCE_REQUIRED");
                    }
                }
            }
        }
        return blockers;
    }

    private static String extractRequiredCredentialType(Object spec) {
        if (spec == null) return null;
        if (spec instanceof String s) {
            String trimmed = s.trim().toUpperCase(Locale.ROOT);
            return trimmed.isEmpty() || "TRUE".equals(trimmed) ? null : trimmed;
        }
        if (spec instanceof Map<?, ?> m) {
            Object t = m.get("requiredType") != null ? m.get("requiredType") : m.get("type");
            if (t != null && !t.toString().isBlank()) return t.toString().trim().toUpperCase(Locale.ROOT);
        }
        return null;
    }

    public static ResolvedRequirement resolveEffectiveRequirementForCruise(JdbcTemplate jdbc, UUID cruiseId) {
        CruiseContext ctx = loadCruiseContextOrNull(jdbc, cruiseId);
        if (ctx == null) return null;
        return resolveEffectiveRequirement(jdbc, ctx).requirement();
    }

    /** Backward-compatible alias for resolveEffectiveRequirementForCruise. */
    public static ResolvedRequirement resolveApprovedRequirementForCruise(JdbcTemplate jdbc, UUID cruiseId) {
        return resolveEffectiveRequirementForCruise(jdbc, cruiseId);
    }

    /**
     * BR-01 / BR-03: Resolves effective ShipWorkforceRequirement configuration (status IN ('ACTIVE','APPROVED')).
     * Never auto-promotes ESTIMATE or DRAFT. Missing configuration remains diagnostic at preparation and blocks final
     * operational gates until a verified replacement safety policy exists. Reports WORKFORCE_REQUIREMENT_AMBIGUOUS
     * when multiple effective configs tie at the exact same specificity and capacity.
     */
    private static RequirementLookup resolveEffectiveRequirement(JdbcTemplate jdbc, CruiseContext ctx) {
        if (ctx.shipId() == null) return new RequirementLookup(null, "WORKFORCE_REQUIREMENT_MISSING");
        // Effective window MUST cover the entire cruise (depDate through retDate)!
        var rows = jdbc.queryForList("""
                SELECT requirement_id, requirement_code, revision, ship_id, ship_type_id, traffic_scope,
                       max_service_passengers, min_crew, min_housekeeping,
                       minimum_role_counts::text AS min_roles_json,
                       credential_requirements::text AS cred_req_json,
                       evidence, business_version, predecessor_id
                FROM "ShipWorkforceRequirement"
                WHERE status IN ('ACTIVE', 'APPROVED')
                  AND (status='APPROVED' OR (activated_by IS NOT NULL AND activated_at IS NOT NULL))
                  AND effective_from <= ?
                  AND (effective_to IS NULL OR effective_to > ?)
                  AND (traffic_scope='ALL' OR traffic_scope=?)
                  AND (ship_id=? OR (ship_id IS NULL AND ship_type_id=?))
                """, java.sql.Date.valueOf(ctx.depDate()), java.sql.Date.valueOf(ctx.retDate()),
                ctx.plannedScope(), ctx.shipId(), ctx.shipTypeId());
        if (rows.isEmpty()) {
            return new RequirementLookup(null, requirementUnavailableReason(jdbc, ctx));
        }
        // Prefer ship-specific over ship-type
        List<Map<String, Object>> shipSpecific = rows.stream()
                .filter(r -> ctx.shipId().equals(r.get("ship_id")))
                .toList();
        List<Map<String, Object>> tier = shipSpecific.isEmpty() ? rows : shipSpecific;
        // Prefer scope-specific over ALL
        List<Map<String, Object>> exactScope = tier.stream()
                .filter(r -> ctx.plannedScope().equals(r.get("traffic_scope")))
                .toList();
        if (!exactScope.isEmpty()) tier = exactScope;
        // Match capacity >= maxSellablePassengers, selecting tightest cap
        List<Map<String, Object>> eligible = tier.stream()
                .filter(r -> ((Number) r.get("max_service_passengers")).intValue() >= ctx.maxSellablePassengers())
                .toList();
        if (eligible.isEmpty()) {
            return new RequirementLookup(null, "WORKFORCE_REQUIREMENT_CAPACITY_INSUFFICIENT");
        }
        int minCap = eligible.stream()
                .mapToInt(r -> ((Number) r.get("max_service_passengers")).intValue())
                .min().orElseThrow();
        List<Map<String, Object>> best = eligible.stream()
                .filter(r -> ((Number) r.get("max_service_passengers")).intValue() == minCap)
                .toList();
        if (best.size() > 1) {
            return new RequirementLookup(null, "WORKFORCE_REQUIREMENT_AMBIGUOUS");
        }
        var r = best.getFirst();
        return new RequirementLookup(new ResolvedRequirement(
                (UUID) r.get("requirement_id"),
                String.valueOf(r.get("requirement_code")),
                ((Number) r.get("revision")).longValue(),
                (UUID) r.get("ship_id"),
                (UUID) r.get("ship_type_id"),
                String.valueOf(r.get("traffic_scope")),
                ((Number) r.get("max_service_passengers")).intValue(),
                ((Number) r.get("min_crew")).intValue(),
                ((Number) r.get("min_housekeeping")).intValue(),
                parseRoleCountsStatic(String.valueOf(r.get("min_roles_json"))),
                parseMapStatic(String.valueOf(r.get("cred_req_json"))),
                String.valueOf(r.get("evidence")), true, true, "OPERATIONAL",
                ((Number) r.get("business_version")).intValue(), (UUID) r.get("predecessor_id")
        ), null);
    }

    private static String requirementUnavailableReason(JdbcTemplate jdbc, CruiseContext ctx) {
        var candidates = jdbc.queryForList("""
                SELECT status, effective_from, effective_to, traffic_scope, activated_by, activated_at FROM "ShipWorkforceRequirement"
                WHERE ship_id=? OR (ship_id IS NULL AND ship_type_id=?)
                """, ctx.shipId(), ctx.shipTypeId());
        var effective = candidates.stream().filter(r -> Set.of("ACTIVE","APPROVED").contains(r.get("status"))).toList();
        var approved = effective.stream().filter(r -> "APPROVED".equals(r.get("status"))
                || r.get("activated_by") != null && r.get("activated_at") != null).toList();
        if (approved.isEmpty() && !effective.isEmpty()) return "WORKFORCE_REQUIREMENT_PROVENANCE_REQUIRED";
        if (approved.isEmpty()) return candidates.stream().anyMatch(r -> "ESTIMATE".equals(r.get("status")))
                ? "WORKFORCE_REQUIREMENT_ESTIMATE_ONLY" : "WORKFORCE_REQUIREMENT_MISSING";
        var matchingScope = approved.stream().filter(r -> "ALL".equals(r.get("traffic_scope"))
                || ctx.plannedScope().equals(r.get("traffic_scope"))).toList();
        if (matchingScope.isEmpty()) return "WORKFORCE_REQUIREMENT_SCOPE_MISMATCH";
        if (matchingScope.stream().allMatch(r -> ((java.sql.Date) r.get("effective_from")).toLocalDate().isAfter(ctx.depDate())))
            return "WORKFORCE_REQUIREMENT_NOT_YET_EFFECTIVE";
        if (matchingScope.stream().allMatch(r -> r.get("effective_to") != null
                && !((java.sql.Date) r.get("effective_to")).toLocalDate().isAfter(ctx.depDate())))
            return "WORKFORCE_REQUIREMENT_EXPIRED";
        return "WORKFORCE_REQUIREMENT_WINDOW_NOT_COVERED";
    }

    /** Package composition supersedes its legacy representative position after V64/V214. */
    static boolean isStandaloneCaptainPackage(String legacyPosition, String group, int headcount,
                                              Map<String, Integer> roles) {
        boolean fullCrew = "SHIP_CREW".equals(group) && headcount > 1
                && !roles.isEmpty() && roles.values().stream().allMatch(n -> n != null && n > 0)
                && roles.values().stream().mapToLong(Integer::longValue).sum() == headcount
                && roles.getOrDefault("CAPTAIN", 0) <= 1;
        return !fullCrew && ("CAPTAIN".equals(legacyPosition)
                || headcount == 1 && roles.size() == 1 && roles.getOrDefault("CAPTAIN", 0) == 1);
    }

    private List<TeamOption> teamCandidates(CruiseContext ctx, boolean includePlanning) {
        String statusFilter = includePlanning ? "('ACTIVE','DRAFT','ESTIMATE')" : "('ACTIVE','DRAFT')";
        var rows = jdbc.queryForList("""
                SELECT t.team_id, t.team_code, t.team_name, t.team_type, t.revision,
                       t.supplier_id, s.supplier_name, s.status AS supplier_status, s.verification_status,
                       COALESCE(s.supplier_type,'') AS supplier_type,
                       t.offering_id, t.ship_type_id, t.ship_id, t.traffic_scope,
                       t.min_passengers, t.max_passengers, t.max_cabins,
                       t.min_trip_days, t.max_trip_days, t.planned_headcount,
                       t.role_counts::text AS role_counts_json, t.pricing_unit,
                       t.reference_unit_cost_vnd, t.cost_component, t.status,
                       o.unit_cost AS offering_unit_cost, o.currency AS offering_currency,
                       o.cost_component AS offering_cost_component, o.max_quantity AS offering_max_qty,
                       o.ship_id AS offering_ship_id, o.workforce_position,
                       k.status AS contract_status, k.valid_from, k.valid_to,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) AS is_internal_ship,
                       EXISTS (SELECT 1 FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id
                           AND p.capability=CASE WHEN t.team_type='HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END) AS has_cap
                FROM "SupplierWorkforceTeam" t
                JOIN "Supplier" s ON s.supplier_id=t.supplier_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=t.offering_id
                LEFT JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE t.status IN %s
                ORDER BY (t.status='ACTIVE') DESC, s.supplier_name, t.team_code
                """.formatted(statusFilter));

        List<TeamOption> out = new ArrayList<>();
        for (var r : rows) {
            UUID teamId = (UUID) r.get("team_id");
            String teamType = String.valueOf(r.get("team_type"));
            String status = String.valueOf(r.get("status"));
            UUID offeringId = (UUID) r.get("offering_id");
            String pricingUnit = String.valueOf(r.get("pricing_unit"));
            int plannedHeadcount = ((Number) r.get("planned_headcount")).intValue();
            Map<String, Integer> expectedRoles = parseRoleCountsStatic(String.valueOf(r.get("role_counts_json")));
            List<String> blockers = new ArrayList<>();

            if (isStandaloneCaptainPackage(String.valueOf(r.get("workforce_position")), teamType,
                    plannedHeadcount, expectedRoles)) blockers.add("CAPTAIN_INCLUDED_IN_SHIP_CREW");

            if (!"ACTIVE".equals(status)) blockers.add("TEAM_STATUS_" + status);
            if (!"ACTIVE".equals(r.get("supplier_status")) || !"VERIFIED".equals(r.get("verification_status"))
                    || Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                            .contains(String.valueOf(r.get("supplier_type")))
                    || Boolean.TRUE.equals(r.get("is_internal_ship"))
                    || !Boolean.TRUE.equals(r.get("has_cap"))) {
                blockers.add("SUPPLIER_NOT_ELIGIBLE");
            }
            if (offeringId == null || !"ACTIVE".equals(r.get("contract_status"))) {
                blockers.add("OFFERING_OR_CONTRACT_NOT_ACTIVE");
            }
            if (offeringId != null) {
                LocalDate vf = toLocalDate(r.get("valid_from"));
                LocalDate vt = toLocalDate(r.get("valid_to"));
                if (vf == null || vt == null || vf.isAfter(ctx.depDate()) || vt.isBefore(ctx.retDate())) {
                    blockers.add("CONTRACT_DATES_OUT_OF_RANGE");
                }
                UUID oShip = (UUID) r.get("offering_ship_id");
                if (oShip != null && !oShip.equals(ctx.shipId())) blockers.add("OFFERING_SHIP_MISMATCH");
            }
            UUID tShip = (UUID) r.get("ship_id");
            UUID tShipType = (UUID) r.get("ship_type_id");
            if (tShip != null && !tShip.equals(ctx.shipId())) blockers.add("SHIP_MISMATCH");
            if (tShipType != null && !tShipType.equals(ctx.shipTypeId())) blockers.add("SHIP_TYPE_MISMATCH");
            String scope = String.valueOf(r.get("traffic_scope"));
            if (!"ALL".equals(scope) && !scope.equals(ctx.plannedScope())) blockers.add("TRAFFIC_SCOPE_MISMATCH");
            int minPax = ((Number) r.get("min_passengers")).intValue();
            int maxPax = ((Number) r.get("max_passengers")).intValue();
            if (ctx.maxSellablePassengers() < minPax || ctx.maxSellablePassengers() > maxPax) {
                blockers.add("PASSENGER_CAPACITY_MISMATCH:required=" + ctx.maxSellablePassengers() + ",max=" + maxPax);
            }
            Integer maxCabins = r.get("max_cabins") == null ? null : ((Number) r.get("max_cabins")).intValue();
            if (maxCabins != null && ctx.shipCabins() > maxCabins) {
                blockers.add("CABIN_CAPACITY_MISMATCH:required=" + ctx.shipCabins() + ",max=" + maxCabins);
            }
            int minDays = ((Number) r.get("min_trip_days")).intValue();
            int maxDays = ((Number) r.get("max_trip_days")).intValue();
            if (ctx.chargeableDays() < minDays || ctx.chargeableDays() > maxDays) {
                blockers.add("TRIP_DAYS_OUT_OF_RANGE:actual=" + ctx.chargeableDays() + ",allowed=" + minDays + ".." + maxDays);
            }

            // WF-R02/R03: Commercial service package options do NOT expose or require supplier employee rosters.
            List<MemberOption> members = List.of();
            int billableQty = computeBillableQuantity(pricingUnit, 1, plannedHeadcount, ctx.chargeableDays());
            int quotaNeeded = computeQuotaConsumption(pricingUnit, 1, plannedHeadcount);
            Integer maxQty = r.get("offering_max_qty") == null ? null : ((Number) r.get("offering_max_qty")).intValue();
            if (offeringId != null && maxQty != null) {
                int usedQuota = existingOfferingUsedQuota(offeringId, ctx, null);
                if (usedQuota + quotaNeeded > maxQty) {
                    blockers.add("OFFERING_QUOTA_EXCEEDED:used=" + usedQuota + ",requested=" + quotaNeeded + ",max=" + maxQty);
                }
            }
            BigDecimal unitCost = r.get("offering_unit_cost") != null
                    ? (BigDecimal) r.get("offering_unit_cost")
                    : (BigDecimal) r.get("reference_unit_cost_vnd");
            String currency = r.get("offering_currency") != null ? String.valueOf(r.get("offering_currency")) : "VND";
            String comp = r.get("offering_cost_component") != null
                    ? String.valueOf(r.get("offering_cost_component"))
                    : String.valueOf(r.get("cost_component"));
            BigDecimal estTotal = unitCost == null ? null : unitCost.multiply(BigDecimal.valueOf(billableQty));

            boolean opReady = blockers.isEmpty();
            List<String> planBlockers = new ArrayList<>();
            if (!opReady) {
                for (String b : blockers) {
                    if (b.startsWith("PASSENGER_CAPACITY_") || b.startsWith("CABIN_CAPACITY_")
                            || b.startsWith("TRIP_DAYS_") || b.startsWith("TRAFFIC_SCOPE_")
                            || b.startsWith("SHIP_") || b.startsWith("OFFERING_SHIP_")
                            || b.startsWith("CONTRACT_DATES_")) {
                        planBlockers.add(b);
                    }
                }
                if (!"ESTIMATE".equals(status)) {
                    planBlockers.add("TEAM_STATUS_" + status);
                }
                if (offeringId == null) {
                    planBlockers.add("OFFERING_MISSING");
                }
                if (Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                        .contains(String.valueOf(r.get("supplier_type")))
                        || Boolean.TRUE.equals(r.get("is_internal_ship"))
                        || !Boolean.TRUE.equals(r.get("has_cap"))) {
                    planBlockers.add("SUPPLIER_CAPABILITY_OR_TYPE_INVALID");
                }
                if (unitCost == null || unitCost.signum() < 0 || plannedHeadcount <= 0 || expectedRoles.isEmpty()) {
                    planBlockers.add("TEAM_PRICING_OR_ROLES_INVALID");
                }
                if ("ESTIMATE".equals(status)) {
                    boolean hasPlanEvidence = offeringId != null
                            && "DRAFT".equals(r.get("contract_status"))
                            && Boolean.TRUE.equals(jdbc.queryForObject("""
                                    SELECT EXISTS (
                                        SELECT 1 FROM "MasterDataSourceEvidence"
                                        WHERE entity_kind='PLAN_TEAM' AND source_kind='ESTIMATE' AND entity_code=?
                                          AND md5('CASMS-V58-PLAN-OFFER:TEAM:' || entity_code)::uuid = ?
                                    )
                                    """, Boolean.class, String.valueOf(r.get("team_code")), offeringId));
                    if (!hasPlanEvidence) {
                        planBlockers.add("PLAN_TEAM_EVIDENCE_MISSING");
                    }
                }
            }
            boolean alreadySelected = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "CruiseSupplyAssignment"
                        WHERE cruise_id=? AND workforce_team_id=? AND status<>'CANCELLED'
                    )
                    """, Boolean.class, ctx.cruiseId(), teamId));
            if (alreadySelected) {
                blockers.add("TEAM_ALREADY_SELECTED");
                planBlockers.add("TEAM_ALREADY_SELECTED");
                opReady = false;
            }
            boolean planReady = opReady || ("ESTIMATE".equals(status) && planBlockers.isEmpty());
            boolean selectableNow = includePlanning ? (opReady || planReady) : opReady;
            out.add(new TeamOption(
                    teamId, String.valueOf(r.get("team_code")), String.valueOf(r.get("team_name")),
                    teamType, ((Number) r.get("revision")).longValue(),
                    (UUID) r.get("supplier_id"), String.valueOf(r.get("supplier_name")),
                    offeringId, pricingUnit, unitCost, currency, comp, status,
                    plannedHeadcount, members.size(), expectedRoles,
                    minPax, maxPax, maxCabins, minDays, maxDays, scope,
                    ctx.chargeableDays(), billableQty, estTotal, members, selectableNow, List.copyOf(blockers),
                    planReady, opReady, "ESTIMATE".equals(status) ? "ESTIMATE" : "OPERATIONAL",
                    List.copyOf(planBlockers), List.copyOf(blockers)));
        }
        return out;
    }

    /**
     * BE-P0-09: Controlled backward compatibility for legacy FE callers sending offeringId + memberIds without quantity.
     * Validates unambiguous single-person package semantics without creating commercial roster rows.
     */
    @Transactional
    public Assignment selectLegacyIndividualAsPackage(
            UUID cruiseId, UUID offeringId, Duty duty, Set<UUID> memberIds,
            Long expectedPackageRevision, boolean allowPlanningEstimate, CasmsPrincipal actor) {
        if (memberIds == null || memberIds.isEmpty()) {
            throw invalid("CRUISE_WORKFORCE_SELECTION_INVALID", "Danh sách memberIds không được rỗng.");
        }
        if (duty == Duty.CAPTAIN) {
            throw invalid("CAPTAIN_INCLUDED_IN_SHIP_CREW",
                    "Thuyền trưởng thuộc gói SHIP_CREW của nhà cung cấp, không đặt như một gói nhân sự riêng.");
        }
        var meta = jdbc.queryForList("""
                SELECT COALESCE(headcount_per_package, 1) AS hc_per_pkg,
                       workforce_position
                FROM "SupplierContractOffering"
                WHERE offering_id=? AND workforce_position IS NOT NULL
                """, offeringId);
        if (meta.isEmpty()) {
            throw new ResourceNotFoundException("Workforce service package offering", offeringId);
        }
        int hcPerPkg = ((Number) meta.getFirst().get("hc_per_pkg")).intValue();
        if (hcPerPkg != 1) {
            throw invalid("CRUISE_WORKFORCE_LEGACY_PAYLOAD_AMBIGUOUS",
                    "Offering là gói nhiều người (" + hcPerPkg + " người/gói); vui lòng gửi quantity gói thay vì memberIds.");
        }
        return selectPackage(cruiseId, offeringId, memberIds.size(), expectedPackageRevision, allowPlanningEstimate, actor);
    }

    @Transactional
    public Assignment selectPackage(UUID cruiseId, UUID offeringId, int orderedQuantity,
                                    Long expectedPackageRevision, boolean allowPlanningEstimate,
                                    CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        if (orderedQuantity <= 0) {
            throw invalid("WORKFORCE_QUANTITY_INVALID", "Số lượng gói đặt mua phải lớn hơn 0.");
        }
        List<String> cruiseStatuses = jdbc.queryForList(
                "SELECT status::text FROM \"Cruise\" WHERE cruise_id=? FOR UPDATE", String.class, cruiseId);
        if (cruiseStatuses.isEmpty() || !handoffs.canChange(cruiseId)) {
            throw forbidden();
        }
        String cruiseStatus = cruiseStatuses.getFirst();
        CruiseContext ctx = loadCruiseContext(jdbc, cruiseId);

        // Lookup optional linked SupplierWorkforceTeam metadata for this offering
        var teamLink = jdbc.queryForList(
                "SELECT team_id FROM \"SupplierWorkforceTeam\" WHERE offering_id=?", offeringId);
        if (!teamLink.isEmpty()) {
            return selectTeam(cruiseId, (UUID) teamLink.getFirst().get("team_id"),
                    orderedQuantity, expectedPackageRevision, allowPlanningEstimate, actor);
        }

        // BE-P0-09: Acquire locks in deterministic order FIRST (shared pool -> offering),
        // then re-read offering, contract, supplier, status, revision, and price AFTER lock acquisition.
        var poolLookup = jdbc.queryForList(
                "SELECT shared_pool_id FROM \"SupplierContractOffering\" WHERE offering_id=? AND workforce_position IS NOT NULL",
                offeringId);
        if (poolLookup.isEmpty()) {
            throw new ResourceNotFoundException("Workforce service package offering", offeringId);
        }
        UUID sharedPoolId = (UUID) poolLookup.getFirst().get("shared_pool_id");
        if (sharedPoolId != null) {
            jdbc.queryForList("SELECT pool_id FROM \"SupplierWorkforceCapacityPool\" WHERE pool_id=? FOR UPDATE",
                    UUID.class, sharedPoolId);
        }
        jdbc.queryForList("SELECT offering_id FROM \"SupplierContractOffering\" WHERE offering_id=? FOR UPDATE",
                UUID.class, offeringId);

        var offRows = jdbc.queryForList("""
                SELECT o.offering_id, o.offering_code, o.workforce_position, o.workforce_group,
                       o.workforce_package_name, o.headcount_per_package, o.role_counts::text AS role_counts_json,
                       o.shared_pool_id, o.max_quantity, o.max_concurrent_personnel,
                       o.unit, o.unit_cost, o.currency, o.cost_component, o.ship_id AS offering_ship_id,
                       o.area_id AS offering_area_id, o.retired_at, o.package_revision, o.package_status,
                       k.contract_id, k.supplier_id, k.status AS contract_status, k.engagement_type,
                       k.valid_from, k.valid_to,
                       s.status AS supplier_status, s.verification_status, COALESCE(s.supplier_type,'') AS supplier_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) AS is_internal_ship
                FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                JOIN "Supplier" s ON s.supplier_id=k.supplier_id
                WHERE o.offering_id=? AND o.workforce_position IS NOT NULL
                """, offeringId);
        if (offRows.isEmpty()) {
            throw new ResourceNotFoundException("Workforce service package offering", offeringId);
        }
        var o = offRows.getFirst();
        String offPos = o.get("workforce_position") == null ? "" : String.valueOf(o.get("workforce_position")).trim().toUpperCase(Locale.ROOT);
        int offHc = o.get("headcount_per_package") == null ? 1 : ((Number) o.get("headcount_per_package")).intValue();
        Map<String, Integer> offRolesCheck = parseRoleCountsStatic(o.get("role_counts_json") == null ? null : String.valueOf(o.get("role_counts_json")));
        if (isStandaloneCaptainPackage(offPos, String.valueOf(o.get("workforce_group")), offHc, offRolesCheck)) {
            throw invalid("CAPTAIN_INCLUDED_IN_SHIP_CREW",
                    "Thuyền trưởng thuộc gói nhân lực SHIP_CREW của nhà cung cấp, không được chọn gói CAPTAIN độc lập.");
        }
        UUID lockedPoolId = (UUID) o.get("shared_pool_id");
        if (lockedPoolId != null && !lockedPoolId.equals(sharedPoolId)) {
            jdbc.queryForList("SELECT pool_id FROM \"SupplierWorkforceCapacityPool\" WHERE pool_id=? FOR UPDATE",
                    UUID.class, lockedPoolId);
            sharedPoolId = lockedPoolId;
        }

        String pkgStatus = o.get("package_status") == null ? "DRAFT" : String.valueOf(o.get("package_status")).trim().toUpperCase(Locale.ROOT);
        boolean planningMode = allowPlanningEstimate && "DRAFT".equals(cruiseStatus) && "ESTIMATE".equals(pkgStatus);
        if (o.get("retired_at") != null || "RETIRED".equals(pkgStatus) || "INCOMPLETE".equals(pkgStatus)) {
            throw invalid("CRUISE_WORKFORCE_OFFERING_RETIRED", "Gói dịch vụ nhân lực đã ngừng áp dụng hoặc chưa hoàn thiện.");
        }
        if (!"ACTIVE".equals(pkgStatus) && !planningMode) {
            throw invalid("WORKFORCE_PACKAGE_NOT_ACTIVE", "Chỉ được đặt gói dịch vụ nhân lực ở trạng thái ACTIVE.");
        }
        long currentRev = o.get("package_revision") == null ? 1L : ((Number) o.get("package_revision")).longValue();
        if (expectedPackageRevision != null && expectedPackageRevision != currentRev) {
            throw conflict("WORKFORCE_PACKAGE_REVISION_STALE");
        }
        String wfPos = String.valueOf(o.get("workforce_position")).trim().toUpperCase(Locale.ROOT);
        String wfGroup = o.get("workforce_group") != null
                ? String.valueOf(o.get("workforce_group")).trim().toUpperCase(Locale.ROOT)
                : (Set.of("HOUSEKEEPING", "HOUSEKEEPING_SUPERVISOR", "LAUNDRY").contains(wfPos) ? "HOUSEKEEPING" : "SHIP_CREW");
        String requiredCap = "HOUSEKEEPING".equals(wfGroup) ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY";
        UUID supplierId = (UUID) o.get("supplier_id");
        boolean hasCap = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM \"SupplierCapability\" WHERE supplier_id=? AND capability=?)",
                Boolean.class, supplierId, requiredCap));
        if (!"ACTIVE".equals(o.get("supplier_status")) || !"VERIFIED".equals(o.get("verification_status"))
                || Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                        .contains(String.valueOf(o.get("supplier_type")))
                || Boolean.TRUE.equals(o.get("is_internal_ship")) || !hasCap) {
            throw invalid("CRUISE_WORKFORCE_SUPPLIER_INVALID", "Nhà cung cấp chưa được xác minh hoặc thiếu năng lực.");
        }
        LocalDate vf = toLocalDate(o.get("valid_from"));
        LocalDate vt = toLocalDate(o.get("valid_to"));
        if (!"ACTIVE".equals(o.get("contract_status")) || o.get("offering_area_id") != null
                || vf == null || vt == null || vf.isAfter(ctx.depDate()) || vt.isBefore(ctx.retDate())) {
            throw invalid("CRUISE_WORKFORCE_CONTRACT_EXPIRED", "Hợp đồng cung ứng không hiệu lực cho toàn bộ thời gian chuyến.");
        }
        UUID oShip = (UUID) o.get("offering_ship_id");
        if (oShip != null && !oShip.equals(ctx.shipId())) {
            throw invalid("CRUISE_WORKFORCE_SHIP_MISMATCH", "Gói dịch vụ không áp dụng cho tàu của chuyến.");
        }

        int hcPerPkg = o.get("headcount_per_package") == null ? 1 : ((Number) o.get("headcount_per_package")).intValue();
        int totalHc = hcPerPkg * orderedQuantity;
        Map<String, Integer> roleCounts = parseRoleCountsStatic(
                o.get("role_counts_json") == null ? null : String.valueOf(o.get("role_counts_json")));
        if (roleCounts.isEmpty()) {
            roleCounts = Map.of(wfPos, hcPerPkg);
        }
        String pricingUnit = String.valueOf(o.get("unit")).trim().toUpperCase(Locale.ROOT);
        int billableQty = computeBillableQuantity(pricingUnit, orderedQuantity, hcPerPkg, ctx.chargeableDays());
        int quotaNeeded = computeQuotaConsumption(pricingUnit, orderedQuantity, hcPerPkg);

        // Existing DRAFT assignment for same offering -> update in place
        var existingRows = jdbc.queryForList("""
                SELECT assignment_id FROM "CruiseSupplyAssignment"
                WHERE cruise_id=? AND offering_id=? AND status='DRAFT'
                """, cruiseId, offeringId);
        UUID excludeAssignmentId = existingRows.isEmpty() ? null : (UUID) existingRows.getFirst().get("assignment_id");

        Integer maxQty = o.get("max_quantity") == null ? null : ((Number) o.get("max_quantity")).intValue();
        if (maxQty != null) {
            int peakUsed = existingOfferingUsedQuota(offeringId, ctx, excludeAssignmentId);
            if (peakUsed + quotaNeeded > maxQty) {
                throw conflict("WORKFORCE_OFFERING_QUOTA_EXCEEDED");
            }
        }
        validateSharedPoolCapacity(sharedPoolId, ctx, orderedQuantity, totalHc, excludeAssignmentId);

        BigDecimal unitCost = (BigDecimal) o.get("unit_cost");
        if (unitCost == null || unitCost.signum() < 0) {
            throw invalid("CRUISE_WORKFORCE_COST_INVALID", "Đơn giá gói dịch vụ nhân lực không hợp lệ.");
        }
        String currency = o.get("currency") == null ? "VND" : String.valueOf(o.get("currency")).trim();
        String costComp = o.get("cost_component") == null ? "ALL_IN" : String.valueOf(o.get("cost_component"));
        String pkgCode = String.valueOf(o.get("offering_code"));
        String pkgName = o.get("workforce_package_name") == null ? pkgCode : String.valueOf(o.get("workforce_package_name"));
        String roleJson = writeJsonStatic(roleCounts);

        UUID assignmentId;
        if (excludeAssignmentId != null) {
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment"
                    SET workforce_ordered_quantity=?,
                        workforce_headcount_per_package_snapshot=?,
                        workforce_headcount_snapshot=?,
                        workforce_role_counts_snapshot=?::jsonb,
                        workforce_billable_days_snapshot=?,
                        workforce_pricing_unit_snapshot=?,
                        workforce_cost_component_snapshot=?,
                        workforce_capacity_consumption=?,
                        workforce_shared_pool_id=?,
                        quantity=?,
                        unit_cost_snapshot=?,
                        revision=revision+1
                    WHERE assignment_id=? AND status='DRAFT'
                    """, orderedQuantity, hcPerPkg, totalHc, roleJson, ctx.chargeableDays(),
                    pricingUnit, costComp, totalHc, sharedPoolId, billableQty, unitCost, excludeAssignmentId);
            assignmentId = excludeAssignmentId;
        } else {
            assignmentId = jdbc.queryForObject("""
                    INSERT INTO "CruiseSupplyAssignment" (
                        cruise_id, workforce_position, source_type, offering_id, supplier_id,
                        workforce_group_snapshot, workforce_package_code_snapshot, workforce_package_name_snapshot,
                        workforce_team_revision_snapshot, workforce_ordered_quantity,
                        workforce_headcount_per_package_snapshot, workforce_headcount_snapshot,
                        workforce_role_counts_snapshot, workforce_billable_days_snapshot,
                        workforce_pricing_unit_snapshot, workforce_cost_component_snapshot,
                        workforce_capacity_consumption, workforce_shared_pool_id,
                        supply_confirmation_status,
                        quantity, unit_cost_snapshot, currency, unit_snapshot,
                        cost_component_snapshot, engagement_type_snapshot,
                        starts_at, ends_at, created_by
                    ) VALUES (?, ?, 'OUTSOURCED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, 'PENDING_HANDOVER', ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    RETURNING assignment_id
                    """, UUID.class,
                    cruiseId, wfGroup, offeringId, supplierId,
                    wfGroup, pkgCode, pkgName,
                    currentRev, orderedQuantity, hcPerPkg, totalHc,
                    roleJson, ctx.chargeableDays(), pricingUnit, costComp,
                    totalHc, sharedPoolId,
                    billableQty, unitCost, currency, pricingUnit,
                    costComp, String.valueOf(o.get("engagement_type")),
                    ctx.departure(), ctx.returnAt(), actor.getUserId());
        }
        Duty mainDuty = "HOUSEKEEPING".equals(wfGroup) ? Duty.HOUSEKEEPING : Duty.SHIP_CREW;
        return new Assignment(
                assignmentId, offeringId, mainDuty, List.of(),
                null, currentRev, totalHc, ctx.chargeableDays(),
                pricingUnit, billableQty, unitCost,
                unitCost.multiply(BigDecimal.valueOf(billableQty)), currency,
                orderedQuantity, hcPerPkg, roleCounts, wfGroup, "PENDING_HANDOVER");
    }

    @Transactional
    public Assignment selectTeam(UUID cruiseId, UUID teamId, Long expectedTeamRevision, CasmsPrincipal actor) {
        return selectTeam(cruiseId, teamId, 1, expectedTeamRevision, false, actor);
    }

    @Transactional
    public Assignment selectTeam(UUID cruiseId, UUID teamId, Long expectedTeamRevision,
                                 boolean allowPlanningEstimate, CasmsPrincipal actor) {
        return selectTeam(cruiseId, teamId, 1, expectedTeamRevision, allowPlanningEstimate, actor);
    }

    @Transactional
    public Assignment selectTeam(UUID cruiseId, UUID teamId, int orderedQuantity, Long expectedTeamRevision,
                                 boolean allowPlanningEstimate, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruiseId, actor)) throw forbidden();
        if (orderedQuantity <= 0) {
            throw invalid("WORKFORCE_QUANTITY_INVALID", "Số lượng gói đặt mua phải lớn hơn 0.");
        }
        List<String> cruiseStatuses = jdbc.queryForList(
                "SELECT status::text FROM \"Cruise\" WHERE cruise_id=? FOR UPDATE", String.class, cruiseId);
        if (cruiseStatuses.isEmpty() || !handoffs.canChange(cruiseId)) {
            throw forbidden();
        }
        String cruiseStatus = cruiseStatuses.getFirst();
        CruiseContext ctx = loadCruiseContext(jdbc, cruiseId);
        var teamRows = jdbc.queryForList("""
                SELECT t.team_id, t.supplier_id, t.team_code, t.team_name, t.team_type, t.offering_id,
                       t.ship_type_id, t.ship_id, t.traffic_scope,
                       t.min_passengers, t.max_passengers, t.max_cabins,
                       t.min_trip_days, t.max_trip_days, t.planned_headcount,
                       t.role_counts::text AS role_counts_json, t.pricing_unit,
                       t.reference_unit_cost_vnd, t.cost_component AS team_cost_component,
                       t.status, t.revision, COALESCE(t.shared_pool_id, o.shared_pool_id) AS shared_pool_id,
                       o.unit_cost, o.currency, o.cost_component, o.max_quantity, o.ship_id AS offering_ship_id,
                       o.area_id AS offering_area_id, o.workforce_position,
                       k.status AS contract_status, k.engagement_type, k.valid_from, k.valid_to,
                       k.signed_on, k.document_ref,
                       s.status AS supplier_status, s.verification_status, COALESCE(s.supplier_type,'') AS supplier_type,
                       EXISTS (SELECT 1 FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id) AS is_internal_ship,
                       EXISTS (SELECT 1 FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id
                           AND p.capability=CASE WHEN t.team_type='HOUSEKEEPING' THEN 'HOUSEKEEPING_CREW' ELSE 'CREW_SUPPLY' END) AS has_cap
                FROM "SupplierWorkforceTeam" t
                JOIN "Supplier" s ON s.supplier_id=t.supplier_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=t.offering_id
                LEFT JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                WHERE t.team_id=?
                FOR SHARE OF t, s
                """, teamId);
        if (teamRows.isEmpty()) throw new ResourceNotFoundException("SupplierWorkforceTeam", teamId);
        var t = teamRows.getFirst();
        String teamStatus = String.valueOf(t.get("status"));
        String teamCode = String.valueOf(t.get("team_code"));
        String teamWfPos = t.get("workforce_position") == null ? "" : String.valueOf(t.get("workforce_position")).trim().toUpperCase(Locale.ROOT);
        int teamHcCheck = t.get("planned_headcount") == null ? 0 : ((Number) t.get("planned_headcount")).intValue();
        Map<String, Integer> teamRolesCheck = parseRoleCountsStatic(t.get("role_counts_json") == null ? null : String.valueOf(t.get("role_counts_json")));
        if (isStandaloneCaptainPackage(teamWfPos, String.valueOf(t.get("team_type")), teamHcCheck, teamRolesCheck)) {
            throw invalid("CAPTAIN_INCLUDED_IN_SHIP_CREW",
                    "Thuyền trưởng thuộc gói nhân lực SHIP_CREW của nhà cung cấp, không được chọn gói CAPTAIN độc lập.");
        }
        boolean planningMode = allowPlanningEstimate && "DRAFT".equals(cruiseStatus) && "ESTIMATE".equals(teamStatus);
        if (!"ACTIVE".equals(teamStatus) && !planningMode) {
            throw invalid("WORKFORCE_TEAM_NOT_ACTIVE", "Chỉ được chọn gói cung ứng ở trạng thái ACTIVE.");
        }
        long currentRev = ((Number) t.get("revision")).longValue();
        if (expectedTeamRevision != null && expectedTeamRevision != currentRev) {
            throw conflict("WORKFORCE_TEAM_REVISION_STALE");
        }
        var existingRows = jdbc.queryForList("""
                SELECT assignment_id FROM "CruiseSupplyAssignment"
                WHERE cruise_id=? AND workforce_team_id=? AND status='DRAFT'
                """, cruiseId, teamId);
        UUID excludeAssignmentId = existingRows.isEmpty() ? null : (UUID) existingRows.getFirst().get("assignment_id");

        UUID offeringId = (UUID) t.get("offering_id");
        UUID sharedPoolId = (UUID) t.get("shared_pool_id");
        if (planningMode) {
            boolean validPlanTeam = offeringId != null
                    && "DRAFT".equals(t.get("contract_status"))
                    && t.get("signed_on") == null && t.get("document_ref") == null
                    && t.get("engagement_type") != null && t.get("cost_component") != null
                    && t.get("offering_area_id") == null
                    && Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (
                                SELECT 1 FROM "MasterDataSourceEvidence"
                                WHERE entity_kind='PLAN_TEAM' AND source_kind='ESTIMATE' AND entity_code=?
                                  AND md5('CASMS-V58-PLAN-OFFER:TEAM:' || entity_code)::uuid = ?
                            )
                            """, Boolean.class, teamCode, offeringId));
            if (!validPlanTeam) {
                throw invalid("CRUISE_WORKFORCE_OFFERING_INVALID",
                        "Gói dự toán thiếu liên kết PLAN_TEAM hoặc offering dự kiến hợp lệ.");
            }
        } else if (offeringId == null || !"ACTIVE".equals(t.get("contract_status"))
                || t.get("engagement_type") == null || t.get("cost_component") == null
                || t.get("offering_area_id") != null) {
            throw invalid("CRUISE_WORKFORCE_OFFERING_INVALID", "Offering hoặc hợp đồng của gói cung ứng không hợp lệ.");
        }
        // Consistent lock ordering: shared pool (if any) -> offering FOR UPDATE
        if (sharedPoolId != null) {
            jdbc.queryForList("SELECT pool_id FROM \"SupplierWorkforceCapacityPool\" WHERE pool_id=? FOR UPDATE",
                    UUID.class, sharedPoolId);
        }
        var lockedOff = jdbc.queryForList("""
                SELECT o.offering_id, o.retired_at FROM "SupplierContractOffering" o
                JOIN "SupplierContract" k USING (contract_id)
                WHERE o.offering_id=? FOR UPDATE OF o
                """, offeringId);
        if (lockedOff.isEmpty() || lockedOff.getFirst().get("retired_at") != null) {
            throw invalid("CRUISE_WORKFORCE_OFFERING_RETIRED", "Offering nhân lực đã ngừng áp dụng, không thể chọn mới.");
        }

        boolean badSupplierType = Set.of("CASMS_SIMULATION_ONLY", "INTERNAL_SHIP", "INTERNAL_FLEET", "UNRESOLVED_SOURCE")
                .contains(String.valueOf(t.get("supplier_type")))
                || Boolean.TRUE.equals(t.get("is_internal_ship"))
                || !Boolean.TRUE.equals(t.get("has_cap"));
        if (badSupplierType || (!planningMode && (!"ACTIVE".equals(t.get("supplier_status"))
                || !"VERIFIED".equals(t.get("verification_status"))))) {
            throw invalid("CRUISE_WORKFORCE_SUPPLIER_INVALID", "Nhà cung cấp chưa được xác minh hoặc thiếu năng lực.");
        }
        LocalDate vf = toLocalDate(t.get("valid_from"));
        LocalDate vt = toLocalDate(t.get("valid_to"));
        if (vf == null || vt == null || vf.isAfter(ctx.depDate()) || vt.isBefore(ctx.retDate())) {
            throw invalid("CRUISE_WORKFORCE_CONTRACT_EXPIRED", "Hợp đồng cung ứng không phủ hết thời gian chuyến.");
        }
        UUID tShip = (UUID) t.get("ship_id");
        UUID tShipType = (UUID) t.get("ship_type_id");
        UUID oShip = (UUID) t.get("offering_ship_id");
        if ((tShip != null && !tShip.equals(ctx.shipId()))
                || (tShipType != null && !tShipType.equals(ctx.shipTypeId()))
                || (oShip != null && !oShip.equals(ctx.shipId()))) {
            throw invalid("CRUISE_WORKFORCE_SHIP_MISMATCH", "Gói cung ứng không phù hợp với tàu của chuyến.");
        }
        String scope = String.valueOf(t.get("traffic_scope"));
        if (!"ALL".equals(scope) && !scope.equals(ctx.plannedScope())) {
            throw invalid("CRUISE_WORKFORCE_SCOPE_MISMATCH", "Phạm vi nội địa/quốc tế của gói cung ứng không phù hợp.");
        }
        int minPax = ((Number) t.get("min_passengers")).intValue();
        int maxPax = ((Number) t.get("max_passengers")).intValue();
        if (ctx.maxSellablePassengers() < minPax || ctx.maxSellablePassengers() > maxPax) {
            throw invalid("CRUISE_WORKFORCE_CAPACITY_MISMATCH",
                    "Sức chứa phục vụ của gói (" + minPax + "–" + maxPax + ") không đáp ứng số khách tối đa của chuyến (" + ctx.maxSellablePassengers() + ").");
        }
        Integer maxCabins = t.get("max_cabins") == null ? null : ((Number) t.get("max_cabins")).intValue();
        if (maxCabins != null && ctx.shipCabins() > maxCabins) {
            throw invalid("CRUISE_WORKFORCE_CABIN_MISMATCH",
                    "Số cabin tối đa của gói (" + maxCabins + ") nhỏ hơn số cabin của tàu (" + ctx.shipCabins() + ").");
        }
        int minDays = ((Number) t.get("min_trip_days")).intValue();
        int maxDays = ((Number) t.get("max_trip_days")).intValue();
        if (ctx.chargeableDays() < minDays || ctx.chargeableDays() > maxDays) {
            throw invalid("CRUISE_WORKFORCE_DAYS_MISMATCH",
                    "Số ngày tính phí (" + ctx.chargeableDays() + ") ngoài phạm vi cho phép (" + minDays + "–" + maxDays + ").");
        }

        UUID supplierId = (UUID) t.get("supplier_id");
        String teamType = String.valueOf(t.get("team_type"));
        int headcountPerPackage = ((Number) t.get("planned_headcount")).intValue();
        int totalHeadcount = headcountPerPackage * orderedQuantity;
        Map<String, Integer> expectedRoles = parseRoleCountsStatic(String.valueOf(t.get("role_counts_json")));
        int roleSum = expectedRoles.values().stream().mapToInt(Integer::intValue).sum();
        if (headcountPerPackage <= 0 || roleSum != headcountPerPackage) {
            throw invalid("CRUISE_WORKFORCE_ROLE_MISMATCH", "Cơ cấu chức danh của gói không hợp lệ.");
        }
        int captainsInOrder = expectedRoles.getOrDefault("CAPTAIN", 0) * orderedQuantity;
        if ("SHIP_CREW".equals(teamType) && captainsInOrder > 1) {
            throw invalid("CRUISE_WORKFORCE_CAPTAIN_COUNT", "Không được đặt nhiều hơn 1 thuyền trưởng (CAPTAIN) cho cùng chuyến.");
        }

        // Peak concurrent capacity check across offering and shared pool (never multiplied by days)
        String pricingUnit = String.valueOf(t.get("pricing_unit"));
        int billableQty = computeBillableQuantity(pricingUnit, orderedQuantity, headcountPerPackage, ctx.chargeableDays());
        int quotaNeeded = computeQuotaConsumption(pricingUnit, orderedQuantity, headcountPerPackage);
        Integer maxQty = t.get("max_quantity") == null ? null : ((Number) t.get("max_quantity")).intValue();
        if (!planningMode && maxQty != null) {
            int usedQuota = existingOfferingUsedQuota(offeringId, ctx, excludeAssignmentId);
            if (usedQuota + quotaNeeded > maxQty) {
                throw conflict("WORKFORCE_OFFERING_QUOTA_EXCEEDED");
            }
        }
        if (!planningMode) {
            validateSharedPoolCapacity(sharedPoolId, ctx, orderedQuantity, totalHeadcount, excludeAssignmentId);
        }

        // Resolve effective requirement evidence snapshot (ACTIVE/APPROVED; allow PLAN_REQUIREMENT fallback in planningMode)
        RequirementLookup req = resolveEffectiveRequirement(jdbc, ctx);
        ResolvedRequirement resolvedReq = req.requirement();
        if (resolvedReq == null && planningMode && !"WORKFORCE_REQUIREMENT_AMBIGUOUS".equals(req.errorCode())) {
            resolvedReq = resolvePlanningRequirementFallback(jdbc, ctx);
        }
        Map<String, Object> reqSnap = new LinkedHashMap<>();
        if (resolvedReq != null) {
            reqSnap.put("requirementId", resolvedReq.requirementId());
            reqSnap.put("requirementCode", resolvedReq.requirementCode());
            reqSnap.put("revision", resolvedReq.revision());
            reqSnap.put("businessVersion", resolvedReq.businessVersion());
            reqSnap.put("predecessorId", resolvedReq.predecessorId());
            reqSnap.put("evidence", resolvedReq.evidence());
            reqSnap.put("requirementDataOrigin", resolvedReq.dataOrigin());
        }
        if (planningMode) {
            reqSnap.put("dataOrigin", "ESTIMATE");
            reqSnap.put("planningEstimate", true);
            reqSnap.put("teamCode", teamCode);
        }
        String reqEvidenceJson = reqSnap.isEmpty() ? null : writeJsonStatic(reqSnap);

        BigDecimal unitCost = t.get("unit_cost") != null
                ? (BigDecimal) t.get("unit_cost")
                : (BigDecimal) t.get("reference_unit_cost_vnd");
        if (unitCost == null || unitCost.signum() < 0) {
            throw invalid("CRUISE_WORKFORCE_COST_INVALID", "Đơn giá gói cung ứng nhân sự không hợp lệ.");
        }
        String currency = t.get("currency") != null ? String.valueOf(t.get("currency")) : "VND";
        String costComp = t.get("cost_component") != null
                ? String.valueOf(t.get("cost_component"))
                : String.valueOf(t.get("team_cost_component"));
        String roleJson = String.valueOf(t.get("role_counts_json"));
        String teamName = String.valueOf(t.get("team_name"));

        UUID assignmentId;
        if (excludeAssignmentId != null) {
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment"
                    SET workforce_team_revision_snapshot=?,
                        workforce_ordered_quantity=?,
                        workforce_headcount_per_package_snapshot=?,
                        workforce_headcount_snapshot=?,
                        workforce_role_counts_snapshot=?::jsonb,
                        workforce_billable_days_snapshot=?,
                        workforce_pricing_unit_snapshot=?,
                        workforce_cost_component_snapshot=?,
                        workforce_capacity_consumption=?,
                        workforce_shared_pool_id=?,
                        workforce_requirement_evidence=?::jsonb,
                        quantity=?,
                        unit_cost_snapshot=?,
                        revision=revision+1
                    WHERE assignment_id=? AND status='DRAFT'
                    """, currentRev, orderedQuantity, headcountPerPackage, totalHeadcount,
                    roleJson, ctx.chargeableDays(), pricingUnit, costComp,
                    totalHeadcount, sharedPoolId, reqEvidenceJson, billableQty, unitCost, excludeAssignmentId);
            assignmentId = excludeAssignmentId;
        } else {
            assignmentId = jdbc.queryForObject("""
                    INSERT INTO "CruiseSupplyAssignment" (
                        cruise_id, workforce_position, source_type, offering_id, supplier_id,
                        workforce_team_id, workforce_team_revision_snapshot,
                        workforce_group_snapshot, workforce_package_code_snapshot, workforce_package_name_snapshot,
                        workforce_ordered_quantity, workforce_headcount_per_package_snapshot,
                        workforce_headcount_snapshot, workforce_role_counts_snapshot,
                        workforce_billable_days_snapshot, workforce_pricing_unit_snapshot,
                        workforce_cost_component_snapshot, workforce_capacity_consumption,
                        workforce_shared_pool_id, supply_confirmation_status,
                        workforce_requirement_evidence,
                        quantity, unit_cost_snapshot, currency, unit_snapshot,
                        cost_component_snapshot, engagement_type_snapshot,
                        starts_at, ends_at, created_by
                    ) VALUES (?, ?, 'OUTSOURCED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, 'PENDING_HANDOVER', ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    RETURNING assignment_id
                    """, UUID.class,
                    cruiseId, teamType, offeringId, supplierId,
                    teamId, currentRev, teamType, teamCode, teamName,
                    orderedQuantity, headcountPerPackage, totalHeadcount, roleJson,
                    ctx.chargeableDays(), pricingUnit, costComp, totalHeadcount,
                    sharedPoolId, reqEvidenceJson,
                    billableQty, unitCost, currency, pricingUnit,
                    costComp, String.valueOf(t.get("engagement_type")),
                    ctx.departure(), ctx.returnAt(), actor.getUserId());
        }
        Duty mainDuty = "HOUSEKEEPING".equals(teamType) ? Duty.HOUSEKEEPING : Duty.SHIP_CREW;
        return new Assignment(
                assignmentId, offeringId, mainDuty, List.of(),
                teamId, currentRev, totalHeadcount, ctx.chargeableDays(),
                pricingUnit, billableQty, unitCost,
                unitCost.multiply(BigDecimal.valueOf(billableQty)), currency,
                orderedQuantity, headcountPerPackage, expectedRoles, teamType, "PENDING_HANDOVER");
    }

    /**
     * Concurrent offering supply quota consumed by one assignment (never multiplied by days).
     */
    public static int computeQuotaConsumption(String pricingUnit, int headcount) {
        return computeQuotaConsumption(pricingUnit, 1, headcount);
    }

    public static int computeQuotaConsumption(String pricingUnit, int orderedQuantity, int headcountPerPackage) {
        String u = pricingUnit == null ? "" : pricingUnit.trim().toUpperCase(Locale.ROOT);
        int qty = Math.max(1, orderedQuantity);
        if ("TEAM_TRIP".equals(u) || "TEAM_DAY".equals(u)) return qty;
        return qty * Math.max(1, headcountPerPackage);
    }

    /**
     * Exact sweep-line peak concurrent usage over half-open intervals [startsAt, endsAt).
     * End events (-delta) are processed strictly BEFORE start events (+delta) at identical boundaries,
     * so adjacent back-to-back cruises never collide.
     */
    public static int computePeakConcurrentUsage(List<int[]> ignored, List<Object[]> intervals) {
        record SweepEvent(java.time.Instant time, int delta) {}
        List<SweepEvent> events = new ArrayList<>();
        for (Object[] iv : intervals) {
            java.time.Instant s = (java.time.Instant) iv[0];
            java.time.Instant e = (java.time.Instant) iv[1];
            int c = (Integer) iv[2];
            if (s == null || e == null || !e.isAfter(s) || c <= 0) continue;
            events.add(new SweepEvent(s, c));
            events.add(new SweepEvent(e, -c));
        }
        events.sort((a, b) -> {
            int cmp = a.time().compareTo(b.time());
            if (cmp != 0) return cmp;
            return Integer.compare(a.delta(), b.delta()); // negative (end) before positive (start)
        });
        int current = 0;
        int peak = 0;
        for (SweepEvent ev : events) {
            current += ev.delta();
            if (current > peak) peak = current;
        }
        return peak;
    }

    private int existingOfferingUsedQuota(UUID offeringId, CruiseContext ctx, UUID excludeAssignmentId) {
        var rows = jdbc.queryForList("""
                SELECT a.starts_at, a.ends_at,
                       CASE
                           WHEN UPPER(COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot, '')) IN ('TEAM_TRIP','TEAM_DAY')
                               THEN COALESCE(a.workforce_ordered_quantity, 1)
                           ELSE COALESCE(a.workforce_capacity_consumption, a.workforce_headcount_snapshot, a.quantity::int, 1)
                       END AS consumption
                FROM "CruiseSupplyAssignment" a
                WHERE a.offering_id=? AND a.status<>'CANCELLED'
                  AND (?::uuid IS NULL OR a.assignment_id <> ?::uuid)
                  AND COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) = false
                  AND a.starts_at < ? AND ? < a.ends_at
                """, offeringId, excludeAssignmentId, excludeAssignmentId, ctx.returnAt(), ctx.departure());
        List<Object[]> intervals = new ArrayList<>();
        java.time.Instant reqStart = ctx.departure().toInstant();
        java.time.Instant reqEnd = ctx.returnAt().toInstant();
        for (var r : rows) {
            java.time.Instant s = toInstant(r.get("starts_at"));
            java.time.Instant e = toInstant(r.get("ends_at"));
            if (s == null || e == null) continue;
            java.time.Instant clippedStart = s.isBefore(reqStart) ? reqStart : s;
            java.time.Instant clippedEnd = e.isAfter(reqEnd) ? reqEnd : e;
            int c = r.get("consumption") == null ? 0 : ((Number) r.get("consumption")).intValue();
            if (clippedEnd.isAfter(clippedStart) && c > 0) {
                intervals.add(new Object[]{clippedStart, clippedEnd, c});
            }
        }
        return computePeakConcurrentUsage(null, intervals);
    }

    private void validateSharedPoolCapacity(
            UUID sharedPoolId, CruiseContext ctx, int requestedPackages, int requestedPersonnel, UUID excludeAssignmentId) {
        if (sharedPoolId == null) return;
        var pools = jdbc.queryForList("""
                SELECT max_concurrent_packages, max_concurrent_personnel, status
                FROM "SupplierWorkforceCapacityPool"
                WHERE pool_id=?
                """, sharedPoolId);
        if (pools.isEmpty() || !"ACTIVE".equals(pools.getFirst().get("status"))) {
            throw invalid("WORKFORCE_POOL_INACTIVE", "Nguồn cung nhân lực chung không còn hiệu lực.");
        }
        Integer maxPkg = pools.getFirst().get("max_concurrent_packages") == null
                ? null : ((Number) pools.getFirst().get("max_concurrent_packages")).intValue();
        Integer maxPers = pools.getFirst().get("max_concurrent_personnel") == null
                ? null : ((Number) pools.getFirst().get("max_concurrent_personnel")).intValue();
        var rows = jdbc.queryForList("""
                SELECT a.starts_at, a.ends_at,
                       COALESCE(a.workforce_ordered_quantity, 1) AS pkg_qty,
                       COALESCE(a.workforce_capacity_consumption, a.workforce_headcount_snapshot, 1) AS pers_qty
                FROM "CruiseSupplyAssignment" a
                WHERE a.workforce_shared_pool_id=? AND a.status<>'CANCELLED'
                  AND (?::uuid IS NULL OR a.assignment_id <> ?::uuid)
                  AND COALESCE((a.workforce_requirement_evidence->>'planningEstimate')::boolean, false) = false
                  AND a.starts_at < ? AND ? < a.ends_at
                """, sharedPoolId, excludeAssignmentId, excludeAssignmentId, ctx.returnAt(), ctx.departure());
        java.time.Instant reqStart = ctx.departure().toInstant();
        java.time.Instant reqEnd = ctx.returnAt().toInstant();
        List<Object[]> pkgIntervals = new ArrayList<>();
        List<Object[]> persIntervals = new ArrayList<>();
        for (var r : rows) {
            java.time.Instant s = toInstant(r.get("starts_at"));
            java.time.Instant e = toInstant(r.get("ends_at"));
            if (s == null || e == null) continue;
            java.time.Instant cs = s.isBefore(reqStart) ? reqStart : s;
            java.time.Instant ce = e.isAfter(reqEnd) ? reqEnd : e;
            if (!ce.isAfter(cs)) continue;
            pkgIntervals.add(new Object[]{cs, ce, ((Number) r.get("pkg_qty")).intValue()});
            persIntervals.add(new Object[]{cs, ce, ((Number) r.get("pers_qty")).intValue()});
        }
        if (maxPkg != null && computePeakConcurrentUsage(null, pkgIntervals) + requestedPackages > maxPkg) {
            throw conflict("WORKFORCE_SHARED_POOL_CAPACITY_EXCEEDED");
        }
        if (maxPers != null && computePeakConcurrentUsage(null, persIntervals) + requestedPersonnel > maxPers) {
            throw conflict("WORKFORCE_SHARED_POOL_CAPACITY_EXCEEDED");
        }
    }

    private static java.time.Instant toInstant(Object v) {
        if (v == null) return null;
        if (v instanceof java.time.Instant i) return i;
        if (v instanceof OffsetDateTime odt) return odt.toInstant();
        if (v instanceof java.sql.Timestamp ts) return ts.toInstant();
        return OffsetDateTime.parse(v.toString()).toInstant();
    }

    private boolean canReadSummary(UUID cruiseId, CasmsPrincipal actor) {
        if (actor == null) return false;
        if (handoffs.coordinator(cruiseId, actor)
                || (actor.hasRole(Role.CRUISE_MANAGER) && AssignedCruiseManagers.isCruiseCoordinator(jdbc, cruiseId, actor.getUserId()))) {
            return true;
        }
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
                JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                JOIN "Cruise" c ON c.cruise_id=?
                WHERE u.status='ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                  AND (c.preparation_coordinator_id IS NULL OR u.user_id<>c.preparation_coordinator_id)
                  AND NOT EXISTS (SELECT 1 FROM "CruiseStaff" assigned
                      WHERE assigned.cruise_id=c.cruise_id AND assigned.user_id=u.user_id
                        AND assigned.status='ACTIVE' AND assigned.role_in_cruise<>?)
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
                roleName, cruiseId, roleName);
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
                JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                JOIN "Cruise" c ON c.cruise_id=?
                WHERE u.status='ACTIVE'
                  AND (ur.role NOT IN ('FINANCE_OFFICER','SHIP_MANAGER','OPERATIONS_MANAGER') OR (
                      (c.preparation_coordinator_id IS NULL OR u.user_id<>c.preparation_coordinator_id)
                      AND NOT EXISTS (SELECT 1 FROM "CruiseStaff" assigned
                          WHERE assigned.cruise_id=c.cruise_id AND assigned.user_id=u.user_id
                            AND assigned.status='ACTIVE' AND assigned.role_in_cruise<>ur.role)))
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
                if (!allowed.contains("TOUR_COORDINATOR")) allowed.add("TOUR_COORDINATOR");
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
                WHERE o.retired_at IS NULL AND o.workforce_position IS NOT NULL AND o.cost_component IS NOT NULL
                  AND NOT (
                      upper(coalesce(o.workforce_position, '')) = 'CAPTAIN'
                      OR (COALESCE(o.headcount_per_package, 1) = 1
                          AND COALESCE(o.role_counts, '{}'::jsonb) = '{"CAPTAIN":1}'::jsonb)
                  )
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
                // HF-09: Captain belongs inside SHIP_CREW supplier package; never expose standalone CAPTAIN offering.
                continue;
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
                           m.credential_type, m.credential_valid_until, m.status,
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
                String status = rs.getString(7);
                boolean credValid = rs.getBoolean(8);
                boolean overlap = rs.getBoolean(9);
                if (!"ACTIVE".equals(status)) blockers.add("MEMBER_INACTIVE");
                if (duty != Duty.HOUSEKEEPING && !credValid) blockers.add("CREDENTIAL_INVALID_OR_EXPIRED");
                if (overlap) blockers.add("SCHEDULE_OVERLAP");
                return new MemberOption(
                        rs.getObject(1, UUID.class),
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        rs.getObject(6, LocalDate.class),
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
        if (!handoffs.coordinator(cruise, actor)) throw forbidden();
        if (jdbc.queryForList("""
                SELECT cruise_id FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, UUID.class, cruise).isEmpty() || !handoffs.canChange(cruise)) throw forbidden();
        if (duty == Duty.CAPTAIN) {
            throw invalid("CAPTAIN_INCLUDED_IN_SHIP_CREW",
                    "Thuyền trưởng thuộc gói SHIP_CREW của nhà cung cấp, không được đặt như gói CAPTAIN độc lập.");
        }
        CruiseContext ctx = loadCruiseContext(jdbc, cruise);
        var offeringRows = jdbc.queryForList("""
                SELECT k.supplier_id, o.unit, o.unit_cost, o.currency, o.max_quantity
                FROM "SupplierContractOffering" o JOIN "SupplierContract" k USING(contract_id)
                JOIN "Supplier" s USING(supplier_id) JOIN "Cruise" c ON c.cruise_id=?
                WHERE o.offering_id=? AND o.retired_at IS NULL AND o.workforce_position IS NOT NULL AND o.cost_component IS NOT NULL
                  AND k.status='ACTIVE' AND k.engagement_type IS NOT NULL AND s.status='ACTIVE'
                  AND s.verification_status='VERIFIED'
                  AND COALESCE(s.supplier_type,'') NOT IN ('CASMS_SIMULATION_ONLY','INTERNAL_SHIP','INTERNAL_FLEET','UNRESOLVED_SOURCE')
                  AND NOT EXISTS (SELECT FROM "SupplierInternalShip" i WHERE i.supplier_id=s.supplier_id)
                  AND EXISTS (SELECT FROM "SupplierCapability" p WHERE p.supplier_id=s.supplier_id AND p.capability=?)
                  AND (o.ship_id IS NULL OR o.ship_id=c.ship_id) AND o.area_id IS NULL
                  AND k.valid_from<=(c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                  AND k.valid_to>=((c.return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                FOR SHARE OF s,k FOR UPDATE OF o
                """, cruise, offering, duty == Duty.HOUSEKEEPING ? "HOUSEKEEPING_CREW" : "CREW_SUPPLY");
        if (offeringRows.isEmpty()) {
            throw invalid("CRUISE_WORKFORCE_OFFERING_INVALID", "Hợp đồng cung ứng nhân sự không phù hợp với chuyến.");
        }
        var oRow = offeringRows.getFirst();
        UUID supplier = (UUID) oRow.get("supplier_id");
        String unit = String.valueOf(oRow.get("unit"));
        int billableQty = computeBillableQuantity(unit, members.size(), ctx.chargeableDays());
        int quotaNeeded = computeQuotaConsumption(unit, members.size());
        Integer maxQty = oRow.get("max_quantity") == null ? null : ((Number) oRow.get("max_quantity")).intValue();
        if (maxQty != null) {
            int usedQuota = existingOfferingUsedQuota(offering, ctx, null);
            if (usedQuota + quotaNeeded > maxQty) {
                throw conflict("WORKFORCE_OFFERING_QUOTA_EXCEEDED");
            }
        }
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
                    """, UUID.class, offering, cruise, member, supplier, duty.name(), duty.name()).isEmpty();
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
        if (duty == Duty.CAPTAIN && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "CruiseSupplierWorkforceMember" m
                    JOIN "CruiseSupplyAssignment" a USING(assignment_id)
                    WHERE a.cruise_id=? AND a.status<>'CANCELLED' AND m.status='ASSIGNED' AND m.duty_role='CAPTAIN')
                """, Boolean.class, cruise))) throw conflict("CRUISE_WORKFORCE_CAPTAIN_COUNT");
        UUID assignment = jdbc.queryForObject("""
                INSERT INTO "CruiseSupplyAssignment" (cruise_id,workforce_position,source_type,offering_id,supplier_id,
                    workforce_headcount_snapshot,workforce_billable_days_snapshot,
                    quantity,unit_cost_snapshot,currency,unit_snapshot,cost_component_snapshot,engagement_type_snapshot,
                    starts_at,ends_at,created_by)
                SELECT c.cruise_id,o.workforce_position,'OUTSOURCED',o.offering_id,k.supplier_id,?,?,?,o.unit_cost,
                    o.currency,o.unit,o.cost_component,k.engagement_type,c.departure_datetime,c.return_datetime,?
                FROM "Cruise" c CROSS JOIN "SupplierContractOffering" o JOIN "SupplierContract" k USING(contract_id)
                WHERE c.cruise_id=? AND o.offering_id=? RETURNING assignment_id
                """, UUID.class, members.size(), ctx.chargeableDays(), billableQty, actor.getUserId(), cruise, offering);
        try {
            for (UUID member : ordered) {
                jdbc.update("""
                        INSERT INTO "CruiseSupplierWorkforceMember" (assignment_id,member_id,duty_role,starts_at,ends_at)
                        SELECT assignment_id,?,?,starts_at,ends_at FROM "CruiseSupplyAssignment" WHERE assignment_id=?
                        """, member, duty.name(), assignment);
            }
        } catch (DataIntegrityViolationException e) {
            if (e.getMostSpecificCause() instanceof java.sql.SQLException sql && "23P01".equals(sql.getSQLState())) {
                throw conflict("CRUISE_WORKFORCE_OVERLAP");
            }
            throw e;
        }
        BigDecimal unitCost = (BigDecimal) oRow.get("unit_cost");
        return new Assignment(assignment, offering, duty, ordered, null, null, members.size(),
                ctx.chargeableDays(), unit, billableQty, unitCost,
                unitCost == null ? null : unitCost.multiply(BigDecimal.valueOf(billableQty)),
                String.valueOf(oRow.get("currency")));
    }

    @Transactional
    public void cancel(UUID cruise, UUID assignment, CasmsPrincipal actor) {
        if (!handoffs.coordinator(cruise, actor)) throw forbidden();
        jdbc.queryForList("""
                SELECT cruise_id FROM "Cruise" WHERE cruise_id=? FOR UPDATE
                """, UUID.class, cruise);
        if (!handoffs.canChange(cruise)) throw forbidden();
        if (jdbc.update("""
                UPDATE "CruiseSupplyAssignment" SET status='CANCELLED',revision=revision+1
                WHERE cruise_id=? AND assignment_id=?
                  AND (workforce_position IS NOT NULL OR workforce_team_id IS NOT NULL)
                  AND status='DRAFT'
                """, cruise, assignment) != 1) throw new ResourceNotFoundException("Draft workforce assignment", assignment);
        jdbc.update("""
                UPDATE "CruiseSupplierWorkforceMember" SET status='CANCELLED'
                WHERE assignment_id=? AND status='ASSIGNED'
                """, assignment);
    }

    private static CruiseContext loadCruiseContext(JdbcTemplate jdbc, UUID cruiseId) {
        CruiseContext ctx = loadCruiseContextOrNull(jdbc, cruiseId);
        if (ctx == null) throw new ResourceNotFoundException("Cruise", cruiseId);
        return ctx;
    }

    private static CruiseContext loadCruiseContextOrNull(JdbcTemplate jdbc, UUID cruiseId) {
        var rows = jdbc.query("""
                SELECT c.cruise_id, c.ship_id, s.ship_type_id,
                       COALESCE(c.planned_scope, 'DOMESTIC') AS planned_scope,
                       c.departure_datetime, c.return_datetime,
                       CASE WHEN c.expected_passenger_count IS NOT NULL AND c.expected_passenger_count > 0
                            THEN c.expected_passenger_count
                            ELSE COALESCE(s.total_capacity,
                                (SELECT COALESCE(SUM(b.capacity), 0) FROM "Cabin" b WHERE b.ship_id=c.ship_id),
                                0)
                       END AS max_pax,
                       (SELECT COUNT(*) FROM "Cabin" b WHERE b.ship_id=c.ship_id) AS ship_cabins
                FROM "Cruise" c
                LEFT JOIN "Ship" s ON s.ship_id=c.ship_id
                WHERE c.cruise_id=?
                """, (rs, i) -> {
            OffsetDateTime dep = rs.getObject(5, OffsetDateTime.class);
            OffsetDateTime ret = rs.getObject(6, OffsetDateTime.class);
            LocalDate depDate = dep == null ? LocalDate.now(CONTRACT_ZONE) : dep.atZoneSameInstant(CONTRACT_ZONE).toLocalDate();
            LocalDate retDate = ret == null ? depDate : ret.minusNanos(1000).atZoneSameInstant(CONTRACT_ZONE).toLocalDate();
            int days = computeChargeableDays(dep, ret);
            return new CruiseContext(
                    rs.getObject(1, UUID.class),
                    rs.getObject(2, UUID.class),
                    rs.getObject(3, UUID.class),
                    rs.getString(4),
                    dep, ret, depDate, retDate, days,
                    rs.getInt(7), rs.getInt(8));
        }, cruiseId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static LocalDate toLocalDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate ld) return ld;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        return LocalDate.parse(v.toString());
    }

    private static Map<String, Integer> parseRoleCountsStatic(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, Integer> parsed = STATIC_MAPPER.readValue(json, new TypeReference<>() {});
            Map<String, Integer> out = new LinkedHashMap<>();
            parsed.forEach((k, v) -> { if (k != null && v != null) out.put(k.trim().toUpperCase(Locale.ROOT), v); });
            return out;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static Map<String, Object> parseMapStatic(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return STATIC_MAPPER.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String writeJsonStatic(Object obj) {
        try {
            return STATIC_MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }

    private BusinessException forbidden() {
        return new BusinessException(HttpStatus.FORBIDDEN, "CRUISE_WORKFORCE_SCOPE_FORBIDDEN",
                "Chỉ người phụ trách chuyến đang chuẩn bị được chọn đội cung ứng.");
    }
    private BusinessException invalid(String code, String message) {
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }
    private BusinessException conflict(String code) {
        return new BusinessException(HttpStatus.CONFLICT, code, "Phân công đội cung ứng bị xung đột.");
    }
}
