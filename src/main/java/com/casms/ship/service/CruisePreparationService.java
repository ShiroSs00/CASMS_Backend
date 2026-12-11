package com.casms.ship.service;

import com.casms.staffing.AssignedCruiseManagers;
import com.casms.staffing.StaffingWorkflowService;

import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.repository.UserRepository;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import com.casms.ship.dto.request.CruisePreparationConfirmRequest;
import com.casms.ship.dto.request.CruisePreparationReturnRequest;
import com.casms.ship.dto.request.CruisePreparationSubmitRequest;
import com.casms.ship.dto.response.CruisePreparationResponse;
import com.casms.ship.dto.response.CruisePreparationSectionResponse;
import com.casms.ship.dto.response.CruisePreparationSectionResponse.PreparationCheckItemDto;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruisePreparationSection;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.*;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.*;
import com.casms.identity.enums.UserStatus;
import com.fasterxml.jackson.core.JsonProcessingException;

@Slf4j
@Service
@RequiredArgsConstructor
public class CruisePreparationService {

    private final CruiseRepository cruiseRepository;
    private final CruisePreparationSectionRepository preparationSectionRepository;
    private final CruiseStaffRepository cruiseStaffRepository;
    private final StaffingWorkflowService staffingWorkflow;
    private final DeckRepository deckRepository;
    private final CabinRepository cabinRepository;
    private final ShoreExcursionRepository shoreExcursionRepository;
    private final OnboardActivityRepository onboardActivityRepository;
    private final UserRepository userRepository;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ItineraryProgramPolicy programPolicy;

