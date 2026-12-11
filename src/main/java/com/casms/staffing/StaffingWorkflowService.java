package com.casms.staffing;

import com.casms.common.exception.BusinessException;
import com.casms.identity.enums.Role;
import com.casms.pos.PosAccessService;
import com.casms.pos.PosService;
import com.casms.ship.service.CruiseStaffService;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.CruiseInsuranceService;
import com.casms.ship.service.CruiseSupplierWorkforceService;
import com.casms.ship.service.DeckServiceAssignmentService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.notification.service.NotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The staffing demand is separate from the existing CruiseStaffDuty and POS permission grants. */
@Service
public class StaffingWorkflowService {
    private final JdbcTemplate jdbc;
    private final CruiseWorkHandoffService handoffs;
    private final PosAccessService posAccess;
    private final PosService pos;
    private final DeckServiceAssignmentService deckServices;
    private final CruiseStaffService cruiseStaff;
    @Autowired(required = false)
    private NotificationService notificationService;
    @Autowired
    private CruiseInsuranceService insurance;
    @Autowired
    private CruiseSupplierWorkforceService workforceService;
    @Autowired
    private com.casms.ship.service.ItineraryProgramPolicy programPolicy;

    public StaffingWorkflowService(JdbcTemplate jdbc, CruiseWorkHandoffService handoffs, PosAccessService posAccess,
                                   PosService pos, DeckServiceAssignmentService deckServices,
                                   @Lazy CruiseStaffService cruiseStaff) {
        this.jdbc = jdbc;
        this.handoffs = handoffs;
        this.posAccess = posAccess;
        this.pos = pos;
        this.deckServices = deckServices;
        this.cruiseStaff = cruiseStaff;
    }

    public record SharedPhysicalResource(UUID physicalResourceId, String areaName, List<UUID> serviceIds,
                                         List<UUID> terminalIds, int capacityPoolCount) {}
    public record HistoricalStaffConflict(UUID userId, List<UUID> serviceIds) {}
    public record ResourceHealth(UUID requestId, UUID cruiseId,
                                 List<SharedPhysicalResource> sharedPhysicalResources,
                                 List<HistoricalStaffConflict> historicalStaffConflicts) {}

    @Transactional(readOnly = true)
    public ResourceHealth resourceHealth(UUID requestId, CasmsPrincipal actor) {
        UUID cruiseId = requireDetailedRead(requestId, actor).cruiseId();
        Map<UUID, String> areaNames = new LinkedHashMap<>();
        Map<UUID, Set<UUID>> areaServices = new LinkedHashMap<>();
        Map<UUID, Set<UUID>> areaTerminals = new LinkedHashMap<>();
        jdbc.query("""
                SELECT sp.area_id,
                       COALESCE(sa.area_name, 'Khu vực ' || left(sp.area_id::text, 8)) AS area_name,
                       sp.service_id,
                       aa.terminal_id
                FROM "StaffingServicePlacement" sp
                JOIN "StaffingActiveArea" aa ON aa.request_id=sp.request_id AND aa.area_id=sp.area_id
                LEFT JOIN "StaffingServingArea" sa ON sa.cruise_id=? AND sa.area_id=sp.area_id
                WHERE sp.request_id=?
                ORDER BY sp.area_id, sp.service_id
                """, rs -> {
            UUID areaId = rs.getObject(1, UUID.class);
            areaNames.putIfAbsent(areaId, rs.getString(2));
            areaServices.computeIfAbsent(areaId, k -> new java.util.LinkedHashSet<>()).add(rs.getObject(3, UUID.class));
            UUID termId = rs.getObject(4, UUID.class);
            if (termId != null) {
                areaTerminals.computeIfAbsent(areaId, k -> new java.util.LinkedHashSet<>()).add(termId);
            }
        }, cruiseId, requestId);

        List<SharedPhysicalResource> shared = areaServices.entrySet().stream()
                .map(e -> new SharedPhysicalResource(
                        e.getKey(),
                        areaNames.get(e.getKey()),
                        List.copyOf(e.getValue()),
                        List.copyOf(areaTerminals.getOrDefault(e.getKey(), Set.of())),
                        1))
                .toList();

        Map<UUID, Set<UUID>> staffServices = new LinkedHashMap<>();
        jdbc.query("""
                SELECT cs.user_id, sa.service_id
                FROM "StaffingServiceAssignment" sa
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE sa.request_id=? AND cs.status='ACTIVE'
                UNION
                SELECT cs.user_id, d.service_id
                FROM "CruiseStaffDuty" d
                JOIN "CruiseStaff" cs USING (cruise_staff_id)
                WHERE cs.cruise_id=? AND cs.status='ACTIVE' AND d.service_id IS NOT NULL AND d.ended_at IS NULL
                """, rs -> {
            staffServices.computeIfAbsent(rs.getObject(1, UUID.class), k -> new java.util.LinkedHashSet<>())
                    .add(rs.getObject(2, UUID.class));
        }, requestId, cruiseId);

        List<HistoricalStaffConflict> conflicts = staffServices.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .map(e -> new HistoricalStaffConflict(e.getKey(), List.copyOf(e.getValue())))
                .toList();

        return new ResourceHealth(requestId, cruiseId, shared, conflicts);
    }

    public record Requirement(UUID serviceId, int requiredCount) {}
    public record V3Managers(UUID financeOfficerId, UUID shipManagerId, UUID operationsManagerId) {}
    public record CreateRequest(Long scheduleRevision, List<Requirement> requirements, String workflowVersion,
                                V3Managers managers) {
        public CreateRequest(Long scheduleRevision, List<Requirement> requirements) {
            this(scheduleRevision, requirements, null, null);
        }
    }
    public record ReviewRequest(Long expectedRevision, String comment) {}
    public record ServicePlacementInput(@NotNull UUID areaId, UUID terminalId,
                                        @NotNull @PositiveOrZero Long expectedRevision,
                                        Boolean confirmMove, UUID expectedCurrentAreaId,
                                        UUID supplyAssignmentId) {
        public ServicePlacementInput(UUID areaId, UUID terminalId, Long expectedRevision) {
            this(areaId, terminalId, expectedRevision, null, null, null);
        }
        public ServicePlacementInput(UUID areaId, UUID terminalId, Long expectedRevision,
                                     Boolean confirmMove, UUID expectedCurrentAreaId) {
            this(areaId, terminalId, expectedRevision, confirmMove, expectedCurrentAreaId, null);
        }
    }
    public record AreaPosInput(@NotNull UUID terminalId, @NotNull @PositiveOrZero Long expectedRevision,
                               Boolean confirmMove, UUID expectedCurrentAreaId, Boolean detach) {
        public AreaPosInput(UUID terminalId, Long expectedRevision) {
            this(terminalId, expectedRevision, null, null, null);
        }
    }
    public record NeedInput(UUID areaId, String positionCode, int requiredCount) {}
    public record ShipPlanInput(@NotNull @PositiveOrZero Long expectedRevision,
                                @NotNull List<UUID> activeAreaIds, List<NeedInput> needs) {}
    public record NeedProgress(UUID needId, UUID areaId, String areaName, String positionCode,
                               int requiredCount, long planRevision, List<UUID> assignedUserIds) {}
    public record ServiceNeedProgress(UUID serviceId, String serviceName, UUID areaId, String areaName,
                                      UUID terminalId, String terminalName, int requiredCount,
                                      List<UUID> assignedUserIds, int operationalWindowCount,
                                      int uncoveredWindowCount) {
        public ServiceNeedProgress(UUID serviceId, String serviceName, UUID areaId, String areaName,
                                   UUID terminalId, String terminalName, int requiredCount,
                                   List<UUID> assignedUserIds) {
            this(serviceId, serviceName, areaId, areaName, terminalId, terminalName,
                    requiredCount, assignedUserIds, 0, 0);
        }
    }
    private static final Set<String> AREA_POSITIONS = Set.of("ONBOARD_STAFF", "SHIP_MANAGER", "FINANCE_OFFICER");
    private record RequestState(UUID id, UUID cruiseId, String status, long revision, long scheduleRevision,
                                boolean shipReview, boolean asmProgram, String workflowVersion, boolean hrBeforeShip) {}

    public record Snapshot(UUID id, UUID cruiseId, String status, long revision, long scheduleRevision,
                           List<RequirementProgress> requirements, String cruiseName, String cruiseCode,
                           OffsetDateTime departure, OffsetDateTime returning, String operatingBudgetVnd,
                           String returnReason, boolean shipReviewWorkflow, boolean asmProgramWorkflow,
                           String workflowVersion, List<UUID> activeAreaIds, List<NeedProgress> needs,
                           List<ServiceNeedProgress> serviceNeeds,
                           boolean shipPlanStale, PlanResetImpact planResetImpact, boolean hrBeforeShip) {}
    public record PlanResetImpact(long needsToReplaceOnSave, long assignmentsToClear) {}
    public record RequirementProgress(UUID serviceId, int required, long assigned, String serviceName) {}
    public record ShipReview(UUID shipId, UUID modelId, String name, String status, List<CabinReview> cabins) {}
    public record CabinReview(UUID cabinId, String number, String status) {}
    public record AreaReview(UUID areaId, String name, List<PosReview> terminals, List<UUID> staffIds,
                             List<PosReview> eligibleTerminals) {}
    public record PosReview(UUID terminalId, String name, String code, Boolean enabled,
                            UUID areaId, String areaName, UUID deckId, String deckName,
                            List<String> permissions, String placementStatus) {
        public PosReview(UUID terminalId, String name) {
            this(terminalId, name, null, null, null, null, null, null, null, null);
        }
    }
    public record ActivityReview(UUID activityId, String kind, String name, List<UUID> staffIds,
                                 int requiredStaffCount) {}
    public record StaffReview(UUID userId, String fullName, String role, List<ServiceOption> services,
                              List<ServiceOption> areas, List<ActivityReview> activities) {}
    public record Placement(UUID areaId, UUID terminalId) {}
    public record ServiceProposal(String deckName, String note, String status) {}
    public record AssignmentOption(UUID deckId, String deckName, UUID areaId, String areaName,
                                   UUID terminalId, String terminalName, boolean assignable,
                                   List<String> blockers, List<String> availableActions) {}
    public record SupplyAssignmentPlacement(
            UUID supplyAssignmentId,
            UUID scheduleId,
            UUID serviceId,
            UUID supplierId,
            String supplierName,
            UUID offeringId,
            String fulfillmentMode,
            long assignmentRevision,
            String status,
            UUID areaId,
            UUID terminalId,
            UUID inheritedStationId,
            UUID inheritedAreaId,
            UUID inheritedTerminalId,
            UUID effectiveAreaId,
            UUID effectiveTerminalId,
            boolean placementValid,
            List<String> blockers,
            List<AssignmentOption> eligibleOptions) {}
    public record PlannedService(UUID serviceId, String name, List<UUID> eligibleAreaIds,
                                 List<Placement> placements, ServiceProposal proposal,
                                 List<Placement> eligiblePlacements, List<Placement> configuredPlacements,
                                 String placementBlocker, int requiredStaffCount,
                                 List<AssignmentOption> assignmentOptions,
                                 List<SupplyAssignmentPlacement> supplyAssignments) {
        public PlannedService(UUID serviceId, String name, List<UUID> eligibleAreaIds,
                              List<Placement> placements, ServiceProposal proposal,
                              List<Placement> eligiblePlacements, List<Placement> configuredPlacements,
                              String placementBlocker, int requiredStaffCount,
                              List<AssignmentOption> assignmentOptions) {
            this(serviceId, name, eligibleAreaIds, placements, proposal,
                    eligiblePlacements, configuredPlacements, placementBlocker, requiredStaffCount,
                    assignmentOptions, List.of());
        }
        public PlannedService(UUID serviceId, String name, List<UUID> eligibleAreaIds,
                              List<Placement> placements, ServiceProposal proposal,
                              List<Placement> eligiblePlacements, List<Placement> configuredPlacements,
                              String placementBlocker, int requiredStaffCount) {
            this(serviceId, name, eligibleAreaIds, placements, proposal,
                    eligiblePlacements, configuredPlacements, placementBlocker, requiredStaffCount,
                    List.of(), List.of());
        }
    }
    public record ReviewDetails(Snapshot request, ShipReview ship, List<AreaReview> areas,
                                List<ActivityReview> activities, List<StaffReview> staff,
                                List<PosReview> terminalOptions, List<PlannedService> plannedServices,
                                List<String> positionOptions, boolean canReturnToAsm, Boolean shipPlanReady) {}
    public record ServiceOption(UUID id, String name) {}
    public record DepartmentProgress(String department, String status, int incompleteCount, List<String> blockers) {}
    public record Preparation(long scheduleRevision, Snapshot request, List<ServiceOption> services,
                              boolean hasOperatingBudget, boolean requiresReplanning,
                              List<DepartmentProgress> departmentProgress) {}