    private CasmsPrincipal currentActor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof CasmsPrincipal p ? p : null;
    }

    private boolean permitted(CasmsPrincipal actor, boolean submit) {
        return actor != null
                && actor.hasRole(
                        submit
                                ? Role.CRUISE_MANAGER
                                : Role.OPERATIONS_MANAGER)
                && actor.hasAuthority(
                        submit ? "CRUISE_PREPARATION_SUBMIT" : "CRUISE_PREPARATION_CONFIRM");
    }

    private boolean submissionScope(Cruise cruise, CasmsPrincipal actor) {
        return permitted(actor, true)
                && cruise.getPreparationCoordinator() != null
                && actor.getUserId().equals(cruise.getPreparationCoordinator().getUserId());
    }

    private boolean sectionSubmissionScope(Cruise cruise, String sectionCode, CasmsPrincipal actor) {
        if (actor == null || !actor.hasAuthority("CRUISE_PREPARATION_SUBMIT")) return false;
        return switch (sectionCode) {
            case "HOTEL_CABIN", "ENTERTAINMENT_SHORE" -> submissionScope(cruise, actor);
            case "TECHNICAL_NAUTICAL" -> actor.hasRole(Role.SHIP_MANAGER)
                    && Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM "Cruise" c WHERE c.cruise_id=? AND %s)
                    """.formatted(ShipManagementScope.exists("c.ship_id", "manager.user_id=?")),
                    Boolean.class, cruise.getCruiseId(), actor.getUserId()));
            case "SAFETY_CREW" -> submissionScope(cruise, actor);
            default -> false;
        };
    }

    private static final Set<String> SUBMITTABLE = Set.of("NOT_STARTED", "IN_PROGRESS", "RETURNED", "REJECTED", "STALE");

    private String submissionBlockReason(CruisePreparationSection section) {
        if (!SUBMITTABLE.contains(section.getStatus())) return null;
        var actor = currentActor();
        if (actor == null || !actor.hasAuthority("CRUISE_PREPARATION_SUBMIT")) return "SUBMIT_PERMISSION_REQUIRED";
        String role = sectionSubmitterRole(section.getSectionCode());
        if (!actor.hasRole(Role.valueOf(role))) return "SECTION_SUBMITTER_ROLE_REQUIRED";
        if (sectionSubmissionScope(section.getCruise(), section.getSectionCode(), actor)) return null;
        return switch (section.getSectionCode()) {
            case "TECHNICAL_NAUTICAL" -> "ASSIGNED_SHIP_MANAGER_REQUIRED";
            default -> "PREPARATION_COORDINATOR_REQUIRED";
        };
    }

    private List<String> allowedActions(
            CruisePreparationSection section, List<PreparationCheckItemDto> checks) {
        var actor = currentActor();
        var actions = new ArrayList<String>();
        if (sectionSubmissionScope(section.getCruise(), section.getSectionCode(), actor)
                && SUBMITTABLE.contains(section.getStatus()))
            actions.add("SUBMIT");
        if (permitted(actor, false)) {
            if ("SUBMITTED".equals(section.getStatus())
                    && !actor.getUserId().equals(section.getSubmittedByUserId())
                    && checks.stream()
                            .noneMatch(i -> Boolean.TRUE.equals(i.getRequired()) && !i.isReady()))
                actions.add("CONFIRM");
            if (Set.of("SUBMITTED", "CONFIRMED").contains(section.getStatus())
                    && !actor.getUserId().equals(section.getSubmittedByUserId()))
                actions.add("RETURN");
            if ("SUBMITTED".equals(section.getStatus())
                    && !actor.getUserId().equals(section.getSubmittedByUserId()))
                actions.add("REJECT");
        }
        return actions;
    }

    private Cruise lockedCruise(UUID id) {
        return cruiseRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", id));
    }

    private static final String BUDGET_SECTION = "OPERATING_BUDGET";
    private record BudgetReview(long revision, String status, UUID submittedBy, String reason) {}

    public enum BudgetDecision { APPROVE, REJECT }

    public enum ForecastMode {
        AUTO, MANUAL, LEGACY_UNSPECIFIED;

        public static ForecastMode parse(String raw, ForecastMode fallback) {
            if (raw == null || raw.isBlank()) return fallback;
            try {
                return ForecastMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return fallback;
            }
        }
    }

    public record BusinessCostCategory(
            String code,
            String labelVi,
            BigDecimal amountVnd,
            BigDecimal fixedVnd,
            BigDecimal variableVnd,
            long items,
            String dataStatus,
            List<String> detailGroups) {}

    public record OperatingBudget(
            Long revision,
            String amountVnd,
            boolean canEdit,
            long reviewRevision,
            String status,
            String rejectionReason,
            ForecastMode mode,
            String recommendedAmountVnd,
            String manualAmountVnd,
            String effectiveAmountVnd,
            String projectedCostVnd,
            BigDecimal contingencyPct,
            String basisStatus,
            String basisDescription,
            boolean canResetToAuto,
            List<String> warnings) {
        public OperatingBudget(Long revision, String amountVnd, boolean canEdit,
                long reviewRevision, String status, String rejectionReason) {
            this(revision, amountVnd, canEdit, reviewRevision, status, rejectionReason,
                    amountVnd != null ? ForecastMode.MANUAL : ForecastMode.AUTO,
                    null, amountVnd, amountVnd, null, BigDecimal.ZERO,
                    "INSUFFICIENT_DATA", null, false, List.of());
        }
    }

    public record SubmittedBudget(UUID cruiseId, String cruiseCode, String cruiseName,
            String amountVnd, String status, long reviewRevision, String reason,
            String submittedByName, boolean canReview) {}

    public record BudgetEvent(UUID eventId, String action, Instant occurredAt, String actorName,
            String reason, String amountVnd, String status) {}

    @Transactional(readOnly = true)
    public List<BudgetEvent> operatingBudgetHistory(UUID cruiseId, CasmsPrincipal actor) {
        if (!permitted(actor, false))
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_ACTION_FORBIDDEN",
                    "Chỉ người có quyền xét duyệt ngân sách được xem lịch sử.");
        operatingBudget(cruiseId, actor); // Reuse the independent, submitted-budget object scope.
        return jdbc.query("""
                SELECT p.event_id,p.action,p.occurred_at,p.reason,
                       p.snapshot->>'amountVnd' AS amount_vnd,p.snapshot->>'status' AS budget_status,
                       COALESCE(NULLIF(e.full_name,''),u.username) AS actor_name
                FROM "CruisePreparationEvent" p
                LEFT JOIN "User" u ON u.user_id=p.actor_id
                LEFT JOIN "Employee" e ON e.user_id=p.actor_id
                WHERE p.cruise_id=? AND p.section_code=?
                ORDER BY p.occurred_at DESC,p.event_id
                """, (rs,i) -> new BudgetEvent(rs.getObject("event_id",UUID.class),
                        rs.getString("action"),rs.getTimestamp("occurred_at").toInstant(),
                        rs.getString("actor_name"),rs.getString("reason"),rs.getString("amount_vnd"),
                        rs.getString("budget_status")),cruiseId,BUDGET_SECTION);
    }

    @Transactional(readOnly = true)
    public List<SubmittedBudget> operatingBudgetReviews(CasmsPrincipal actor) {
        if (!permitted(actor, false))
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_ACTION_FORBIDDEN",
                    "Chỉ người có quyền xét duyệt ngân sách được xem hàng chờ.");
        // Budget submission has its own scope and must not depend on plan submission.
        return jdbc.query("""
                SELECT c.cruise_id,c.cruise_code,c.cruise_name,c.operating_budget_vnd,
                       r.status,r.revision,r.reason,COALESCE(NULLIF(e.full_name,''),u.username) AS submitter_name,
                       false AS can_review
                FROM "CruiseOperatingBudgetReview" r JOIN "Cruise" c USING(cruise_id)
                LEFT JOIN "User" u ON u.user_id=r.submitted_by
                LEFT JOIN "Employee" e ON e.user_id=r.submitted_by
                WHERE r.revision>0 AND r.submitted_by IS NOT NULL
                ORDER BY CASE WHEN r.status='SUBMITTED' THEN 0 ELSE 1 END,c.cruise_code
                """, (rs, i) -> new SubmittedBudget(rs.getObject("cruise_id", UUID.class),
                        rs.getString("cruise_code"), rs.getString("cruise_name"),
                        rs.getBigDecimal("operating_budget_vnd") == null ? null
                                : rs.getBigDecimal("operating_budget_vnd").toPlainString(),
                        rs.getString("status"), rs.getLong("revision"), rs.getString("reason"),
                        rs.getString("submitter_name"), rs.getBoolean("can_review")));
    }

    private BudgetReview budgetReview(UUID cruiseId) {
        return jdbc.query("""
                SELECT revision,status,submitted_by,reason FROM "CruiseOperatingBudgetReview"
                WHERE cruise_id=?
                """, (rs, i) -> new BudgetReview(rs.getLong(1), rs.getString(2),
                        rs.getObject(3, UUID.class), rs.getString(4)), cruiseId)
                .stream().findFirst().orElse(new BudgetReview(0L, "DRAFT", null, null));
    }

    private boolean canEditOperatingBudget(Cruise cruise, CasmsPrincipal actor, BudgetReview review) {
        return submissionScope(cruise, actor) && "DRAFT".equals(cruise.getStatus().name())
                && Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED").contains(review.status());
    }

    private BudgetReview planReview(UUID cruiseId) {
        return jdbc.query("SELECT revision,status,submitted_by,reason FROM \"CruisePlanReview\" WHERE cruise_id=?",
                (rs, i) -> new BudgetReview(rs.getLong(1), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4)), cruiseId)
                .stream().findFirst().orElse(new BudgetReview(0L, "DRAFT", null, null));
    }

    private record BudgetResolution(
            ForecastMode mode,
            BigDecimal recommendedVnd,
            BigDecimal manualVnd,
            BigDecimal effectiveVnd,
            BigDecimal projectedCostVnd,
            BigDecimal contingencyPct,
            String basisStatus,
            String basisDescription,
            List<String> warnings) {}

    private BudgetResolution resolveOperatingBudget(
            ForecastMode mode,
            BigDecimal manualBudgetVnd,
            BigDecimal contingencyPct,
            UnifiedCostAggregation agg) {
        BigDecimal pct = contingencyPct != null && contingencyPct.signum() >= 0 ? contingencyPct : BigDecimal.ZERO;
        BigDecimal totalCost = agg.groups().isEmpty() ? null : agg.totalCostVnd();
        BigDecimal recommended = null;
        String basisStatus = "INSUFFICIENT_DATA";
        String basisDescription = "Chưa đủ dữ liệu chi phí hợp lệ để đề xuất ngân sách vận hành.";
        if (totalCost != null && totalCost.signum() > 0) {
            BigDecimal multiplier = BigDecimal.ONE.add(
                    pct.divide(BigDecimal.valueOf(100), 6, java.math.RoundingMode.HALF_UP));
            recommended = totalCost.multiply(multiplier).setScale(0, java.math.RoundingMode.CEILING);
            basisStatus = agg.incomplete() ? "PRELIMINARY" : "COMPLETE_BASIS";
            basisDescription = pct.signum() > 0
                    ? "Theo tổng chi phí dự toán hợp lệ cộng khoản dự phòng " + pct.stripTrailingZeros().toPlainString() + "% đã thiết lập"
                    : (agg.incomplete()
                            ? "Ngân sách sơ bộ theo chi phí hợp lệ hiện có (một số nguồn cung đang hoàn thiện)"
                            : "Theo tổng chi phí dự toán hợp lệ (chưa thiết lập khoản dự phòng bổ sung)");
        }
        BigDecimal manual = mode == ForecastMode.MANUAL ? manualBudgetVnd : null;
        BigDecimal effective = mode == ForecastMode.MANUAL ? manual : recommended;
        List<String> warnings = new ArrayList<>();
        if (effective != null && totalCost != null && totalCost.compareTo(effective) > 0) {
            warnings.add("COST_EXCEEDS_OPERATING_BUDGET");
        }
        return new BudgetResolution(
                mode, recommended, manual, effective, totalCost, pct, basisStatus, basisDescription, List.copyOf(warnings));
    }

    @Transactional(readOnly = true)
    public BigDecimal effectiveOperatingBudgetVnd(UUID cruiseId) {
        Cruise cruise = cruiseRepository.findById(cruiseId).orElse(null);
        if (cruise == null) return null;
        ForecastMode mode = ForecastMode.parse(
                cruise.getOperatingBudgetMode(),
                cruise.getOperatingBudgetVnd() != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
        if (mode == ForecastMode.MANUAL) {
            return cruise.getOperatingBudgetVnd();
        }
        UnifiedCostAggregation agg = aggregateCruiseCostsVnd(cruiseId, cruise.getExpectedPassengerCount());
        return resolveOperatingBudget(mode, cruise.getOperatingBudgetVnd(), cruise.getOperatingBudgetContingencyPct(), agg)
                .effectiveVnd();
    }

    private OperatingBudget budgetView(Cruise cruise, CasmsPrincipal actor, BudgetReview review) {
        boolean canEdit = canEditOperatingBudget(cruise, actor, review);
        ForecastMode mode = ForecastMode.parse(
                cruise.getOperatingBudgetMode(),
                cruise.getOperatingBudgetVnd() != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
        UnifiedCostAggregation agg = aggregateCruiseCostsVnd(cruise.getCruiseId(), cruise.getExpectedPassengerCount());
        BudgetResolution res = resolveOperatingBudget(
                mode, cruise.getOperatingBudgetVnd(), cruise.getOperatingBudgetContingencyPct(), agg);
        String effectiveText = res.effectiveVnd() == null ? null : res.effectiveVnd().toPlainString();
        return new OperatingBudget(
                cruise.getRevision(),
                effectiveText,
                canEdit,
                review.revision(),
                review.status(),
                review.reason(),
                res.mode(),
                res.recommendedVnd() == null ? null : res.recommendedVnd().toPlainString(),
                res.manualVnd() == null ? null : res.manualVnd().toPlainString(),
                effectiveText,
                res.projectedCostVnd() == null ? null : res.projectedCostVnd().toPlainString(),
                res.contingencyPct(),
                res.basisStatus(),
                res.basisDescription(),
                canEdit && res.mode() == ForecastMode.MANUAL,
                res.warnings());
    }

    @Transactional(readOnly = true)
    public OperatingBudget operatingBudget(UUID cruiseId, CasmsPrincipal actor) {
        Cruise cruise = cruiseRepository.findById(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
        var review = budgetReview(cruiseId);
        if (!submissionScope(cruise, actor) && !(permitted(actor, false) && (review.revision() > 0 || planReview(cruiseId).revision() > 0))) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_SCOPE_FORBIDDEN",
                    "Ngân sách chỉ hiển thị cho người phụ trách tour.");
        }
        return budgetView(cruise, actor, planReview(cruiseId));
    }

    public enum CostBasis { FIXED, VARIABLE }

    public record CostLine(UUID lineKey, int revision, String ownerRole, String category,
                           String description, String unit, CostBasis basis, BigDecimal quantity,
                           BigDecimal unitCost, BigDecimal estimatedVnd, String status,
                           String estimateBasis, String changeReason) {}

    private static final String COST_COLUMNS = """
            line_key, revision, owner_role, category, description, unit, basis, quantity,
            unit_cost, estimated_vnd, status, estimate_basis, change_reason
            """;

    private CostLine costLine(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new CostLine(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6), CostBasis.valueOf(rs.getString(7)), rs.getBigDecimal(8),
                rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getString(11), rs.getString(12), rs.getString(13));
    }

    @Transactional(readOnly = true)
    public List<CostLine> costLines(UUID cruiseId, CasmsPrincipal actor) {
        operatingBudget(cruiseId, actor);
        return jdbc.query("SELECT DISTINCT ON (line_key) " + COST_COLUMNS
                + " FROM \"CruiseCostLine\" WHERE cruise_id=? ORDER BY line_key, revision DESC",
                this::costLine, cruiseId);
    }

    @Transactional
    public CostLine saveCostLine(UUID cruiseId, CostLine input, CasmsPrincipal actor) {
        Cruise cruise = lockedCruise(cruiseId);
        if (!canEditOperatingBudget(cruise, actor, planReview(cruiseId))) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_BUDGET_EDIT_FORBIDDEN",
                    "Chỉ người phụ trách được cập nhật dự toán trong giai đoạn chuẩn bị.");
        }
        UUID key = input.lineKey() == null ? UUID.randomUUID() : input.lineKey();
        int revision = 1;
        if (input.lineKey() == null) {
            if (input.revision() != 0) throw staleCostLine();
        } else {
            CostLine current = jdbc.query("SELECT " + COST_COLUMNS
                    + " FROM \"CruiseCostLine\" WHERE cruise_id=? AND line_key=? ORDER BY revision DESC LIMIT 1",
                    this::costLine, cruiseId, key).stream().findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("CruiseCostLine", key));
            if (input.revision() != current.revision() || !"DRAFT".equals(current.status())) throw staleCostLine();
            if (!"CRUISE_MANAGER".equals(current.ownerRole())) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "COST_LINE_OWNER_FORBIDDEN",
                        "Dòng chi phí thuộc bộ phận khác.");
            }
            if (input.changeReason() == null || input.changeReason().isBlank()) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "COST_LINE_REASON_REQUIRED",
                        "Cần lý do khi điều chỉnh dự toán.");
            }
            jdbc.update("""
                    UPDATE "CruiseCostLine" SET status='SUPERSEDED'
                    WHERE cruise_id=? AND line_key=? AND revision=?
                    """, cruiseId, key, current.revision());
            revision = current.revision() + 1;
        }
        return jdbc.queryForObject("""
                INSERT INTO "CruiseCostLine" (cruise_id,line_key,revision,owner_role,category,description,
                    unit,basis,quantity,unit_cost,estimate_basis,change_reason,actor_id)
                VALUES (?,?,?,'CRUISE_MANAGER',?,?,?,?,?,?,?,?,?)
                RETURNING
                """ + COST_COLUMNS, this::costLine, cruiseId, key, revision, input.category(),
                input.description(), input.unit(), input.basis().name(), input.quantity(), input.unitCost(),
                input.estimateBasis(), input.changeReason(), actor.getUserId());
    }

    private BusinessException staleCostLine() {
        return new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                "Phiên bản dự toán đã thay đổi hoặc không còn ở trạng thái chỉnh sửa.");
    }

    public record PackagePriceOption(
            UUID packageId, String packageCode, String packageName,
            BigDecimal netPriceVnd, String status) {}

    public record ForecastAssumption(
            long revision,
            Integer minimumOperationalPassengers,
            BigDecimal forecastNetFareVnd,
            BigDecimal forecastAncillaryNetVnd,
            String assumptionNote,
            Map<String, Integer> forecastRoomsByType,
            Integer forecastPackageCount,
            BigDecimal forecastPackageNetVnd,
            BigDecimal forecastAvgOccupancy,
            BigDecimal derivedAvgOccupancy,
            Integer suggestedPackageCount,
            List<PackagePriceOption> packageOptions,
            List<String> blockers,
            ForecastMode roomMixMode,
            ForecastMode packageForecastMode,
            ForecastMode minPassengersMode,
            UUID forecastPackageId,
            Map<String, Integer> recommendedRoomsByType,
            Map<String, Integer> effectiveRoomsByType,
            String roomMixBasis,
            Integer recommendedPackageCount,
            BigDecimal recommendedPackageNetVnd,
            UUID recommendedPackageId,
            Integer effectivePackageCount,
            BigDecimal effectivePackageNetVnd,
            String packageForecastBasis,
            Integer recommendedMinimumOperationalPassengers,
            Integer effectiveMinimumOperationalPassengers,
            String minPassengersBasis,
            boolean canEdit,
            List<String> warnings) {

        public ForecastAssumption(long revision, Integer minimumOperationalPassengers,
                                  BigDecimal forecastNetFareVnd, BigDecimal forecastAncillaryNetVnd,
                                  String assumptionNote,
                                  Map<String, Integer> forecastRoomsByType,
                                  Integer forecastPackageCount,
                                  BigDecimal forecastPackageNetVnd,
                                  BigDecimal forecastAvgOccupancy,
                                  BigDecimal derivedAvgOccupancy,
                                  Integer suggestedPackageCount,
                                  List<PackagePriceOption> packageOptions,
                                  List<String> blockers) {
            this(revision, minimumOperationalPassengers, forecastNetFareVnd, forecastAncillaryNetVnd,
                    assumptionNote, forecastRoomsByType, forecastPackageCount, forecastPackageNetVnd,
                    forecastAvgOccupancy, derivedAvgOccupancy, suggestedPackageCount, packageOptions, blockers,
                    forecastRoomsByType != null ? ForecastMode.MANUAL : ForecastMode.AUTO,
                    (forecastPackageCount != null || forecastPackageNetVnd != null) ? ForecastMode.MANUAL : ForecastMode.AUTO,
                    minimumOperationalPassengers != null ? ForecastMode.MANUAL : ForecastMode.AUTO,
                    null, null, forecastRoomsByType, null,
                    null, null, null, forecastPackageCount, forecastPackageNetVnd, null,
                    null, minimumOperationalPassengers, null, false, List.of());
        }

        public ForecastAssumption(long revision, Integer minimumOperationalPassengers,
                                  BigDecimal forecastNetFareVnd, BigDecimal forecastAncillaryNetVnd,
                                  String assumptionNote,
                                  Map<String, Integer> forecastRoomsByType,
                                  Integer forecastPackageCount,
                                  BigDecimal forecastPackageNetVnd,
                                  BigDecimal forecastAvgOccupancy) {
            this(revision, minimumOperationalPassengers, forecastNetFareVnd, forecastAncillaryNetVnd,
                    assumptionNote, forecastRoomsByType, forecastPackageCount, forecastPackageNetVnd,
                    forecastAvgOccupancy, forecastAvgOccupancy, null, List.of(), List.of());
        }

        public ForecastAssumption(long revision, Integer minimumOperationalPassengers,
                                  BigDecimal forecastNetFareVnd, BigDecimal forecastAncillaryNetVnd,
                                  String assumptionNote) {
            this(revision, minimumOperationalPassengers, forecastNetFareVnd, forecastAncillaryNetVnd,
                    assumptionNote, null, null, null, null, null, null, List.of(), List.of());
        }
    }

    record CabinTypeForecastLimit(
            String cabinType, int physicalRooms, int availableRooms, int doubleRooms, int minOcc1Rooms) {
        int maxCapacityFor(int plannedRooms) {
            return plannedRooms + Math.min(plannedRooms, doubleRooms);
        }

        int minOccupancyFor(int plannedRooms) {
            return plannedRooms + Math.max(0, plannedRooms - minOcc1Rooms);
        }
    }

    record RoomMixEvaluation(
            Map<String, Integer> normalizedRooms,
            int totalPlannedRooms,
            int totalMaxCapacity,
            int totalMinOccupancy,
            BigDecimal derivedAvgOccupancy,
            Integer suggestedPackageCount,
            List<String> blockers) {
        boolean valid() {
            return blockers.isEmpty();
        }
    }

    private static final List<String> CABIN_TYPE_ORDER = List.of("INTERIOR", "OCEAN_VIEW", "BALCONY", "SUITE");
    private static final Set<String> VALID_CABIN_TYPES = Set.of("INTERIOR", "OCEAN_VIEW", "BALCONY", "SUITE");
    private static final String BREAK_EVEN_NOTE =
            "Điểm hòa vốn ước tính dựa trên giả định chi phí biến đổi tuyến tính theo số khách; khác với ngưỡng khách tối thiểu vận hành (minimumOperationalPassengers).";

    record RoomMixRecommendation(
            Map<String, Integer> roomsByType,
            RoomMixEvaluation evaluation,
            String basis,
            List<String> blockers) {
        boolean available() {
            return roomsByType != null && !roomsByType.isEmpty() && evaluation != null && evaluation.valid();
        }
    }

    /**
     * ECO-R2-BE-02: Deterministic automatic cabin mix recommendation.
     * Minimizes feasible room count within real single/double cabin capacity and minimum occupancy,
     * distributes proportionally to available cabin inventory with stable tie-breaking,
     * and validates via canonical evaluateRoomMix(). Never mutates inventory or creates holds.
     */
    RoomMixRecommendation recommendRoomMix(
            Map<String, CabinTypeForecastLimit> limits,
            Integer expectedPassengers) {
        if (expectedPassengers == null || expectedPassengers <= 0) {
            return new RoomMixRecommendation(null, null, "MISSING_EXPECTED_PASSENGERS",
                    List.of("FORECAST_EXPECTED_PASSENGERS_REQUIRED"));
        }
        if (limits == null || limits.isEmpty()) {
            return new RoomMixRecommendation(null, null, "NO_AVAILABLE_CABINS",
                    List.of("FORECAST_NO_AVAILABLE_CABINS"));
        }
        List<CabinTypeForecastLimit> activeTypes = new ArrayList<>();
        int totalAvailable = 0;
        int totalDoubles = 0;
        int totalMaxCap = 0;
        for (String ct : CABIN_TYPE_ORDER) {
            CabinTypeForecastLimit lim = limits.get(ct);
            if (lim != null && lim.availableRooms() > 0) {
                activeTypes.add(lim);
                totalAvailable += lim.availableRooms();
                totalDoubles += lim.doubleRooms();
                totalMaxCap += lim.maxCapacityFor(lim.availableRooms());
            }
        }
        if (totalAvailable == 0) {
            return new RoomMixRecommendation(null, null, "NO_AVAILABLE_CABINS",
                    List.of("FORECAST_NO_AVAILABLE_CABINS"));
        }
        if (expectedPassengers > totalMaxCap) {
            return new RoomMixRecommendation(null, null, "CAPACITY_INSUFFICIENT",
                    List.of("FORECAST_CAPACITY_INSUFFICIENT"));
        }

        int minRoomsNeeded = expectedPassengers <= 2 * totalDoubles
                ? (expectedPassengers + 1) / 2
                : totalDoubles + (expectedPassengers - 2 * totalDoubles);
        int maxRoomsAllowed = Math.min(expectedPassengers, totalAvailable);

        List<String> lastBlockers = List.of("FORECAST_CAPACITY_INSUFFICIENT");
        for (int targetR = Math.max(1, minRoomsNeeded); targetR <= maxRoomsAllowed; targetR++) {
            Map<String, Integer> alloc = allocateProportionalRooms(activeTypes, totalAvailable, targetR);
            // Adjust for capacity if needed (shift from single-only surplus to available double slots)
            adjustForCapacityAndMinOccupancy(alloc, activeTypes, expectedPassengers);
            RoomMixEvaluation eval = evaluateRoomMix(alloc, limits, expectedPassengers);
            if (eval.valid()) {
                return new RoomMixRecommendation(
                        Map.copyOf(eval.normalizedRooms()),
                        eval,
                        "INVENTORY_PROPORTIONAL_MIN_ROOMS",
                        List.of());
            }
            lastBlockers = eval.blockers();
        }
        return new RoomMixRecommendation(null, null, "NO_FEASIBLE_ALLOCATION", lastBlockers);
    }

    private Map<String, Integer> allocateProportionalRooms(
            List<CabinTypeForecastLimit> activeTypes, int totalAvailable, int targetR) {
        Map<String, Integer> alloc = new LinkedHashMap<>();
        double[] remainders = new double[activeTypes.size()];
        int assigned = 0;
        for (int i = 0; i < activeTypes.size(); i++) {
            CabinTypeForecastLimit lim = activeTypes.get(i);
            double ideal = ((double) targetR * lim.availableRooms()) / totalAvailable;
            int base = Math.min(lim.availableRooms(), (int) Math.floor(ideal));
            alloc.put(lim.cabinType(), base);
            remainders[i] = ideal - base;
            assigned += base;
        }
        while (assigned < targetR) {
            int bestIdx = -1;
            double bestRem = -1.0;
            for (int i = 0; i < activeTypes.size(); i++) {
                CabinTypeForecastLimit lim = activeTypes.get(i);
                int cur = alloc.get(lim.cabinType());
                if (cur >= lim.availableRooms()) continue;
                if (bestIdx == -1 || remainders[i] > bestRem + 1e-12) {
                    bestIdx = i;
                    bestRem = remainders[i];
                }
            }
            if (bestIdx == -1) break;
            String ct = activeTypes.get(bestIdx).cabinType();
            alloc.put(ct, alloc.get(ct) + 1);
            remainders[bestIdx] = -1.0;
            assigned++;
        }
        return alloc;
    }

    private void adjustForCapacityAndMinOccupancy(
            Map<String, Integer> alloc, List<CabinTypeForecastLimit> activeTypes, int expectedPassengers) {
        int maxIterations = 500;
        for (int iter = 0; iter < maxIterations; iter++) {
            int curMaxCap = 0;
            int curMinOcc = 0;
            for (CabinTypeForecastLimit lim : activeTypes) {
                int r = alloc.getOrDefault(lim.cabinType(), 0);
                curMaxCap += lim.maxCapacityFor(r);
                curMinOcc += lim.minOccupancyFor(r);
            }
            if (curMaxCap < expectedPassengers) {
                // Move 1 room from a type where r > doubleRooms (marginal cap=1) to a type where r < doubleRooms (marginal cap=2)
                String donor = null;
                String receiver = null;
                for (CabinTypeForecastLimit lim : activeTypes) {
                    int r = alloc.getOrDefault(lim.cabinType(), 0);
                    if (donor == null && r > lim.doubleRooms() && r > 0) donor = lim.cabinType();
                    if (receiver == null && r < lim.doubleRooms() && r < lim.availableRooms()) receiver = lim.cabinType();
                }
                if (donor == null || receiver == null || donor.equals(receiver)) break;
                alloc.put(donor, alloc.get(donor) - 1);
                alloc.put(receiver, alloc.get(receiver) + 1);
                continue;
            }
            if (curMinOcc > expectedPassengers) {
                // Move 1 room from a type where r > minOcc1Rooms (marginal minOcc=2) to a type where r < minOcc1Rooms (marginal minOcc=1)
                String donor = null;
                String receiver = null;
                for (CabinTypeForecastLimit lim : activeTypes) {
                    int r = alloc.getOrDefault(lim.cabinType(), 0);
                    if (donor == null && r > lim.minOcc1Rooms() && r > 0) donor = lim.cabinType();
                    if (receiver == null && r < lim.minOcc1Rooms() && r < lim.availableRooms()) receiver = lim.cabinType();
                }
                if (donor == null || receiver == null || donor.equals(receiver)) break;
                alloc.put(donor, alloc.get(donor) - 1);
                alloc.put(receiver, alloc.get(receiver) + 1);
                continue;
            }
            break;
        }
    }

    record PackageRecommendation(
            Integer count,
            BigDecimal netVnd,
            UUID packageId,
            String basis) {}

    /**
     * ECO-R2-BE-03: Deterministic automatic package forecast.
     * Preserves ECO-R1 per-cabin suggestion when a single eligible priced bundle exists.
     * Never averages multiple bundles and never invents fake package revenue.
     */
    PackageRecommendation recommendPackageForecast(
            List<PackagePriceOption> bundleOptions,
            RoomMixEvaluation effectiveMixEval,
            Integer expectedPassengers) {
        var pricedBundles = bundleOptions == null ? List.<PackagePriceOption>of()
                : bundleOptions.stream()
                        .filter(b -> b.netPriceVnd() != null && b.netPriceVnd().signum() > 0)
                        .toList();
        if (pricedBundles.isEmpty()) {
            return new PackageRecommendation(0, BigDecimal.ZERO, null, "NO_ELIGIBLE_PACKAGE");
        }
        if (pricedBundles.size() == 1) {
            PackagePriceOption single = pricedBundles.getFirst();
            if (effectiveMixEval != null && effectiveMixEval.valid() && effectiveMixEval.totalPlannedRooms() > 0
                    && expectedPassengers != null && effectiveMixEval.totalPlannedRooms() <= expectedPassengers) {
                return new PackageRecommendation(
                        effectiveMixEval.totalPlannedRooms(),
                        single.netPriceVnd(),
                        single.packageId(),
                        "SINGLE_CRUISE_BUNDLE_PER_CABIN");
            }
            return new PackageRecommendation(null, single.netPriceVnd(), single.packageId(), "AWAITING_ROOM_MIX");
        }
        // Multiple bundles: never average prices or pick the most expensive; use conservative 0 default until selected.
        return new PackageRecommendation(0, null, null, "MULTIPLE_BUNDLES_CONSERVATIVE_ZERO");
    }

    Map<String, CabinTypeForecastLimit> loadCabinForecastLimits(UUID cruiseId) {
        Map<String, CabinTypeForecastLimit> map = new LinkedHashMap<>();
        jdbc.query("""
                SELECT b.cabin_type::text AS cabin_type,
                       COUNT(*)::int AS physical_rooms,
                       COUNT(*) FILTER (WHERE b.status::text='AVAILABLE' AND b.capacity>=1
                           AND b.minimum_occupancy BETWEEN 1 AND LEAST(b.capacity, 2))::int AS available_rooms,
                       COUNT(*) FILTER (WHERE b.status::text='AVAILABLE' AND b.capacity>=2
                           AND b.minimum_occupancy BETWEEN 1 AND 2)::int AS double_rooms,
                       COUNT(*) FILTER (WHERE b.status::text='AVAILABLE' AND b.capacity>=1
                           AND b.minimum_occupancy = 1)::int AS min_occ_1_rooms
                FROM "Cabin" b
                JOIN "Cruise" c ON c.ship_id = b.ship_id
                WHERE c.cruise_id = ?
                GROUP BY b.cabin_type::text
                """, rs -> {
            String ct = rs.getString("cabin_type");
            if (ct != null) {
                String norm = ct.trim().toUpperCase(Locale.ROOT);
                map.put(norm, new CabinTypeForecastLimit(
                        norm, rs.getInt("physical_rooms"), rs.getInt("available_rooms"),
                        rs.getInt("double_rooms"), rs.getInt("min_occ_1_rooms")));
            }
        }, cruiseId);
        return map;
    }

    static RoomMixEvaluation evaluateRoomMix(
            Map<String, Integer> rawRooms,
            Map<String, CabinTypeForecastLimit> limits,
            Integer expectedPassengers) {
        List<String> blockers = new ArrayList<>();
        if (rawRooms == null || rawRooms.isEmpty()) {
            return new RoomMixEvaluation(null, 0, 0, 0, null, null, List.of("FORECAST_ROOM_MIX_REQUIRED"));
        }
        Map<String, Integer> normalized = new LinkedHashMap<>();
        int totalRooms = 0;
        int totalMaxCap = 0;
        int totalMinOcc = 0;
        for (var entry : rawRooms.entrySet()) {
            String rawKey = entry.getKey();
            if (rawKey == null || rawKey.isBlank()) {
                blockers.add("FORECAST_CABIN_TYPE_INVALID");
                continue;
            }
            String normKey = rawKey.trim().toUpperCase(Locale.ROOT);
            if (!VALID_CABIN_TYPES.contains(normKey)) {
                blockers.add("FORECAST_CABIN_TYPE_INVALID:" + normKey);
                continue;
            }
            if (normalized.containsKey(normKey)) {
                blockers.add("FORECAST_CABIN_TYPE_DUPLICATE:" + normKey);
                continue;
            }
            Integer val = entry.getValue();
            if (val == null || val < 0) {
                blockers.add("FORECAST_ROOM_COUNT_INVALID:" + normKey);
                continue;
            }
            normalized.put(normKey, val);
            if (val == 0) {
                continue;
            }
            CabinTypeForecastLimit lim = limits.get(normKey);
            int available = lim == null ? 0 : lim.availableRooms();
            if (val > available) {
                blockers.add("FORECAST_ROOMS_EXCEED_AVAILABLE:" + normKey);
                continue;
            }
            totalRooms += val;
            totalMaxCap += lim.maxCapacityFor(val);
            totalMinOcc += lim.minOccupancyFor(val);
        }
        if (totalRooms == 0) {
            if (blockers.isEmpty()) {
                blockers.add("FORECAST_ROOM_MIX_REQUIRED");
            }
            return new RoomMixEvaluation(normalized, 0, 0, 0, null, null, List.copyOf(blockers));
        }
        BigDecimal derivedOcc = null;
        Integer suggestedPkg = null;
        if (expectedPassengers == null || expectedPassengers <= 0) {
            blockers.add("FORECAST_EXPECTED_PASSENGERS_REQUIRED");
        } else {
            if (totalRooms > expectedPassengers) {
                blockers.add("FORECAST_ROOMS_EXCEED_PASSENGERS");
            }
            if (expectedPassengers > totalMaxCap) {
                blockers.add("FORECAST_CAPACITY_INSUFFICIENT");
            }
            if (expectedPassengers < totalMinOcc) {
                blockers.add("FORECAST_BELOW_MINIMUM_OCCUPANCY");
            }
            derivedOcc = BigDecimal.valueOf(expectedPassengers)
                    .divide(BigDecimal.valueOf(totalRooms), 2, java.math.RoundingMode.HALF_UP);
            if (totalRooms <= expectedPassengers) {
                suggestedPkg = totalRooms;
            }
        }
        return new RoomMixEvaluation(normalized, totalRooms, totalMaxCap, totalMinOcc, derivedOcc, suggestedPkg, List.copyOf(blockers));
    }

    private List<PackagePriceOption> loadCruiseBundleOptions(UUID cruiseId) {
        return jdbc.query("""
                SELECT tp.tour_package_id, tp.package_code, tp.package_name, tp.status::text AS status,
                       tp.price, tp.voucher_type, tp.voucher_value, tp.voucher_code, tp.voucher_max_discount
                FROM "TourPackage" tp
                WHERE tp.owner_cruise_id = ? AND tp.commercial_model = 'SERVICE_BUNDLE'
                  AND tp.status::text IN ('ACTIVE', 'DRAFT', 'INACTIVE')
                ORDER BY (tp.status::text = 'ACTIVE') DESC, tp.package_code ASC
                """, (rs, i) -> {
            BigDecimal gross = rs.getBigDecimal("price");
            BigDecimal net = gross;
            String vType = rs.getString("voucher_type");
            BigDecimal vVal = rs.getBigDecimal("voucher_value");
            String vCode = rs.getString("voucher_code");
            BigDecimal vMax = rs.getBigDecimal("voucher_max_discount");
            if (gross != null && gross.signum() > 0 && vType != null && vVal != null && vVal.signum() > 0
                    && (vCode == null || vCode.isBlank())) {
                BigDecimal disc = "PERCENT".equalsIgnoreCase(vType)
                        ? gross.multiply(vVal).divide(BigDecimal.valueOf(100), 0, java.math.RoundingMode.HALF_UP)
                        : vVal;
                if (vMax != null && vMax.signum() > 0 && disc.compareTo(vMax) > 0) {
                    disc = vMax;
                }
                net = gross.subtract(disc).max(BigDecimal.ZERO);
            }
            return new PackagePriceOption(
                    rs.getObject("tour_package_id", UUID.class),
                    rs.getString("package_code"),
                    rs.getString("package_name"),
                    net,
                    rs.getString("status"));
        }, cruiseId);
    }

    @Transactional(readOnly = true)
    public ForecastAssumption forecastAssumption(UUID cruiseId, CasmsPrincipal actor) {
        var budget = operatingBudget(cruiseId, actor);
        return enrichForecastAssumption(cruiseId, readForecastAssumption(cruiseId), budget.canEdit());
    }

    private ForecastAssumption enrichForecastAssumption(UUID cruiseId, ForecastAssumption raw, boolean canEdit) {
        Integer expectedPax = jdbc.queryForList(
                "SELECT expected_passenger_count FROM \"Cruise\" WHERE cruise_id=?", Integer.class, cruiseId)
                .stream().findFirst().orElse(null);
        var limits = loadCabinForecastLimits(cruiseId);
        var roomRec = recommendRoomMix(limits, expectedPax);
        ForecastMode roomMode = raw.roomMixMode() != null
                ? raw.roomMixMode()
                : (raw.forecastRoomsByType() != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
        RoomMixEvaluation effectiveMixEval;
        Map<String, Integer> effectiveRooms;
        String roomMixBasis;
        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (roomMode == ForecastMode.MANUAL) {
            effectiveMixEval = evaluateRoomMix(raw.forecastRoomsByType(), limits, expectedPax);
            effectiveRooms = effectiveMixEval.normalizedRooms();
            roomMixBasis = "MANUAL_OVERRIDE";
            blockers.addAll(effectiveMixEval.blockers());
            if (!effectiveMixEval.valid()) {
                warnings.add("MANUAL_ROOM_MIX_INVALID");
            }
        } else {
            effectiveMixEval = roomRec.evaluation();
            effectiveRooms = roomRec.roomsByType();
            roomMixBasis = roomRec.basis();
            blockers.addAll(roomRec.blockers());
        }

        var bundleOptions = loadCruiseBundleOptions(cruiseId);
        var pkgRec = recommendPackageForecast(bundleOptions, effectiveMixEval, expectedPax);
        ForecastMode pkgMode = raw.packageForecastMode() != null
                ? raw.packageForecastMode()
                : ((raw.forecastPackageCount() != null || raw.forecastPackageNetVnd() != null)
                        ? ForecastMode.MANUAL : ForecastMode.AUTO);
        Integer effectivePkgCount;
        BigDecimal effectivePkgNet;
        String pkgBasis;
        if (pkgMode == ForecastMode.MANUAL) {
            effectivePkgCount = raw.forecastPackageCount();
            effectivePkgNet = resolveManualPackageNet(raw.forecastPackageNetVnd(), raw.forecastPackageId(), bundleOptions);
            pkgBasis = "MANUAL_OVERRIDE";
            if (effectivePkgCount != null) {
                if (effectivePkgCount < 0
                        || (expectedPax != null && expectedPax > 0 && effectivePkgCount > expectedPax)) {
                    blockers.add("FORECAST_PACKAGE_COUNT_INVALID");
                    warnings.add("MANUAL_PACKAGE_FORECAST_INVALID");
                } else if (effectivePkgCount > 0
                        && (effectivePkgNet == null || effectivePkgNet.signum() <= 0)) {
                    var pricedBundles = bundleOptions.stream()
                            .filter(b -> b.netPriceVnd() != null && b.netPriceVnd().signum() > 0).toList();
                    if (pricedBundles.size() > 1) {
                        blockers.add("FORECAST_MULTI_PACKAGE_PRICE_REQUIRED");
                    } else if (pricedBundles.isEmpty()) {
                        blockers.add("FORECAST_PACKAGE_PRICE_REQUIRED");
                    }
                    warnings.add("MANUAL_PACKAGE_FORECAST_INVALID");
                }
            }
        } else {
            effectivePkgCount = pkgRec.count();
            effectivePkgNet = pkgRec.netVnd();
            pkgBasis = pkgRec.basis();
        }

        ForecastMode minPaxMode = raw.minPassengersMode() != null
                ? raw.minPassengersMode()
                : (raw.minimumOperationalPassengers() != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
        EconomicsForecast computed = safeComputeEconomicsForecast(cruiseId);
        Integer recommendedMinPax = computed != null ? computed.recommendedMinimumOperationalPassengers() : null;
        Integer effectiveMinPax = minPaxMode == ForecastMode.MANUAL
                ? raw.minimumOperationalPassengers()
                : recommendedMinPax;
        String minPaxBasis = minPaxMode == ForecastMode.MANUAL
                ? "MANUAL_OVERRIDE"
                : (recommendedMinPax != null ? "BREAK_EVEN_FINANCIAL" : "AWAITING_BREAK_EVEN");
        if (minPaxMode == ForecastMode.MANUAL && effectiveMinPax != null
                && computed != null && computed.breakEvenPassengers() != null
                && BigDecimal.valueOf(effectiveMinPax).compareTo(computed.breakEvenPassengers()) < 0) {
            warnings.add("MIN_PASSENGERS_BELOW_BREAK_EVEN");
        }

        BigDecimal derivedOcc = effectiveMixEval != null ? effectiveMixEval.derivedAvgOccupancy() : null;
        Integer suggestedPkg = effectiveMixEval != null ? effectiveMixEval.suggestedPackageCount() : null;

        return new ForecastAssumption(
                raw.revision(),
                raw.minimumOperationalPassengers(),
                raw.forecastNetFareVnd(),
                raw.forecastAncillaryNetVnd(),
                raw.assumptionNote(),
                raw.forecastRoomsByType(),
                raw.forecastPackageCount(),
                raw.forecastPackageNetVnd(),
                derivedOcc != null ? derivedOcc : raw.forecastAvgOccupancy(),
                derivedOcc,
                suggestedPkg,
                bundleOptions,
                List.copyOf(new LinkedHashSet<>(blockers)),
                roomMode,
                pkgMode,
                minPaxMode,
                raw.forecastPackageId(),
                roomRec.roomsByType(),
                effectiveRooms,
                roomMixBasis,
                pkgRec.count(),
                pkgRec.netVnd(),
                pkgRec.packageId(),
                effectivePkgCount,
                effectivePkgNet,
                pkgBasis,
                recommendedMinPax,
                effectiveMinPax,
                minPaxBasis,
                canEdit,
                List.copyOf(new LinkedHashSet<>(warnings)));
    }

    private BigDecimal resolveManualPackageNet(
            BigDecimal explicitNet, UUID packageId, List<PackagePriceOption> bundleOptions) {
        if (explicitNet != null && explicitNet.signum() > 0) {
            return explicitNet;
        }
        if (packageId != null && bundleOptions != null) {
            for (var opt : bundleOptions) {
                if (packageId.equals(opt.packageId()) && opt.netPriceVnd() != null && opt.netPriceVnd().signum() > 0) {
                    return opt.netPriceVnd();
                }
            }
        }
        return explicitNet;
    }

    private EconomicsForecast safeComputeEconomicsForecast(UUID cruiseId) {
        try {
            return computeEconomicsForecast(cruiseId);
        } catch (Exception ex) {
            return null;
        }
    }

    private ForecastAssumption readForecastAssumption(UUID cruiseId) {
        return jdbc.query("""
                SELECT revision, minimum_operational_passengers, forecast_net_fare_vnd,
                       forecast_ancillary_net_vnd, assumption_note,
                       forecast_rooms_by_type::text, forecast_package_count,
                       forecast_package_net_vnd, forecast_avg_occupancy,
                       room_mix_mode, package_forecast_mode, min_passengers_mode, forecast_package_id
                FROM "CruiseEconomicsAssumption" WHERE cruise_id=?
                """, (rs, row) -> {
                    Map<String, Integer> rooms = parseRoomsMap(rs.getString(6));
                    Integer pkgCount = rs.getObject(7, Integer.class);
                    BigDecimal pkgNet = rs.getBigDecimal(8);
                    Integer minPax = rs.getObject(2, Integer.class);
                    ForecastMode roomMode = ForecastMode.parse(rs.getString(10),
                            rooms != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
                    ForecastMode pkgMode = ForecastMode.parse(rs.getString(11),
                            (pkgCount != null || pkgNet != null) ? ForecastMode.MANUAL : ForecastMode.AUTO);
                    ForecastMode minMode = ForecastMode.parse(rs.getString(12),
                            minPax != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
                    UUID pkgId = rs.getObject(13, UUID.class);
                    return new ForecastAssumption(
                            rs.getLong(1), minPax,
                            rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getString(5),
                            rooms, pkgCount, pkgNet, rs.getBigDecimal(9),
                            rs.getBigDecimal(9), null, List.of(), List.of(),
                            roomMode, pkgMode, minMode, pkgId,
                            null, rooms, null,
                            null, null, null, pkgCount, pkgNet, null,
                            null, minPax, null, false, List.of());
                }, cruiseId)
                .stream().findFirst().orElse(new ForecastAssumption(0, null, null, null, null));
    }

    private Map<String, Integer> parseRoomsMap(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readValue(
                    json, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Integer>>() {});
        } catch (Exception e) {
            return null;
        }
    }

    private String writeRoomsMap(Map<String, Integer> map) {
        if (map == null || map.isEmpty()) return null;
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(map);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize forecastRoomsByType", e);
        }
    }

    @Transactional
    public ForecastAssumption saveForecastAssumption(UUID cruiseId, ForecastAssumption input, CasmsPrincipal actor) {
        Cruise cruise = lockedCruise(cruiseId);
        var review = planReview(cruiseId);
        if (!canEditOperatingBudget(cruise, actor, review)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_BUDGET_EDIT_FORBIDDEN",
                    "Chỉ người phụ trách chuyến được sửa dự báo trong giai đoạn chuẩn bị.");
        }
        var before = readForecastAssumption(cruiseId);
        if (input.revision() != before.revision()) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Dự báo đã được thay đổi. Tải lại trước khi lưu.");
        }
        ForecastMode roomMode = input.roomMixMode() != null
                ? input.roomMixMode()
                : (input.forecastRoomsByType() != null && !input.forecastRoomsByType().isEmpty()
                        ? ForecastMode.MANUAL : ForecastMode.AUTO);
        ForecastMode pkgMode = input.packageForecastMode() != null
                ? input.packageForecastMode()
                : ((input.forecastPackageCount() != null || input.forecastPackageNetVnd() != null || input.forecastPackageId() != null)
                        ? ForecastMode.MANUAL : ForecastMode.AUTO);
        ForecastMode minPaxMode = input.minPassengersMode() != null
                ? input.minPassengersMode()
                : (input.minimumOperationalPassengers() != null ? ForecastMode.MANUAL : ForecastMode.AUTO);

        Integer minPaxToSave = minPaxMode == ForecastMode.AUTO ? null : input.minimumOperationalPassengers();
        if (minPaxMode == ForecastMode.MANUAL && (minPaxToSave == null || minPaxToSave <= 0)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_MINIMUM_PASSENGERS_INVALID",
                    "Số khách tối thiểu vận hành phải là số nguyên dương.");
        }
        if (input.forecastAncillaryNetVnd() != null && input.forecastAncillaryNetVnd().signum() < 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_AMOUNT_INVALID",
                    "Doanh thu phụ trợ bình quân không được âm.");
        }
        if (input.forecastNetFareVnd() != null && input.forecastNetFareVnd().signum() < 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_AMOUNT_INVALID",
                    "Giá vé thuần dự báo không được âm.");
        }

        Integer expectedPax = cruise.getExpectedPassengerCount();
        Map<String, Integer> roomsToSave = null;
        BigDecimal derivedOccupancy = null;
        int totalPlannedRooms = 0;

        if (roomMode == ForecastMode.MANUAL && input.forecastRoomsByType() != null && !input.forecastRoomsByType().isEmpty()) {
            var limits = loadCabinForecastLimits(cruiseId);
            var mixEval = evaluateRoomMix(input.forecastRoomsByType(), limits, expectedPax);
            for (String b : mixEval.blockers()) {
                if ("FORECAST_ROOM_MIX_REQUIRED".equals(b)) {
                    continue;
                }
                if (b.startsWith("FORECAST_CABIN_TYPE_DUPLICATE")) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_CABIN_TYPE_DUPLICATE",
                            "Cơ cấu phòng có hạng phòng bị trùng sau khi chuẩn hóa (" + b + ").");
                }
                if (b.startsWith("FORECAST_CABIN_TYPE_INVALID")) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_CABIN_TYPE_INVALID",
                            "Hạng phòng không hợp lệ (" + b + ").");
                }
                if (b.startsWith("FORECAST_ROOM_COUNT_INVALID")) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_ROOM_COUNT_INVALID",
                            "Số phòng dự kiến phải là số nguyên không âm (" + b + ").");
                }
                if (b.startsWith("FORECAST_ROOMS_EXCEED_AVAILABLE")) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_ROOMS_EXCEED_AVAILABLE",
                            "Số phòng dự kiến vượt quá số phòng khả dụng của tàu (" + b + ").");
                }
                if ("FORECAST_ROOMS_EXCEED_PASSENGERS".equals(b)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_ROOMS_EXCEED_PASSENGERS",
                            "Tổng số phòng dự kiến có khách (" + mixEval.totalPlannedRooms()
                                    + ") không được lớn hơn số khách dự kiến (" + expectedPax + ").");
                }
                if ("FORECAST_CAPACITY_INSUFFICIENT".equals(b)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_CAPACITY_INSUFFICIENT",
                            "Sức chứa thực tế của cơ cấu phòng (" + mixEval.totalMaxCapacity()
                                    + " khách) không đáp ứng số khách dự kiến (" + expectedPax + ").");
                }
                if ("FORECAST_BELOW_MINIMUM_OCCUPANCY".equals(b)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_BELOW_MINIMUM_OCCUPANCY",
                            "Số khách dự kiến (" + expectedPax
                                    + ") thấp hơn mức tối thiểu bắt buộc của cơ cấu phòng (" + mixEval.totalMinOccupancy() + ").");
                }
                if ("FORECAST_EXPECTED_PASSENGERS_REQUIRED".equals(b)) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_EXPECTED_PASSENGERS_REQUIRED",
                            "Cần khai báo số khách dự kiến dương trước khi lưu cơ cấu phòng.");
                }
            }
            roomsToSave = mixEval.normalizedRooms();
            totalPlannedRooms = mixEval.totalPlannedRooms();
            derivedOccupancy = mixEval.derivedAvgOccupancy();
        } else if (roomMode == ForecastMode.MANUAL) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_ROOM_MIX_REQUIRED",
                    "Cần nhập cơ cấu phòng dự kiến khi chọn chế độ điều chỉnh thủ công.");
        }

        Integer effectivePkgCount = pkgMode == ForecastMode.AUTO ? null : input.forecastPackageCount();
        BigDecimal effectivePkgNet = pkgMode == ForecastMode.AUTO ? null : input.forecastPackageNetVnd();
        UUID effectivePkgId = pkgMode == ForecastMode.AUTO ? null : input.forecastPackageId();
        var bundleOptions = loadCruiseBundleOptions(cruiseId);
        var pricedBundles = bundleOptions.stream()
                .filter(b -> b.netPriceVnd() != null && b.netPriceVnd().signum() > 0).toList();

        if (pkgMode == ForecastMode.MANUAL) {
            if (effectivePkgId != null) {
                final UUID selectedPkgId = effectivePkgId;
                boolean belongsToCruise = bundleOptions.stream().anyMatch(b -> selectedPkgId.equals(b.packageId()));
                if (!belongsToCruise) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_PACKAGE_INVALID",
                            "Gói dịch vụ được chọn không thuộc chuyến khởi hành này.");
                }
                effectivePkgNet = resolveManualPackageNet(effectivePkgNet, effectivePkgId, bundleOptions);
            }
            if (effectivePkgCount == null && totalPlannedRooms > 0
                    && expectedPax != null && totalPlannedRooms <= expectedPax) {
                if ((effectivePkgNet != null && effectivePkgNet.signum() > 0) || pricedBundles.size() == 1) {
                    effectivePkgCount = totalPlannedRooms;
                }
            }
            if (effectivePkgCount != null) {
                if (effectivePkgCount < 0) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_PACKAGE_COUNT_INVALID",
                            "Số gói dịch vụ dự kiến không được âm.");
                }
                if (expectedPax != null && expectedPax > 0 && effectivePkgCount > expectedPax) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_PACKAGE_COUNT_INVALID",
                            "Số gói dịch vụ dự kiến (" + effectivePkgCount
                                    + ") không được vượt quá số khách dự kiến (" + expectedPax + ").");
                }
                if (effectivePkgCount == 0) {
                    effectivePkgNet = BigDecimal.ZERO;
                    effectivePkgId = null;
                } else {
                    if (effectivePkgNet != null && effectivePkgNet.signum() < 0) {
                        throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_PACKAGE_PRICE_INVALID",
                                "Giá thuần gói dịch vụ dự kiến phải lớn hơn 0.");
                    }
                    if (effectivePkgNet == null || effectivePkgNet.signum() <= 0) {
                        if (pricedBundles.size() == 1) {
                            effectivePkgNet = pricedBundles.getFirst().netPriceVnd();
                            effectivePkgId = pricedBundles.getFirst().packageId();
                        } else if (pricedBundles.size() > 1) {
                            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_MULTI_PACKAGE_PRICE_REQUIRED",
                                    "Chuyến có nhiều gói dịch vụ; cần chọn giá gói cụ thể, không tự lấy trung bình.");
                        } else {
                            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_PACKAGE_PRICE_REQUIRED",
                                    "Chưa có giá thuần hợp lệ cho gói dịch vụ dự kiến.");
                        }
                    }
                }
            } else if (effectivePkgNet != null && effectivePkgNet.signum() < 0) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_PACKAGE_PRICE_INVALID",
                        "Giá thuần gói dịch vụ dự kiến không được âm.");
            }
        }

        String noteToSave = (input.assumptionNote() == null || input.assumptionNote().isBlank())
                ? (before.assumptionNote() != null && !before.assumptionNote().isBlank()
                        ? before.assumptionNote()
                        : "Cập nhật phương án dự báo kinh tế")
                : input.assumptionNote().trim();

        jdbc.update("""
                INSERT INTO "CruiseEconomicsAssumption" (cruise_id, revision, minimum_operational_passengers,
                    forecast_net_fare_vnd, forecast_ancillary_net_vnd, assumption_note,
                    forecast_rooms_by_type, forecast_package_count, forecast_package_net_vnd, forecast_avg_occupancy,
                    room_mix_mode, package_forecast_mode, min_passengers_mode, forecast_package_id,
                    updated_by)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET revision=excluded.revision,
                    minimum_operational_passengers=excluded.minimum_operational_passengers,
                    forecast_net_fare_vnd=excluded.forecast_net_fare_vnd,
                    forecast_ancillary_net_vnd=excluded.forecast_ancillary_net_vnd,
                    assumption_note=excluded.assumption_note,
                    forecast_rooms_by_type=excluded.forecast_rooms_by_type,
                    forecast_package_count=excluded.forecast_package_count,
                    forecast_package_net_vnd=excluded.forecast_package_net_vnd,
                    forecast_avg_occupancy=excluded.forecast_avg_occupancy,
                    room_mix_mode=excluded.room_mix_mode,
                    package_forecast_mode=excluded.package_forecast_mode,
                    min_passengers_mode=excluded.min_passengers_mode,
                    forecast_package_id=excluded.forecast_package_id,
                    updated_by=excluded.updated_by, updated_at=now()
                """, cruiseId, before.revision() + 1, minPaxToSave,
                input.forecastNetFareVnd(), input.forecastAncillaryNetVnd(), noteToSave,
                writeRoomsMap(roomsToSave), effectivePkgCount,
                effectivePkgNet, derivedOccupancy,
                roomMode.name(), pkgMode.name(), minPaxMode.name(), effectivePkgId,
                actor.getUserId());
        var after = enrichForecastAssumption(cruiseId, readForecastAssumption(cruiseId), true);
        event(cruise, BUDGET_SECTION, cruise.getRevision(), "ECONOMICS_ASSUMPTION_SAVE", actor.getUserId(),
                after.assumptionNote(), Map.of("before", before, "after", after), review.status(), cruise.getRevision());
        return after;
    }

    @Transactional
    public ForecastAssumption resetForecastAssumptionGroup(
            UUID cruiseId, String group, long expectedRevision, CasmsPrincipal actor) {
        Cruise cruise = lockedCruise(cruiseId);
        var review = planReview(cruiseId);
        if (!canEditOperatingBudget(cruise, actor, review)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_BUDGET_EDIT_FORBIDDEN",
                    "Chỉ người phụ trách chuyến được khôi phục đề xuất tự động trong giai đoạn chuẩn bị.");
        }
        var before = readForecastAssumption(cruiseId);
        if (expectedRevision != before.revision()) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Dự báo đã được thay đổi. Tải lại trước khi khôi phục.");
        }
        String normGroup = group == null ? "" : group.trim().toLowerCase(Locale.ROOT);
        ForecastMode nextRoomMode = before.roomMixMode() != null ? before.roomMixMode() : ForecastMode.AUTO;
        ForecastMode nextPkgMode = before.packageForecastMode() != null ? before.packageForecastMode() : ForecastMode.AUTO;
        ForecastMode nextMinMode = before.minPassengersMode() != null ? before.minPassengersMode() : ForecastMode.AUTO;
        Map<String, Integer> nextRooms = before.forecastRoomsByType();
        BigDecimal nextAvgOcc = before.forecastAvgOccupancy();
        Integer nextPkgCount = before.forecastPackageCount();
        BigDecimal nextPkgNet = before.forecastPackageNetVnd();
        UUID nextPkgId = before.forecastPackageId();
        Integer nextMinPax = before.minimumOperationalPassengers();

        switch (normGroup) {
            case "room-mix", "room_mix" -> {
                nextRoomMode = ForecastMode.AUTO;
                nextRooms = null;
                nextAvgOcc = null;
            }
            case "package-forecast", "package_forecast" -> {
                nextPkgMode = ForecastMode.AUTO;
                nextPkgCount = null;
                nextPkgNet = null;
                nextPkgId = null;
            }
            case "minimum-passengers", "minimum_passengers", "min-passengers" -> {
                nextMinMode = ForecastMode.AUTO;
                nextMinPax = null;
            }
            default -> throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FORECAST_GROUP_INVALID",
                    "Nhóm giả định không hợp lệ để khôi phục tự động: " + group);
        }

        String noteToSave = (before.assumptionNote() != null && !before.assumptionNote().isBlank())
                ? before.assumptionNote()
                : "Khôi phục đề xuất tự động cho nhóm " + normGroup;

        jdbc.update("""
                INSERT INTO "CruiseEconomicsAssumption" (cruise_id, revision, minimum_operational_passengers,
                    forecast_net_fare_vnd, forecast_ancillary_net_vnd, assumption_note,
                    forecast_rooms_by_type, forecast_package_count, forecast_package_net_vnd, forecast_avg_occupancy,
                    room_mix_mode, package_forecast_mode, min_passengers_mode, forecast_package_id,
                    updated_by)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (cruise_id) DO UPDATE SET revision=excluded.revision,
                    minimum_operational_passengers=excluded.minimum_operational_passengers,
                    forecast_net_fare_vnd=excluded.forecast_net_fare_vnd,
                    forecast_ancillary_net_vnd=excluded.forecast_ancillary_net_vnd,
                    assumption_note=excluded.assumption_note,
                    forecast_rooms_by_type=excluded.forecast_rooms_by_type,
                    forecast_package_count=excluded.forecast_package_count,
                    forecast_package_net_vnd=excluded.forecast_package_net_vnd,
                    forecast_avg_occupancy=excluded.forecast_avg_occupancy,
                    room_mix_mode=excluded.room_mix_mode,
                    package_forecast_mode=excluded.package_forecast_mode,
                    min_passengers_mode=excluded.min_passengers_mode,
                    forecast_package_id=excluded.forecast_package_id,
                    updated_by=excluded.updated_by, updated_at=now()
                """, cruiseId, before.revision() + 1, nextMinPax,
                before.forecastNetFareVnd(), before.forecastAncillaryNetVnd(), noteToSave,
                writeRoomsMap(nextRooms), nextPkgCount,
                nextPkgNet, nextAvgOcc,
                nextRoomMode.name(), nextPkgMode.name(), nextMinMode.name(), nextPkgId,
                actor.getUserId());
        var after = enrichForecastAssumption(cruiseId, readForecastAssumption(cruiseId), true);
        event(cruise, BUDGET_SECTION, cruise.getRevision(), "ECONOMICS_ASSUMPTION_RESET_AUTO", actor.getUserId(),
                "Khôi phục tự động: " + normGroup,
                Map.of("group", normGroup, "before", before, "after", after), review.status(), cruise.getRevision());
        return after;
    }

    public record SupplyCostTotal(String currency, String component, BigDecimal amount, long assignments) {}
    public record CostGroupTotal(String group, BigDecimal amountVnd, long items,
                                 BigDecimal fixedVnd, BigDecimal variableVnd) {
        public CostGroupTotal(String group, BigDecimal amountVnd, long items) {
            this(group, amountVnd, items, BigDecimal.ZERO, BigDecimal.ZERO);
        }
    }
    public record SupplyCostSummary(String status, long missingPriceCount, List<SupplyCostTotal> totals,
                                    List<CostGroupTotal> costGroups, BigDecimal totalCostVnd,
                                    List<BusinessCostCategory> costCategories) {
        public SupplyCostSummary(String status, long missingPriceCount, List<SupplyCostTotal> totals) {
            this(status, missingPriceCount, totals, List.of(), BigDecimal.ZERO, List.of());
        }
        public SupplyCostSummary(String status, long missingPriceCount, List<SupplyCostTotal> totals,
                                 List<CostGroupTotal> costGroups) {
            this(status, missingPriceCount, totals, costGroups,
                    costGroups == null ? BigDecimal.ZERO : costGroups.stream()
                            .map(CostGroupTotal::amountVnd)
                            .reduce(BigDecimal.ZERO, BigDecimal::add),
                    List.of());
        }
        public SupplyCostSummary(String status, long missingPriceCount, List<SupplyCostTotal> totals,
                                 List<CostGroupTotal> costGroups, BigDecimal totalCostVnd) {
            this(status, missingPriceCount, totals, costGroups, totalCostVnd, List.of());
        }
    }

    /**
     * ECO-R2-BE-04A: Maps canonical detail cost groups into the 9 business categories.
     * Guarantees sum(costCategories.amountVnd) == totalCostVnd == sum(costGroups.amountVnd).
     */
    List<BusinessCostCategory> reconcileNineCategories(List<CostGroupTotal> groups, boolean supplyIncomplete) {
        record CatDef(String code, String labelVi, List<String> detailGroups) {}
        List<CatDef> defs = List.of(
                new CatDef("VESSEL", "Tàu", List.of("VESSEL")),
                new CatDef("FUEL", "Nhiên liệu", List.of("FUEL_MOVEMENT")),
                new CatDef("PORT", "Cảng", List.of("PORT_BERTH_AGENCY")),
                new CatDef("WORKFORCE", "Nhân lực", List.of("SHIP_CREW", "HOUSEKEEPING", "COMPANY_STAFF")),
                new CatDef("SERVICE", "Dịch vụ", List.of("SERVICE", "MENU_GOODS")),
                new CatDef("ACTIVITY", "Hoạt động", List.of("ACTIVITY", "SHORE_TOUR")),
                new CatDef("INSURANCE", "Bảo hiểm", List.of("INSURANCE")),
                new CatDef("EQUIPMENT", "Thiết bị", List.of("EQUIPMENT")),
                new CatDef("OTHER", "Chi phí khác", List.of("OTHER"))
        );
        Map<String, String> groupToCat = new LinkedHashMap<>();
        for (CatDef def : defs) {
            for (String dg : def.detailGroups()) {
                groupToCat.put(dg, def.code());
            }
        }
        Map<String, BigDecimal> amtByCat = new LinkedHashMap<>();
        Map<String, BigDecimal> fixByCat = new LinkedHashMap<>();
        Map<String, BigDecimal> varByCat = new LinkedHashMap<>();
        Map<String, Long> itemsByCat = new LinkedHashMap<>();
        Map<String, List<String>> seenDetails = new LinkedHashMap<>();
        for (CatDef def : defs) {
            amtByCat.put(def.code(), BigDecimal.ZERO);
            fixByCat.put(def.code(), BigDecimal.ZERO);
            varByCat.put(def.code(), BigDecimal.ZERO);
            itemsByCat.put(def.code(), 0L);
            seenDetails.put(def.code(), new ArrayList<>());
        }
        if (groups != null) {
            for (CostGroupTotal g : groups) {
                String cat = groupToCat.getOrDefault(g.group(), "OTHER");
                amtByCat.merge(cat, g.amountVnd() != null ? g.amountVnd() : BigDecimal.ZERO, BigDecimal::add);
                fixByCat.merge(cat, g.fixedVnd() != null ? g.fixedVnd() : BigDecimal.ZERO, BigDecimal::add);
                varByCat.merge(cat, g.variableVnd() != null ? g.variableVnd() : BigDecimal.ZERO, BigDecimal::add);
                itemsByCat.merge(cat, g.items(), Long::sum);
                if (!seenDetails.get(cat).contains(g.group())) {
                    seenDetails.get(cat).add(g.group());
                }
            }
        }
        List<BusinessCostCategory> result = new ArrayList<>(defs.size());
        for (CatDef def : defs) {
            BigDecimal amt = amtByCat.get(def.code());
            long items = itemsByCat.get(def.code());
            String dataStatus;
            if (items > 0) {
                dataStatus = amt.signum() > 0 ? "RECORDED" : "ZERO_RECORDED";
            } else {
                dataStatus = supplyIncomplete ? "INCOMPLETE" : "NO_COST";
            }
            result.add(new BusinessCostCategory(
                    def.code(), def.labelVi(), amt,
                    fixByCat.get(def.code()), varByCat.get(def.code()),
                    items, dataStatus, List.copyOf(seenDetails.get(def.code()))));
        }
        return List.copyOf(result);
    }

    private record UnifiedCostAggregation(
            boolean incomplete,
            long missingBasisCount,
            BigDecimal totalFixedVnd,
            BigDecimal totalVariableVnd,
            BigDecimal totalCostVnd,
            BigDecimal projectedMenuRevenueVnd,
            List<CostGroupTotal> groups) {}

    /**
     * Single unified VND cost aggregation shared by supplyCosts() and economicsForecast().
     * Guarantees sum(groups) == totalCostVnd == totalFixedVnd + totalVariableVnd on the same assumptions.
     */
    private UnifiedCostAggregation aggregateCruiseCostsVnd(UUID cruiseId, Integer passengers) {
        Map<String, BigDecimal> fixedByGroup = new java.util.LinkedHashMap<>();
        Map<String, BigDecimal> varByGroup = new java.util.LinkedHashMap<>();
        Map<String, Long> countByGroup = new java.util.LinkedHashMap<>();
        Set<UUID> activeSupplyIds = new java.util.HashSet<>();
        Set<String> allInWorkforceGroups = new java.util.HashSet<>();
        long missingBasis = 0;
        BigDecimal projectedMenuNetRevenue = BigDecimal.ZERO;

        // 1. Supply assignments (workforce teams, individual workforce, services, activities, shore tours)
        var supplyRows = jdbc.queryForList("""
                SELECT a.assignment_id, a.currency,
                       COALESCE(a.workforce_cost_component_snapshot, a.cost_component_snapshot) AS cost_component_snapshot,
                       COALESCE(a.workforce_pricing_unit_snapshot, a.unit_snapshot) AS unit_snapshot,
                       a.workforce_position, a.workforce_team_id,
                       COALESCE(a.workforce_group_snapshot, t.team_type) AS team_type,
                       a.service_schedule_id, a.activity_id, a.excursion_id,
                       a.quantity, a.unit_cost_snapshot,
                       (a.quantity * a.unit_cost_snapshot) AS amt
                FROM "CruiseSupplyAssignment" a
                LEFT JOIN "SupplierWorkforceTeam" t ON t.team_id=a.workforce_team_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                """, cruiseId);
        for (var r : supplyRows) {
            UUID aId = (UUID) r.get("assignment_id");
            if (aId != null) activeSupplyIds.add(aId);
            String cur = r.get("currency") == null ? "" : String.valueOf(r.get("currency")).trim();
            if (r.get("unit_cost_snapshot") == null || r.get("cost_component_snapshot") == null
                    || r.get("quantity") == null || !"VND".equals(cur)) {
                missingBasis++;
                continue;
            }
            BigDecimal amt = (BigDecimal) r.get("amt");
            if (amt == null) { missingBasis++; continue; }

            String comp = String.valueOf(r.get("cost_component_snapshot"));
            String unit = r.get("unit_snapshot") == null ? "" : String.valueOf(r.get("unit_snapshot")).toUpperCase();
            String teamType = r.get("team_type") == null ? null : String.valueOf(r.get("team_type")).toUpperCase();
            String wfPos = r.get("workforce_position") == null ? null : String.valueOf(r.get("workforce_position")).trim().toUpperCase();
            boolean isWorkforce = teamType != null || wfPos != null || r.get("workforce_team_id") != null;

            String group;
            if ("HOUSEKEEPING".equals(teamType)
                    || (wfPos != null && (wfPos.contains("HOUSEKEEP") || "LAUNDRY".equals(wfPos)))) {
                group = "HOUSEKEEPING";
            } else if (isWorkforce) {
                group = "SHIP_CREW";
            } else if (r.get("service_schedule_id") != null) {
                group = "SERVICE";
            } else if (r.get("activity_id") != null) {
                group = "ACTIVITY";
            } else if (r.get("excursion_id") != null) {
                group = "SHORE_TOUR";
            } else {
                group = "OTHER";
            }
            if (isWorkforce && "ALL_IN".equalsIgnoreCase(comp)) {
                allInWorkforceGroups.add(group);
            }
            boolean isVariable = !isWorkforce && ("PERSON".equals(unit) || "PAX".equals(unit) || "PERSON_TRIP".equals(unit));
            if (isVariable) {
                varByGroup.merge(group, amt, BigDecimal::add);
            } else {
                fixedByGroup.merge(group, amt, BigDecimal::add);
            }
            countByGroup.merge(group, 1L, Long::sum);
        }

        // 2. Menu goods COGS & projected net menu revenue — COGS excluded ONLY when offering sets menu_goods_included_in_contract = true.
        // Missing planned_quantity, missing unit_cost_snapshot_vnd, or planned_quantity > stock_limit (without replenishment basis) marks INCOMPLETE.
        var menuRows = jdbc.queryForList("""
                SELECT mi.selection_id, mi.planned_quantity, mi.stock_limit,
                       mi.unit_cost_snapshot_vnd, mi.proposed_sale_amount_vnd,
                       smi.tax_code, smi.tax_included,
                       COALESCE(o.menu_goods_included_in_contract, false) AS included_in_contract,
                       (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date
                FROM "CruiseSupplierMenuItem" mi
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id=mi.supply_assignment_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierMenuItem" smi ON smi.menu_item_id=mi.menu_item_id
                WHERE a.cruise_id=? AND a.status IN ('DRAFT','CONFIRMED')
                  AND mi.status IN ('DRAFT','CONFIRMED')
                """, cruiseId);
        for (var mr : menuRows) {
            Integer plannedQty = mr.get("planned_quantity") == null ? null : ((Number) mr.get("planned_quantity")).intValue();
            Integer stockLimit = mr.get("stock_limit") == null ? null : ((Number) mr.get("stock_limit")).intValue();
            BigDecimal unitCost = (BigDecimal) mr.get("unit_cost_snapshot_vnd");
            BigDecimal salePrice = (BigDecimal) mr.get("proposed_sale_amount_vnd");
            boolean includedInContract = Boolean.TRUE.equals(mr.get("included_in_contract"));
            if (plannedQty == null || plannedQty < 0 || (!includedInContract && unitCost == null)
                    || salePrice == null || salePrice.signum() < 0) {
                missingBasis++;
                continue;
            }
            if (stockLimit != null && plannedQty > stockLimit) {
                missingBasis++;
                continue;
            }
            if (plannedQty > 0) {
                if (!includedInContract) {
                    BigDecimal lineCost = unitCost.multiply(BigDecimal.valueOf(plannedQty));
                    varByGroup.merge("MENU_GOODS", lineCost, BigDecimal::add);
                    countByGroup.merge("MENU_GOODS", 1L, Long::sum);
                }
                BigDecimal netUnitSale = salePrice;
                if (Boolean.TRUE.equals(mr.get("tax_included"))) {
                    String tc = mr.get("tax_code") == null || String.valueOf(mr.get("tax_code")).isBlank()
                            ? "VAT_STANDARD" : String.valueOf(mr.get("tax_code")).trim();
                    Object depObj = mr.get("dep_date");
                    java.sql.Date effDate = depObj instanceof java.sql.Date d ? d : java.sql.Date.valueOf(java.time.LocalDate.now());
                    BigDecimal rate = jdbc.queryForList("""
                            SELECT rate FROM "TaxRateCatalog"
                            WHERE active AND country_code='VN' AND tax_code=?
                              AND effective_from <= ? AND (effective_to IS NULL OR ? < effective_to)
                            ORDER BY effective_from DESC LIMIT 1
                            """, BigDecimal.class, tc, effDate, effDate).stream().findFirst().orElse(null);
                    if (rate == null) {
                        missingBasis++;
                        continue;
                    }
                    netUnitSale = salePrice.divide(BigDecimal.ONE.add(rate), 4, java.math.RoundingMode.HALF_UP);
                }
                projectedMenuNetRevenue = projectedMenuNetRevenue.add(netUnitSale.multiply(BigDecimal.valueOf(plannedQty)));
            }
        }

        // 3. Manual CruiseCostLine rows — dedup strictly by supply_assignment_id or explicit ALL_IN workforce category
        // (NEVER by description substring match; exclude pass-through passenger fees)
        boolean hasManualInsurance = false;
        var manualLines = jdbc.queryForList("""
                WITH latest AS (
                    SELECT DISTINCT ON (line_key) status, basis, category, supply_assignment_id, estimated_vnd
                    FROM "CruiseCostLine" WHERE cruise_id=? ORDER BY line_key, revision DESC
                )
                SELECT basis, upper(COALESCE(category,'OTHER')) AS cat, supply_assignment_id, estimated_vnd
                FROM latest WHERE status IN ('DRAFT','APPROVED')
                """, cruiseId);
        for (var ml : manualLines) {
            String cat = String.valueOf(ml.get("cat"));
            if (cat.contains("PASS_THROUGH") || cat.contains("PASSENGER_FEE")) continue;
            BigDecimal est = (BigDecimal) ml.get("estimated_vnd");
            if (est == null) { missingBasis++; continue; }
            UUID linkedSupply = (UUID) ml.get("supply_assignment_id");
            if (linkedSupply != null && activeSupplyIds.contains(linkedSupply)) {
                continue; // Exact supply_assignment_id deduplication
            }
            String group = switch (cat) {
                case "VESSEL" -> "VESSEL";
                case "FUEL", "MOVEMENT" -> "FUEL_MOVEMENT";
                case "PORT", "BERTH", "AGENCY" -> "PORT_BERTH_AGENCY";
                case "COMPANY_STAFF", "INTERNAL_STAFF" -> "COMPANY_STAFF";
                case "INSURANCE" -> "INSURANCE";
                case "HOUSEKEEPING" -> "HOUSEKEEPING";
                case "CREW", "CAPTAIN", "SHIP_CREW" -> "SHIP_CREW";
                case "SERVICE" -> "SERVICE";
                case "ACTIVITY" -> "ACTIVITY";
                case "SHORE", "SHORE_TOUR" -> "SHORE_TOUR";
                case "MENU_GOODS" -> "MENU_GOODS";
                case "EQUIPMENT", "DEVICE" -> "EQUIPMENT";
                default -> "OTHER";
            };
            if ("INSURANCE".equals(group)) hasManualInsurance = true;
            if (allInWorkforceGroups.contains(group)) {
                continue; // Avoid double-counting manual workforce line already covered by ALL_IN contract
            }
            String basis = String.valueOf(ml.get("basis"));
            if ("VARIABLE".equalsIgnoreCase(basis)) {
                varByGroup.merge(group, est, BigDecimal::add);
            } else {
                fixedByGroup.merge(group, est, BigDecimal::add);
            }
            countByGroup.merge(group, 1L, Long::sum);
        }

        // 4. Confirmed baseline insurance automatically aggregated into INSURANCE group if not already entered manually
        if (!hasManualInsurance && passengers != null && passengers > 0) {
            var insRows = jdbc.queryForList("""
                    SELECT i.premium_per_person_day_vnd, c.departure_datetime, c.return_datetime
                    FROM "CruiseInsuranceSelection" i
                    JOIN "Cruise" c ON c.cruise_id=i.cruise_id
                    WHERE i.cruise_id=? AND i.coverage_kind='BASELINE' AND i.status='CONFIRMED'
                    ORDER BY i.revision DESC LIMIT 1
                    """, cruiseId);
            if (!insRows.isEmpty()) {
                BigDecimal prem = (BigDecimal) insRows.getFirst().get("premium_per_person_day_vnd");
                if (prem != null && prem.signum() > 0) {
                    int days = CruiseSupplierWorkforceService.computeChargeableDays(
                            toOffsetDateTime(insRows.getFirst().get("departure_datetime")),
                            toOffsetDateTime(insRows.getFirst().get("return_datetime")));
                    BigDecimal insCost = prem.multiply(BigDecimal.valueOf(days)).multiply(BigDecimal.valueOf(passengers));
                    varByGroup.merge("INSURANCE", insCost, BigDecimal::add);
                    countByGroup.merge("INSURANCE", 1L, Long::sum);
                }
            }
        }

        // 5. Draft-only EconomicsReferenceRate budget fallback for unassigned services & external activities
        // (never creates fake suppliers/contracts, never double-counts assigned items or free internal guidance)
        var cruiseMeta = jdbc.queryForList("""
                SELECT status::text AS status, COALESCE(planned_scope, 'DOMESTIC') AS planned_scope,
                       COALESCE(expected_passenger_count, 0) AS expected_pax,
                       departure_datetime, return_datetime,
                       (departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS dep_date,
                       ((return_datetime - interval '1 microsecond') AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS ret_date
                FROM "Cruise" WHERE cruise_id=?
                """, cruiseId);
        if (!cruiseMeta.isEmpty() && "DRAFT".equals(String.valueOf(cruiseMeta.getFirst().get("status")))) {
            var cm = cruiseMeta.getFirst();
            String scope = String.valueOf(cm.get("planned_scope"));
            java.sql.Date depDate = cm.get("dep_date") instanceof java.sql.Date d ? d : java.sql.Date.valueOf(java.time.LocalDate.now());
            java.sql.Date retDate = cm.get("ret_date") instanceof java.sql.Date d ? d : depDate;
            int tripDays = CruiseSupplierWorkforceService.computeChargeableDays(
                    toOffsetDateTime(cm.get("departure_datetime")),
                    toOffsetDateTime(cm.get("return_datetime")));
            int expectedPax = cm.get("expected_pax") == null ? 0 : ((Number) cm.get("expected_pax")).intValue();
            int paxBasis = (passengers != null && passengers > 0) ? passengers : (expectedPax > 0 ? expectedPax : 1);

            // 5a. Unassigned ServiceSchedules
            var unassignedServices = jdbc.queryForList("""
                    SELECT ss.service_schedule_id, ss.service_id
                    FROM "ServiceSchedule" ss
                    WHERE ss.cruise_id=? AND ss.cruise_stop_id IS NULL AND ss.operational_window_id IS NULL
                      AND ss.status<>'CANCELLED'
                      AND NOT EXISTS (
                          SELECT 1 FROM "CruiseSupplyAssignment" a
                          WHERE a.cruise_id=ss.cruise_id AND a.service_schedule_id=ss.service_schedule_id
                            AND a.status IN ('DRAFT','CONFIRMED')
                      )
                    """, cruiseId);
            for (var us : unassignedServices) {
                UUID sid = (UUID) us.get("service_id");
                var rateRows = jdbc.queryForList("""
                        SELECT unit, unit_cost, basis FROM "EconomicsReferenceRate"
                        WHERE service_id=? AND status IN ('APPROVED','ESTIMATE')
                          AND scope IN (?, 'ALL')
                          AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                        ORDER BY (status='APPROVED') DESC, (scope=?) DESC, effective_from DESC
                        LIMIT 1
                        """, sid, scope, depDate, retDate, scope);
                if (rateRows.isEmpty()) {
                    continue;
                }
                var rr = rateRows.getFirst();
                BigDecimal unitCost = (BigDecimal) rr.get("unit_cost");
                String unit = String.valueOf(rr.get("unit"));
                String basis = String.valueOf(rr.get("basis"));
                if (unitCost == null) { continue; }
                BigDecimal qty = "PERSON_DAY".equalsIgnoreCase(unit)
                        ? BigDecimal.valueOf((long) paxBasis * tripDays)
                        : ("VARIABLE".equalsIgnoreCase(basis) ? BigDecimal.valueOf(paxBasis) : BigDecimal.ONE);
                BigDecimal amt = unitCost.multiply(qty);
                if ("VARIABLE".equalsIgnoreCase(basis)) {
                    varByGroup.merge("SERVICE", amt, BigDecimal::add);
                } else {
                    fixedByGroup.merge("SERVICE", amt, BigDecimal::add);
                }
                countByGroup.merge("SERVICE", 1L, Long::sum);
            }

            // 5b. Unassigned OnboardActivities (skip free internal_guidance_source to avoid double-counting staff)
            var unassignedActivities = jdbc.queryForList("""
                    SELECT a.onboard_activity_id, a.source_activity_id,
                           COALESCE(a.internal_guidance_source, false) AS internal_guidance
                    FROM "OnboardActivity" a
                    WHERE a.cruise_id=? AND NOT a.catalog_entry AND a.status<>'CANCELLED'
                      AND NOT EXISTS (
                          SELECT 1 FROM "CruiseSupplyAssignment" sa
                          WHERE sa.cruise_id=a.cruise_id AND sa.activity_id=a.onboard_activity_id
                            AND sa.status IN ('DRAFT','CONFIRMED')
                      )
                    """, cruiseId);
            for (var ua : unassignedActivities) {
                if (Boolean.TRUE.equals(ua.get("internal_guidance"))) continue;
                UUID defId = (UUID) ua.get("source_activity_id");
                if (defId == null) continue;
                var rateRows = jdbc.queryForList("""
                        SELECT unit, unit_cost, basis FROM "EconomicsReferenceRate"
                        WHERE activity_id=? AND status IN ('APPROVED','ESTIMATE')
                          AND scope IN (?, 'ALL')
                          AND effective_from <= ? AND (effective_to IS NULL OR effective_to >= ?)
                        ORDER BY (status='APPROVED') DESC, (scope=?) DESC, effective_from DESC
                        LIMIT 1
                        """, defId, scope, depDate, retDate, scope);
                if (rateRows.isEmpty()) {
                    continue;
                }
                var rr = rateRows.getFirst();
                BigDecimal unitCost = (BigDecimal) rr.get("unit_cost");
                String basis = String.valueOf(rr.get("basis"));
                if (unitCost == null) { continue; }
                if ("VARIABLE".equalsIgnoreCase(basis)) {
                    varByGroup.merge("ACTIVITY", unitCost.multiply(BigDecimal.valueOf(paxBasis)), BigDecimal::add);
                } else {
                    fixedByGroup.merge("ACTIVITY", unitCost, BigDecimal::add);
                }
                countByGroup.merge("ACTIVITY", 1L, Long::sum);
            }
        }

        // Build unified groups + totals
        Set<String> allGroups = new java.util.LinkedHashSet<>();
        allGroups.addAll(fixedByGroup.keySet());
        allGroups.addAll(varByGroup.keySet());
        BigDecimal totalFixed = BigDecimal.ZERO;
        BigDecimal totalVar = BigDecimal.ZERO;
        List<CostGroupTotal> groups = new java.util.ArrayList<>();
        for (String g : allGroups) {
            BigDecimal f = fixedByGroup.getOrDefault(g, BigDecimal.ZERO);
            BigDecimal v = varByGroup.getOrDefault(g, BigDecimal.ZERO);
            BigDecimal sum = f.add(v);
            totalFixed = totalFixed.add(f);
            totalVar = totalVar.add(v);
            groups.add(new CostGroupTotal(g, sum, countByGroup.getOrDefault(g, 0L), f, v));
        }
        return new UnifiedCostAggregation(
                missingBasis > 0, missingBasis, totalFixed, totalVar, totalFixed.add(totalVar), projectedMenuNetRevenue, groups);
    }

    @Transactional(readOnly = true)
    public SupplyCostSummary supplyCosts(UUID cruiseId, CasmsPrincipal actor) {
        operatingBudget(cruiseId, actor);
        var rows = jdbc.query("""
                SELECT currency,cost_component_snapshot,
                    sum(quantity*unit_cost_snapshot) FILTER (WHERE unit_cost_snapshot IS NOT NULL
                        AND cost_component_snapshot IS NOT NULL),
                    count(*) FILTER (WHERE unit_cost_snapshot IS NOT NULL AND cost_component_snapshot IS NOT NULL),
                    count(*) FILTER (WHERE unit_cost_snapshot IS NULL OR cost_component_snapshot IS NULL)
                FROM "CruiseSupplyAssignment"
                WHERE cruise_id=? AND status IN ('DRAFT','CONFIRMED')
                GROUP BY currency,cost_component_snapshot ORDER BY currency,cost_component_snapshot
                """, (rs, row) -> new SupplyCostRow(rs.getString(1),rs.getString(2),rs.getBigDecimal(3),
                        rs.getLong(4),rs.getLong(5)), cruiseId);
        Integer expectedPax = jdbc.queryForList(
                "SELECT expected_passenger_count FROM \"Cruise\" WHERE cruise_id=?", Integer.class, cruiseId)
                .stream().findFirst().orElse(null);
        UnifiedCostAggregation agg = aggregateCruiseCostsVnd(cruiseId, expectedPax);
        long missing = Math.max(rows.stream().mapToLong(SupplyCostRow::missing).sum(), agg.missingBasisCount());
        var totals = rows.stream().filter(row -> row.count()>0)
                .map(row -> new SupplyCostTotal(row.currency(),row.component(),row.amount(),row.count())).toList();
        String status = rows.isEmpty() && agg.groups().isEmpty()
                ? "NO_SELECTIONS" : (missing > 0 ? "INCOMPLETE" : "AVAILABLE");
        return new SupplyCostSummary(status, missing, totals, agg.groups(), agg.totalCostVnd(),
                reconcileNineCategories(agg.groups(), agg.incomplete()));
    }

    private record SupplyCostRow(String currency, String component, BigDecimal amount, long count, long missing) {}

    private static java.time.OffsetDateTime toOffsetDateTime(Object value) {
        if (value == null) return null;
        if (value instanceof java.time.OffsetDateTime odt) return odt;
        if (value instanceof java.sql.Timestamp ts) return ts.toInstant().atOffset(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.Instant inst) return inst.atOffset(java.time.ZoneOffset.UTC);
        return java.time.OffsetDateTime.parse(value.toString());
    }

    public record EconomicsForecast(
            String status, Integer passengers, Integer minimumOperationalPassengers,
            BigDecimal fixedVnd, BigDecimal variablePerPassengerVnd,
            BigDecimal projectedCostVnd, BigDecimal contributionVnd,
            BigDecimal breakEvenPassengers, BigDecimal requiredAverageNetVnd,
            List<CostGroupTotal> costGroups, BigDecimal projectedMenuRevenueVnd,
            BigDecimal roomRevenueVnd, BigDecimal packageRevenueVnd,
            BigDecimal ancillaryRevenueVnd, BigDecimal totalRevenueVnd,
            BigDecimal projectedProfitVnd, BigDecimal profitMarginPercent,
            BigDecimal derivedAvgOccupancy, Integer plannedRoomsTotal,
            Integer plannedRoomMaxCapacity, Integer suggestedPackageCount,
            String packagePriceBasis, String breakEvenNote, List<String> blockers,
            List<BusinessCostCategory> costCategories,
            ForecastMode roomMixMode, ForecastMode packageForecastMode,
            ForecastMode operatingBudgetMode, ForecastMode minPassengersMode,
            Map<String, Integer> recommendedRoomsByType, Map<String, Integer> effectiveRoomsByType,
            Integer recommendedPackageCount, Integer effectivePackageCount, String packageForecastBasis,
            BigDecimal recommendedOperatingBudgetVnd, BigDecimal effectiveOperatingBudgetVnd,
            String budgetBasisStatus, BigDecimal budgetContingencyPct,
            Integer recommendedMinimumOperationalPassengers, Integer effectiveMinimumOperationalPassengers,
            String minPassengersBasis, List<String> warnings, boolean sourceComplete) {

        public EconomicsForecast(String status, Integer passengers, Integer minimumOperationalPassengers,
                                 BigDecimal fixedVnd, BigDecimal variablePerPassengerVnd,
                                 BigDecimal projectedCostVnd, BigDecimal contributionVnd,
                                 BigDecimal breakEvenPassengers, BigDecimal requiredAverageNetVnd,
                                 List<CostGroupTotal> costGroups, BigDecimal projectedMenuRevenueVnd,
                                 BigDecimal roomRevenueVnd, BigDecimal packageRevenueVnd,
                                 BigDecimal ancillaryRevenueVnd, BigDecimal totalRevenueVnd,
                                 BigDecimal projectedProfitVnd, BigDecimal profitMarginPercent,
                                 BigDecimal derivedAvgOccupancy, Integer plannedRoomsTotal,
                                 Integer plannedRoomMaxCapacity, Integer suggestedPackageCount,
                                 String packagePriceBasis, String breakEvenNote, List<String> blockers) {
            this(status, passengers, minimumOperationalPassengers, fixedVnd, variablePerPassengerVnd,
                    projectedCostVnd, contributionVnd, breakEvenPassengers, requiredAverageNetVnd,
                    costGroups, projectedMenuRevenueVnd, roomRevenueVnd, packageRevenueVnd,
                    ancillaryRevenueVnd, totalRevenueVnd, projectedProfitVnd, profitMarginPercent,
                    derivedAvgOccupancy, plannedRoomsTotal, plannedRoomMaxCapacity, suggestedPackageCount,
                    packagePriceBasis, breakEvenNote, blockers, List.of(),
                    ForecastMode.AUTO, ForecastMode.AUTO, ForecastMode.AUTO, ForecastMode.AUTO,
                    null, null, null, null, null, null, null, "INSUFFICIENT_DATA", BigDecimal.ZERO,
                    null, minimumOperationalPassengers, null, List.of(), false);
        }

        public EconomicsForecast(String status, Integer passengers, Integer minimumOperationalPassengers,
                                 BigDecimal fixedVnd, BigDecimal variablePerPassengerVnd,
                                 BigDecimal projectedCostVnd, BigDecimal contributionVnd,
                                 BigDecimal breakEvenPassengers, BigDecimal requiredAverageNetVnd) {
            this(status, passengers, minimumOperationalPassengers, fixedVnd, variablePerPassengerVnd,
                    projectedCostVnd, contributionVnd, breakEvenPassengers, requiredAverageNetVnd,
                    List.of(), BigDecimal.ZERO, null, null, null, null, null, null, null, null, null, null, null,
                    BREAK_EVEN_NOTE, List.of());
        }
        public EconomicsForecast(String status, Integer passengers, Integer minimumOperationalPassengers,
                                 BigDecimal fixedVnd, BigDecimal variablePerPassengerVnd,
                                 BigDecimal projectedCostVnd, BigDecimal contributionVnd,
                                 BigDecimal breakEvenPassengers, BigDecimal requiredAverageNetVnd,
                                 List<CostGroupTotal> costGroups) {
            this(status, passengers, minimumOperationalPassengers, fixedVnd, variablePerPassengerVnd,
                    projectedCostVnd, contributionVnd, breakEvenPassengers, requiredAverageNetVnd,
                    costGroups, BigDecimal.ZERO, null, null, null, null, null, null, null, null, null, null, null,
                    BREAK_EVEN_NOTE, List.of());
        }
        public EconomicsForecast(String status, Integer passengers, Integer minimumOperationalPassengers,
                                 BigDecimal fixedVnd, BigDecimal variablePerPassengerVnd,
                                 BigDecimal projectedCostVnd, BigDecimal contributionVnd,
                                 BigDecimal breakEvenPassengers, BigDecimal requiredAverageNetVnd,
                                 List<CostGroupTotal> costGroups, BigDecimal projectedMenuRevenueVnd) {
            this(status, passengers, minimumOperationalPassengers, fixedVnd, variablePerPassengerVnd,
                    projectedCostVnd, contributionVnd, breakEvenPassengers, requiredAverageNetVnd,
                    costGroups, projectedMenuRevenueVnd, null, null, null, null, null, null, null, null, null, null, null,
                    BREAK_EVEN_NOTE, List.of());
        }
    }

    @Transactional(readOnly = true)
    public EconomicsForecast economicsForecast(UUID cruiseId, CasmsPrincipal actor) {
        operatingBudget(cruiseId, actor);
        return computeEconomicsForecast(cruiseId);
    }

    /**
     * ECO-R2-BE-07D: Builds an immutable economics snapshot payload for plan submission/approval.
     * Captures effective values, modes, recommendations, and forecast totals at submission time.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> economicsSnapshotForPlan(UUID cruiseId) {
        EconomicsForecast f = safeComputeEconomicsForecast(cruiseId);
        if (f == null) return null;
        ForecastAssumption raw = readForecastAssumption(cruiseId);
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("status", f.status());
        snap.put("assumptionRevision", raw.revision());
        snap.put("passengers", f.passengers());
        snap.put("roomMixMode", f.roomMixMode() != null ? f.roomMixMode().name() : null);
        snap.put("effectiveRoomsByType", f.effectiveRoomsByType());
        snap.put("packageForecastMode", f.packageForecastMode() != null ? f.packageForecastMode().name() : null);
        snap.put("effectivePackageCount", f.effectivePackageCount());
        snap.put("packagePriceBasis", f.packagePriceBasis());
        snap.put("operatingBudgetMode", f.operatingBudgetMode() != null ? f.operatingBudgetMode().name() : null);
        snap.put("recommendedOperatingBudgetVnd", f.recommendedOperatingBudgetVnd() == null ? null : f.recommendedOperatingBudgetVnd().toPlainString());
        snap.put("effectiveOperatingBudgetVnd", f.effectiveOperatingBudgetVnd() == null ? null : f.effectiveOperatingBudgetVnd().toPlainString());
        snap.put("minPassengersMode", f.minPassengersMode() != null ? f.minPassengersMode().name() : null);
        snap.put("effectiveMinimumOperationalPassengers", f.effectiveMinimumOperationalPassengers());
        snap.put("breakEvenPassengers", f.breakEvenPassengers() == null ? null : f.breakEvenPassengers().toPlainString());
        snap.put("totalRevenueVnd", f.totalRevenueVnd() == null ? null : f.totalRevenueVnd().toPlainString());
        snap.put("projectedCostVnd", f.projectedCostVnd() == null ? null : f.projectedCostVnd().toPlainString());
        snap.put("projectedProfitVnd", f.projectedProfitVnd() == null ? null : f.projectedProfitVnd().toPlainString());
        snap.put("profitMarginPercent", f.profitMarginPercent() == null ? null : f.profitMarginPercent().toPlainString());
        return snap;
    }

    @Transactional(readOnly = true)
    public List<String> economicsConsistencyBlockers(UUID cruiseId) {
        var raw = readForecastAssumption(cruiseId);
        if (raw.revision() > 0 || raw.forecastRoomsByType() != null || raw.forecastPackageCount() != null) {
            return computeEconomicsForecast(cruiseId).blockers();
        }
        // ECO-R2-BE-07C: Even without a manual assumption row (pure AUTO mode), do not silently bypass
        // real economics data integrity errors on V3 domestic VND cruises, while preserving legacy cruises.
        var meta = jdbc.queryForList("""
                SELECT sale_currency, planned_scope,
                       EXISTS(SELECT 1 FROM "StaffingRequest" sr WHERE sr.cruise_id = c.cruise_id AND sr.workflow_version = 'V3') AS is_v3
                FROM "Cruise" c WHERE c.cruise_id = ?
                """, cruiseId);
        if (meta.isEmpty()) return List.of();
        var m = meta.getFirst();
        if (!Boolean.TRUE.equals(m.get("is_v3"))
                || !"VND".equals(m.get("sale_currency"))
                || !"DOMESTIC".equals(m.get("planned_scope"))) {
            return List.of();
        }
        var blockers = computeEconomicsForecast(cruiseId).blockers();
        return blockers.stream()
                .filter(b -> b.equals("ECONOMICS_COST_BASIS_INCOMPLETE")
                        || b.startsWith("CABIN_RATE_MISSING_OR_STALE:")
                        || b.equals("FORECAST_CAPACITY_INSUFFICIENT")
                        || b.equals("FORECAST_NO_AVAILABLE_CABINS"))
                .toList();
    }

    private EconomicsForecast computeEconomicsForecast(UUID cruiseId) {
        return jdbc.queryForObject("""
                SELECT c.expected_passenger_count, a.minimum_operational_passengers,
                       a.forecast_net_fare_vnd, a.forecast_ancillary_net_vnd,
                       c.sale_currency, c.planned_scope,
                       c.operating_budget_vnd, c.operating_budget_mode, c.operating_budget_contingency_pct
                FROM "Cruise" c LEFT JOIN "CruiseEconomicsAssumption" a USING(cruise_id)
                WHERE c.cruise_id=?
                """, (rs, row) -> {
                    Integer passengers = rs.getObject(1, Integer.class);
                    Integer savedMinimum = rs.getObject(2, Integer.class);
                    BigDecimal ancillary = rs.getBigDecimal(4);
                    String saleCurrency = rs.getString(5);
                    String plannedScope = rs.getString(6);
                    BigDecimal savedBudgetVnd = rs.getBigDecimal(7);
                    ForecastMode budgetMode = ForecastMode.parse(rs.getString(8),
                            savedBudgetVnd != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
                    BigDecimal contingencyPct = rs.getBigDecimal(9);

                    UnifiedCostAggregation agg = aggregateCruiseCostsVnd(cruiseId, passengers);
                    List<BusinessCostCategory> costCategories = reconcileNineCategories(agg.groups(), agg.incomplete());
                    BudgetResolution budgetRes = resolveOperatingBudget(budgetMode, savedBudgetVnd, contingencyPct, agg);

                    boolean supplyIncomplete = agg.incomplete();
                    BigDecimal totalFixed = agg.groups().isEmpty() ? null : agg.totalFixedVnd();
                    BigDecimal totalVariable = agg.totalVariableVnd();
                    List<String> blockers = new ArrayList<>();
                    List<String> warnings = new ArrayList<>(budgetRes.warnings());
                    if (supplyIncomplete) {
                        blockers.add("ECONOMICS_COST_BASIS_INCOMPLETE");
                    }

                    // Canonical commercial revenue: real cabin inventory capacity + room rates + package + ancillary + menu
                    ForecastAssumption assumption = readForecastAssumption(cruiseId);
                    var limits = loadCabinForecastLimits(cruiseId);
                    var roomRec = recommendRoomMix(limits, passengers);
                    ForecastMode roomMode = assumption.roomMixMode() != null
                            ? assumption.roomMixMode()
                            : (assumption.forecastRoomsByType() != null ? ForecastMode.MANUAL : ForecastMode.AUTO);
                    RoomMixEvaluation mixEval;
                    Map<String, Integer> effectiveRooms;
                    if (roomMode == ForecastMode.MANUAL) {
                        mixEval = evaluateRoomMix(assumption.forecastRoomsByType(), limits, passengers);
                        effectiveRooms = mixEval.normalizedRooms();
                        blockers.addAll(mixEval.blockers());
                        if (!mixEval.valid()) {
                            warnings.add("MANUAL_ROOM_MIX_INVALID");
                        }
                    } else {
                        mixEval = roomRec.evaluation();
                        effectiveRooms = roomRec.roomsByType();
                        blockers.addAll(roomRec.blockers());
                    }

                    int totalShipMaxCap = limits.values().stream()
                            .mapToInt(lim -> lim.maxCapacityFor(lim.availableRooms()))
                            .sum();

                    BigDecimal roomRev = null;
                    BigDecimal pkgRev = null;
                    BigDecimal ancRev = null;
                    BigDecimal totalRevenue = null;
                    String pkgBasis = "NONE";
                    boolean mixValid = mixEval != null && mixEval.valid() && effectiveRooms != null;
                    boolean revenueIncomplete = !mixValid;

                    if (mixValid) {
                        roomRev = BigDecimal.ZERO;
                        for (var entry : effectiveRooms.entrySet()) {
                            String cType = entry.getKey();
                            int rooms = entry.getValue();
                            if (rooms == 0) continue;
                            BigDecimal roomRate = jdbc.queryForList("""
                                    WITH calc AS (
                                        SELECT
                                            CASE
                                                WHEN i.start_date IS NOT NULL AND i.end_date IS NOT NULL AND i.end_date > i.start_date
                                                    THEN (i.end_date - i.start_date)::int
                                                WHEN c.departure_datetime IS NOT NULL AND c.return_datetime IS NOT NULL
                                                     AND (c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                                         > (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                                    THEN ((c.return_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                                                          - (c.departure_datetime AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::int
                                                ELSE NULL
                                            END AS nights,
                                            r.amount_vnd,
                                            p.proposed_vnd,
                                            p.revision IS NOT NULL AS has_prop,
                                            p.ship_id AS prop_ship_id,
                                            c.ship_id AS cur_ship_id,
                                            p.nights AS prop_nights,
                                            p.nightly_reference_vnd AS prop_ref_vnd
                                        FROM "Cruise" c
                                        LEFT JOIN "Itinerary" i ON i.cruise_id = c.cruise_id
                                        LEFT JOIN "CruiseRoomPriceProposal" p ON p.cruise_id = c.cruise_id AND p.cabin_type::text = ?
                                        LEFT JOIN "CabinNightlyBaseRate" r ON r.cabin_type::text = ?
                                        WHERE c.cruise_id = ?
                                    )
                                    SELECT CASE
                                        WHEN nights IS NULL OR nights <= 0 OR amount_vnd IS NULL OR amount_vnd <= 0 THEN NULL
                                        WHEN has_prop AND (prop_ship_id IS DISTINCT FROM cur_ship_id
                                                           OR prop_nights IS DISTINCT FROM nights
                                                           OR prop_ref_vnd IS DISTINCT FROM amount_vnd) THEN NULL
                                        ELSE COALESCE(proposed_vnd, amount_vnd * nights)
                                    END
                                    FROM calc
                                    """, BigDecimal.class, cType, cType, cruiseId).stream().findFirst().orElse(null);
                            if (roomRate == null || roomRate.signum() <= 0) {
                                revenueIncomplete = true;
                                blockers.add("CABIN_RATE_MISSING_OR_STALE:" + cType);
                                break;
                            }
                            roomRev = roomRev.add(roomRate.multiply(BigDecimal.valueOf(rooms)));
                        }
                    }

                    // Package revenue (never average multiple bundles; distinguish explicit 0 vs missing price)
                    var bundleOptions = loadCruiseBundleOptions(cruiseId);
                    var pkgRec = recommendPackageForecast(bundleOptions, mixEval, passengers);
                    ForecastMode pkgMode = assumption.packageForecastMode() != null
                            ? assumption.packageForecastMode()
                            : ((assumption.forecastPackageCount() != null || assumption.forecastPackageNetVnd() != null)
                                    ? ForecastMode.MANUAL : ForecastMode.AUTO);
                    Integer effectivePkgCount = pkgMode == ForecastMode.MANUAL
                            ? assumption.forecastPackageCount()
                            : pkgRec.count();
                    String pkgForecastBasis = pkgMode == ForecastMode.MANUAL ? "MANUAL_OVERRIDE" : pkgRec.basis();

                    if (!revenueIncomplete) {
                        var pricedBundles = bundleOptions.stream()
                                .filter(b -> b.netPriceVnd() != null && b.netPriceVnd().signum() > 0).toList();
                        if (pkgMode == ForecastMode.AUTO) {
                            if (pkgRec.count() == null || pkgRec.count() == 0) {
                                pkgRev = BigDecimal.ZERO;
                                pkgBasis = "MULTIPLE_BUNDLES_CONSERVATIVE_ZERO".equals(pkgRec.basis())
                                        ? "MULTIPLE_BUNDLES_CONSERVATIVE_ZERO" : "NONE";
                            } else if (pkgRec.netVnd() != null && pkgRec.netVnd().signum() > 0) {
                                pkgRev = pkgRec.netVnd().multiply(BigDecimal.valueOf(pkgRec.count()));
                                pkgBasis = "CRUISE_BUNDLE";
                            } else {
                                pkgRev = BigDecimal.ZERO;
                                pkgBasis = "NONE";
                            }
                        } else {
                            Integer pkgCount = assumption.forecastPackageCount();
                            BigDecimal pkgNet = resolveManualPackageNet(
                                    assumption.forecastPackageNetVnd(), assumption.forecastPackageId(), bundleOptions);
                            if (pkgCount == null) {
                                if (pkgNet != null && pkgNet.signum() > 0) {
                                    revenueIncomplete = true;
                                    blockers.add("FORECAST_PACKAGE_COUNT_INVALID");
                                } else {
                                    pkgRev = BigDecimal.ZERO;
                                    pkgBasis = "NONE";
                                }
                            } else if (pkgCount < 0 || (passengers != null && pkgCount > passengers)) {
                                revenueIncomplete = true;
                                blockers.add("FORECAST_PACKAGE_COUNT_INVALID");
                            } else if (pkgCount == 0) {
                                pkgRev = BigDecimal.ZERO;
                                pkgBasis = "NONE";
                            } else {
                                if (pkgNet != null && pkgNet.signum() > 0) {
                                    pkgRev = pkgNet.multiply(BigDecimal.valueOf(pkgCount));
                                    pkgBasis = pricedBundles.stream().anyMatch(b -> b.netPriceVnd().compareTo(pkgNet) == 0)
                                            ? "CRUISE_BUNDLE" : "MANUAL_OVERRIDE";
                                } else if (pricedBundles.size() == 1) {
                                    pkgRev = pricedBundles.getFirst().netPriceVnd().multiply(BigDecimal.valueOf(pkgCount));
                                    pkgBasis = "CRUISE_BUNDLE";
                                } else if (pricedBundles.size() > 1) {
                                    revenueIncomplete = true;
                                    pkgBasis = "MULTI_BUNDLE_SELECTION_REQUIRED";
                                    blockers.add("FORECAST_MULTI_PACKAGE_PRICE_REQUIRED");
                                } else {
                                    revenueIncomplete = true;
                                    pkgBasis = "MISSING_PRICE";
                                    blockers.add("FORECAST_PACKAGE_PRICE_REQUIRED");
                                }
                            }
                        }
                    }

                    if (!revenueIncomplete && roomRev != null && pkgRev != null) {
                        ancRev = (ancillary != null && passengers != null && passengers > 0)
                                ? ancillary.multiply(BigDecimal.valueOf(passengers))
                                : BigDecimal.ZERO;
                        totalRevenue = roomRev.add(pkgRev).add(ancRev).add(agg.projectedMenuRevenueVnd());
                    }

                    if (!"VND".equals(saleCurrency)) {
                        blockers.add("ECONOMICS_CURRENCY_UNSUPPORTED");
                    }
                    if (!"DOMESTIC".equals(plannedScope)) {
                        blockers.add("ECONOMICS_SCOPE_UNSUPPORTED");
                    }
                    if (totalFixed == null) {
                        blockers.add("ECONOMICS_FIXED_COST_REQUIRED");
                    }

                    ForecastMode minPaxMode = assumption.minPassengersMode() != null
                            ? assumption.minPassengersMode()
                            : (savedMinimum != null ? ForecastMode.MANUAL : ForecastMode.AUTO);

                    List<String> distinctBlockers = List.copyOf(new LinkedHashSet<>(blockers));
                    BigDecimal derivedOcc = mixEval != null ? mixEval.derivedAvgOccupancy() : null;
                    Integer plannedRoomsTotal = mixEval != null ? mixEval.totalPlannedRooms() : null;
                    Integer plannedRoomMaxCap = mixEval != null ? mixEval.totalMaxCapacity() : null;
                    Integer suggestedPkg = mixEval != null ? mixEval.suggestedPackageCount() : null;

                    if (supplyIncomplete || revenueIncomplete || totalRevenue == null
                            || !"VND".equals(saleCurrency) || !"DOMESTIC".equals(plannedScope)
                            || passengers == null || passengers <= 0 || totalFixed == null) {
                        Integer effectiveMinIncomplete = minPaxMode == ForecastMode.MANUAL ? savedMinimum : null;
                        if (passengers != null && effectiveMinIncomplete != null && passengers < effectiveMinIncomplete) {
                            warnings.add("PASSENGERS_BELOW_MIN_OPERATIONAL");
                        }
                        return new EconomicsForecast("INCOMPLETE", passengers, effectiveMinIncomplete,
                                totalFixed, null, agg.groups().isEmpty() ? null : agg.totalCostVnd(),
                                null, null, null, agg.groups(), agg.projectedMenuRevenueVnd(),
                                roomRev, pkgRev, ancRev, totalRevenue, null, null,
                                derivedOcc, plannedRoomsTotal, plannedRoomMaxCap, suggestedPkg,
                                pkgBasis, BREAK_EVEN_NOTE, distinctBlockers,
                                costCategories, roomMode, pkgMode, budgetMode, minPaxMode,
                                roomRec.roomsByType(), effectiveRooms,
                                pkgRec.count(), effectivePkgCount, pkgForecastBasis,
                                budgetRes.recommendedVnd(), budgetRes.effectiveVnd(),
                                budgetRes.basisStatus(), budgetRes.contingencyPct(),
                                null, effectiveMinIncomplete,
                                minPaxMode == ForecastMode.MANUAL ? "MANUAL_OVERRIDE" : "AWAITING_BREAK_EVEN",
                                List.copyOf(new LinkedHashSet<>(warnings)), false);
                    }
                    BigDecimal count = BigDecimal.valueOf(passengers);
                    BigDecimal variable = totalVariable.divide(count, 8, java.math.RoundingMode.HALF_UP);
                    BigDecimal contributionTotal = totalRevenue.subtract(totalVariable);
                    BigDecimal contribution = contributionTotal.divide(count, 8, java.math.RoundingMode.HALF_UP);
                    boolean finite = contributionTotal.signum() > 0;
                    BigDecimal breakEven = finite ? totalFixed.multiply(count)
                            .divide(contributionTotal, 0, java.math.RoundingMode.CEILING) : null;
                    Integer recommendedMinPax = (finite && breakEven != null && breakEven.signum() > 0)
                            ? breakEven.intValue() : null;
                    Integer effectiveMinPax = minPaxMode == ForecastMode.MANUAL ? savedMinimum : recommendedMinPax;
                    String minPaxBasis = minPaxMode == ForecastMode.MANUAL
                            ? "MANUAL_OVERRIDE"
                            : (recommendedMinPax != null ? "BREAK_EVEN_FINANCIAL" : "NO_FINITE_BREAK_EVEN");

                    if (breakEven != null && totalShipMaxCap > 0 && breakEven.compareTo(BigDecimal.valueOf(totalShipMaxCap)) > 0) {
                        warnings.add("BREAK_EVEN_EXCEEDS_CAPACITY");
                    }
                    if (minPaxMode == ForecastMode.MANUAL && effectiveMinPax != null && breakEven != null
                            && BigDecimal.valueOf(effectiveMinPax).compareTo(breakEven) < 0) {
                        warnings.add("MIN_PASSENGERS_BELOW_BREAK_EVEN");
                    }
                    if (effectiveMinPax != null && passengers < effectiveMinPax) {
                        warnings.add("PASSENGERS_BELOW_MIN_OPERATIONAL");
                    }

                    BigDecimal cost = agg.totalCostVnd();
                    BigDecimal profit = totalRevenue.subtract(cost);
                    BigDecimal marginPct = totalRevenue.signum() > 0
                            ? profit.multiply(BigDecimal.valueOf(100)).divide(totalRevenue, 2, java.math.RoundingMode.HALF_UP)
                            : null;
                    return new EconomicsForecast(finite ? "COMPLETE" : "NO_FINITE_BREAK_EVEN",
                            passengers, effectiveMinPax, totalFixed, variable, cost, contribution, breakEven,
                            cost.divide(count, 8, java.math.RoundingMode.HALF_UP), agg.groups(),
                            agg.projectedMenuRevenueVnd(),
                            roomRev, pkgRev, ancRev, totalRevenue, profit, marginPct,
                            derivedOcc, plannedRoomsTotal, plannedRoomMaxCap, suggestedPkg,
                            pkgBasis, BREAK_EVEN_NOTE, distinctBlockers,
                            costCategories, roomMode, pkgMode, budgetMode, minPaxMode,
                            roomRec.roomsByType(), effectiveRooms,
                            pkgRec.count(), effectivePkgCount, pkgForecastBasis,
                            budgetRes.recommendedVnd(), budgetRes.effectiveVnd(),
                            budgetRes.basisStatus(), budgetRes.contingencyPct(),
                            recommendedMinPax, effectiveMinPax, minPaxBasis,
                            List.copyOf(new LinkedHashSet<>(warnings)), distinctBlockers.isEmpty());
                }, cruiseId);
    }

    @Transactional
    public OperatingBudget saveOperatingBudget(
            UUID cruiseId, Long expectedRevision, BigDecimal amount, CasmsPrincipal actor) {
        Cruise cruise = lockedCruise(cruiseId);
        var review = planReview(cruiseId);
        if (!canEditOperatingBudget(cruise, actor, review)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_BUDGET_EDIT_FORBIDDEN",
                    "Người phụ trách chỉ có thể cập nhật ngân sách khi đang chuẩn bị tour.");
        }
        if (!Objects.equals(cruise.getRevision(), expectedRevision)) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Tour đã được cập nhật. Tải lại thông tin trước khi lưu ngân sách.");
        }
        if (amount == null || amount.signum() <= 0 || amount.precision() > 18 || amount.scale() != 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PREPARATION_BUDGET_INVALID",
                    "Ngân sách phải là số VND nguyên dương, tối đa 18 chữ số.");
        }
        Long beforeRevision = cruise.getRevision();
        var beforeAmount = cruise.getOperatingBudgetVnd();
        var beforeMode = cruise.getOperatingBudgetMode();
        cruise.setOperatingBudgetVnd(amount);
        cruise.setOperatingBudgetMode(ForecastMode.MANUAL.name());
        cruiseRepository.saveAndFlush(cruise);
        var view = budgetView(cruise, actor, review);
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("previousAmountVnd", beforeAmount == null ? null : beforeAmount.toPlainString());
        snapshot.put("previousMode", beforeMode);
        snapshot.put("amountVnd", amount.toPlainString());
        snapshot.put("mode", ForecastMode.MANUAL.name());
        snapshot.put("status", view.status());
        event(cruise, BUDGET_SECTION, cruise.getRevision(), "BUDGET_SAVE", actor.getUserId(), null,
                snapshot, review.status(), beforeRevision);
        return view;
    }

    @Transactional
    public OperatingBudget resetOperatingBudgetToAuto(
            UUID cruiseId, Long expectedRevision, CasmsPrincipal actor) {
        Cruise cruise = lockedCruise(cruiseId);
        var review = planReview(cruiseId);
        if (!canEditOperatingBudget(cruise, actor, review)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "PREPARATION_BUDGET_EDIT_FORBIDDEN",
                    "Người phụ trách chỉ có thể khôi phục ngân sách tự động khi đang chuẩn bị tour.");
        }
        if (!Objects.equals(cruise.getRevision(), expectedRevision)) {
            throw new BusinessException(HttpStatus.CONFLICT, "STALE_REVISION",
                    "Tour đã được cập nhật. Tải lại thông tin trước khi khôi phục ngân sách.");
        }
        Long beforeRevision = cruise.getRevision();
        var beforeAmount = cruise.getOperatingBudgetVnd();
        var beforeMode = cruise.getOperatingBudgetMode();
        cruise.setOperatingBudgetVnd(null);
        cruise.setOperatingBudgetMode(ForecastMode.AUTO.name());
        cruiseRepository.saveAndFlush(cruise);
        var view = budgetView(cruise, actor, review);
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("previousAmountVnd", beforeAmount == null ? null : beforeAmount.toPlainString());
        snapshot.put("previousMode", beforeMode);
        snapshot.put("amountVnd", view.effectiveAmountVnd());
        snapshot.put("mode", ForecastMode.AUTO.name());
        snapshot.put("status", view.status());
        event(cruise, BUDGET_SECTION, cruise.getRevision(), "BUDGET_RESET_AUTO", actor.getUserId(),
                "Khôi phục ngân sách vận hành về đề xuất tự động",
                snapshot, review.status(), beforeRevision);
        return view;
    }

    @Transactional
    public OperatingBudget submitOperatingBudget(
            UUID cruiseId, long expectedRevision, long expectedReviewRevision, UUID actorId) {
        throw independentBudgetRetired();
    }

    @Transactional
    public OperatingBudget reviewOperatingBudget(UUID cruiseId, long expectedReviewRevision,
            BudgetDecision decision, String reason, UUID actorId) {
        throw independentBudgetRetired();
    }

    private BusinessException independentBudgetRetired() {
        return new BusinessException(HttpStatus.GONE, "OPERATING_BUDGET_REVIEW_RETIRED",
                "Ngân sách được gửi và xét duyệt cùng hồ sơ chuyến.");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> coordinatorCandidates(
            UUID cruiseId, CasmsPrincipal principal) {
        var actor = currentActor();
        if (actor == null
                || principal == null
                || !actor.getUserId().equals(principal.getUserId())
                || !actor.hasRole(Role.OPERATIONS_MANAGER)
                || !actor.hasAuthority("CRUISE_STAFF_ASSIGN"))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "PREPARATION_ACTION_FORBIDDEN",
                    "OPS coordinator assignment permission required");
        cruiseRepository
                .findById(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
        return jdbc.queryForList(
                "SELECT u.user_id AS id,u.username AS name FROM \"User\" u WHERE u.status='ACTIVE'"
                    + " AND EXISTS(SELECT 1 FROM \"UserRole\" r WHERE r.user_id=u.user_id AND"
                    + " r.role='CRUISE_MANAGER') ORDER BY u.username,u.user_id");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> events(UUID cruiseId, CasmsPrincipal principal) {
        var actor = currentActor();
        if (actor == null
                || principal == null
                || !actor.getUserId().equals(principal.getUserId())
                || !actor.hasAuthority("CRUISE_PREPARATION_READ"))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "PREPARATION_ACTION_FORBIDDEN",
                    "Preparation read permission required");
        var cruise = cruiseRepository
                .findById(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
        boolean budgetVisible = submissionScope(cruise, actor)
                || permitted(actor, false) && budgetReview(cruiseId).revision() > 0;
        return jdbc.queryForList("""
                SELECT event_id AS "eventId", section_code AS "sectionCode", revision,
                    previous_revision AS "previousRevision", previous_status AS "previousStatus",
                    action, actor_id AS "actorId", occurred_at AS "occurredAt", reason,
                    snapshot::text AS snapshot
                FROM "CruisePreparationEvent"
                WHERE cruise_id=? AND (? OR section_code IS DISTINCT FROM ?)
                ORDER BY occurred_at,event_id
                """, cruiseId, budgetVisible, BUDGET_SECTION).stream().map(row -> {
            var result = new LinkedHashMap<>(row);
            try {
                result.put("snapshot", mapper.readTree((String) row.get("snapshot")));
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Không đọc được lịch sử hồ sơ chuẩn bị", ex);
            }
            return (Map<String, Object>) result;
        }).toList();
    }

    private void event(
            Cruise cruise,
            String section,
            Long revision,
            String action,
            UUID actor,
            String reason,
            Object snapshot) {
        event(cruise, section, revision, action, actor, reason, snapshot, null, null);
    }

    private void event(Cruise cruise, String section, Long revision, String action, UUID actor,
            String reason, Object snapshot, String previousStatus, Long previousRevision) {
        try {
            jdbc.update(
                    """
                    INSERT INTO "CruisePreparationEvent"
                    (event_id,cruise_id,section_code,revision,action,actor_id,reason,snapshot,
                        previous_status,previous_revision)
                    VALUES(?,?,?,?,?,?,?,?::jsonb,?,?)
                    """,
                    UUID.randomUUID(),
                    cruise.getCruiseId(),
                    section,
                    revision,
                    action,
                    actor,
                    reason,
                    mapper.writeValueAsString(snapshot),
                    previousStatus,
                    previousRevision);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Transactional
    public CruisePreparationResponse assignCoordinator(
            UUID cruiseId, UUID coordinatorId, Long expectedRevision, UUID actorId) {
        var actor = currentActor();
        if (actor == null
                || !Objects.equals(actorId, actor.getUserId())
                || !actor.hasRole(Role.OPERATIONS_MANAGER)
                || !actor.hasAuthority("CRUISE_STAFF_ASSIGN"))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "PREPARATION_ACTION_FORBIDDEN",
                    "Only OPS may assign preparation coordinator");
        Cruise cruise = lockedCruise(cruiseId);
        if (expectedRevision == null || !expectedRevision.equals(cruise.getRevision()))
            throw new BusinessException(
                    HttpStatus.CONFLICT, "STALE_REVISION", "Cruise revision changed");
        var coordinator =
                userRepository
                        .findById(coordinatorId)
                        .orElseThrow(() -> new ResourceNotFoundException("User", coordinatorId));
        if (!coordinator.hasRole(Role.CRUISE_MANAGER)
                || coordinator.getStatus() != UserStatus.ACTIVE)
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PREPARATION_COORDINATOR_INVALID",
                    "Coordinator must be an active CRM");
        if (cruise.getPreparationCoordinator() != null
                && coordinatorId.equals(cruise.getPreparationCoordinator().getUserId()))
            return getPreparationDashboard(cruiseId, actor);
        UUID previous =
                cruise.getPreparationCoordinator() == null
                        ? null
                        : cruise.getPreparationCoordinator().getUserId();
        cruise.setPreparationCoordinator(coordinator);
        cruiseRepository.saveAndFlush(cruise);
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("previousCoordinatorId", previous);
        snapshot.put("coordinatorId", coordinatorId);
        event(cruise, null, cruise.getRevision(), "ASSIGN_COORDINATOR", actorId, null, snapshot);
        return getPreparationDashboard(cruiseId, actor);
    }

    private CasmsPrincipal requireActor(UUID actorId, boolean submission) {
        var authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();
        if (authentication == null
                || !(authentication.getPrincipal() instanceof CasmsPrincipal principal)
                || actorId == null
                || !actorId.equals(principal.getUserId()))
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTH_REQUIRED",
                    "Authenticated preparation actor required");
        String permission = submission ? "CRUISE_PREPARATION_SUBMIT" : "CRUISE_PREPARATION_CONFIRM";
        if ((!submission && !principal.hasRole(Role.OPERATIONS_MANAGER))
                || !principal.hasAuthority(permission))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "PREPARATION_ACTION_FORBIDDEN",
                    "Preparation role and effective permission required");
        return principal;
    }

    private static final List<SectionTemplate> TEMPLATES =
            List.of(
                    new SectionTemplate(
                            "TECHNICAL_NAUTICAL", "Kỹ thuật Hàng hải & Tàu", "SHIP_MANAGER"),
                    new SectionTemplate("HOTEL_CABIN", "Cabin phục vụ khách", "CRUISE_MANAGER"),
                    new SectionTemplate(
                            "ENTERTAINMENT_SHORE",
                            "Hoạt động Giải trí & Tour bờ",
                            "CRUISE_MANAGER"),
                    new SectionTemplate(
                            "SAFETY_CREW", "Nhân sự phục vụ trên tàu", "OPERATIONS_MANAGER"));

    private record SectionTemplate(String code, String name, String ownerRole) {}

    private static final Set<String> REVIEW_STATES = Set.of("SUBMITTED", "CONFIRMED", "RETURNED", "REJECTED", "STALE");

    private static String sectionSubmitterRole(String sectionCode) {
        return "TECHNICAL_NAUTICAL".equals(sectionCode) ? "SHIP_MANAGER" : "CRUISE_MANAGER";
    }

    public record GroupReviewSummary(UUID cruiseId, String cruiseCode, String cruiseName,
            String sectionCode, String sectionName, String status, Instant submittedAt,
            UUID shipId, String shipName, Instant departureDatetime) {}

    public record SubmittedCheck(String name, boolean ready, boolean required) {}

    public record GroupReview(GroupReviewSummary summary, long revision, String evidence,
            String returnReason, List<SubmittedCheck> checks, List<String> allowedActions) {}

    @Transactional(readOnly = true)
    public List<GroupReviewSummary> submittedGroupReviews(UUID actorId) {
        requireActor(actorId, false);
        return preparationSectionRepository.findSubmittedReviews(
                TEMPLATES.stream().map(SectionTemplate::code).toList(), REVIEW_STATES)
                .stream()
                .filter(section -> hasPreparationReviewScope(section.getCruise().getCruiseId(), actorId))
                .map(this::reviewSummary).toList();
    }

    @Transactional(readOnly = true)
    public GroupReview submittedGroupReview(UUID cruiseId, String sectionCode, UUID actorId) {
        requireActor(actorId, false);
        if (!hasPreparationReviewScope(cruiseId, actorId)) {
            throw new org.springframework.security.access.AccessDeniedException("Cruise dossier is outside assigned review scope");
        }
        var section = preparationSectionRepository.findByCruiseCruiseIdAndSectionCode(cruiseId, sectionCode)
                .filter(s -> s.getSubmittedAt() != null && REVIEW_STATES.contains(s.getStatus()))
                .filter(s -> TEMPLATES.stream().anyMatch(template -> template.code().equals(sectionCode)))
                .orElseThrow(() -> new ResourceNotFoundException("Hồ sơ nhóm đã gửi", sectionCode));
        var checks = jdbc.query("""
                SELECT snapshot FROM "CruisePreparationEvent"
                WHERE cruise_id = ? AND section_code = ? AND action = 'SUBMIT'
                ORDER BY occurred_at DESC, revision DESC LIMIT 1
                """, (rs, index) -> submittedChecks(rs.getString(1)), cruiseId, sectionCode)
                .stream().findFirst().orElse(List.of());
        return new GroupReview(reviewSummary(section), section.getRevision(), section.getEvidence(),
                section.getReturnReason(), checks, allowedActions(section,
                        computeCheckItems(section.getCruise(), sectionCode)).stream()
                        .filter(action -> !action.equals("SUBMIT")).toList());
    }

    private boolean hasPreparationReviewScope(UUID cruiseId, UUID actorId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT %s FROM "Cruise" c WHERE c.cruise_id=?
                """.formatted(AssignedCruiseManagers.reviewScope("c.cruise_id", "?")), Boolean.class, actorId, cruiseId));
    }

    private List<SubmittedCheck> submittedChecks(String snapshot) {
        if (snapshot == null) return List.of();
        try {
            var checks = new ArrayList<SubmittedCheck>();
            for (var item : mapper.readTree(snapshot).path("checkItems")) {
                checks.add(new SubmittedCheck(item.path("itemName").asText(),
                        item.path("ready").asBoolean(), item.path("required").asBoolean()));
            }
            return checks;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không đọc được hồ sơ nhóm đã gửi", e);
        }
    }

    private GroupReviewSummary reviewSummary(CruisePreparationSection section) {
        var cruise = section.getCruise();
        var ship = cruise.getShip();
        return new GroupReviewSummary(cruise.getCruiseId(), cruise.getCruiseCode(), cruise.getCruiseName(),
                section.getSectionCode(), section.getSectionName(), section.getStatus(), section.getSubmittedAt(),
                ship != null ? ship.getShipId() : null, ship != null ? ship.getShipName() : null,
                cruise.getDepartureDatetime());
    }

    @Transactional(readOnly = true)
    public CruisePreparationResponse getPreparationDashboard(UUID cruiseId) {
        return getPreparationDashboard(cruiseId, null);
    }

    @Transactional(readOnly = true)
    public CruisePreparationResponse getPreparationDashboard(
            UUID cruiseId, CasmsPrincipal principal) {
        Cruise cruise =
                cruiseRepository
                        .findById(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        // A legacy Cruise can predate preparation records. The read model still exposes the
        // standard work areas, with current checks and NOT_STARTED defaults, without writes.
        List<CruisePreparationSection> sections =
                new ArrayList<>(
                        preparationSectionRepository
                                .findByCruiseCruiseIdOrderBySectionCodeAsc(cruiseId)
                                .stream()
                                .filter(
                                        section ->
                                                TEMPLATES.stream()
                                                        .anyMatch(
                                                                template ->
                                                                        template.code()
                                                                                .equals(
                                                                                        section
                                                                                                .getSectionCode())))
                                .toList());
        Set<String> existingCodes = new HashSet<>();
        sections.forEach(section -> existingCodes.add(section.getSectionCode()));
        for (SectionTemplate template : TEMPLATES) {
            if (!existingCodes.contains(template.code()))
                sections.add(newSection(cruise, template));
        }
        sections.sort(Comparator.comparing(CruisePreparationSection::getSectionCode));
        List<CruisePreparationSectionResponse> sectionResponses = new ArrayList<>();

        boolean allConfirmed = sections.size() == TEMPLATES.size();
        for (CruisePreparationSection section : sections) {
            if (!"CONFIRMED".equalsIgnoreCase(section.getStatus())) {
                allConfirmed = false;
            }
            List<PreparationCheckItemDto> checkItems =
                    computeCheckItems(cruise, section.getSectionCode());
            if (checkItems.stream()
                    .anyMatch(i -> Boolean.TRUE.equals(i.getRequired()) && !i.isReady()))
                allConfirmed = false;
            sectionResponses.add(mapToResponse(section, checkItems));
        }

        String overallStatus =
                allConfirmed
                        ? "CONFIRMED"
                        : (sections.size() == TEMPLATES.size()
                                        && sectionResponses.stream()
                                                .allMatch(
                                                        s ->
                                                                "SUBMITTED".equals(s.getStatus())
                                                                        || "CONFIRMED"
                                                                                .equals(
                                                                                        s
                                                                                                .getStatus()))
                                ? "READY_FOR_SIGNOFF"
                                : "INCOMPLETE");

        return CruisePreparationResponse.builder()
                .cruiseId(cruise.getCruiseId())
                .cruiseCode(cruise.getCruiseCode())
                .cruiseName(cruise.getCruiseName())
                .cruiseStatus(cruise.getStatus().name())
                .coordinatorUserId(
                        cruise.getPreparationCoordinator() == null
                                ? null
                                : cruise.getPreparationCoordinator().getUserId())
                .coordinatorUsername(
                        cruise.getPreparationCoordinator() == null
                                ? null
                                : cruise.getPreparationCoordinator().getUsername())
                .cruiseRevision(cruise.getRevision())
                .operatingBudgetVnd(cruise.getOperatingBudgetVnd() == null
                        ? null : cruise.getOperatingBudgetVnd().toPlainString())
                .canAssignCoordinator(
                        principal != null
                                && principal.hasRole(
                                        Role.OPERATIONS_MANAGER)
                                && principal.hasAuthority("CRUISE_STAFF_ASSIGN"))
                .overallStatus(overallStatus)
                .allConfirmed(allConfirmed)
                .sections(sectionResponses)
                .lastUpdatedAt(Instant.now())
                .build();
    }

    @Transactional
    public void initializeSections(Cruise cruise) {
        ensureSectionsInitialized(cruise);
    }

    @Transactional
    public void submitDossier(
            UUID cruiseId, String evidence, Map<String, Long> expectedRevisions, UUID actorId) {
        var actor = requireActor(actorId, true);
        Cruise cruise = lockedCruise(cruiseId);
        if (!submissionScope(cruise, actor))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "PREPARATION_CRUISE_SCOPE_FORBIDDEN",
                    "Only the assigned preparation coordinator may submit the dossier");
        var coordinatorSections = TEMPLATES.stream()
                .filter(t -> Role.CRUISE_MANAGER.name().equals(t.ownerRole())).toList();
        if (expectedRevisions == null
                || coordinatorSections.stream().anyMatch(t -> !expectedRevisions.containsKey(t.code())))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PREPARATION_REVISIONS_REQUIRED",
                    "Read the coordinator's preparation sections before submitting");
        programPolicy.requireComplete(cruiseId);
        ensureSectionsInitialized(cruise);
        List<CruisePreparationSection> pending = new ArrayList<>();
        for (var template : coordinatorSections) {
            var section =
                    preparationSectionRepository
                            .findByCruiseCruiseIdAndSectionCodeForUpdate(cruiseId, template.code())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "CruisePreparationSection", template.code()));
            if (!Objects.equals(expectedRevisions.get(template.code()), section.getRevision()))
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "STALE_REVISION",
                        "Preparation evidence changed before submission");
            if (!Set.of("SUBMITTED", "CONFIRMED").contains(section.getStatus())) {
                if (!SUBMITTABLE.contains(section.getStatus()))
                    throw new BusinessException(
                            HttpStatus.CONFLICT,
                            "INVALID_SECTION_STATUS",
                            "Preparation section cannot be submitted");
                pending.add(section);
            }
        }
        if (!pending.isEmpty() && (evidence == null || evidence.isBlank()))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PREPARATION_EVIDENCE_REQUIRED",
                    "Preparation evidence required");
        // Joins the plan submission transaction: any later failure rolls back every section and its
        // event.
        // Existing submitted/confirmed groups retain their original evidence and decisions.
        for (var section : pending) {
            var request = new CruisePreparationSubmitRequest();
            request.setExpectedRevision(section.getRevision());
            request.setEvidence(evidence.trim());
            submitSection(cruiseId, section.getSectionCode(), request, actorId, Set.of());
        }
    }

    @Transactional
    public CruisePreparationSectionResponse submitSection(
            UUID cruiseId,
            String sectionCode,
            CruisePreparationSubmitRequest request,
            UUID actorId,
            Set<String> roles) {
        if (TEMPLATES.stream().noneMatch(template -> template.code().equals(sectionCode)))
            throw new ResourceNotFoundException("Active CruisePreparationSection", sectionCode);
        var actor = requireActor(actorId, true);
        Cruise cruise = lockedCruise(cruiseId);
        if (!sectionSubmissionScope(cruise, sectionCode, actor))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "PREPARATION_CRUISE_SCOPE_FORBIDDEN",
                    "Only the assigned preparation section owner can submit");
        ensureSectionsInitialized(cruise);
        CruisePreparationSection section =
                preparationSectionRepository
                        .findByCruiseCruiseIdAndSectionCodeForUpdate(cruiseId, sectionCode)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "CruisePreparationSection", sectionCode));

        if (request == null
                || request.getExpectedRevision() == null
                || !request.getExpectedRevision().equals(section.getRevision())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STALE_REVISION",
                    String.format(
                            "Phân hệ chuẩn bị đã bị cập nhật (revision hiện tại: %d, mong đợi: %d)",
                            section.getRevision(),
                            request != null ? request.getExpectedRevision() : null));
        }

        if (request.getEvidence() == null || request.getEvidence().isBlank())
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PREPARATION_EVIDENCE_REQUIRED",
                    "Preparation evidence required");
        if ("SUBMITTED".equalsIgnoreCase(section.getStatus()))
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SECTION_ALREADY_SUBMITTED",
                    "Preparation section already submitted");

        if ("CONFIRMED".equalsIgnoreCase(section.getStatus())) {
            throw new BusinessException(
                    "SECTION_ALREADY_CONFIRMED",
                    "Phân hệ này đã được phê duyệt xác nhận (CONFIRMED)");
        }

        if (!SUBMITTABLE.contains(section.getStatus()))
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_SECTION_STATUS",
                    "Preparation section cannot be submitted");
        String previousStatus = section.getStatus();
        Long previousRevision = section.getRevision();
        section.setStatus("SUBMITTED");
        section.setEvidence(request.getEvidence());
        if (request.getNotes() != null) {
            section.setNotes(request.getNotes());
        }
        section.setSubmittedByUserId(actorId);
        section.setSubmittedAt(Instant.now());
        section.setReturnReason(null);
        section.setReturnedAt(null);
        section.setReturnedByUserId(null);
        section.setConfirmedByUserId(null);
        section.setConfirmedByUsername(null);
        section.setConfirmedAt(null);

        section = preparationSectionRepository.saveAndFlush(section);
        event(
                cruise,
                sectionCode,
                section.getRevision(),
                "SUBMIT",
                actorId,
                null,
                mapToResponse(section, computeCheckItems(cruise, sectionCode)),
                previousStatus, previousRevision);
        log.info(
                "Submitted preparation section {} for cruise {} by user {}",
                sectionCode,
                cruiseId,
                actorId);
        return mapToResponse(section, computeCheckItems(section.getCruise(), sectionCode));
    }

    @Transactional
    public CruisePreparationSectionResponse confirmSection(
            UUID cruiseId,
            String sectionCode,
            CruisePreparationConfirmRequest request,
            UUID actorId,
            String actorUsername) {
        if (TEMPLATES.stream().noneMatch(template -> template.code().equals(sectionCode)))
            throw new ResourceNotFoundException("Active CruisePreparationSection", sectionCode);
        CasmsPrincipal actor = requireActor(actorId, false);
        lockedCruise(cruiseId);
        CruisePreparationSection section =
                preparationSectionRepository
                        .findByCruiseCruiseIdAndSectionCodeForUpdate(cruiseId, sectionCode)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "CruisePreparationSection", sectionCode));

        if (request == null
                || request.getExpectedRevision() == null
                || !request.getExpectedRevision().equals(section.getRevision())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STALE_REVISION",
                    String.format(
                            "Phân hệ chuẩn bị đã bị cập nhật (revision hiện tại: %d, mong đợi: %d)",
                            section.getRevision(),
                            request != null ? request.getExpectedRevision() : null));
        }

        if (!"SUBMITTED".equalsIgnoreCase(section.getStatus())) {
            throw new BusinessException(
                    "SECTION_NOT_SUBMITTED",
                    "Chỉ có thể xác nhận phân hệ đang ở trạng thái SUBMITTED (hiện tại: "
                            + section.getStatus()
                            + ")");
        }

        // Maker-Checker: người nộp bằng chứng không được tự duyệt cho chính mình
        if (section.getSubmittedByUserId() != null
                && section.getSubmittedByUserId().equals(actorId)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "SELF_APPROVAL_FORBIDDEN",
                    "Người nộp hồ sơ chuẩn bị không được tự phê duyệt xác nhận phân hệ này");
        }

        // BE-H05: Chặn confirm khi item bắt buộc chưa đạt tiêu chuẩn
        List<PreparationCheckItemDto> checkItems =
                computeCheckItems(section.getCruise(), sectionCode);
        List<String> failedRequired =
                checkItems.stream()
                        .filter(item -> Boolean.TRUE.equals(item.getRequired()) && !item.isReady())
                        .map(PreparationCheckItemDto::getItemName)
                        .toList();
        if (!failedRequired.isEmpty()) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "SECTION_PREREQUISITES_NOT_MET",
                    "Không thể xác nhận phân hệ "
                            + section.getSectionName()
                            + " do còn hạng mục bắt buộc chưa đạt tiêu chuẩn: "
                            + String.join(", ", failedRequired));
        }

        String previousStatus = section.getStatus();
        Long previousRevision = section.getRevision();
        section.setStatus("CONFIRMED");
        section.setConfirmedByUserId(actorId);
        section.setConfirmedByUsername(actor.getUsername());
        section.setConfirmedAt(Instant.now());
        if (request != null && request.getNotes() != null) {
            String existingNotes = section.getNotes() != null ? section.getNotes() + " | " : "";
            section.setNotes(existingNotes + "Xác nhận: " + request.getNotes());
        }

        section = preparationSectionRepository.saveAndFlush(section);
        var response = mapToResponse(section, checkItems, previousRevision);
        event(
                section.getCruise(),
                sectionCode,
                section.getRevision(),
                "CONFIRM",
                actorId,
                request.getNotes(),
                response,
                previousStatus, previousRevision);
        log.info(
                "Confirmed preparation section {} for cruise {} by user {}",
                sectionCode,
                cruiseId,
                actorUsername);
        return response;
    }

    @Transactional
    public CruisePreparationSectionResponse returnSection(
            UUID cruiseId,
            String sectionCode,
            CruisePreparationReturnRequest request,
            UUID actorId) {
        return decideSection(cruiseId, sectionCode, request, actorId, false);
    }

    @Transactional
    public CruisePreparationSectionResponse rejectSection(
            UUID cruiseId, String sectionCode, CruisePreparationReturnRequest request, UUID actorId) {
        return decideSection(cruiseId, sectionCode, request, actorId, true);
    }

    private CruisePreparationSectionResponse decideSection(
            UUID cruiseId, String sectionCode, CruisePreparationReturnRequest request,
            UUID actorId, boolean reject) {
        if (TEMPLATES.stream().noneMatch(template -> template.code().equals(sectionCode)))
            throw new ResourceNotFoundException("Active CruisePreparationSection", sectionCode);
        requireActor(actorId, false);
        lockedCruise(cruiseId);
        CruisePreparationSection section =
                preparationSectionRepository
                        .findByCruiseCruiseIdAndSectionCodeForUpdate(cruiseId, sectionCode)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "CruisePreparationSection", sectionCode));

        if (request == null
                || request.getExpectedRevision() == null
                || !request.getExpectedRevision().equals(section.getRevision())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STALE_REVISION",
                    String.format(
                            "Phân hệ chuẩn bị đã bị cập nhật (revision hiện tại: %d, mong đợi: %d)",
                            section.getRevision(),
                            request != null ? request.getExpectedRevision() : null));
        }

        if (request.getReason() == null || request.getReason().isBlank())
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PREPARATION_RETURN_REASON_REQUIRED",
                    "Return reason required");

        if (actorId.equals(section.getSubmittedByUserId())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SELF_APPROVAL_FORBIDDEN",
                    "Người nộp hồ sơ không thể tự quyết định nhóm mình đã gửi.");
        }

        if (!"SUBMITTED".equals(section.getStatus())
                && (reject || !"CONFIRMED".equals(section.getStatus()))) {
            throw new BusinessException(
                    HttpStatus.CONFLICT, "INVALID_SECTION_STATUS",
                    "Không thể quyết định hồ sơ ở trạng thái " + section.getStatus());
        }

        String previousStatus = section.getStatus();
        Long previousRevision = section.getRevision();
        Long submittedRevision = submittedRevision(section);
        section.setStatus(reject ? "REJECTED" : "RETURNED");
        section.setReturnedByUserId(actorId);
        section.setReturnReason(request.getReason());
        section.setReturnedAt(Instant.now());
        if (request.getNotes() != null) {
            section.setNotes(request.getNotes());
        }

        section = preparationSectionRepository.saveAndFlush(section);
        var response = mapToResponse(section, computeCheckItems(section.getCruise(), sectionCode), submittedRevision);
        event(
                section.getCruise(),
                sectionCode,
                section.getRevision(),
                reject ? "REJECT" : "RETURN",
                actorId,
                request.getReason(),
                response,
                previousStatus, previousRevision);
        log.info(
                "Reviewed preparation section {} for cruise {} by user {}",
                sectionCode,
                cruiseId,
                actorId);
        return response;
    }

    @Transactional
    public void invalidateSignoffs(UUID cruiseId, String reason) {
        invalidateSignoffs(cruiseId, null, reason);
    }

    @Transactional
    public void invalidateSignoffs(UUID cruiseId, String targetSectionCode, String reason) {
        invalidateSignoffsForSections(
                cruiseId, targetSectionCode == null ? null : List.of(targetSectionCode), reason);
    }

    @Transactional
    public List<String> invalidateSignoffsForSections(
            UUID cruiseId, List<String> targetSectionCodes, String reason) {
        Set<String> allowedCodes = targetSectionCodes == null
                ? null
                : targetSectionCodes.stream().map(c -> c.toUpperCase(Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
        List<String> invalidated = new ArrayList<>();
        List<CruisePreparationSection> sections =
                preparationSectionRepository.findByCruiseCruiseIdOrderBySectionCodeAsc(cruiseId);
        for (CruisePreparationSection section : sections) {
            if (allowedCodes != null
                    && !allowedCodes.contains(section.getSectionCode().toUpperCase(Locale.ROOT))) {
                continue;
            }
            if (Set.of("SUBMITTED", "CONFIRMED").contains(section.getStatus())) {
                String previousStatus = section.getStatus();
                Long previousRevision = section.getRevision();
                section.setStatus("STALE");
                section.setReturnReason(
                        "Hủy xác nhận tự động do thay đổi thông tin chuyến khởi hành: " + reason);
                section.setReturnedAt(Instant.now());
                var actor = currentActor();
                section.setReturnedByUserId(actor == null ? null : actor.getUserId());
                preparationSectionRepository.saveAndFlush(section);
                event(
                        section.getCruise(),
                        section.getSectionCode(),
                        section.getRevision(),
                        "INVALIDATE",
                        actor == null ? null : actor.getUserId(),
                        reason,
                        mapToResponse(section, computeCheckItems(section.getCruise(), section.getSectionCode())),
                        previousStatus, previousRevision);
                invalidated.add(section.getSectionCode());
                log.info(
                        "Invalidated confirmation for preparation section {} on cruise {}",
                        section.getSectionCode(),
                        cruiseId);
            }
        }
        return invalidated;
    }

    private CruisePreparationSection newSection(Cruise cruise, SectionTemplate template) {
        CruisePreparationSection section = new CruisePreparationSection();
        section.setCruise(cruise);
        section.setSectionCode(template.code());
        section.setSectionName(template.name());
        section.setOwnerRole(template.ownerRole());
        section.setStatus("NOT_STARTED");
        section.setRevision(0L);
        return section;
    }

    private void ensureSectionsInitialized(Cruise cruise) {
        Set<String> existingCodes = new HashSet<>();
        preparationSectionRepository
                .findByCruiseCruiseIdOrderBySectionCodeAsc(cruise.getCruiseId())
                .forEach(section -> existingCodes.add(section.getSectionCode()));
        for (SectionTemplate template : TEMPLATES) {
            if (!existingCodes.contains(template.code())) {
                preparationSectionRepository.save(newSection(cruise, template));
            }
        }
        preparationSectionRepository.flush();
    }

    private List<PreparationCheckItemDto> computeCheckItems(Cruise cruise, String sectionCode) {
        List<PreparationCheckItemDto> items = new ArrayList<>();
        UUID cruiseId = cruise.getCruiseId();
        Ship ship = cruise.getShip();

        switch (sectionCode) {
            case "TECHNICAL_NAUTICAL" -> {
                boolean shipAssigned = (ship != null);
                items.add(
                        PreparationCheckItemDto.builder()
                                .itemCode("SHIP_ASSIGNED")
                                .itemName("Gán tàu hợp lệ")
                                .ready(shipAssigned)
                                .required(true)
                                .state(shipAssigned ? "PASSED" : "BLOCKED")
                                .evidence(
                                        shipAssigned
                                                ? "Đã gán: " + ship.getShipName()
                                                : "Chưa gán tàu")
                                .details(
                                        shipAssigned
                                                ? "Tàu ID: " + ship.getShipId()
                                                : "Chưa có tàu được gán")
                                .build());
                boolean shipActive = (ship != null && ShipStatus.isOperational(ship.getStatus()));
                items.add(
                        PreparationCheckItemDto.builder()
                                .itemCode("SHIP_STATUS_ACTIVE")
                                .itemName("Tàu ở trạng thái ACTIVE")
                                .ready(shipActive)
                                .required(true)
                                .state(shipActive ? "PASSED" : "BLOCKED")
                                .evidence(
                                        ship != null
                                                ? "Trạng thái: " + shipStatusLabel(ship.getStatus() != null ? ship.getStatus().name() : null)
                                                : "Chưa có tàu")
                                .details(
                                        shipActive
                                                ? "Tàu đang hoạt động"
                                                : "Tàu không ở trạng thái ACTIVE")
                                .build());
                long decks = ship != null ? deckRepository.countByShipShipId(ship.getShipId()) : 0;
                long cabins =
                        ship != null ? cabinRepository.countByShipShipId(ship.getShipId()) : 0;
                boolean configReady = decks > 0 && cabins > 0;
                items.add(
                        PreparationCheckItemDto.builder()
                                .itemCode("SHIP_CONFIG")
                                .itemName("Cấu hình boong và cabin")
                                .ready(configReady)
                                .required(true)
                                .state(configReady ? "PASSED" : "BLOCKED")
                                .evidence("Tầng boong: " + decks + ", Cabin: " + cabins)
                                .details(
                                        configReady
                                                ? "Boong và phòng đã được cấu hình"
                                                : "Thiếu boong hoặc phòng")
                                .build());
            }
            case "HOTEL_CABIN" -> {
                long totalCabins =
                        ship != null ? cabinRepository.countByShipShipId(ship.getShipId()) : 0;
                long availableCabins =
                        ship != null
                                ? cabinRepository.countByShipShipIdAndStatus(
                                        ship.getShipId(), CabinStatus.AVAILABLE)
                                : 0;
                boolean cabinReady = totalCabins > 0 && availableCabins > 0;
                items.add(
                        PreparationCheckItemDto.builder()
                                .itemCode("CABIN_INVENTORY")
                                .itemName("Cabin khả dụng trên tàu")
                                .ready(cabinReady)
                                .required(true)
                                .state(cabinReady ? "PASSED" : "BLOCKED")
                                .evidence(
                                        cabinReady
                                                ? "Khả dụng: "
                                                        + availableCabins
                                                        + "/"
                                                        + totalCabins
                                                        + " phòng"
                                                : "Không có phòng khả dụng trên tàu")
                                .details(
                                        "Tổng phòng: "
                                                + totalCabins
                                                + ", Khả dụng: "
                                                + availableCabins)
                                .build());
            }
            case "ENTERTAINMENT_SHORE" -> {
                long excursions = shoreExcursionRepository.countByCruiseId(cruiseId);
                long activities = onboardActivityRepository.countByCruise_CruiseId(cruiseId);
                boolean entReady = excursions > 0 || activities > 0;
                items.add(
                        PreparationCheckItemDto.builder()
                                .itemCode("SHORE_EXCURSIONS")
                                .itemName("Hoạt động Giải trí & Tour bờ")
                                .ready(entReady)
                                .required(true)
                                .state(entReady ? "PASSED" : "BLOCKED")
                                .evidence(
                                        entReady
                                                ? "Tour bờ: "
                                                        + excursions
                                                        + ", Hoạt động onboard: "
                                                        + activities
                                                : "Chưa cấu hình tour bờ hoặc hoạt động giải trí")
                                .details(
                                        "Tour bờ liên kết: "
                                                + excursions
                                                + ", Hoạt động trên tàu: "
                                                + activities)
                                .build());
            }
            case "SAFETY_CREW" -> {
                boolean onboardAssigned = cruiseStaffRepository.existsActiveOnboardStaff(cruiseId);
                long activeCrew =
                        cruiseStaffRepository.countByCruise_CruiseIdAndStatus(cruiseId, "ACTIVE");
                boolean crewReady = onboardAssigned && staffingWorkflow.ready(cruiseId);
                items.add(
                        PreparationCheckItemDto.builder()
                                .itemCode("ONBOARD_STAFF_ASSIGNED")
                                .itemName("Phân công nhân viên phục vụ trên tàu")
                                .ready(crewReady)
                                .required(true)
                                .state(crewReady ? "PASSED" : "BLOCKED")
                                .evidence(
                                        onboardAssigned
                                                ? "Đã phân công nhân viên phục vụ trên tàu (Tổng thuyền viên"
                                                      + " hoạt động: "
                                                        + activeCrew
                                                        + ")"
                                                : "Chưa phân công nhân viên phục vụ trên tàu")
                                .details(
                                        "Nhân viên phục vụ trên tàu: "
                                                + (onboardAssigned ? "SẴN SÀNG" : "CHƯA PHÂN CÔNG")
                                                + ", Thuyền viên: "
                                                + activeCrew + ", Nhu cầu nhân sự đã được duyệt: " + crewReady)
                                .build());
            }
            default -> {}
        }
        return items;
    }

    private static String shipStatusLabel(String status) {
        if (status == null) return "Chưa xác định";
        return switch (status) {
            case "DRAFT" -> "Đang thiết lập";
            case "READY" -> "Sẵn sàng hoạt động";
            case "IN_SERVICE" -> "Đang hoạt động";
            case "MAINTENANCE" -> "Đang bảo trì";
            case "SUSPENDED" -> "Tạm dừng hoạt động";
            case "RETIRED" -> "Đã ngừng hoạt động";
            default -> status;
        };
    }

    private Long submittedRevision(CruisePreparationSection section) {
        if (section.getSubmittedByUserId() == null) return null;
        if ("SUBMITTED".equals(section.getStatus())) return section.getRevision();
        return jdbc.queryForList("""
                SELECT revision FROM "CruisePreparationEvent"
                WHERE cruise_id=? AND section_code=? AND action='SUBMIT' AND revision<=?
                ORDER BY revision DESC LIMIT 1
                """, Long.class, section.getCruise().getCruiseId(), section.getSectionCode(), section.getRevision())
                .stream().findFirst().orElse(null);
    }

    private CruisePreparationSectionResponse mapToResponse(
            CruisePreparationSection section, List<PreparationCheckItemDto> checkItems) {
        return mapToResponse(section, checkItems, submittedRevision(section));
    }

    private CruisePreparationSectionResponse mapToResponse(
            CruisePreparationSection section, List<PreparationCheckItemDto> checkItems, Long submittedRevision) {
        var missing = checkItems.stream()
                .filter(item -> Boolean.TRUE.equals(item.getRequired()) && !item.isReady())
                .map(PreparationCheckItemDto::getItemCode).toList();
        String approval = switch (section.getStatus()) {
            case "SUBMITTED" -> "PENDING";
            case "CONFIRMED", "RETURNED", "REJECTED", "STALE" -> section.getStatus();
            default -> "NOT_REVIEWED";
        };
        return CruisePreparationSectionResponse.builder()
                .sectionCode(section.getSectionCode())
                .sectionName(TEMPLATES.stream().filter(template -> template.code().equals(section.getSectionCode()))
                        .map(SectionTemplate::name).findFirst().orElse(section.getSectionName()))
                .ownerRole(section.getOwnerRole())
                .submitterRole(sectionSubmitterRole(section.getSectionCode()))
                .allowedActions(allowedActions(section, checkItems))
                .submissionBlockReason(submissionBlockReason(section))
                .status(section.getStatus())
                .dataReadiness(missing.isEmpty() ? "READY" : "INCOMPLETE")
                .submissionStatus(section.getSubmittedByUserId() == null ? "NOT_SUBMITTED" : "SUBMITTED")
                .approvalStatus(approval)
                .submittedRevision(submittedRevision)
                .missingRequiredCheckCodes(missing)
                .evidence(section.getEvidence())
                .notes(section.getNotes())
                .submittedByUserId(section.getSubmittedByUserId())
                .submittedAt(section.getSubmittedAt())
                .confirmedByUserId(section.getConfirmedByUserId())
                .confirmedByUsername(section.getConfirmedByUsername())
                .confirmedAt(section.getConfirmedAt())
                .returnReason(section.getReturnReason())
                .returnedAt(section.getReturnedAt())
                .returnedByUserId(section.getReturnedByUserId())
                .revision(section.getRevision())
                .checkItems(checkItems)
                .build();
    }
}