    private record PreparationSource(long revision, boolean hasOperatingBudget) {}

    @Transactional(readOnly = true)
    public Preparation preparation(UUID cruiseId, CasmsPrincipal actor) {
        authorize(actor, Role.CRUISE_MANAGER);
        var source = jdbc.query("""
                SELECT revision, operating_budget_vnd IS NOT NULL
                FROM "Cruise" WHERE cruise_id=? AND preparation_coordinator_id=?
                  AND status NOT IN ('CANCELLED','COMPLETED')
                """, (rs, i) -> new PreparationSource(rs.getLong(1), rs.getBoolean(2)), cruiseId, actor.getUserId())
                .stream().findFirst().orElseThrow(() -> forbidden("STAFFING_PLANNER_SCOPE_FORBIDDEN"));
        Snapshot request = jdbc.queryForList("""
                SELECT request_id FROM "StaffingRequest" WHERE cruise_id=?
                  AND status <> 'CANCELLED' ORDER BY requested_at DESC, request_id DESC LIMIT 1
                """, UUID.class, cruiseId).stream().findFirst().map(this::read).orElse(null);
        List<ServiceOption> services = jdbc.query("""
                SELECT DISTINCT s.service_id, s.service_name FROM "Cruise" c JOIN "Deck" d USING(ship_id)
                JOIN "DeckServiceAssignment" a USING(deck_id) JOIN "Service" s USING(service_id)
                WHERE c.cruise_id=? AND s.status='ACTIVE' ORDER BY s.service_name, s.service_id
                """, (rs, i) -> new ServiceOption(rs.getObject(1, UUID.class), rs.getString(2)), cruiseId);
        boolean requiresReplanning = request == null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND status='CANCELLED')
                """, Boolean.class, cruiseId));
        return new Preparation(source.revision(), request == null ? null : summary(request), services,
                source.hasOperatingBudget(), requiresReplanning, departmentProgress(request));
    }

    private List<DepartmentProgress> departmentProgress(Snapshot request) {
        String stage = request == null ? "NOT_STARTED" : request.status();
        boolean asmActive = "PENDING_ASM".equals(stage);
        boolean financeActive = "PENDING_FINANCE".equals(stage);
        boolean shipActive = "PENDING_SHIP_REVIEW".equals(stage);
        boolean crmActive = "SHIP_REVIEWED".equals(stage);
        boolean opsActive = "PLANNER_CONFIRMED".equals(stage);
        boolean finished = "OPS_APPROVED".equals(stage);
        boolean asmDone = financeActive || shipActive || crmActive || opsActive || finished;
        boolean financeDone = shipActive || crmActive || opsActive || finished;
        boolean shipDone = crmActive || opsActive || finished;
        int unplacedServices = (!shipActive || request == null) ? 0 : (int) request.serviceNeeds().stream()
                .filter(item -> item.areaId() == null || item.terminalId() == null).count();
        return List.of(
                progress("ASM", asmActive, asmDone, 0, null),
                progress("FINANCE_OFFICER", financeActive, financeDone, 0, null),
                progress("SHIP_MANAGER", shipActive, shipDone, unplacedServices, "SERVICE_PLACEMENT_INCOMPLETE"),
                progress("CRUISE_MANAGER", crmActive, opsActive || finished, 0, null),
                progress("OPERATIONS_MANAGER", opsActive, finished, 0, null));
    }

    private DepartmentProgress progress(String department, boolean active, boolean complete, int incomplete, String code) {
        return new DepartmentProgress(department, active ? "IN_PROGRESS" : complete ? "COMPLETED" : "WAITING",
                incomplete, incomplete == 0 ? List.of() : List.of(code));
    }

    private Snapshot summary(Snapshot request) {
        return new Snapshot(request.id(), request.cruiseId(), request.status(), request.revision(),
                request.scheduleRevision(), request.requirements(), request.cruiseName(), request.cruiseCode(),
                request.departure(), request.returning(), request.operatingBudgetVnd(), request.returnReason(),
                request.shipReviewWorkflow(), request.asmProgramWorkflow(), request.workflowVersion(),
                List.of(), List.of(), List.of(), request.shipPlanStale(), null, request.hrBeforeShip());
    }

    private Snapshot actorView(Snapshot snapshot, CasmsPrincipal actor) {
        if (!allowed(actor, Role.CRUISE_MANAGER) || mayReadDetailed(snapshot, actor)) return snapshot;
        return summary(snapshot);
    }

    private boolean allowed(CasmsPrincipal actor, Role role) {
        if (actor == null || !actor.isEnabled() || !actor.isAccountNonLocked() || !actor.hasRole(role)) {
            return false;
        }
        return actor.hasAuthority(switch (role) {
            case CRUISE_MANAGER -> "CRUISE_PREPARATION_SUBMIT";
            case SHIP_MANAGER -> "CRUISE_PREPARATION_READ";
            case OPERATIONS_MANAGER -> "CRUISE_VALIDATE";
            default -> "";
        });
    }

    private void authorize(CasmsPrincipal actor, Role role) {
        if (!allowed(actor, role)) {
            throw forbidden("STAFFING_ROLE_REQUIRED");
        }
    }

    private BusinessException forbidden(String code) {
        return new BusinessException(HttpStatus.FORBIDDEN, code, "Không có quyền xử lý yêu cầu nhân sự.");
    }

    private record CruiseState(String status, long revision, UUID coordinator, boolean hasBudget) {}

    private CruiseState lockCruise(UUID id) {
        var state = jdbc.query("""
                SELECT status::text, revision, preparation_coordinator_id, operating_budget_vnd IS NOT NULL
                FROM "Cruise" WHERE cruise_id=? FOR NO KEY UPDATE
                """, (rs, i) -> new CruiseState(rs.getString(1), rs.getLong(2), rs.getObject(3, UUID.class),
                        rs.getBoolean(4)), id)
                .stream().findFirst().orElseThrow(() -> conflict("STAFFING_CRUISE_NOT_FOUND"));
        if (List.of("COMPLETED", "CANCELLED").contains(state.status())) {
            throw conflict("STAFFING_CRUISE_CLOSED");
        }
        return state;
    }

    private BusinessException conflict(String code) {
        return new BusinessException(HttpStatus.CONFLICT, code, "Yêu cầu nhân sự chưa đáp ứng điều kiện xử lý.");
    }

    @Transactional
    public Snapshot submit(UUID cruiseId, CreateRequest input, CasmsPrincipal actor) {
        authorize(actor, Role.CRUISE_MANAGER);
        if (input == null || input.scheduleRevision() == null || input.scheduleRevision() < 0) {
            throw conflict("STAFFING_SCHEDULE_REVISION_REQUIRED");
        }
        CruiseState cruise = lockCruise(cruiseId);
        if (!actor.getUserId().equals(cruise.coordinator())) {
            throw forbidden("STAFFING_PLANNER_SCOPE_FORBIDDEN");
        }
        if (cruise.revision() != input.scheduleRevision()) {
            throw conflict("STAFFING_SOURCE_REVISION_STALE");
        }
        String rawVersion = input.workflowVersion() == null || input.workflowVersion().isBlank()
                ? "V3" : input.workflowVersion().trim().toUpperCase(java.util.Locale.ROOT);
        if ("V2".equals(rawVersion) || "LEGACY".equals(rawVersion)) {
            throw new BusinessException(HttpStatus.GONE, "STAFFING_V2_CREATION_RETIRED",
                    "Quy trình chuẩn bị V2/HR đã ngừng áp dụng cho yêu cầu mới. Sử dụng quy trình V3.");
        }
        if (!"V3".equals(rawVersion)) {
            throw conflict("STAFFING_WORKFLOW_VERSION_INVALID");
        }
        if (!cruise.hasBudget()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PREPARATION_BUDGET_REQUIRED",
                    "Lưu ngân sách vận hành dự kiến trước khi gửi yêu cầu nhân sự.");
        }
        if (input.requirements() != null && !input.requirements().isEmpty()) {
            throw conflict("STAFFING_DEMAND_OWNED_BY_SHIP");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=?
                 AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId))) throw conflict("STAFFING_OPEN_REQUEST_EXISTS");
        if (input.managers() != null) {
            if (input.managers().financeOfficerId() == null || input.managers().shipManagerId() == null
                    || input.managers().operationsManagerId() == null) {
                throw conflict("STAFFING_ASSIGNED_MANAGER_REQUIRED");
            }
            var managers = List.of(
                    Map.entry("FINANCE_OFFICER", input.managers().financeOfficerId()),
                    Map.entry("SHIP_MANAGER", input.managers().shipManagerId()),
                    Map.entry("OPERATIONS_MANAGER", input.managers().operationsManagerId()));
            if (managers.stream().map(Map.Entry::getValue).distinct().count() != 3) {
                throw conflict("STAFFING_ASSIGNED_MANAGER_REQUIRED");
            }
            managers.stream().sorted(Map.Entry.comparingByValue())
                    .forEach(manager -> cruiseStaff.selectV3Manager(cruiseId, manager.getKey(), manager.getValue(), actor));
        }
        for (String role : List.of("FINANCE_OFFICER", "SHIP_MANAGER", "OPERATIONS_MANAGER")) {
            long count = jdbc.queryForObject("""
                    SELECT count(DISTINCT u.user_id) FROM "User" u WHERE %s
                    """.formatted(AssignedCruiseManagers.exists("?", "u.user_id", role)),
                    Long.class, cruiseId);
            if (count != 1) throw conflict("STAFFING_ASSIGNED_MANAGER_REQUIRED");
        }
        // BR-01 / BR-06: At preparation submission, validate only preparation-stage workforce constraints
        // (selected packages validity & non-ambiguous config); do NOT block submission on missing OPS-approved
        // requirement or incomplete outsourced workforce handover that occurs in later stages.
        List<String> workforceBlockers = CruiseSupplierWorkforceService.preparationBlockers(jdbc, cruiseId, false);
        if (!workforceBlockers.isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CRUISE_WORKFORCE_INCOMPLETE",
                    "Gói nhân lực thuê ngoài đã chọn hoặc cấu hình định biên có lỗi cần xử lý trước khi gửi chuẩn bị: "
                            + String.join(", ", workforceBlockers));
        }
        String initialStatus = "PENDING_ASM";
        if (handoffs.ensureAsmForStaffing(cruiseId, actor)) {
            initialStatus = "PENDING_FINANCE";
        }
        UUID requestId = jdbc.queryForObject("""
                INSERT INTO "StaffingRequest"
                    (cruise_id,schedule_revision,requested_by,status,ship_review_workflow,asm_program_workflow,workflow_version,hr_before_ship)
                VALUES (?,?,?,?,true,true,'V3',false) RETURNING request_id
                """, UUID.class, cruiseId, input.scheduleRevision(), actor.getUserId(), initialStatus);
        decision(requestId, 0, initialStatus, actor, null);
        notifyNext(requestId, cruiseId, initialStatus);
        return summary(read(requestId));
    }

    private Snapshot read(UUID id) {
        var requests = jdbc.query("""
                SELECT request_id,cruise_id,status,revision,schedule_revision,ship_review_workflow,
                    asm_program_workflow,workflow_version,hr_before_ship
                FROM "StaffingRequest" WHERE request_id=?
                """, (rs, i) -> new RequestState(rs.getObject("request_id", UUID.class),
                    rs.getObject("cruise_id", UUID.class), rs.getString("status"),
                    rs.getLong("revision"), rs.getLong("schedule_revision"),
                    rs.getBoolean("ship_review_workflow"), rs.getBoolean("asm_program_workflow"),
                    rs.getString("workflow_version"), rs.getBoolean("hr_before_ship")), id);
        RequestState request = requests.stream().findFirst()
                .orElseThrow(() -> conflict("STAFFING_REQUEST_NOT_FOUND"));
        List<RequirementProgress> progress = List.of();
        String reason = jdbc.queryForList("""
                SELECT comment FROM "StaffingDecision" WHERE request_id=? AND revision=?
                    AND action IN ('OPS_RETURN_CRM','CRM_RETURN_SHIP','SHIP_RETURN_ASM','SHIP_RETURN_FINANCE')
                """, String.class, id, request.revision()).stream()
                .filter(Objects::nonNull).findFirst().orElse(null);
        List<UUID> activeAreas = jdbc.queryForList("""
                SELECT area_id FROM "StaffingActiveArea" WHERE request_id=? ORDER BY area_id
                """, UUID.class, id);
        boolean shipPlanStale = Set.of("SHIP_REVIEWED", "PLANNER_CONFIRMED", "OPS_APPROVED")
                .contains(request.status()) && !isCurrentShipPlan(id);
        List<NeedProgress> needs = readNeeds(id, !shipPlanStale);
        List<ServiceNeedProgress> serviceNeeds = readServiceNeeds(id, !shipPlanStale);
        var resetImpact = new PlanResetImpact(needs.size(), 0);
        return jdbc.queryForObject("""
                SELECT cruise_name,cruise_code,departure_datetime,return_datetime,operating_budget_vnd::text
                FROM "Cruise" WHERE cruise_id=?
                """, (rs,i) -> new Snapshot(request.id(), request.cruiseId(), request.status(),
                request.revision(), request.scheduleRevision(), progress, rs.getString(1), rs.getString(2),
                rs.getObject(3, OffsetDateTime.class), rs.getObject(4, OffsetDateTime.class),
                rs.getString(5), reason, request.shipReview(), request.asmProgram(),
                request.workflowVersion(), activeAreas, needs, serviceNeeds, shipPlanStale, resetImpact,
                request.hrBeforeShip()), request.cruiseId());
    }

    @Transactional(readOnly = true)
    public Snapshot detail(UUID id, CasmsPrincipal actor) {
        Snapshot snapshot = read(id);
        if (mayReadDetailed(snapshot, actor)) return snapshot;
        if (allowed(actor, Role.CRUISE_MANAGER) && coordinator(snapshot.cruiseId(), actor)) return summary(snapshot);
        throw forbidden("STAFFING_READ_FORBIDDEN");
    }

    private Snapshot requireDetailedRead(UUID id, CasmsPrincipal actor) {
        Snapshot snapshot = read(id);
        if (!mayReadDetailed(snapshot, actor)) throw forbidden("STAFFING_READ_FORBIDDEN");
        return snapshot;
    }

    private boolean mayReadDetailed(Snapshot snapshot, CasmsPrincipal actor) {
        if (!"V3".equals(snapshot.workflowVersion())) {
            return false;
        }
        boolean ship = allowed(actor, Role.SHIP_MANAGER);
        boolean ops = allowed(actor, Role.OPERATIONS_MANAGER);
        boolean crm = allowed(actor, Role.CRUISE_MANAGER);
        String status = snapshot.status();
        UUID cruiseId = snapshot.cruiseId();
        if (crm && AssignedCruiseManagers.isCruiseCoordinator(jdbc, cruiseId, actor.getUserId())) {
            return true;
        }
        boolean shipStage = Set.of("PENDING_SHIP_REVIEW", "SHIP_REVIEWED", "PLANNER_CONFIRMED", "OPS_APPROVED")
                .contains(status);
        return ship && shipStage && hasSelectedManager(cruiseId, actor.getUserId(), Role.SHIP_MANAGER)
                || ops && Set.of("PLANNER_CONFIRMED", "OPS_APPROVED").contains(status)
                    && AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId());
    }

    @Transactional(readOnly = true)
    public List<Snapshot> inbox(CasmsPrincipal actor) {
        boolean ship = allowed(actor, Role.SHIP_MANAGER);
        boolean planner = allowed(actor, Role.CRUISE_MANAGER);
        boolean ops = allowed(actor, Role.OPERATIONS_MANAGER);
        if (!(ship || planner || ops)) {
            throw forbidden("STAFFING_INBOX_FORBIDDEN");
        }
        return jdbc.queryForList("""
                SELECT req.request_id FROM "StaffingRequest" req JOIN "Cruise" c USING (cruise_id)
                WHERE c.status NOT IN ('COMPLETED', 'CANCELLED')
                  AND req.workflow_version='V3'
                  AND (
                    (? AND req.status='PENDING_SHIP_REVIEW' AND %s)
                    OR (? AND req.status='SHIP_REVIEWED' AND c.preparation_coordinator_id=?)
                    OR (? AND req.status='PLANNER_CONFIRMED' AND %s AND EXISTS (
                        SELECT 1 FROM "CruisePlanReview" dossier
                        WHERE dossier.cruise_id=c.cruise_id AND dossier.submitted_at IS NOT NULL
                          AND dossier.status IN ('SUBMITTED','APPROVED','REJECTED','REVISION_REQUESTED')))
                  )
                ORDER BY req.requested_at, req.request_id
                """.formatted(AssignedCruiseManagers.exists("c.cruise_id", "?", "SHIP_MANAGER"),
                        AssignedCruiseManagers.exists("c.cruise_id", "?", "OPERATIONS_MANAGER")),
                UUID.class, ship, actor.getUserId(), planner, actor.getUserId(), ops, actor.getUserId())
                .stream().map(id -> actorView(read(id), actor)).toList();
    }

    @Transactional(readOnly = true)
    public List<Snapshot> pipeline(CasmsPrincipal actor) {
        boolean ship = allowed(actor, Role.SHIP_MANAGER);
        boolean planner = allowed(actor, Role.CRUISE_MANAGER);
        boolean ops = allowed(actor, Role.OPERATIONS_MANAGER);
        if (!(ship || planner || ops)) {
            throw forbidden("STAFFING_INBOX_FORBIDDEN");
        }
        return jdbc.queryForList("""
                SELECT req.request_id FROM "StaffingRequest" req JOIN "Cruise" c USING (cruise_id)
                WHERE c.status NOT IN ('COMPLETED', 'CANCELLED')
                  AND req.status <> 'CANCELLED'
                  AND req.workflow_version='V3'
                  AND (
                    (? AND c.preparation_coordinator_id=?)
                    OR (? AND req.status IN ('PENDING_SHIP_REVIEW','SHIP_REVIEWED','PLANNER_CONFIRMED','OPS_APPROVED')
                        AND %s)
                    OR (? AND req.status IN ('PLANNER_CONFIRMED','OPS_APPROVED') AND %s AND EXISTS (
                        SELECT 1 FROM "CruisePlanReview" dossier
                        WHERE dossier.cruise_id=c.cruise_id AND dossier.submitted_at IS NOT NULL
                          AND dossier.status IN ('SUBMITTED','APPROVED','REJECTED','REVISION_REQUESTED')))
                  )
                ORDER BY req.requested_at DESC, req.request_id DESC
                """.formatted(AssignedCruiseManagers.exists("c.cruise_id", "?", "SHIP_MANAGER"),
                        AssignedCruiseManagers.exists("c.cruise_id", "?", "OPERATIONS_MANAGER")),
                UUID.class, planner, actor.getUserId(), ship, actor.getUserId(), ops, actor.getUserId())
                .stream().map(id -> actorView(read(id), actor)).toList();
    }

    private record ReviewState(String status, long revision, UUID requester, UUID hr, UUID ship, UUID planner,
                               boolean shipReview, UUID hrApprover, String shipFingerprint,
                               boolean asmProgram, String serviceFingerprint, String workflowVersion,
                               UUID shipReviewer, boolean hrBeforeShip) {}

    @Transactional
    public Snapshot transition(UUID id, String action, ReviewRequest input, CasmsPrincipal actor) {
        Role role = switch (action) {
            case "SHIP_CHECKED", "SHIP_RETURN_ASM", "SHIP_RETURN_FINANCE" -> Role.SHIP_MANAGER;
            case "CRM_RETURN_SHIP" -> Role.CRUISE_MANAGER;
            default -> throw conflict("STAFFING_INVALID_ACTION");
        };
        authorize(actor, role);
        UUID cruiseId = requestCruise(id);
        CruiseState cruise = lockCruise(cruiseId);
        UUID actorId = actor.getUserId();
        if (role == Role.CRUISE_MANAGER && !actorId.equals(cruise.coordinator())) {
            throw forbidden("STAFFING_PLANNER_SCOPE_FORBIDDEN");
        }
        ReviewState row = lockRequest(id);
        if (!"V3".equals(row.workflowVersion())) {
            throw conflict("STAFFING_WORKFLOW_VERSION_UNSUPPORTED");
        }
        checkRevision(row, input == null ? null : input.expectedRevision());
        if ("CRM_RETURN_SHIP".equals(action)) {
            if (!Set.of("SHIP_REVIEWED", "PLANNER_CONFIRMED").contains(row.status())) {
                throw conflict("STAFFING_INVALID_TRANSITION");
            }
            if (input == null || input.comment() == null || input.comment().isBlank()) {
                throw conflict("STAFFING_RETURN_REASON_REQUIRED");
            }
            jdbc.update("""
                    UPDATE "StaffingRequest" SET status='PENDING_SHIP_REVIEW',revision=revision+1,updated_at=now(),
                        planner_confirmed_by=NULL,ship_reviewed_by=NULL,ship_review_fingerprint=NULL
                    WHERE request_id=?
                    """, id);
            decision(id, row.revision() + 1, action, actor, input.comment());
            notifyNext(id, cruiseId, "PENDING_SHIP_REVIEW");
            return actorView(read(id), actor);
        }
        if (!hasSelectedManager(cruiseId, actorId, Role.SHIP_MANAGER)) {
            throw forbidden("STAFFING_SHIP_SCOPE_FORBIDDEN");
        }
        if (!"PENDING_SHIP_REVIEW".equals(row.status())) throw conflict("STAFFING_INVALID_TRANSITION");
        if ("SHIP_CHECKED".equals(action)) {
            insurance.requireCurrentEvidence(cruiseId);
            String fingerprint = validShipPlanFingerprint(id);
            if (fingerprint == null) throw conflict("STAFFING_SHIP_PLAN_INCOMPLETE");
            jdbc.update("""
                    UPDATE "StaffingRequest" SET status='SHIP_REVIEWED',revision=revision+1,updated_at=now(),
                        ship_reviewed_by=?,ship_review_fingerprint=?,dispatched_by=requested_by
                    WHERE request_id=?
                    """, actorId, fingerprint, id);
            handoffs.completeShipForStaffing(cruiseId, actor);
            decision(id, row.revision() + 1, action, actor, input == null ? null : input.comment());
            notifyNext(id, cruiseId, "SHIP_REVIEWED");
            return actorView(read(id), actor);
        }
        if (input == null || input.comment() == null || input.comment().isBlank()) {
            throw conflict("STAFFING_RETURN_REASON_REQUIRED");
        }
        if ("SHIP_RETURN_ASM".equals(action)) {
            handoffs.returnAsmFromStaffing(cruiseId, actor, input.comment());
            jdbc.update("""
                    UPDATE "StaffingRequest" SET status='PENDING_ASM',revision=revision+1,updated_at=now(),
                        ship_reviewed_by=NULL,ship_review_fingerprint=NULL
                    WHERE request_id=?
                    """, id);
            decision(id, row.revision() + 1, action, actor, input.comment());
            notifyNext(id, cruiseId, "PENDING_ASM");
            return actorView(read(id), actor);
        }
        jdbc.update("""
                UPDATE "StaffingRequest" SET status='PENDING_FINANCE',revision=revision+1,updated_at=now()
                WHERE request_id=?
                """, id);
        decision(id, row.revision() + 1, action, actor, input.comment());
        notifyNext(id, cruiseId, "PENDING_FINANCE");
        return actorView(read(id), actor);
    }

    private boolean coordinator(UUID cruiseId, CasmsPrincipal actor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "Cruise" WHERE cruise_id=? AND preparation_coordinator_id=?
                    AND status NOT IN ('COMPLETED','CANCELLED'))
                """, Boolean.class, cruiseId, actor.getUserId()));
    }

    private List<NeedProgress> readNeeds(UUID requestId, boolean includeAssignments) {
        return jdbc.query("""
                SELECT n.need_id, n.area_id, o.display_name, n.position_code, n.required_count,
                    n.plan_revision, ARRAY(SELECT a.user_id FROM "StaffingV2QualifiedAssignment" a
                        WHERE ? AND a.need_id=n.need_id ORDER BY a.user_id)
                FROM "StaffingNeed" n JOIN "ShipModelObject" o ON o.ship_model_object_id=n.area_id
                WHERE n.request_id=? ORDER BY o.display_name,n.area_id,n.position_code
                """, (rs, i) -> new NeedProgress(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), rs.getInt(5), rs.getLong(6),
                Arrays.asList((UUID[]) rs.getArray(7).getArray())), includeAssignments, requestId);
    }

    private List<ServiceNeedProgress> readServiceNeeds(UUID requestId, boolean includeAssignments) {
        return jdbc.query("""
                SELECT sp.service_id, s.service_name, sp.area_id, o.display_name AS area_name,
                    a.terminal_id, t.terminal_name,
                    CASE
                        WHEN NOT s.requires_staff THEN 0
                        WHEN EXISTS (
                            SELECT 1 FROM "CruiseSupplyAssignment" csa
                            LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id = csa.service_schedule_id
                            WHERE csa.cruise_id = req.cruise_id
                              AND (csa.service_id = sp.service_id OR ss.service_id = sp.service_id)
                              AND csa.source_type = 'OUTSOURCED'
                              AND csa.status <> 'CANCELLED'
                        ) THEN 0
                        ELSE GREATEST(COALESCE((
                            SELECT GREATEST(
                                COALESCE((
                                    SELECT MAX(ow.required_staff_count)
                                    FROM "CruiseServiceOperationalWindow" ow
                                    WHERE ow.cruise_id=req.cruise_id AND ow.service_id=sp.service_id
                                      AND ow.cruise_stop_id IS NULL AND ow.status='ACTIVE'
                                ), 0),
                                COALESCE((
                                    SELECT MAX(w.required_staff_count)
                                    FROM "ServiceSchedule" w
                                    WHERE w.cruise_id=req.cruise_id AND w.service_id=sp.service_id
                                      AND w.cruise_stop_id IS NULL AND w.status<>'CANCELLED'
                                ), 0)
                            )
                        ), 0), COALESCE(s.default_required_staff, 1))
                    END AS required_count,
                    ARRAY(
                        SELECT cs.user_id FROM "StaffingServiceAssignment" sa
                        JOIN "CruiseStaff" cs ON cs.cruise_staff_id=sa.cruise_staff_id
                            AND cs.cruise_id=req.cruise_id AND cs.status='ACTIVE'
                            AND cs.role_in_cruise='ONBOARD_STAFF'
                        JOIN "User" u ON u.user_id=cs.user_id AND u.status='ACTIVE'
                        WHERE ? AND sa.request_id=sp.request_id AND sa.service_id=sp.service_id
                          AND EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ONBOARD_STAFF')
                          AND EXISTS (SELECT 1 FROM "Employee" e WHERE e.user_id=u.user_id AND e.status='ACTIVE')
                          AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ADMIN')
                          AND EXISTS (SELECT 1 FROM "CruiseStaffDuty" duty
                              WHERE duty.cruise_staff_id=cs.cruise_staff_id
                                AND duty.service_id=sp.service_id AND duty.ended_at IS NULL)
                        ORDER BY cs.user_id
                    ),
                    (
                        SELECT count(*)::int
                        FROM "CruiseServiceOperationalWindow" ow
                        WHERE ow.cruise_id=req.cruise_id AND ow.service_id=sp.service_id
                          AND ow.cruise_stop_id IS NULL AND ow.status='ACTIVE'
                    ) AS operational_window_count,
                    (
                        SELECT count(*)::int
                        FROM "CruiseServiceOperationalWindow" ow
                        WHERE ow.cruise_id=req.cruise_id AND ow.service_id=sp.service_id
                          AND ow.cruise_stop_id IS NULL AND ow.status='ACTIVE' AND s.requires_staff
                          AND NOT EXISTS (
                              SELECT 1 FROM "CruiseSupplyAssignment" csa
                              LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id = csa.service_schedule_id
                              WHERE csa.cruise_id = req.cruise_id
                                AND (csa.service_id = sp.service_id OR ss.service_id = sp.service_id)
                                AND csa.source_type = 'OUTSOURCED'
                                AND csa.status <> 'CANCELLED'
                          )
                          AND (
                              SELECT count(DISTINCT cs.user_id)
                              FROM "CruiseStaff" cs
                              JOIN "CruiseStaffDuty" d ON d.cruise_staff_id=cs.cruise_staff_id
                              JOIN "User" u ON u.user_id=cs.user_id
                              WHERE cs.cruise_id=ow.cruise_id AND cs.status='ACTIVE'
                                AND cs.role_in_cruise='ONBOARD_STAFF' AND u.status='ACTIVE'
                                AND EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ONBOARD_STAFF')
                                AND EXISTS (SELECT 1 FROM "Employee" e WHERE e.user_id=u.user_id AND e.status='ACTIVE')
                                AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ADMIN')
                                AND d.ended_at IS NULL AND d.service_id=ow.service_id
                                AND (d.operational_window_id IS NULL OR d.operational_window_id=ow.operational_window_id)
                          ) < GREATEST(1, COALESCE(ow.required_staff_count, s.default_required_staff, 1))
                    ) AS uncovered_window_count
                FROM "StaffingServicePlacement" sp
                JOIN "StaffingRequest" req ON req.request_id=sp.request_id
                JOIN "Service" s ON s.service_id=sp.service_id
                JOIN "StaffingActiveArea" a ON a.request_id=sp.request_id AND a.area_id=sp.area_id
                JOIN "ShipModelObject" o ON o.ship_model_object_id=sp.area_id
                LEFT JOIN "PosTerminal" t ON t.terminal_id=a.terminal_id
                WHERE sp.request_id=?
                ORDER BY s.service_name, sp.service_id
                """, (rs, i) -> new ServiceNeedProgress(
                        rs.getObject(1, UUID.class), rs.getString(2),
                        rs.getObject(3, UUID.class), rs.getString(4),
                        rs.getObject(5, UUID.class), rs.getString(6),
                        rs.getInt(7), Arrays.asList((UUID[]) rs.getArray(8).getArray()),
                        rs.getInt(9), rs.getInt(10)),
                includeAssignments, requestId);
    }

    @Transactional
    public ReviewDetails saveShipPlan(UUID id, ShipPlanInput input, CasmsPrincipal actor) {
        authorize(actor, Role.SHIP_MANAGER);
        UUID cruise = requestCruise(id);
        lockCruise(cruise);
        ReviewState row = lockRequest(id);
        requireShipEditor(cruise, row, actor);
        checkRevision(row, input.expectedRevision());
        if (input.activeAreaIds() == null) {
            throw conflict("STAFFING_SHIP_PLAN_REQUIRED");
        }
        Set<UUID> areas = new HashSet<>(input.activeAreaIds());
        if (areas.contains(null) || areas.size() != input.activeAreaIds().size()
                || !jdbc.queryForList("SELECT area_id FROM \"StaffingV2EligibleArea\" WHERE cruise_id=?",
                    UUID.class, cruise).containsAll(areas)) {
            throw conflict("STAFFING_AREA_OUT_OF_SCOPE");
        }
        List<NeedInput> needs = input.needs() == null ? List.of() : input.needs();
        if (!needs.isEmpty()) {
            throw conflict("STAFFING_SHIP_PLAN_NEEDS_NOT_EDITABLE");
        }
        for (UUID previous : jdbc.queryForList("SELECT area_id FROM \"StaffingActiveArea\" WHERE request_id=?",
                UUID.class, id)) {
            if (!areas.contains(previous)) jdbc.update("""
                    DELETE FROM "StaffingActiveArea" WHERE request_id=? AND area_id=?
                    """, id, previous);
        }
        for (UUID area : areas) jdbc.update("""
                INSERT INTO "StaffingActiveArea" (request_id,area_id) VALUES (?,?) ON CONFLICT DO NOTHING
                """, id, area);
        jdbc.update("DELETE FROM \"StaffingNeed\" WHERE request_id=?", id);
        long revision = row.revision() + 1;
        bump(id);
        decision(id, revision, "SHIP_PLAN_SAVED", actor, "Areas " + areas);
        return reviewDetails(id, actor);
    }

    private void requireShipEditor(UUID cruise, ReviewState row, CasmsPrincipal actor) {
        if (!"V3".equals(row.workflowVersion())) {
            throw conflict("STAFFING_WORKFLOW_VERSION_UNSUPPORTED");
        }
        if (!hasSelectedManager(cruise, actor.getUserId(), Role.SHIP_MANAGER)
                || actor.getUserId().equals(row.requester())) {
            throw forbidden("STAFFING_SHIP_SCOPE_FORBIDDEN");
        }
        if (!"PENDING_SHIP_REVIEW".equals(row.status())) {
            throw conflict("STAFFING_INVALID_TRANSITION");
        }
    }

    private void bump(UUID id) {
        jdbc.update("UPDATE \"StaffingRequest\" SET revision=revision+1,updated_at=now() WHERE request_id=?", id);
    }

    private String validShipPlanFingerprint(UUID id) {
        return jdbc.queryForList("""
                SELECT md5(jsonb_build_array(c.ship_id, inspection.ship_model_id, c.departure_datetime,
                    c.return_datetime, (SELECT w.revision FROM "CruiseWorkHandoff" w
                        WHERE w.cruise_id=c.cruise_id AND w.work_group='ASM'),
                    ARRAY(SELECT jsonb_build_array(w.service_schedule_id,w.service_id,w.cruise_stop_id,
                        w.starts_at,w.ends_at,w.location,w.supplier_id,w.status,w.required_staff_count)
                        FROM "ServiceSchedule" w WHERE w.cruise_id=c.cruise_id AND w.status<>'CANCELLED'
                        ORDER BY w.service_schedule_id),
                    ARRAY(SELECT jsonb_build_array(w.kind,w.window_id,w.starts_at,w.ends_at,
                        COALESCE(oa.required_staff_count, se.required_staff_count, 1))
                        FROM "CruiseStaffWorkWindow" w
                        LEFT JOIN "OnboardActivity" oa ON w.kind='ONBOARD' AND oa.onboard_activity_id=w.window_id
                        LEFT JOIN "ShoreExcursion" se ON w.kind='SHORE' AND se.shore_excursion_id=w.window_id
                        WHERE w.cruise_id=c.cruise_id
                            AND w.kind IN ('ONBOARD','SHORE') ORDER BY w.kind,w.window_id),
                    ARRAY(SELECT jsonb_build_array(a.area_id,t.terminal_id,t.permissions)
                        FROM "StaffingActiveArea" a JOIN "PosTerminal" t USING (terminal_id)
                        WHERE a.request_id=req.request_id ORDER BY a.area_id),
                    ARRAY(SELECT jsonb_build_array(p.service_id,p.area_id,p.terminal_id,p.permissions_snapshot)
                        FROM "StaffingV2ServicePlacement" p WHERE p.request_id=req.request_id
                        ORDER BY p.service_id),
                    ARRAY(SELECT jsonb_build_array(csa.assignment_id,csa.service_schedule_id,csa.service_id,
                        csa.area_id,csa.terminal_id,csa.status,csa.revision,csa.offering_id,
                        csa.supplier_id,csa.starts_at,csa.ends_at,o.fulfillment_mode)
                        FROM "CruiseSupplyAssignment" csa
                        LEFT JOIN "SupplierContractOffering" o ON o.offering_id=csa.offering_id
                        WHERE csa.cruise_id=c.cruise_id AND csa.status<>'CANCELLED'
                          AND (csa.service_schedule_id IS NOT NULL OR csa.service_id IS NOT NULL)
                        ORDER BY csa.assignment_id),
                    ARRAY(SELECT jsonb_build_array(w.operational_window_id,w.service_id,w.cruise_stop_id,
                        w.starts_at,w.ends_at,w.required_staff_count,w.status)
                        FROM "CruiseServiceOperationalWindow" w
                        WHERE w.cruise_id=c.cruise_id AND w.status='ACTIVE'
                        ORDER BY w.operational_window_id),
                    ARRAY(SELECT jsonb_build_array(s.service_id,s.requires_staff,s.default_required_staff)
                        FROM "StaffingServicePlacement" p JOIN "Service" s USING(service_id)
                        WHERE p.request_id=req.request_id ORDER BY s.service_id),
                    ARRAY(SELECT jsonb_build_array(n.area_id,n.position_code,n.required_count,n.plan_revision)
                        FROM "StaffingNeed" n WHERE n.request_id=req.request_id ORDER BY n.area_id,n.position_code)
                )::text)
                FROM "StaffingRequest" req JOIN "Cruise" c USING(cruise_id)
                JOIN "StaffingShipInspection" inspection USING(cruise_id)
                JOIN "StaffingProgramInspection" program USING(cruise_id)
                WHERE req.request_id=? AND inspection.ship_ready AND inspection.ship_model_id IS NOT NULL
                  AND program.asm_completed AND NOT EXISTS (
                    SELECT 1 FROM "OnboardActivity" activity
                    WHERE activity.cruise_id=c.cruise_id AND activity.status<>'CANCELLED'
                      AND NOT EXISTS (
                        SELECT 1 FROM "ShipModelObject" o JOIN "Deck" d USING (deck_id)
                        WHERE o.ship_model_object_id=activity.area_object_id AND d.ship_id=c.ship_id
                          AND o.ship_model_id=inspection.ship_model_id AND o.object_type='FACILITY'
                          AND o.area_usage='ACTIVITY_SPACE' AND o.cabin_id IS NULL
                          AND NOT EXISTS (SELECT 1 FROM "AreaServiceAssignment" ass
                              WHERE ass.area_object_id=o.ship_model_object_id AND ass.enabled)))
                  AND NOT EXISTS (
                    SELECT 1 FROM "StaffingActiveArea" a WHERE a.request_id=req.request_id AND (
                        NOT EXISTS (SELECT 1 FROM "StaffingAreaPos" p JOIN "PosTerminal" t USING (terminal_id)
                            WHERE 'SERVICE_READ'=ANY(t.permissions) AND p.cruise_id=c.cruise_id
                              AND p.area_id=a.area_id AND p.terminal_id=a.terminal_id)
                        OR NOT EXISTS (SELECT 1 FROM "StaffingV2EligibleArea" e
                            WHERE e.cruise_id=c.cruise_id AND e.area_id=a.area_id)
                        OR (NOT EXISTS (SELECT 1 FROM "StaffingNeed" n
                                WHERE n.request_id=req.request_id AND n.area_id=a.area_id)
                            AND NOT EXISTS (SELECT 1 FROM "StaffingServicePlacement" sp
                                WHERE sp.request_id=req.request_id AND sp.area_id=a.area_id)
                            AND NOT EXISTS (SELECT 1 FROM "CruiseSupplyAssignment" csa
                                WHERE csa.cruise_id=c.cruise_id AND csa.area_id=a.area_id AND csa.status<>'CANCELLED'))))
                  AND NOT EXISTS (
                    SELECT 1 FROM "StaffingPlannedOnboardService" s
                    WHERE s.cruise_id=c.cruise_id
                      AND NOT EXISTS (SELECT 1 FROM "StaffingV2ServicePlacement" p
                          WHERE p.request_id=req.request_id AND p.service_id=s.service_id))
                """, String.class, id).stream().findFirst().orElse(null);
    }

    private void requireCurrentShipPlan(UUID id, ReviewState row) {
        String fingerprint = validShipPlanFingerprint(id);
        if (fingerprint == null || !fingerprint.equals(row.shipFingerprint()) || !currentShipReviewer(id)) {
            throw conflict("STAFFING_SHIP_REVIEW_STALE");
        }
    }

    private boolean isCurrentShipPlan(UUID id) {
        if (!currentShipReviewer(id)) return false;
        String stored = jdbc.queryForList("""
                SELECT ship_review_fingerprint FROM "StaffingRequest" WHERE request_id=?
                """, String.class, id).stream().findFirst().orElse(null);
        if (stored == null) return false;
        String current = validShipPlanFingerprint(id);
        return current != null && current.equals(stored);
    }

    private boolean currentShipReviewer(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" r JOIN "Cruise" c USING (cruise_id)
                    WHERE r.request_id=? AND %s)
                """.formatted(AssignedCruiseManagers.exists("c.cruise_id", "r.ship_reviewed_by", "SHIP_MANAGER")),
                Boolean.class, id));
    }

    private boolean hasSelectedManager(UUID cruise, UUID user, Role role) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT "
                + AssignedCruiseManagers.exists("?", "?", role.name()), Boolean.class, cruise, user));
    }

    private String cruiseCodeOf(UUID cruiseId) {
        return jdbc.queryForList("SELECT cruise_code FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId)
                .stream().findFirst().orElse("chuyến khởi hành");
    }

    private String cruiseDisplayLabel(UUID cruiseId) {
        return jdbc.query(
                "SELECT cruise_code, cruise_name FROM \"Cruise\" WHERE cruise_id=?",
                (rs, i) -> {
                    String code = rs.getString(1);
                    String name = rs.getString(2);
                    return (name != null && !name.isBlank()) ? code + " — " + name.trim() : code;
                },
                cruiseId).stream().findFirst().orElse("chuyến khởi hành");
    }

    private void sendUserNotice(UUID userId, String type, String title, String content) {
        if (userId == null) return;
        if (notificationService != null) {
            notificationService.notifyUserId(userId, type, title, content);
        } else {
            jdbc.update("""
                    INSERT INTO "Notification" (notification_id,recipient_user_id,notification_type,title,content,created_at)
                    VALUES (gen_random_uuid(),?,?,?,?,now())
                    """, userId, type, title, content);
        }
    }

    private void notifyNext(UUID id, UUID cruise, String status) {
        String code = cruiseCodeOf(cruise);
        String label = cruiseDisplayLabel(cruise);
        String title = switch (status) {
            case "PENDING_FINANCE" -> "Chuyến " + code + " chờ xác nhận bảo hiểm";
            case "PENDING_ASM" -> "Yêu cầu chuẩn bị chương trình chuyến " + code;
            case "PENDING_SHIP_REVIEW" -> "Chuyến " + code + " chờ lập phương án tàu";
            case "SHIP_REVIEWED" -> "Chuyến " + code + " đã xong phương án tàu";
            case "PLANNER_CONFIRMED" -> "Chuyến " + code + " chờ duyệt hồ sơ vận hành";
            case "OPS_APPROVED" -> "Hồ sơ chuẩn bị chuyến " + code + " đã được duyệt";
            default -> "Cập nhật chuẩn bị chuyến " + code;
        };
        String content = switch (status) {
            case "PENDING_FINANCE" -> "Chương trình chuyến " + label + " đã sẵn sàng. Vui lòng hoàn tất bảo hiểm và chi phí tài chính.";
            case "PENDING_ASM" -> "Quản lý lịch trình đã gửi yêu cầu chuẩn bị chương trình & dịch vụ cho chuyến " + label + ".";
            case "PENDING_SHIP_REVIEW" -> "Chương trình và bảo hiểm chuyến " + label + " đã sẵn sàng. Vui lòng mở khu vực, gán máy POS và bố trí dịch vụ.";
            case "SHIP_REVIEWED" -> "Quản lý tàu đã hoàn tất bố trí chuyến " + label + ". Vui lòng rà soát hồ sơ và trình Quản lý vận hành.";
            case "PLANNER_CONFIRMED" -> "Quản lý lịch trình đã trình hồ sơ chuyến " + label + " để Quản lý vận hành phê duyệt.";
            case "OPS_APPROVED" -> "Quản lý vận hành đã phê duyệt hoàn tất hồ sơ chuẩn bị cho chuyến " + label + ".";
            default -> "Hồ sơ chuẩn bị cho chuyến " + label + " vừa được cập nhật.";
        };

        List<UUID> recipients = jdbc.queryForList("""
                SELECT u.user_id
                FROM "User" u JOIN "Cruise" c ON c.cruise_id=?
                JOIN "StaffingRequest" req ON req.cruise_id=c.cruise_id AND req.request_id=?
                WHERE u.status='ACTIVE' AND CASE ?
                    WHEN 'PENDING_FINANCE' THEN %s
                    WHEN 'PENDING_ASM' THEN EXISTS (
                        SELECT 1 FROM "UserRole" ur WHERE ur.user_id=u.user_id AND ur.role='ACTIVITY_SERVICE_MANAGER')
                    WHEN 'SHIP_REVIEWED' THEN u.user_id=c.preparation_coordinator_id
                    WHEN 'OPS_APPROVED' THEN u.user_id=c.preparation_coordinator_id
                    WHEN 'PENDING_SHIP_REVIEW' THEN %s
                    WHEN 'PLANNER_CONFIRMED' THEN %s
                    ELSE false END
                """.formatted(AssignedCruiseManagers.exists("c.cruise_id", "u.user_id", "FINANCE_OFFICER"),
                        AssignedCruiseManagers.exists("c.cruise_id", "u.user_id", "SHIP_MANAGER"),
                        AssignedCruiseManagers.exists("c.cruise_id", "u.user_id", "OPERATIONS_MANAGER")),
                UUID.class, cruise, id, status);

        recipients.forEach(uid -> sendUserNotice(uid, "STAFFING_WORKFLOW", title, content));
    }

    private UUID requestCruise(UUID requestId) {
        return jdbc.queryForList("""
                SELECT cruise_id FROM "StaffingRequest" WHERE request_id=?
                """, UUID.class, requestId).stream().findFirst()
                .orElseThrow(() -> conflict("STAFFING_REQUEST_NOT_FOUND"));
    }

    private ReviewState lockRequest(UUID requestId) {
        return jdbc.query("""
                SELECT status,revision,requested_by,hr_submitted_by,ship_confirmed_by,planner_confirmed_by,
                    ship_review_workflow,hr_approved_by,ship_review_fingerprint,
                    asm_program_workflow,service_review_fingerprint,workflow_version,ship_reviewed_by,hr_before_ship
                FROM "StaffingRequest" WHERE request_id=? FOR UPDATE
                """, (rs, i) -> new ReviewState(rs.getString(1), rs.getLong(2), rs.getObject(3, UUID.class),
                        rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getObject(6, UUID.class),
                        rs.getBoolean(7), rs.getObject(8, UUID.class), rs.getString(9),
                        rs.getBoolean(10), rs.getString(11), rs.getString(12), rs.getObject(13, UUID.class),
                        rs.getBoolean(14)), requestId)
                .stream().findFirst().orElseThrow(() -> conflict("STAFFING_REQUEST_NOT_FOUND"));
    }

    private void checkRevision(ReviewState request, Long expected) {
        if (expected == null || request.revision() != expected) throw conflict("STAFFING_REVISION_CONFLICT");
    }

    @Transactional
    public ReviewDetails placeService(UUID requestId, UUID serviceId, ServicePlacementInput input, CasmsPrincipal actor) {
        return place(requestId, input.areaId(), input.terminalId(), serviceId, input.expectedRevision(),
                input.confirmMove(), input.expectedCurrentAreaId(), input.supplyAssignmentId(), actor);
    }

    @Transactional
    public ReviewDetails placeAreaPos(UUID requestId, UUID areaId, AreaPosInput input, CasmsPrincipal actor) {
        if (Boolean.TRUE.equals(input.detach())) {
            authorize(actor, Role.SHIP_MANAGER);
            UUID cruise = requestCruise(requestId);
            lockCruise(cruise);
            var request = lockRequest(requestId);
            requireShipEditor(cruise, request, actor);
            checkRevision(request, input.expectedRevision());
            int cleared = jdbc.update("""
                    UPDATE "StaffingActiveArea" SET terminal_id=NULL
                    WHERE request_id=? AND area_id=? AND terminal_id=?
                    """, requestId, areaId, input.terminalId());
            if (cleared != 1) throw conflict("STAFFING_POS_PLACEMENT_OUT_OF_SCOPE");
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment"
                    SET terminal_id=NULL, revision=revision+1
                    WHERE cruise_id=? AND area_id=? AND terminal_id=? AND status<>'CANCELLED'
                    """, cruise, areaId, input.terminalId());
            posAccess.detachAreaForPlacement(input.terminalId(), areaId, cruise);
            bump(requestId);
            decision(requestId, request.revision()+1, "AREA_POS_DETACHED", actor,
                    "area=" + areaId + " terminal=" + input.terminalId());
            return reviewDetails(requestId, actor);
        }
        return place(requestId, areaId, input.terminalId(), null, input.expectedRevision(),
                input.confirmMove(), input.expectedCurrentAreaId(), null, actor);
    }

    private record PlacementContext(UUID shipId, UUID deckId) {}

    private ReviewDetails place(UUID requestId, UUID areaId, UUID terminalId, UUID serviceId, Long expectedRevision,
                                Boolean confirmMove, UUID expectedCurrentAreaId, UUID supplyAssignmentId,
                                CasmsPrincipal actor) {
        authorize(actor, Role.SHIP_MANAGER);
        UUID cruiseId = requestCruise(requestId);
        lockCruise(cruiseId);
        var request = lockRequest(requestId);
        requireShipEditor(cruiseId, request, actor);
        checkRevision(request, expectedRevision);
        boolean multipleAssignments = false;
        if (serviceId != null) {
            long assignCount = jdbc.queryForObject("""
                    SELECT count(*) FROM "CruiseSupplyAssignment" a
                    JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                    WHERE a.cruise_id=? AND ss.service_id=? AND a.status<>'CANCELLED'
                    """, Long.class, cruiseId, serviceId);
            multipleAssignments = assignCount > 1;
            if (multipleAssignments && supplyAssignmentId == null) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "STAFFING_SUPPLY_ASSIGNMENT_REQUIRED",
                        "Dịch vụ có nhiều nguồn cung trên chuyến; bắt buộc chỉ định supplyAssignmentId khi gán khu vực/POS.");
            }
        }
        placeOnShip(requestId, cruiseId, areaId, terminalId, serviceId,
                Boolean.TRUE.equals(confirmMove), expectedCurrentAreaId, multipleAssignments);
        if (serviceId != null) {
            confirmServiceLocationProposal(cruiseId, serviceId, actor.getUserId());
            bindSupplyAssignmentPlacement(requestId, cruiseId, serviceId, supplyAssignmentId, areaId, terminalId);
        }
        bump(requestId);
        decision(requestId, expectedRevision + 1, serviceId == null ? "AREA_POS_PLACED" : "SERVICE_PLACED",
                actor, "area=" + areaId + " terminal=" + terminalId + " service=" + serviceId);
        return reviewDetails(requestId, actor);
    }

    private void bindSupplyAssignmentPlacement(UUID requestId, UUID cruiseId, UUID serviceId, UUID supplyAssignmentId,
                                               UUID areaId, UUID terminalId) {
        UUID effectiveTerminal = terminalId;
        if (effectiveTerminal == null && requestId != null && areaId != null) {
            effectiveTerminal = jdbc.queryForList(
                    "SELECT terminal_id FROM \"StaffingActiveArea\" WHERE request_id=? AND area_id=?",
                    UUID.class, requestId, areaId).stream().filter(Objects::nonNull).findFirst().orElse(null);
        }
        if (supplyAssignmentId != null) {
            int updated = jdbc.update("""
                    UPDATE "CruiseSupplyAssignment" a
                    SET area_id=?, terminal_id=?, revision=a.revision+1
                    FROM "ServiceSchedule" ss
                    WHERE a.assignment_id=? AND a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                      AND ss.service_schedule_id=a.service_schedule_id AND ss.service_id=?
                    """, areaId, effectiveTerminal, supplyAssignmentId, cruiseId, serviceId);
            if (updated != 1) {
                throw conflict("STAFFING_SUPPLY_ASSIGNMENT_OUT_OF_SCOPE");
            }
            return;
        }
        // When no explicit supplyAssignmentId is passed:
        // - 0 active assignments: historical / internal service without supply assignment (no-op)
        // - 1 active assignment: single-assignment backward-compatible auto-binding
        // - >1 active assignments: ambiguous service-level placement is rejected per V56 contract
        List<UUID> candidates = jdbc.queryForList("""
                SELECT a.assignment_id
                FROM "CruiseSupplyAssignment" a
                JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                WHERE a.cruise_id=? AND ss.service_id=? AND a.status IN ('DRAFT','CONFIRMED')
                """, UUID.class, cruiseId, serviceId);
        if (candidates.size() > 1) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "STAFFING_SUPPLY_ASSIGNMENT_REQUIRED",
                    "Dịch vụ có nhiều nguồn cung trên chuyến; bắt buộc chỉ định supplyAssignmentId khi gán khu vực/POS.");
        }
        if (candidates.size() == 1) {
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment"
                    SET area_id=?, terminal_id=?, revision=revision+1
                    WHERE assignment_id=?
                    """, areaId, effectiveTerminal, candidates.getFirst());
        }
    }

    private void confirmServiceLocationProposal(UUID cruiseId, UUID serviceId, UUID reviewerId) {
        jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET status='CONFIRMED',
                    reviewed_by=?,
                    review_note=COALESCE(NULLIF(review_note, ''), 'Confirmed via Ship Manager physical placement'),
                    revision=revision+1
                WHERE cruise_id=? AND service_id=? AND status='PENDING' AND requested_by<>?
                """, reviewerId, cruiseId, serviceId, reviewerId);
    }

    private void placeOnShip(UUID id, UUID cruise, UUID area, UUID terminal, UUID service,
                             boolean confirmMove, UUID expectedCurrentAreaId,
                             boolean multipleSupplyAssignments) {
        var placement = jdbc.query("""
                SELECT eligible.ship_id, deck.deck_id
                FROM "StaffingActiveArea" a
                JOIN "StaffingV2EligibleArea" eligible ON eligible.area_id=a.area_id AND eligible.cruise_id=?
                JOIN "ShipModelObject" object ON object.ship_model_object_id=a.area_id AND object.cabin_id IS NULL
                JOIN "Deck" deck ON deck.deck_id=object.deck_id AND deck.ship_id=eligible.ship_id
                WHERE a.request_id=? AND a.area_id=?
                """, (rs, row) -> new PlacementContext(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)),
                cruise, id, area).stream().findFirst()
                .orElseThrow(() -> conflict("STAFFING_POS_PLACEMENT_OUT_OF_SCOPE"));
        if (service != null && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "StaffingPlannedOnboardService" planned
                    JOIN "Service" s USING (service_id)
                    WHERE planned.cruise_id=? AND planned.service_id=? AND s.status='ACTIVE'
                )
                """, Boolean.class, cruise, service))) {
            throw conflict("STAFFING_SERVICE_PLACEMENT_OUT_OF_SCOPE");
        }
        if (terminal == null) throw conflict("STAFFING_AREA_POS_REQUIRED");
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "PosTerminal" WHERE terminal_id=? AND ship_id=? AND enabled
                    AND 'SERVICE_READ'=ANY(permissions))
                """, Boolean.class, terminal, placement.shipId()))) {
            throw conflict("STAFFING_POS_PLACEMENT_OUT_OF_SCOPE");
        }
        posAccess.ensureAreaLinkForPlacement(terminal, area, cruise, confirmMove, expectedCurrentAreaId);
        jdbc.update("""
                UPDATE "StaffingActiveArea" SET terminal_id=NULL
                WHERE request_id=? AND area_id<>? AND terminal_id=?
                """, id, area, terminal);
        jdbc.update("""
                UPDATE "CruiseSupplyAssignment" SET terminal_id=NULL, revision=revision+1
                WHERE cruise_id=? AND area_id IS DISTINCT FROM ? AND terminal_id=? AND status<>'CANCELLED'
                """, cruise, area, terminal);
        jdbc.update("""
                UPDATE "StaffingActiveArea" SET terminal_id=? WHERE request_id=? AND area_id=?
                """, terminal, id, area);
        if (service == null) return;
        deckServices.assign(placement.deckId(), service, placement.shipId());
        pos.enableAreaServiceForPlacement(placement.shipId(), area, service);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingPlannedServicePlacement"
                    WHERE cruise_id=? AND service_id=? AND area_id=? AND terminal_id=?)
                """, Boolean.class, cruise, service, area, terminal))) {
            throw conflict("STAFFING_SERVICE_POS_PERMISSION_REQUIRED");
        }
        if (multipleSupplyAssignments) {
            jdbc.update("""
                    INSERT INTO "StaffingServicePlacement" (request_id,service_id,area_id) VALUES (?,?,?)
                    ON CONFLICT (request_id,service_id) DO NOTHING
                    """, id, service, area);
        } else {
            jdbc.update("""
                    INSERT INTO "StaffingServicePlacement" (request_id,service_id,area_id) VALUES (?,?,?)
                    ON CONFLICT (request_id,service_id) DO UPDATE SET area_id=excluded.area_id
                    """, id, service, area);
        }
    }

    private record ApprovedRequest(String fingerprint, UUID id) {}

    @Transactional(readOnly = true)
    public boolean ready(UUID cruiseId) {
        var approved = jdbc.query("""
                    SELECT req.ship_review_fingerprint, req.request_id
                    FROM "StaffingRequest" req JOIN "Cruise" c USING (cruise_id)
                    WHERE req.cruise_id=? AND req.status='OPS_APPROVED'
                      AND req.workflow_version='V3'
                      AND req.staffing_approved_revision=req.revision
                      AND req.planner_confirmed_by=c.preparation_coordinator_id
                """, (rs, row) -> new ApprovedRequest(rs.getString(1), rs.getObject(2, UUID.class)), cruiseId)
                .stream().findFirst().orElse(null);
        if (approved == null) {
            return false;
        }
        return currentShipReviewer(approved.id()) && insurance.hasCurrentEvidence(cruiseId)
                && v3WorkforceReady(cruiseId)
                && approved.fingerprint() != null
                && approved.fingerprint().equals(validShipPlanFingerprint(approved.id()));
    }

    private boolean v3WorkforceReady(UUID cruiseId) {
        return !com.casms.ship.service.InternalStaffingStage.hasUncoveredWork(jdbc, cruiseId)
                && (workforceService != null
                ? workforceService.workforceReady(cruiseId)
                : CruiseSupplierWorkforceService.isWorkforceReady(jdbc, cruiseId));
    }

    @Transactional(readOnly = true)
    public ReviewDetails reviewDetails(UUID id, CasmsPrincipal actor) {
        Snapshot request = requireDetailedRead(id, actor);
        UUID cruiseId = request.cruiseId();
        var cabins = jdbc.query("""
                SELECT b.cabin_id, b.cabin_number, b.status::text
                FROM "Cruise" c JOIN "Cabin" b USING (ship_id)
                WHERE c.cruise_id=? ORDER BY b.cabin_number, b.cabin_id
                """, (rs, row) -> new CabinReview(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3)), cruiseId);
        ShipReview ship = jdbc.query("""
                SELECT s.ship_id, m.ship_model_id, s.ship_name, s.status::text
                FROM "Cruise" c JOIN "Ship" s USING (ship_id)
                LEFT JOIN "StaffingShipModel" m USING (cruise_id) WHERE c.cruise_id=?
                """, (rs, row) -> new ShipReview(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getString(3), rs.getString(4), cabins), cruiseId).stream().findFirst().orElse(null);
        Map<UUID, List<PosReview>> terminals = new LinkedHashMap<>();
        Map<UUID, List<PosReview>> eligibleTerminals = new LinkedHashMap<>();
        jdbc.query("""
                SELECT p.area_id,p.terminal_id,p.terminal_name FROM "StaffingAreaPos" p
                JOIN "PosTerminal" t USING (terminal_id)
                WHERE p.cruise_id=? AND 'SERVICE_READ'=ANY(t.permissions)
                ORDER BY p.terminal_name,p.terminal_id
                """, rs -> {
                    eligibleTerminals.computeIfAbsent(rs.getObject(1, UUID.class), ignored -> new ArrayList<>())
                            .add(new PosReview(rs.getObject(2, UUID.class), rs.getString(3)));
                }, cruiseId);
        jdbc.query("""
                SELECT a.area_id,t.terminal_id,t.terminal_name FROM "StaffingActiveArea" a
                JOIN "PosTerminal" t USING(terminal_id) WHERE a.request_id=?
                ORDER BY t.terminal_name,t.terminal_id
                """, rs -> {
                    terminals.computeIfAbsent(rs.getObject(1, UUID.class), ignored -> new ArrayList<>())
                            .add(new PosReview(rs.getObject(2, UUID.class), rs.getString(3)));
                }, id);
        var areas = jdbc.query("""
                SELECT a.area_id,a.area_name,ARRAY(
                    SELECT DISTINCT uid FROM (
                        SELECT q.user_id AS uid FROM "StaffingV2QualifiedAssignment" q
                            JOIN "StaffingNeed" n USING(request_id,need_id)
                            WHERE q.request_id=? AND ? AND n.area_id=a.area_id
                        UNION
                        SELECT cs.user_id AS uid FROM "StaffingServiceAssignment" sa
                            JOIN "StaffingServicePlacement" sp USING(request_id,service_id)
                            JOIN "CruiseStaff" cs ON cs.cruise_staff_id=sa.cruise_staff_id AND cs.status='ACTIVE'
                            JOIN "User" u ON u.user_id=cs.user_id AND u.status='ACTIVE'
                            WHERE sa.request_id=? AND ? AND sp.area_id=a.area_id
                    ) staff_in_area ORDER BY uid
                ) FROM "StaffingV2EligibleArea" a WHERE a.cruise_id=? ORDER BY a.area_name,a.area_id
                """, (rs, row) -> new AreaReview(rs.getObject(1, UUID.class), rs.getString(2),
                terminals.getOrDefault(rs.getObject(1, UUID.class), List.of()),
                Arrays.asList((UUID[]) rs.getArray(3).getArray()),
                eligibleTerminals.getOrDefault(rs.getObject(1, UUID.class), List.of())),
                id, !request.shipPlanStale(), id, !request.shipPlanStale(), cruiseId);
        var activities = jdbc.query("""
                SELECT w.window_id, w.kind, w.name, ARRAY(
                    SELECT DISTINCT d.user_id FROM "CruiseStaffDutyWindow" d
                    WHERE d.cruise_id=w.cruise_id AND d.kind=w.kind AND d.window_id=w.window_id
                    ORDER BY d.user_id
                ), COALESCE(oa.required_staff_count, se.required_staff_count, 1)
                FROM "CruiseStaffWorkWindow" w
                LEFT JOIN "OnboardActivity" oa ON w.kind='ONBOARD' AND oa.onboard_activity_id=w.window_id
                LEFT JOIN "ShoreExcursion" se ON w.kind='SHORE' AND se.shore_excursion_id=w.window_id
                WHERE w.cruise_id=? AND w.kind IN ('ONBOARD','SHORE')
                ORDER BY w.starts_at, w.kind, w.window_id
                """, (rs, row) -> new ActivityReview(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), Arrays.asList((UUID[]) rs.getArray(4).getArray()), rs.getInt(5)), cruiseId);
        List<PosReview> terminalOptions = !request.asmProgramWorkflow() ? List.of() : jdbc.query("""
                SELECT t.terminal_id,t.terminal_name,t.terminal_code,t.enabled,t.area_object_id,
                    o.display_name,d.deck_id,d.deck_name,t.permissions
                FROM "Cruise" c JOIN "PosTerminal" t USING (ship_id)
                LEFT JOIN "ShipModelObject" o ON o.ship_model_object_id=t.area_object_id
                LEFT JOIN "Deck" d ON d.deck_id=o.deck_id
                WHERE c.cruise_id=? ORDER BY t.terminal_name,t.terminal_id
                """, (rs, row) -> {
                    UUID areaId = rs.getObject(5, UUID.class);
                    return new PosReview(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            rs.getBoolean(4), areaId, rs.getString(6), rs.getObject(7, UUID.class),
                            rs.getString(8), Arrays.asList((String[]) rs.getArray(9).getArray()),
                            areaId == null ? "UNASSIGNED" : "ASSIGNED");
                }, cruiseId);
        return new ReviewDetails(request, ship, areas, activities, staffRoster(cruiseId, areas, activities),
                terminalOptions, request.asmProgramWorkflow() ? plannedServices(cruiseId, request) : List.of(),
                AREA_POSITIONS.stream().sorted().toList(),
                "PENDING_SHIP_REVIEW".equals(request.status()) && handoffs.canChange(cruiseId),
                validShipPlanFingerprint(id) != null);
    }

    private List<PlannedService> plannedServices(UUID cruiseId, Snapshot request) {
        Map<UUID, List<Placement>> placements = new LinkedHashMap<>();
        jdbc.query("""
                SELECT v.service_id,v.area_id,v.terminal_id FROM "StaffingV2ServicePlacement" v
                JOIN "StaffingRequest" r USING (request_id)
                JOIN "StaffingPlannedServicePlacement" p ON p.cruise_id=r.cruise_id
                    AND p.service_id=v.service_id AND p.area_id=v.area_id AND p.terminal_id=v.terminal_id
                WHERE v.request_id=?
                ORDER BY v.area_id, v.terminal_id
                """, rs -> {
                    placements.computeIfAbsent(rs.getObject(1, UUID.class), ignored -> new ArrayList<>())
                            .add(new Placement(rs.getObject(2, UUID.class), rs.getObject(3, UUID.class)));
                }, request.id());
        Map<UUID, List<Placement>> configured = new LinkedHashMap<>();
        Map<UUID, List<Placement>> eligible = new LinkedHashMap<>();
        jdbc.query("""
                SELECT p.service_id,p.area_id,p.terminal_id,a.terminal_id IS NOT NULL
                FROM "StaffingPlannedServicePlacement" p
                LEFT JOIN "StaffingActiveArea" a
                  ON a.request_id=? AND a.area_id=p.area_id AND a.terminal_id=p.terminal_id
                WHERE p.cruise_id=? ORDER BY p.area_id,p.terminal_id
                """, rs -> {
                    UUID service = rs.getObject(1, UUID.class);
                    var candidate = new Placement(rs.getObject(2, UUID.class), rs.getObject(3, UUID.class));
                    configured.computeIfAbsent(service, ignored -> new ArrayList<>()).add(candidate);
                    if (rs.getBoolean(4)) eligible.computeIfAbsent(service, ignored -> new ArrayList<>()).add(candidate);
                }, request.id(), cruiseId);
        Map<UUID, List<AssignmentOption>> assignmentOptionsByService = new LinkedHashMap<>();
        jdbc.query("""
                SELECT sp.service_id,
                       d.deck_id,
                       COALESCE(d.deck_name, 'Boong ' || d.deck_number) AS deck_name,
                       sa.area_id,
                       sa.area_name,
                       t.terminal_id,
                       t.terminal_name,
                       NOT EXISTS (
                           SELECT 1 FROM "StaffingV2EligibleArea" e
                           WHERE e.cruise_id=sp.cruise_id AND e.area_id=sa.area_id
                       ) AS activity_conflict,
                       (s.status='ACTIVE'
                           AND 'SERVICE_READ'=ANY(policy.permissions)
                           AND 'SERVICE_READ'=ANY(t.permissions)
                           AND (asa.service_id IS NULL OR asa.inherit_permissions OR 'SERVICE_READ'=ANY(asa.permissions))
                           AND (perm.service_id IS NULL OR (perm.enabled
                               AND (perm.inherit_permissions OR 'SERVICE_READ'=ANY(perm.permissions))))
                       ) AS permission_ok,
                       (pta.terminal_id IS NOT NULL AND NOT pta.enabled) AS pos_link_disabled,
                       (asa.service_id IS NOT NULL AND NOT asa.enabled) AS area_service_disabled,
                       (active.area_id IS NOT NULL) AS area_active,
                       (active.terminal_id IS NOT NULL AND active.terminal_id=t.terminal_id) AS area_pos_selected
                FROM "StaffingPlannedOnboardService" sp
                JOIN "Service" s ON s.service_id=sp.service_id
                LEFT JOIN "ServiceOperationPolicy" policy ON policy.service_id=sp.service_id
                JOIN "StaffingServingArea" sa ON sa.cruise_id=sp.cruise_id
                JOIN "ShipModelObject" o ON o.ship_model_object_id=sa.area_id AND o.cabin_id IS NULL
                JOIN "Deck" d ON d.deck_id=o.deck_id AND d.ship_id=sa.ship_id
                JOIN "PosTerminal" t ON t.ship_id=sa.ship_id AND t.enabled
                LEFT JOIN "StaffingActiveArea" active ON active.request_id=? AND active.area_id=sa.area_id
                LEFT JOIN "PosTerminalArea" pta ON pta.terminal_id=t.terminal_id AND pta.area_object_id=sa.area_id
                LEFT JOIN "AreaServiceAssignment" asa ON asa.area_object_id=sa.area_id AND asa.service_id=sp.service_id
                LEFT JOIN "PosAreaServicePermission" perm ON perm.terminal_id=t.terminal_id
                    AND perm.area_object_id=sa.area_id AND perm.service_id=sp.service_id
                WHERE sp.cruise_id=?
                ORDER BY d.deck_number, d.deck_id, sa.area_name, sa.area_id, t.terminal_name, t.terminal_id
                """, rs -> {
                    UUID service = rs.getObject(1, UUID.class);
                    boolean activityConflict = rs.getBoolean(8);
                    boolean permissionOk = rs.getBoolean(9);
                    boolean posLinkDisabled = rs.getBoolean(10);
                    boolean areaServiceDisabled = rs.getBoolean(11);
                    boolean areaActive = rs.getBoolean(12);
                    boolean areaPosSelected = rs.getBoolean(13);
                    List<String> blockers = new ArrayList<>();
                    if (activityConflict) blockers.add("ACTIVITY_AREA_CONFLICT");
                    if (!permissionOk) blockers.add("SERVICE_POS_PERMISSION_REQUIRED");
                    if (posLinkDisabled) blockers.add("POS_AREA_LINK_DISABLED");
                    if (areaServiceDisabled) blockers.add("AREA_SERVICE_DISABLED");
                    boolean hardBlocked = !blockers.isEmpty();
                    List<String> actions = new ArrayList<>();
                    if (!areaActive) {
                        blockers.add("AREA_NOT_ACTIVE");
                        if (!hardBlocked) actions.add("OPEN_AREA");
                    } else if (!areaPosSelected) {
                        blockers.add("AREA_POS_NOT_SELECTED");
                        if (!hardBlocked) actions.add("ASSIGN_AREA_POS");
                    } else if (!hardBlocked) {
                        actions.add("ASSIGN_SERVICE");
                    }
                    assignmentOptionsByService.computeIfAbsent(service, ignored -> new ArrayList<>())
                            .add(new AssignmentOption(
                                    rs.getObject(2, UUID.class), rs.getString(3),
                                    rs.getObject(4, UUID.class), rs.getString(5),
                                    rs.getObject(6, UUID.class), rs.getString(7),
                                    blockers.isEmpty(), List.copyOf(blockers), List.copyOf(actions)));
                }, request.id(), cruiseId);
        record RawSupplyAssignment(
                UUID supplyAssignmentId, UUID scheduleId, UUID serviceId,
                UUID supplierId, String supplierName, UUID offeringId,
                String fulfillmentMode, long assignmentRevision, String status,
                UUID areaId, UUID terminalId,
                UUID inheritedStationId, UUID inheritedAreaId, UUID inheritedTerminalId) {}
        Map<UUID, List<RawSupplyAssignment>> rawSupplyByService = new LinkedHashMap<>();
        jdbc.query("""
                SELECT a.assignment_id, a.service_schedule_id, COALESCE(ss.service_id, a.service_id) AS service_id,
                       a.supplier_id, s.supplier_name, a.offering_id,
                       COALESCE(o.fulfillment_mode, 'SERVICE_ONLY') AS fulfillment_mode,
                       a.revision, a.status,
                       a.area_id, a.terminal_id,
                       a.station_id, st.area_id AS inherited_area_id, st.terminal_id AS inherited_terminal_id
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                LEFT JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                LEFT JOIN "SupplierServiceStation" st
                    ON st.station_id=a.station_id AND st.active AND st.ship_id=c.ship_id
                WHERE a.cruise_id=? AND COALESCE(ss.service_id, a.service_id) IS NOT NULL AND a.status IN ('DRAFT','CONFIRMED')
                ORDER BY COALESCE(ss.service_id, a.service_id), ss.starts_at NULLS LAST, a.assignment_id
                """, rs -> {
                    UUID svcId = rs.getObject(3, UUID.class);
                    rawSupplyByService.computeIfAbsent(svcId, ignored -> new ArrayList<>())
                            .add(new RawSupplyAssignment(
                                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), svcId,
                                    rs.getObject(4, UUID.class), rs.getString(5), rs.getObject(6, UUID.class),
                                    rs.getString(7), rs.getLong(8), rs.getString(9),
                                    rs.getObject(10, UUID.class), rs.getObject(11, UUID.class),
                                    rs.getObject(12, UUID.class), rs.getObject(13, UUID.class),
                                    rs.getObject(14, UUID.class)));
                }, cruiseId);
        return jdbc.query("""
                SELECT service.service_id,service.service_name,ARRAY(
                    SELECT a.area_id FROM "StaffingServingArea" a
                    JOIN "ShipModelObject" o ON o.ship_model_object_id=a.area_id AND o.cabin_id IS NULL
                    JOIN "Deck" d ON d.deck_id=o.deck_id AND d.ship_id=a.ship_id
                    WHERE a.cruise_id=service.cruise_id
                    ORDER BY a.area_id
                ), coalesce(d.deck_name,'Boong ' || d.deck_number), proposal.note, proposal.status,
                CASE
                    WHEN s.status<>'ACTIVE' THEN 'SERVICE_INACTIVE'
                    WHEN NOT EXISTS (SELECT 1 FROM "StaffingShipModel" m WHERE m.cruise_id=c.cruise_id)
                        THEN 'SHIP_MODEL_REQUIRED'
                    WHEN NOT EXISTS (SELECT 1 FROM "DeckServiceAssignment" ds JOIN "Deck" deck USING (deck_id)
                        WHERE deck.ship_id=c.ship_id AND ds.service_id=s.service_id)
                        THEN 'DECK_SERVICE_REQUIRED'
                    WHEN NOT EXISTS (
                        SELECT 1 FROM "StaffingV2EligibleArea" a
                        JOIN "DeckServiceAssignment" ds USING (deck_id)
                        JOIN "AreaServiceAssignment" ass ON ass.area_object_id=a.area_id
                            AND ass.service_id=ds.service_id AND ass.enabled
                        WHERE a.cruise_id=c.cruise_id AND ds.service_id=s.service_id)
                        THEN 'AREA_SERVICE_REQUIRED'
                    WHEN NOT EXISTS (
                        SELECT 1 FROM "StaffingV2EligibleArea" a
                        JOIN "DeckServiceAssignment" ds USING (deck_id)
                        JOIN "AreaServiceAssignment" ass ON ass.area_object_id=a.area_id
                            AND ass.service_id=ds.service_id AND ass.enabled
                        JOIN "StaffingAreaPos" pos ON pos.cruise_id=a.cruise_id AND pos.area_id=a.area_id
                        WHERE a.cruise_id=c.cruise_id AND ds.service_id=s.service_id)
                        THEN 'SERVICE_AREA_POS_REQUIRED'
                    ELSE 'SERVICE_POS_PERMISSION_REQUIRED'
                END AS configuration_blocker,
                CASE WHEN NOT s.requires_staff THEN 0 ELSE GREATEST(1, COALESCE((
                    SELECT MAX(w.required_staff_count) FROM "ServiceSchedule" w
                    WHERE w.cruise_id=service.cruise_id AND w.service_id=service.service_id
                      AND w.cruise_stop_id IS NULL AND w.status<>'CANCELLED'
                ), s.default_required_staff, 1)) END AS required_staff_count, s.can_buy_onboard
                FROM "StaffingPlannedOnboardService" service
                JOIN "Service" s USING (service_id)
                JOIN "Cruise" c ON c.cruise_id=service.cruise_id
                LEFT JOIN ("CruiseServiceLocationRequest" proposal LEFT JOIN "Deck" d USING (deck_id))
                    ON proposal.cruise_id=service.cruise_id AND proposal.service_id=service.service_id
                    AND proposal.status<>'WITHDRAWN'
                    AND (proposal.deck_id IS NULL OR d.ship_id=c.ship_id)
                WHERE service.cruise_id=?
                ORDER BY service.service_name,service.service_id
                """, (rs, row) -> {
                    UUID service = rs.getObject(1, UUID.class);
                    var pairs = eligible.getOrDefault(service, List.of());
                    var configuredPairs = configured.getOrDefault(service, List.of());
                    var options = assignmentOptionsByService.getOrDefault(service, List.of());
                    var areas = pairs.stream().map(Placement::areaId).distinct().toList();
                    boolean hasAssignableOption = options.stream().anyMatch(AssignmentOption::assignable);
                    boolean hasUnlockableOption = options.stream().anyMatch(option -> !option.blockers().isEmpty()
                            && option.blockers().stream().allMatch(b -> "AREA_NOT_ACTIVE".equals(b)
                                    || "AREA_POS_NOT_SELECTED".equals(b)));
                    String blocker = !pairs.isEmpty() || hasAssignableOption ? null
                            : (!configuredPairs.isEmpty() || hasUnlockableOption) ? "ACTIVE_AREA_POS_SELECTION_REQUIRED"
                            : rs.getString(7);
                    var servicePlacements = placements.getOrDefault(service, List.of());
                    var rawAssignments = rawSupplyByService.getOrDefault(service, List.of());
                    Placement singleFallback = rawAssignments.size() == 1 && servicePlacements.size() == 1
                            ? servicePlacements.getFirst() : null;
                    List<SupplyAssignmentPlacement> supplyAssignments = rawAssignments.stream().map(raw -> {
                        UUID effArea = raw.areaId() != null ? raw.areaId()
                                : raw.inheritedAreaId() != null ? raw.inheritedAreaId()
                                : singleFallback != null ? singleFallback.areaId() : null;
                        UUID effTerm = raw.terminalId() != null ? raw.terminalId()
                                : raw.inheritedTerminalId() != null ? raw.inheritedTerminalId()
                                : singleFallback != null ? singleFallback.terminalId() : null;
                        List<String> assignmentBlockers = new ArrayList<>();
                        boolean valid;
                        if (effArea == null) {
                            valid = false;
                            assignmentBlockers.add("ASSIGNMENT_AREA_REQUIRED");
                        } else if (effTerm == null) {
                            valid = false;
                            assignmentBlockers.add("ASSIGNMENT_POS_REQUIRED");
                        } else {
                            boolean inEligible = pairs.stream()
                                    .anyMatch(p -> effArea.equals(p.areaId()) && effTerm.equals(p.terminalId()));
                            boolean inAssignable = options.stream()
                                    .anyMatch(o -> o.assignable() && effArea.equals(o.areaId())
                                            && effTerm.equals(o.terminalId()));
                            valid = inEligible || inAssignable;
                            if (!valid) assignmentBlockers.add("ASSIGNMENT_PLACEMENT_NOT_ELIGIBLE");
                        }
                        return new SupplyAssignmentPlacement(
                                raw.supplyAssignmentId(), raw.scheduleId(), raw.serviceId(),
                                raw.supplierId(), raw.supplierName(), raw.offeringId(),
                                raw.fulfillmentMode(), raw.assignmentRevision(), raw.status(),
                                raw.areaId(), raw.terminalId(),
                                raw.inheritedStationId(), raw.inheritedAreaId(), raw.inheritedTerminalId(),
                                effArea, effTerm, valid, List.copyOf(assignmentBlockers), options);
                    }).toList();
                    return new PlannedService(service, rs.getString(2), areas,
                            servicePlacements,
                            rs.getString(6) == null ? null
                                    : new ServiceProposal(rs.getString(4), rs.getString(5), rs.getString(6)),
                            pairs, configuredPairs, blocker, rs.getInt(8), options, supplyAssignments);
                }, cruiseId);
    }

    private List<StaffReview> staffRoster(
            UUID cruiseId, List<AreaReview> areas, List<ActivityReview> activities) {
        Map<UUID, List<ServiceOption>> services = new LinkedHashMap<>();
        jdbc.query("""
                SELECT cs.user_id, s.service_id, s.service_name
                FROM "CruiseStaff" cs JOIN "CruiseStaffDuty" d USING (cruise_staff_id)
                JOIN "Service" s USING (service_id)
                WHERE cs.cruise_id=? AND cs.status='ACTIVE' AND d.ended_at IS NULL AND s.status='ACTIVE'
                ORDER BY s.service_name, s.service_id
                """, rs -> {
                    services.computeIfAbsent(rs.getObject(1, UUID.class), ignored -> new ArrayList<>())
                            .add(new ServiceOption(rs.getObject(2, UUID.class), rs.getString(3)));
                }, cruiseId);
        return jdbc.query("""
                SELECT cs.user_id, e.full_name, cs.role_in_cruise::text
                FROM "CruiseStaff" cs JOIN "User" u USING (user_id)
                LEFT JOIN "Employee" e USING (user_id)
                WHERE cs.cruise_id=? AND cs.status='ACTIVE' AND u.status='ACTIVE'
                ORDER BY e.full_name NULLS LAST, cs.user_id
                """, (rs, row) -> {
                    UUID userId = rs.getObject(1, UUID.class);
                    return new StaffReview(userId, rs.getString(2), rs.getString(3),
                            services.getOrDefault(userId, List.of()), areas.stream()
                                    .filter(area -> area.staffIds().contains(userId))
                                    .map(area -> new ServiceOption(area.areaId(), area.name())).toList(),
                            activities.stream().filter(activity -> activity.staffIds().contains(userId)).toList());
                }, cruiseId);
    }

    private void decision(UUID id, long revision, String action, CasmsPrincipal actor, String comment) {
        decision(id, revision, action, actor.getUserId(), comment);
    }

    private void decision(UUID id, long revision, String action, UUID actorId, String comment) {
        jdbc.update("""
            INSERT INTO "StaffingDecision" (request_id,revision,action,actor_id,comment)
            VALUES (?,?,?,?,?)
            """, id, revision, action, actorId, comment);
    }

    /** Confirm the preparation request evidence in the same transaction as the coordinator's dossier submission. */
    @Transactional
    public void confirmForPlanSubmission(UUID cruiseId, UUID actorUserId, boolean staffingRequired) {
        UUID requestId = latestActiveRequest(cruiseId);
        if (requestId == null) {
            if (staffingRequired) throw conflict("STAFFING_ASSIGNMENT_REQUIRED");
            return;
        }
        var row = lockRequest(requestId);
        if (!"V3".equals(row.workflowVersion())) {
            throw conflict("STAFFING_WORKFLOW_VERSION_UNSUPPORTED");
        }
        if (!Set.of("SHIP_REVIEWED", "PLANNER_CONFIRMED", "OPS_APPROVED").contains(row.status())) {
            throw conflict("STAFFING_V3_SHIP_REVIEW_REQUIRED");
        }
        if (actorUserId.equals(row.shipReviewer()) || actorUserId.equals(row.ship())) {
            throw conflict("STAFFING_SELF_APPROVAL");
        }
        requireCurrentShipPlan(requestId, row);
        insurance.requireCurrentEvidence(cruiseId);
        requireWorkforceAndProgramReady(cruiseId);
        if ("SHIP_REVIEWED".equals(row.status())) {
            jdbc.update("""
                    UPDATE "StaffingRequest"
                    SET status='PLANNER_CONFIRMED', revision=revision+1, updated_at=now(), planner_confirmed_by=?
                    WHERE request_id=?
                    """, actorUserId, requestId);
            decision(requestId, row.revision() + 1, "PLANNER_CONFIRMED", actorUserId, null);
            notifyNext(requestId, cruiseId, "PLANNER_CONFIRMED");
        }
    }

    private UUID latestActiveRequest(UUID cruiseId) {
        return jdbc.queryForList("""
                SELECT request_id FROM "StaffingRequest"
                WHERE cruise_id=? AND status NOT IN ('CANCELLED','RETURNED')
                ORDER BY requested_at DESC, request_id DESC
                LIMIT 1
                """, UUID.class, cruiseId).stream().findFirst().orElse(null);
    }

    @Transactional
    public void returnForPlanRevision(UUID cruiseId, UUID actorUserId, String reason) {
        UUID requestId = latestActiveRequest(cruiseId);
        if (requestId == null) return;
        var row = lockRequest(requestId);
        if (!"V3".equals(row.workflowVersion())
                || !Set.of("PLANNER_CONFIRMED", "OPS_APPROVED").contains(row.status())) {
            return;
        }
        jdbc.update("""
                UPDATE "StaffingRequest"
                SET status='SHIP_REVIEWED',
                    revision=revision+1, updated_at=now(),
                    ship_confirmed_by=NULL, planner_confirmed_by=NULL,
                    ops_approved_by=NULL, staffing_approved_revision=NULL
                WHERE request_id=?
                """, requestId);
        decision(requestId, row.revision() + 1, "OPS_RETURN_CRM", actorUserId, reason);
        notifyNext(requestId, cruiseId, "SHIP_REVIEWED");
    }

    public boolean usesAssignedPlanRecipients(UUID cruiseId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM "StaffingRequest" WHERE cruise_id=? AND workflow_version='V3'
                    AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId));
    }

    public void requireSelectedPlanReviewer(UUID cruiseId, UUID actorUserId) {
        if (usesAssignedPlanRecipients(cruiseId)
                && !hasSelectedManager(cruiseId, actorUserId, Role.OPERATIONS_MANAGER)) {
            throw forbidden("STAFFING_OPS_SCOPE_FORBIDDEN");
        }
    }

    /** Record the staffing decision in the same transaction as OPS approval of the dossier. */
    @Transactional
    public UUID approveForPlanReview(UUID cruiseId, UUID actorUserId, String reason) {
        if (actorUserId == null) {
            throw forbidden("AUTH_REQUIRED");
        }
        UUID requestId = latestActiveRequest(cruiseId);
        if (requestId == null) {
            return null;
        }
        ReviewState row = lockRequest(requestId);
        if (!"V3".equals(row.workflowVersion())) {
            throw conflict("STAFFING_WORKFLOW_VERSION_UNSUPPORTED");
        }
        requireSelectedPlanReviewer(cruiseId, actorUserId);
        insurance.requireCurrentEvidence(cruiseId);
        if ("OPS_APPROVED".equals(row.status())) {
            requireCurrentShipPlan(requestId, row);
            return requestId;
        }
        if (!"PLANNER_CONFIRMED".equals(row.status())) {
            throw conflict("STAFFING_PLANNER_CONFIRMATION_REQUIRED");
        }
        if (actorUserId.equals(row.requester())
                || actorUserId.equals(row.shipReviewer())
                || actorUserId.equals(row.ship())
                || actorUserId.equals(row.planner())) {
            throw conflict("STAFFING_SELF_APPROVAL");
        }
        requireCurrentShipPlan(requestId, row);
        requireWorkforceAndProgramReady(cruiseId);
        jdbc.update("""
                UPDATE "StaffingRequest"
                SET status='OPS_APPROVED',
                    revision=revision+1,
                    updated_at=now(),
                    ops_approved_by=?,
                    staffing_approved_revision=revision+1
                WHERE request_id=?
                """, actorUserId, requestId);
        decision(requestId, row.revision() + 1, "OPS_APPROVED", actorUserId, reason);
        notifyNext(requestId, cruiseId, "OPS_APPROVED");
        return requestId;
    }

    private void requireWorkforceAndProgramReady(UUID cruiseId) {
        if (workforceService == null || programPolicy == null) {
            throw new IllegalStateException(
                    "Không thể phê duyệt hoặc xác nhận hồ sơ vì dịch vụ kiểm tra điều kiện nhân lực hoặc nguồn cung chưa sẵn sàng.");
        }
        List<String> workforceBlockers = workforceService.readinessBlockers(cruiseId);
        if (!workforceBlockers.isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CRUISE_WORKFORCE_INCOMPLETE",
                    "Điều kiện nhân lực nhà cung cấp hoặc nhân sự quản lý nội bộ chưa đầy đủ: "
                            + String.join(", ", workforceBlockers),
                    Map.of("blockers", workforceBlockers));
        }
        if (com.casms.ship.service.InternalStaffingStage.hasUncoveredWork(jdbc, cruiseId)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,"STAFF_INTERNAL_ASSIGNMENT_INCOMPLETE",
                    "Chưa phân công đủ nhân sự nội bộ theo khung vận hành.");
        }
        var supplyIssues = programPolicy.v3CommercialSupplyIssues(cruiseId);
        if (!supplyIssues.isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "V3_PROGRAM_SUPPLY_INCOMPLETE",
                    "Nguồn cung hoạt động, dịch vụ hoặc điều kiện thực hiện nội bộ chưa hoàn tất.",
                    Map.of("issues", supplyIssues));
        }
    }
}
