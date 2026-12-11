package com.casms.ship.controller;

import com.casms.activity.controller.ActivityController.ActivityRequest;
import com.casms.activity.controller.ActivityController.ActivityView;
import com.casms.activity.dto.request.ShoreExcursionRequest;
import com.casms.activity.dto.response.ShoreExcursionResponse;
import com.casms.activity.entity.OnboardActivity;
import com.casms.activity.service.ActivityService;
import com.casms.activity.service.ShoreExcursionService;
import com.casms.common.exception.BusinessException;
import com.casms.common.response.ApiResponse;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.dto.OperationalWindowDtos;
import com.casms.servicepackage.entity.TourPackage;
import com.casms.servicepackage.enums.BenefitType;
import com.casms.servicepackage.enums.TourPackageType;
import com.casms.servicepackage.service.CruiseServiceOperationalWindowService;
import com.casms.servicepackage.service.ServiceScheduleManagementService;
import com.casms.servicepackage.service.ServicepackageService;
import com.casms.staffing.service.StaffingDemandCalculator;
import com.casms.ship.dto.request.CruisePricingPolicyRequest;
import com.casms.ship.dto.response.CruisePricingPolicyResponse;
import com.casms.ship.service.CruiseMainflowService;
import com.casms.ship.service.CruisePlanOperationsAccess;
import com.casms.ship.service.CruiseWorkHandoffService;
import com.casms.ship.service.CruisePricingPolicyService;

import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;
import com.casms.activity.controller.ActivityController;
import com.casms.ship.entity.Deck;
import com.casms.ship.service.ItineraryProgramPolicy;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

/** Work on actual departure programs follows the assigned ASM request. */
@RestController
@RequestMapping("/cruise-plans/{cruiseId}")
@RequiredArgsConstructor
@PreAuthorize("@cruiseWorkHandoffService.mayConfigurePrograms(#cruiseId, authentication.principal)")
@Transactional
public class CruiseScopedProgramsController {
    private final CruiseMainflowService plans;
    private final CruisePlanOperationsAccess operationsAccess;
    private final CruiseWorkHandoffService handoffs;
    private final ActivityService activities;
    private final ItineraryProgramPolicy programPolicy;
    private final ShoreExcursionService excursions;
    private final ServicepackageService packages;
    private final CruisePricingPolicyService pricing;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final ServiceScheduleManagementService schedules;
    private final CruiseServiceOperationalWindowService operationalWindows;
    private final StaffingDemandCalculator demandCalculator;

    public record ResponsibleUserInput(UUID userId) {}
    public record ActivityAreaInput(@NotNull UUID areaId) {}

    public record ServiceSalePriceInput(@NotNull @PositiveOrZero @Digits(integer=15, fraction=4) BigDecimal amount,
                                        @NotBlank @Size(max=1000) String reason) {}
    public record ServiceSalePriceView(UUID scheduleId, BigDecimal amount, String currency, String reason,
                                       long cruiseRevision) {}

    @PutMapping("/service-schedules/{id}/sale-price")
    public ApiResponse<ServiceSalePriceView> updateServiceSalePrice(
            @PathVariable UUID cruiseId, @PathVariable UUID id, @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ServiceSalePriceInput input) {
        start(cruiseId, expected);
        String currency = jdbc.queryForObject("SELECT sale_currency FROM \"Cruise\" WHERE cruise_id=?",
                String.class, cruiseId);
        if (!"VND".equals(currency) || input.amount().stripTrailingZeros().scale() > 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_SALE_PRICE_VND_REQUIRED",
                    "Giá dịch vụ V3 dùng số tiền nguyên VND.");
        }
        int changed = jdbc.update("""
                UPDATE "ServiceSchedule" w
                SET proposed_sale_amount=?, proposed_sale_currency=?, proposed_sale_reason=?
                WHERE w.service_schedule_id=? AND w.cruise_id=? AND w.status<>'CANCELLED'
                  AND w.cruise_stop_id IS NULL AND w.operational_window_id IS NULL
                  AND EXISTS (SELECT 1 FROM "StaffingRequest" r WHERE r.cruise_id=w.cruise_id
                              AND r.workflow_version='V3' AND r.status NOT IN ('CANCELLED','RETURNED'))
                """, input.amount(), currency, input.reason().trim(), id, cruiseId);
        if (changed == 0) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "V3_SERVICE_SCHEDULE_NOT_FOUND",
                    "Không tìm thấy lịch dịch vụ V3 còn hiệu lực trong chuyến.");
        }
        finish(cruiseId);
        return ApiResponse.success(new ServiceSalePriceView(id, input.amount(), currency, input.reason().trim(), expected + 1));
    }

    private void setActivityArea(OnboardActivity activity, UUID areaId) {
        if (areaId == null) return;
        UUID deckId = programPolicy.prepareActivityArea(areaId, activity.getCruise().getCruiseId());
        if (activity.getDeck() != null && !deckId.equals(activity.getDeck().getDeckId())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_AREA_DECK_MISMATCH",
                    "Khu vực hoạt động phải thuộc boong đã chọn.");
        }
        if (activity.getDeck() == null) {
            activity.setDeck(em.getReference(Deck.class, deckId));
        }
        activity.setAreaObjectId(areaId);
    }

    @PutMapping("/activities/{id}/area")
    public ApiResponse<ActivityView> assignActivityArea(@PathVariable UUID cruiseId, @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected, @Valid @RequestBody ActivityAreaInput input) {
        start(cruiseId, expected);
        var activity = activities.activity(id);
        scope(activity.getCruise() != null && cruiseId.equals(activity.getCruise().getCruiseId()));
        setActivityArea(activity, input.areaId());
        finish(cruiseId);
        return ApiResponse.success(ActivityView.of(activity));
    }

    @PostMapping("/activities/from-catalog")
    public ApiResponse<ActivityView> scheduleCatalogActivity(@PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @RequestParam(required = false) UUID areaId, @Valid @RequestBody ActivityController.ActivityScheduleRequest input) {
        start(cruiseId, expected);
        var saved = activities.scheduleCatalog(cruiseId, input);
        setActivityArea(saved, areaId);
        finish(cruiseId);
        return ApiResponse.success(ActivityView.of(saved));
    }

    @PutMapping("/activities/{id}/responsible-user")
    public ApiResponse<Void> assignActivityResponsible(@PathVariable UUID cruiseId, @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected, @Valid @RequestBody ResponsibleUserInput input) {
        throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "ASM_INDIVIDUAL_ASSIGNMENT_REMOVED",
                "Quản lý hoạt động và dịch vụ không còn gán cá nhân phụ trách. Việc phân bổ nhân sự thuộc quy trình HR.");
    }

    @PutMapping("/serving-windows/{id}/responsible-user")
    public ApiResponse<Void> assignServiceResponsible(@PathVariable UUID cruiseId, @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected, @Valid @RequestBody ResponsibleUserInput input) {
        throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "ASM_INDIVIDUAL_ASSIGNMENT_REMOVED",
                "Quản lý hoạt động và dịch vụ không còn gán cá nhân phụ trách. Việc phân bổ nhân sự thuộc quy trình HR.");
    }

    private void requireResponsibleStaff(UUID cruiseId, UUID userId) {
        if (userId == null) return;
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM \"CruiseStaff\" cs JOIN \"User\" u USING(user_id) WHERE cs.cruise_id=? AND cs.user_id=? AND cs.status='ACTIVE' AND u.status='ACTIVE')", Boolean.class, cruiseId, userId)))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "RESPONSIBLE_STAFF_NOT_IN_CRUISE", "Responsible user must be active staff assigned to this cruise");
    }

    public record ServingInput(
            @NotNull UUID serviceId,
            UUID cruiseStopId,
            UUID supplierId,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            @NotBlank String location,
            @NotNull @Positive Integer capacity,
            @Positive Integer requiredStaffCount) {
        public ServingInput(
                UUID serviceId, UUID cruiseStopId, UUID supplierId,
                Instant startsAt, Instant endsAt, String location, Integer capacity) {
            this(serviceId, cruiseStopId, supplierId, startsAt, endsAt, location, capacity, null);
        }
    }

    @GetMapping("/program-options")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<Map<String, Object>> options(@PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        return ApiResponse.success(
                Map.of(
                        "ship",
                                jdbc.queryForMap(
                                        "SELECT c.ship_id AS id,s.ship_name AS name,model.ship_model_id AS \"modelId\",model.status AS \"modelStatus\" FROM \"Cruise\""
                                                + " c LEFT JOIN \"Ship\" s USING(ship_id)"
                                                + " LEFT JOIN \"StaffingShipModel\" m USING(cruise_id)"
                                                + " LEFT JOIN \"ShipModel\" model ON model.ship_model_id=m.ship_model_id AND model.ship_id=c.ship_id AND m.ship_id=c.ship_id WHERE"
                                                + " c.cruise_id=?",
                                        cruiseId),
                        "decks",
                                jdbc.queryForList(
                                        "SELECT d.deck_id AS id,d.deck_name AS name,d.deck_number"
                                            + " AS number,d.ship_id AS \"shipId\" FROM \"Deck\" d"
                                            + " JOIN \"Cruise\" c ON c.ship_id=d.ship_id WHERE"
                                            + " c.cruise_id=? ORDER BY d.deck_number,d.deck_id",
                                        cruiseId),
                        "cabins",
                                jdbc.queryForList(
                                        "SELECT b.cabin_id AS id,b.cabin_number AS number,"
                                            + " b.ship_id AS \"shipId\",b.deck_id AS \"deckId\","
                                            + " b.capacity,b.status FROM \"Cabin\" b"
                                            + " JOIN \"Deck\" d ON d.deck_id=b.deck_id AND"
                                            + " d.ship_id=b.ship_id JOIN \"Cruise\" c ON"
                                            + " c.ship_id=b.ship_id WHERE c.cruise_id=?"
                                            + " ORDER BY d.deck_number,b.cabin_number,b.cabin_id",
                                        cruiseId),
                        "activityAreas", programPolicy.eligibleActivityAreas(cruiseId),
                        "services",
                                jdbc.queryForList("""
                                        SELECT s.service_id AS id,s.service_name AS name,
                                            s.requires_schedule AS scheduled, config.on_ship AS "configuredOnShip",
                                            s.default_required_staff AS "defaultRequiredStaff"
                                        FROM "Service" s
                                        CROSS JOIN LATERAL (SELECT EXISTS (
                                            SELECT 1 FROM "DeckServiceAssignment" a JOIN "Deck" d USING (deck_id)
                                            JOIN "Cruise" c ON c.ship_id=d.ship_id
                                            WHERE c.cruise_id=? AND a.service_id=s.service_id) AS on_ship) config
                                        WHERE s.status='ACTIVE' AND ((? AND s.requires_schedule) OR config.on_ship)
                                        ORDER BY s.service_name,s.service_id
                                        """, cruiseId, mayPrepareServingWindows(cruiseId)),
                        "suppliers",
                                jdbc.queryForList(
                                        "SELECT supplier_id AS id,supplier_name AS name FROM"
                                                + " \"Supplier\" WHERE status='ACTIVE' AND"
                                                + " verification_status='VERIFIED' ORDER BY"
                                                + " supplier_name"),
                        "itineraryMode", Objects.toString(jdbc.queryForObject("SELECT itinerary_mode FROM \"Cruise\" WHERE cruise_id=?", String.class, cruiseId), ""),
                        "destinations", jdbc.queryForList("""
                                SELECT s.cruise_stop_id AS "cruiseStopId",d.destination_id AS id,d.destination_name AS name
                                FROM "CruiseStop" s JOIN "Itinerary" i USING(itinerary_id)
                                JOIN "Port" p ON p.port_id=s.port_id AND p.status='ACTIVE'
                                JOIN "Destination" d ON d.status='ACTIVE' AND (d.destination_id=s.destination_id OR EXISTS(
                                    SELECT 1 FROM "CruiseDestinationVisit" v WHERE v.cruise_stop_id=s.cruise_stop_id AND v.destination_id=d.destination_id))
                                WHERE i.cruise_id=? AND s.status NOT IN ('OMITTED','SUBSTITUTED')
                                ORDER BY s.stop_order,d.destination_name,d.destination_id
                                """, cruiseId),
                        "stops",
                                jdbc.queryForList(
                                        "SELECT s.cruise_stop_id AS id,s.stop_order AS"
                                            + " sequence,p.port_name AS name,p.time_zone_id AS"
                                            + " \"timeZoneId\",s.planned_arrival AS \"arrivalTime\",s.planned_departure AS \"departureTime\","
                                            + " s.all_aboard_time AS \"allAboardTime\",s.tender_transfer_minutes AS \"tenderTransferMinutes\","
                                            + " CASE WHEN s.disembarkation_planned_arrival=s.planned_arrival AND s.disembarkation_minutes>0 AND s.disembarkation_starts_at>=s.planned_arrival AND s.disembarkation_starts_at+s.disembarkation_minutes*interval '1 minute'<=s.planned_departure THEN s.disembarkation_starts_at END AS \"disembarkationStartTime\","
                                            + " (s.port_id=c.return_port_id AND NOT EXISTS(SELECT 1 FROM \"CruiseStop\" later WHERE later.itinerary_id=s.itinerary_id AND later.stop_order>s.stop_order)) AS \"finalPort\" FROM \"CruiseStop\" s JOIN \"Port\""
                                            + " p USING(port_id) JOIN \"Itinerary\" i"
                                            + " USING(itinerary_id) JOIN \"Cruise\" c USING(cruise_id) WHERE i.cruise_id=? AND s.status NOT IN ('OMITTED','SUBSTITUTED') ORDER BY"
                                            + " s.stop_order",
                                        cruiseId)));
    }

    @GetMapping("/serving-windows")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<List<Map<String, Object>>> windows(@PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        return ApiResponse.success(
                jdbc.queryForList(
                        "SELECT s.service_schedule_id AS id,s.service_id AS"
                            + " \"serviceId\",s.cruise_stop_id AS \"cruiseStopId\",s.supplier_id AS"
                            + " \"supplierId\",v.service_name AS name,s.starts_at AS"
                            + " \"startsAt\",s.ends_at AS \"endsAt\",s.capacity,s.required_staff_count AS \"requiredStaffCount\",s.location,s.responsible_user_id AS \"responsibleUserId\" FROM"
                            + " \"ServiceSchedule\" s JOIN \"Service\" v USING(service_id) WHERE"
                            + " cruise_id=? ORDER BY starts_at",
                        cruiseId));
    }

    private void requireWithinCruiseWindow(UUID cruiseId, Instant startsAt, Instant endsAt) {
        var c =
                jdbc.queryForMap(
                        "SELECT departure_datetime,return_datetime FROM \"Cruise\" WHERE"
                                + " cruise_id=?",
                        cruiseId);
        Instant
                departure = ((Timestamp) c.get("departure_datetime")).toInstant(),
                end = ((Timestamp) c.get("return_datetime")).toInstant();
        if (startsAt.isBefore(departure) || endsAt.isAfter(end))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "SERVICE_OUTSIDE_CRUISE",
                    "Serving window must fit Cruise");
    }

    private boolean mayPrepareServingWindows(UUID cruiseId) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof CasmsPrincipal actor
                && handoffs.mayConfigurePrograms(cruiseId, actor);
    }

    @PostMapping("/serving-windows")
    public ApiResponse<Map<String, Object>> createWindow(
            @PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ServingInput input) {
        throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "ASM_SERVING_WINDOW_WRITE_REMOVED",
                "ASM chỉ chọn dịch vụ và gửi nhu cầu bố trí; suất đặt dịch vụ do bộ phận vận hành quản lý sau khi Quản lý tàu bố trí.");
    }

    @PutMapping("/serving-windows/{id}")
    public ApiResponse<Map<String, Object>> updateWindow(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ServingInput input) {
        throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "ASM_SERVING_WINDOW_WRITE_REMOVED",
                "ASM chỉ chọn dịch vụ và gửi nhu cầu bố trí; suất đặt dịch vụ do bộ phận vận hành quản lý sau khi Quản lý tàu bố trí.");
    }

    @DeleteMapping("/serving-windows/{id}")
    public ApiResponse<Void> removeWindow(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected) {
        throw new BusinessException(
                HttpStatus.FORBIDDEN,
                "ASM_SERVING_WINDOW_WRITE_REMOVED",
                "ASM chỉ chọn dịch vụ và gửi nhu cầu bố trí; suất đặt dịch vụ do bộ phận vận hành quản lý sau khi Quản lý tàu bố trí.");
    }

    @GetMapping("/operational-windows")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<List<OperationalWindowDtos.OperationalWindowView>> listOperationalWindows(
            @PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        return ApiResponse.success(operationalWindows.listByCruise(cruiseId));
    }

    @PostMapping("/operational-windows")
    @PreAuthorize("@cruiseWorkHandoffService.mayConfigurePrograms(#cruiseId, authentication.principal)"
            + " or (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_VALIDATE'))")
    public ApiResponse<OperationalWindowDtos.OperationalWindowView> createOperationalWindow(
            @PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody OperationalWindowDtos.OperationalWindowInput input,
            @AuthenticationPrincipal CasmsPrincipal actor) {
        startOperationalWindow(cruiseId, expected);
        var saved = operationalWindows.create(cruiseId, input, actor == null ? null : actor.getUserId());
        finish(cruiseId);
        return ApiResponse.success(saved);
    }

    @PutMapping("/operational-windows/{id}")
    @PreAuthorize("@cruiseWorkHandoffService.mayConfigurePrograms(#cruiseId, authentication.principal)"
            + " or (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_VALIDATE'))")
    public ApiResponse<OperationalWindowDtos.OperationalWindowView> updateOperationalWindow(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody OperationalWindowDtos.OperationalWindowInput input) {
        startOperationalWindow(cruiseId, expected);
        var saved = operationalWindows.update(cruiseId, id, input);
        finish(cruiseId);
        return ApiResponse.success(saved);
    }

    @DeleteMapping("/operational-windows/{id}")
    @PreAuthorize("@cruiseWorkHandoffService.mayConfigurePrograms(#cruiseId, authentication.principal)"
            + " or (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_VALIDATE'))")
    public ApiResponse<Void> removeOperationalWindow(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected) {
        startOperationalWindow(cruiseId, expected);
        operationalWindows.remove(cruiseId, id);
        finish(cruiseId);
        return ApiResponse.success(null);
    }

    @GetMapping("/operational-windows/concurrent-demand")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<StaffingDemandCalculator.ConcurrentDemandResult> operationalWindowDemand(
            @PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        // WF-DEC-03 / WF-DEC-06: Only internal services requiring staff generate internal staffing demand.
        // Services assigned to an OUTSOURCED supplier (DRAFT or CONFIRMED, i.e. status <> 'CANCELLED')
        // or with requires_staff=false never leak into internal staffing demand; unconfirmed supply is
        // blocked separately by supplier/commercial readiness gates.
        var excludedServiceIds = new java.util.HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT s.service_id
                FROM "CruiseServiceOperationalWindow" ow
                JOIN "Service" s ON s.service_id = ow.service_id
                WHERE ow.cruise_id = ? AND ow.status = 'ACTIVE'
                  AND (
                      NOT COALESCE(s.requires_staff, true)
                      OR EXISTS (
                          SELECT 1 FROM "CruiseSupplyAssignment" csa
                          LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id = csa.service_schedule_id
                          WHERE csa.cruise_id = ow.cruise_id
                            AND (csa.service_id = ow.service_id OR ss.service_id = ow.service_id)
                            AND csa.source_type = 'OUTSOURCED'
                            AND csa.status <> 'CANCELLED'
                      )
                  )
                """, UUID.class, cruiseId));
        var intervals = operationalWindows.listByCruise(cruiseId).stream()
                .filter(w -> !excludedServiceIds.contains(w.serviceId()))
                .map(w -> new StaffingDemandCalculator.DemandInterval(
                        w.startsAt(), w.endsAt(), w.requiredStaffCount()))
                .toList();
        return ApiResponse.success(demandCalculator.calculate(intervals));
    }

    public record PackageInput(
            @NotBlank String name,
            String description,
            @NotNull TourPackageType type,
            @DecimalMin("0") BigDecimal price,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency) {}

    public record Component(@NotNull UUID referenceId, @NotNull BenefitType benefitType) {}

    public record PackageView(
            UUID id,
            UUID cruiseId,
            String name,
            String status,
            BigDecimal price,
            String currency) {}

    private void start(UUID id, Long expected) {
        plans.assertEditable(id);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof CasmsPrincipal actor)
                || !handoffs.mayConfigurePrograms(id, actor))
            throw new AccessDeniedException("Bạn chưa nhận yêu cầu chương trình cho tour này.");
        checkRevision(id, expected);
    }

    private void startOperationalWindow(UUID id, Long expected) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CasmsPrincipal actor
                && actor.hasRole(com.casms.identity.enums.Role.OPERATIONS_MANAGER)
                && actor.hasAuthority("CRUISE_VALIDATE")) {
            plans.assertEditable(id);
            if (!operationsAccess.mayConfigureOperationalWindows(id)) {
                throw new AccessDeniedException("Khung vận hành ngoài phạm vi chuẩn bị của Quản lý vận hành.");
            }
            checkRevision(id, expected);
        } else {
            start(id, expected);
        }
    }

    private void startPricing(UUID id, Long expected) {
        plans.assertEditable(id);
        checkRevision(id, expected);
    }

    private void checkRevision(UUID id, Long expected) {
        Long revision =
                jdbc.queryForObject(
                        "SELECT revision FROM \"Cruise\" WHERE cruise_id=?", Long.class, id);
        if (expected == null || !Objects.equals(expected, revision))
            throw new BusinessException(
                    HttpStatus.CONFLICT, "STALE_REVISION", "Cruise revision changed");
    }

    private void finish(UUID id) {
        em.flush();
        jdbc.update("UPDATE \"Cruise\" SET revision=revision+1 WHERE cruise_id=?", id);
    }

    private void price(BigDecimal amount, String currency) {
        if ((amount != null && amount.signum() < 0) || (currency != null && !currency.isBlank() && !currency.matches("[A-Z]{3}")))
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PROGRAM_PRICE_REQUIRED", "Explicit nonnegative price and currency required");
    }
    @SuppressWarnings("unused")
    private void legacyPriceCheck(BigDecimal amount, String currency) {
        if (amount == null
                || amount.signum() < 0
                || currency == null
                || !currency.matches("[A-Z]{3}"))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "PROGRAM_PRICE_REQUIRED",
                    "Explicit nonnegative price and currency required");
    }

    private void scope(boolean valid) {
        if (!valid)
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_CRUISE_ACCESS",
                    "Object does not belong to requested Cruise");
    }

    private void stopScope(UUID cruiseId, UUID stopId) {
        scope(
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"CruiseStop\" s JOIN \"Itinerary\" i"
                                        + " USING(itinerary_id) WHERE cruise_stop_id=? AND"
                                        + " cruise_id=?)",
                                Boolean.class,
                                stopId,
                                cruiseId)));
    }

    @GetMapping("/packages")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<List<Map<String, Object>>> packages(@PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        return ApiResponse.success(
                jdbc.queryForList(
                        "SELECT p.tour_package_id AS id,p.package_name AS"
                            + " name,p.description,p.package_type::text AS type,p.owner_cruise_id"
                            + " AS \"ownerCruiseId\",p.price,p.currency_code AS"
                            + " currency,p.status::text AS status FROM \"TourPackage\" p JOIN"
                            + " \"CruiseTourPackage\" c USING(tour_package_id) WHERE c.cruise_id=?"
                            + " ORDER BY p.package_name",
                        cruiseId));
    }

    public record ComponentView(String kind, UUID referenceId, String name, String benefitType) {}

    public record ComponentsView(UUID cruiseId, UUID packageId, List<ComponentView> components) {}

    @GetMapping("/packages/{id}/components")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<ComponentsView> components(
            @PathVariable UUID cruiseId, @PathVariable UUID id) {
        plans.get(cruiseId);
        scope(
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"CruiseTourPackage\" WHERE"
                                        + " cruise_id=? AND tour_package_id=?)",
                                Boolean.class,
                                cruiseId,
                                id)));
        boolean foreignProgram =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"TourPackageActivity\" l LEFT JOIN"
                                    + " \"OnboardActivity\" a USING(onboard_activity_id) WHERE"
                                    + " l.tour_package_id=? AND (a.cruise_id IS NULL OR"
                                    + " a.cruise_id<>?)) OR EXISTS(SELECT 1 FROM"
                                    + " \"TourPackageExcursion\" l LEFT JOIN \"ShoreExcursion\" e"
                                    + " USING(shore_excursion_id) LEFT JOIN \"CruiseStop\" s"
                                    + " USING(cruise_stop_id) LEFT JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE l.tour_package_id=? AND"
                                    + " (i.cruise_id IS NULL OR i.cruise_id<>?))",
                                Boolean.class,
                                id,
                                cruiseId,
                                id,
                                cruiseId));
        scope(!foreignProgram);
        List<ComponentView> result = new ArrayList<>();
        jdbc.query(
                "SELECT l.service_id,s.service_name,l.benefit_type::text FROM"
                        + " \"TourPackageService\" l JOIN \"Service\" s USING(service_id) WHERE"
                        + " tour_package_id=? ORDER BY s.service_name",
                rs -> {
                    result.add(
                            new ComponentView(
                                    "services",
                                    rs.getObject(1, UUID.class),
                                    rs.getString(2),
                                    rs.getString(3)));
                },
                id);
        jdbc.query(
                "SELECT l.onboard_activity_id,a.activity_name,l.benefit_type::text FROM"
                        + " \"TourPackageActivity\" l JOIN \"OnboardActivity\" a"
                        + " USING(onboard_activity_id) WHERE tour_package_id=? ORDER BY"
                        + " a.activity_name",
                rs -> {
                    result.add(
                            new ComponentView(
                                    "activities",
                                    rs.getObject(1, UUID.class),
                                    rs.getString(2),
                                    rs.getString(3)));
                },
                id);
        jdbc.query(
                "SELECT l.shore_excursion_id,e.excursion_name,l.benefit_type::text FROM"
                        + " \"TourPackageExcursion\" l JOIN \"ShoreExcursion\" e"
                        + " USING(shore_excursion_id) WHERE tour_package_id=? ORDER BY"
                        + " e.excursion_name",
                rs -> {
                    result.add(
                            new ComponentView(
                                    "excursions",
                                    rs.getObject(1, UUID.class),
                                    rs.getString(2),
                                    rs.getString(3)));
                },
                id);
        return ApiResponse.success(new ComponentsView(cruiseId, id, result));
    }

    @GetMapping("/excursions")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<List<Map<String, Object>>> excursions(@PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        return ApiResponse.success(
                jdbc.queryForList(
                        "SELECT e.shore_excursion_id AS id,e.excursion_name AS"
                            + " name,i.cruise_id AS \"cruiseId\",e.destination_id AS \"destinationId\",e.supplier_id AS \"supplierId\",e.minimum_participants AS \"minimumParticipants\",e.maximum_capacity AS capacity,e.required_staff_count AS \"requiredStaffCount\",e.price,e.currency_code AS"
                            + " currency,e.cruise_stop_id AS \"cruiseStopId\",e.start_time AS"
                            + " \"startsAt\",e.planned_return_time AS \"endsAt\",e.meeting_point AS"
                            + " location FROM \"ShoreExcursion\" e JOIN \"CruiseStop\" s"
                            + " USING(cruise_stop_id) JOIN \"Itinerary\" i USING(itinerary_id)"
                            + " WHERE i.cruise_id=? ORDER BY e.start_time",
                        cruiseId));
    }

    public record ExcursionCommercialInput(
            @NotNull @Min(1) Integer maximumCapacity,
            @DecimalMin("0") BigDecimal price,
            String currencyCode) {}

    @GetMapping("/excursions/{id}")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<ShoreExcursionResponse> excursionDetail(
            @PathVariable UUID cruiseId, @PathVariable UUID id) {
        plans.get(cruiseId);
        excursionScope(cruiseId, id);
        return ApiResponse.success(excursions.detail(id));
    }

    @DeleteMapping("/excursions/{id}")
    public ApiResponse<Void> removeExcursion(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected) {
        start(cruiseId, expected);
        excursionScope(cruiseId, id);
        var affectedPackages = jdbc.queryForList("""
                SELECT tp.tour_package_id AS "packageId", tp.package_code AS "packageCode",
                       tp.package_name AS "packageName", tp.status
                FROM "TourPackageExcursion" tpe
                JOIN "TourPackage" tp ON tp.tour_package_id = tpe.tour_package_id
                WHERE tpe.shore_excursion_id=? AND tp.owner_cruise_id=? AND tp.status::text NOT IN ('ARCHIVED','CANCELLED','EXPIRED')
                """, id, cruiseId);
        if (!affectedPackages.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_EXCURSION_IN_USE_BY_PACKAGE",
                    "Tour trên bờ đang được sử dụng trong gói dịch vụ của chuyến; hãy gỡ khỏi gói trước khi xóa.",
                    Map.of("affectedPackages", affectedPackages));
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "BookingFareBenefitSnapshot" bf
                    JOIN "BookingPassenger" bp ON bp.booking_passenger_id = bf.booking_passenger_id
                    JOIN "Booking" b ON b.booking_id = bp.booking_id
                    WHERE b.cruise_id=? AND bf.shore_excursion_id=?
                )
                """, Boolean.class, cruiseId, id))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_EXCURSION_HAS_PURCHASED_ENTITLEMENTS",
                    "Không thể gỡ tour đã có quyền lợi hoặc giao dịch hành khách.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseSupplyAssignment"
                    WHERE cruise_id=? AND excursion_id=? AND status='CONFIRMED'
                )
                """, Boolean.class, cruiseId, id))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_EXCURSION_SUPPLY_CONFIRMED",
                    "Tour đã có phân công nhà cung cấp CONFIRMED; không thể gỡ trực tiếp.");
        }
        jdbc.update("""
                UPDATE "CruiseSupplyAssignment"
                SET status='CANCELLED', revision=revision+1
                WHERE cruise_id=? AND excursion_id=? AND status='DRAFT'
                """, cruiseId, id);
        excursions.deleteDraft(id);
        finish(cruiseId);
        return ApiResponse.success(null);
    }

    @DeleteMapping("/services/{serviceId}")
    public ApiResponse<Void> removeService(
            @PathVariable UUID cruiseId,
            @PathVariable UUID serviceId,
            @RequestHeader("If-Match") Long expected) {
        start(cruiseId, expected);
        var affectedPackages = jdbc.queryForList("""
                SELECT tp.tour_package_id AS "packageId", tp.package_code AS "packageCode",
                       tp.package_name AS "packageName", tp.status
                FROM "TourPackageService" tps
                JOIN "TourPackage" tp ON tp.tour_package_id = tps.tour_package_id
                WHERE tps.service_id=? AND tp.owner_cruise_id=? AND tp.status::text NOT IN ('ARCHIVED','CANCELLED','EXPIRED')
                """, serviceId, cruiseId);
        if (!affectedPackages.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_SERVICE_IN_USE_BY_PACKAGE",
                    "Dịch vụ đang được sử dụng trong gói dịch vụ của chuyến; hãy điều chỉnh gói trước khi gỡ dịch vụ.",
                    Map.of("affectedPackages", affectedPackages));
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "BookingFareBenefitSnapshot" bf
                    JOIN "BookingPassenger" bp ON bp.booking_passenger_id = bf.booking_passenger_id
                    JOIN "Booking" b ON b.booking_id = bp.booking_id
                    WHERE b.cruise_id=? AND bf.service_id=?
                ) OR EXISTS (
                    SELECT 1 FROM "ServiceRequest" sr
                    JOIN "Booking" b ON b.booking_id = sr.booking_id
                    WHERE b.cruise_id=? AND sr.service_id=? AND sr.status::text NOT IN ('CANCELLED','REJECTED')
                )
                """, Boolean.class, cruiseId, serviceId, cruiseId, serviceId))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_SERVICE_HAS_PURCHASED_ENTITLEMENTS",
                    "Không thể gỡ dịch vụ đã có quyền lợi hành khách hoặc yêu cầu dịch vụ đang hiệu lực.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "StaffingServicePlacement" sp
                    JOIN "StaffingRequest" sr ON sr.request_id = sp.request_id
                    WHERE sr.cruise_id=? AND sp.service_id=? AND sr.status NOT IN ('CANCELLED','RETURNED')
                ) OR EXISTS (
                    SELECT 1 FROM "StaffingServiceAssignment" sa
                    JOIN "StaffingRequest" sr ON sr.request_id = sa.request_id
                    WHERE sr.cruise_id=? AND sa.service_id=? AND sr.status NOT IN ('CANCELLED','RETURNED')
                )
                """, Boolean.class, cruiseId, serviceId, cruiseId, serviceId))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_SERVICE_HAS_STAFFING_DEPENDENCIES",
                    "Dịch vụ đang có bố trí vị trí hoặc phân công nhân sự đang xử lý; cần gỡ nhân sự trước.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseSupplyAssignment" a
                    LEFT JOIN "ServiceSchedule" w ON w.service_schedule_id = a.service_schedule_id
                    WHERE a.cruise_id=? AND a.status='CONFIRMED'
                      AND (a.service_id=? OR w.service_id=?)
                )
                """, Boolean.class, cruiseId, serviceId, serviceId))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_SERVICE_SUPPLY_CONFIRMED",
                    "Dịch vụ đã có phân công nhà cung cấp CONFIRMED; không thể gỡ trực tiếp.");
        }
        // Atomically cancel draft supplier menu items, draft supply assignments, location requests, schedules, and planned links.
        // Never deletes master Service definition.
        jdbc.update("""
                UPDATE "CruiseSupplierMenuItem" m
                SET status='CANCELLED'
                WHERE m.supply_assignment_id IN (
                    SELECT a.assignment_id FROM "CruiseSupplyAssignment" a
                    LEFT JOIN "ServiceSchedule" w ON w.service_schedule_id = a.service_schedule_id
                    WHERE a.cruise_id=? AND a.status='DRAFT' AND (a.service_id=? OR w.service_id=?)
                )
                """, cruiseId, serviceId, serviceId);
        jdbc.update("""
                UPDATE "CruiseSupplyAssignment" a
                SET status='CANCELLED', revision=revision+1
                WHERE a.cruise_id=? AND a.status='DRAFT'
                  AND (a.service_id=? OR EXISTS (
                      SELECT 1 FROM "ServiceSchedule" w
                      WHERE w.service_schedule_id = a.service_schedule_id AND w.service_id=?
                  ))
                """, cruiseId, serviceId, serviceId);
        jdbc.update("""
                UPDATE "CruiseServiceLocationRequest"
                SET status='WITHDRAWN', revision=revision+1
                WHERE cruise_id=? AND service_id=? AND status IN ('PENDING','CONFIRMED')
                """, cruiseId, serviceId);
        jdbc.update("""
                UPDATE "ServiceSchedule"
                SET status='CANCELLED', supplier_id=NULL
                WHERE cruise_id=? AND service_id=? AND status<>'CANCELLED'
                """, cruiseId, serviceId);
        jdbc.update("DELETE FROM \"CruisePlannedService\" WHERE cruise_id=? AND service_id=?", cruiseId, serviceId);
        finish(cruiseId);
        return ApiResponse.success(null);
    }

    private void excursionScope(UUID cruiseId, UUID id) {
        scope(
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e JOIN"
                                    + " \"CruiseStop\" s USING(cruise_stop_id) JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE shore_excursion_id=? AND"
                                    + " cruise_id=?)",
                                Boolean.class,
                                id,
                                cruiseId)));
    }

    @PatchMapping("/excursions/{id}/commercial")
    public ApiResponse<ShoreExcursionResponse> commercial(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ExcursionCommercialInput input) {
        start(cruiseId, expected);
        scope(
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e JOIN"
                                    + " \"CruiseStop\" s USING(cruise_stop_id) JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE shore_excursion_id=? AND"
                                    + " cruise_id=?)",
                                Boolean.class,
                                id,
                                cruiseId)));
        var current = excursions.detail(id);
        BigDecimal price = input.price() != null ? input.price() : current.price();
        String currency = input.currencyCode() != null && !input.currencyCode().isBlank()
                ? input.currencyCode() : current.currencyCode();
        var result = excursions.updateCommercial(id, input.maximumCapacity(),
                price == null ? BigDecimal.ZERO : price,
                currency == null || currency.isBlank() ? "VND" : currency);
        finish(cruiseId);
        return ApiResponse.success(result);
    }

    @GetMapping("/activities")
    @PreAuthorize(
            "@cruiseWorkHandoffService.mayReadPrograms(#cruiseId, authentication.principal) or"
                    + " (hasRole('OPERATIONS_MANAGER') and hasAuthority('CRUISE_READ'))")
    @Transactional(readOnly = true)
    public ApiResponse<List<ActivityView>> activities(@PathVariable UUID cruiseId) {
        plans.get(cruiseId);
        return ApiResponse.success(
                activities.listActivitiesForCruise(cruiseId).stream()
                        .map(ActivityView::of)
                        .toList());
    }

    public record TimeRepairInput(
            @NotNull Instant startsAt, @NotNull Instant endsAt) {}

    public record TimeRepairContext(
            UUID cruiseId,
            UUID activityId,
            long revision,
            String name,
            Instant startsAt,
            Instant endsAt,
            Instant earliestStart,
            Instant latestEnd,
            boolean canRepair,
            String blocker) {}

    private Instant instant(Object value) {
        return value instanceof Timestamp t
                ? t.toInstant()
                : value instanceof OffsetDateTime t ? t.toInstant() : null;
    }

    private TimeRepairContext timeRepairContext(UUID cruiseId, UUID id) {
        var rows =
                jdbc.queryForList(
                        "SELECT a.activity_name,a.start_time,a.end_time,a.status AS"
                            + " activity_status,c.status AS"
                            + " cruise_status,c.itinerary_mode,c.revision,c.departure_datetime,c.return_datetime"
                            + " FROM \"OnboardActivity\" a JOIN \"Cruise\" c USING(cruise_id) WHERE"
                            + " a.onboard_activity_id=? AND a.cruise_id=?",
                        id,
                        cruiseId);
        scope(!rows.isEmpty());
        var row = rows.getFirst();
        var start = instant(row.get("start_time"));
        var end = instant(row.get("end_time"));
        var earliest = instant(row.get("departure_datetime"));
        var latest = instant(row.get("return_datetime"));
        boolean invalid =
                start == null
                        || end == null
                        || !end.isAfter(start)
                        || earliest != null && start.isBefore(earliest)
                        || latest != null && end.isAfter(latest);
        String blocker = null;
        if (!"FIXED".equals(row.get("itinerary_mode")) || !invalid)
            blocker = "ACTIVITY_TIME_REPAIR_NOT_NEEDED";
        else if (!"DRAFT".equals(row.get("cruise_status"))
                || !"PLANNED".equals(row.get("activity_status"))
                || !Set.of("DRAFT", "WITHDRAWN", "REVISION_REQUESTED")
                        .contains(plans.get(cruiseId).planStatus())) blocker = "PLAN_FROZEN";
        else if (earliest == null || latest == null || !latest.isAfter(earliest))
            blocker = "INVALID_SCHEDULE";
        else if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"Booking\" WHERE cruise_id=?) OR"
                            + " EXISTS(SELECT 1 FROM \"Registration\" WHERE onboard_activity_id=?)",
                        Boolean.class,
                        cruiseId,
                        id))) blocker = "ACTIVITY_TIME_REPAIR_COMMITTED";
        return new TimeRepairContext(
                cruiseId,
                id,
                ((Number) row.get("revision")).longValue(),
                (String) row.get("activity_name"),
                start,
                end,
                earliest,
                latest,
                blocker == null,
                blocker);
    }

    @GetMapping("/activities/{id}/time-repair")
    @Transactional(readOnly = true)
    public ApiResponse<TimeRepairContext> timeRepair(
            @PathVariable UUID cruiseId, @PathVariable UUID id) {
        return ApiResponse.success(timeRepairContext(cruiseId, id));
    }

    @PutMapping("/activities/{id}/time-repair")
    public ApiResponse<TimeRepairContext> repairTime(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody TimeRepairInput input,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        start(cruiseId, expected);
        scope(
                !jdbc.queryForList(
                                "SELECT onboard_activity_id FROM \"OnboardActivity\" WHERE"
                                        + " onboard_activity_id=? AND cruise_id=? FOR UPDATE",
                                UUID.class,
                                id,
                                cruiseId)
                        .isEmpty());
        var context = timeRepairContext(cruiseId, id);
        if (!context.canRepair())
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    context.blocker(),
                    "Activity is not eligible for time repair");
        if (!input.endsAt().isAfter(input.startsAt())
                || input.startsAt().isBefore(context.earliestStart())
                || input.endsAt().isAfter(context.latestEnd()))
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "ACTIVITY_OUTSIDE_CRUISE",
                    "Repair must fit the Cruise window");
        plans.recordOperationalEvent(
                cruiseId, "ACTIVITY_TIME_REPAIR_BEFORE", principal.getUserId());
        jdbc.update(
                "UPDATE \"OnboardActivity\" SET start_time=?,end_time=?,updated_at=now() WHERE"
                        + " onboard_activity_id=?",
                Timestamp.from(input.startsAt()),
                Timestamp.from(input.endsAt()),
                id);
        finish(cruiseId);
        plans.recordOperationalEvent(cruiseId, "ACTIVITY_TIME_REPAIRED", principal.getUserId());
        return ApiResponse.success(timeRepairContext(cruiseId, id));
    }

    @PostMapping("/activities")
    public ApiResponse<ActivityView> create(
            @PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @RequestParam(required = false) UUID areaId,
            @Valid @RequestBody ActivityRequest input) {
        start(cruiseId, expected);
        price(input.price(), input.currencyCode());
        scope(cruiseId.equals(input.cruiseId()));
        var saved = activities.createActivity(activity(input), cruiseId, input.deckId(), input.cabinId());
        setActivityArea(saved, areaId);
        finish(cruiseId);
        return ApiResponse.success(ActivityView.of(saved));
    }

    @PutMapping("/activities/{id}")
    public ApiResponse<ActivityView> update(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ActivityRequest input) {
        start(cruiseId, expected);
        price(input.price(), input.currencyCode());
        scope(cruiseId.equals(input.cruiseId()));
        var occurrence = activities.activity(id);
        scope(occurrence.getCruise() != null && cruiseId.equals(occurrence.getCruise().getCruiseId()));
        ActivityView result =
                ActivityView.of(
                        activities.updateActivity(
                                id, activityWithExistingPrice(input, occurrence), input.deckId(), input.cabinId()));
        finish(cruiseId);
        return ApiResponse.success(result);
    }

    @DeleteMapping("/activities/{id}")
    public ApiResponse<Void> delete(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected) {
        start(cruiseId, expected);
        var occurrence = activities.activity(id);
        scope(occurrence.getCruise() != null && cruiseId.equals(occurrence.getCruise().getCruiseId())
                && !occurrence.isCatalogEntry());
        var affectedPackages = jdbc.queryForList("""
                SELECT tp.tour_package_id AS "packageId", tp.package_code AS "packageCode",
                       tp.package_name AS "packageName", tp.status
                FROM "TourPackageActivity" tpa
                JOIN "TourPackage" tp ON tp.tour_package_id = tpa.tour_package_id
                WHERE tpa.onboard_activity_id=? AND tp.owner_cruise_id=? AND tp.status::text NOT IN ('ARCHIVED','CANCELLED','EXPIRED')
                """, id, cruiseId);
        if (!affectedPackages.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_ACTIVITY_IN_USE_BY_PACKAGE",
                    "Hoạt động đang được sử dụng trong gói dịch vụ của chuyến; hãy gỡ khỏi gói trước khi xóa.",
                    Map.of("affectedPackages", affectedPackages));
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "BookingFareBenefitSnapshot" bf
                    JOIN "BookingPassenger" bp ON bp.booking_passenger_id = bf.booking_passenger_id
                    JOIN "Booking" b ON b.booking_id = bp.booking_id
                    WHERE b.cruise_id=? AND bf.onboard_activity_id=?
                )
                """, Boolean.class, cruiseId, id))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_ACTIVITY_HAS_PURCHASED_ENTITLEMENTS",
                    "Không thể gỡ hoạt động đã có quyền lợi hoặc giao dịch hành khách.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseSupplyAssignment"
                    WHERE cruise_id=? AND activity_id=? AND status='CONFIRMED'
                )
                """, Boolean.class, cruiseId, id))) {
            throw new BusinessException(HttpStatus.CONFLICT, "CRUISE_ACTIVITY_SUPPLY_CONFIRMED",
                    "Hoạt động đã có phân công nhà cung cấp CONFIRMED; không thể gỡ trực tiếp.");
        }
        jdbc.update("""
                UPDATE "CruiseSupplierMenuItem" m
                SET status='CANCELLED'
                WHERE m.supply_assignment_id IN (
                    SELECT a.assignment_id FROM "CruiseSupplyAssignment" a
                    WHERE a.cruise_id=? AND a.activity_id=? AND a.status='DRAFT'
                )
                """, cruiseId, id);
        jdbc.update("""
                UPDATE "CruiseSupplyAssignment"
                SET status='CANCELLED', revision=revision+1
                WHERE cruise_id=? AND activity_id=? AND status='DRAFT'
                """, cruiseId, id);
        activities.deleteActivity(id);
        finish(cruiseId);
        return ApiResponse.success(null);
    }

    private OnboardActivity activityWithExistingPrice(ActivityRequest r, OnboardActivity existing) {
        OnboardActivity a = activity(r);
        if (a.getPrice() == null) a.setPrice(existing.getPrice());
        if (a.getCurrencyCode() == null || a.getCurrencyCode().isBlank())
            a.setCurrencyCode(
                    existing.getCurrencyCode() != null && !existing.getCurrencyCode().isBlank()
                            ? existing.getCurrencyCode()
                            : "VND");
        return a;
    }

    private OnboardActivity activity(ActivityRequest r) {
        OnboardActivity a = new OnboardActivity();
        a.setActivityName(r.activityName());
        a.setDescription(r.description());
        a.setStartTime(r.startTime());
        a.setEndTime(r.endTime());
        a.setLocation(r.location());
        a.setMeetingPoint(r.meetingPoint());
        a.setCapacity(r.capacity());
        a.setRequiredStaffCount(r.requiredStaffCount());
        a.setPrice(r.price());
        a.setCurrencyCode(r.currencyCode());
        return a;
    }

    @PostMapping("/excursions")
    public ApiResponse<ShoreExcursionResponse> createExcursion(
            @PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ShoreExcursionRequest input) {
        start(cruiseId, expected);
        price(input.price(), input.currencyCode());
        stopScope(cruiseId, input.cruiseStopId());
        programPolicy.validateExcursionTimes(
                jdbc.queryForMap("SELECT * FROM \"CruiseStop\" WHERE cruise_stop_id=?", input.cruiseStopId()),
                input.startTime(), input.plannedReturnTime(),
                jdbc.queryForMap("SELECT * FROM \"Cruise\" WHERE cruise_id=?", cruiseId));
        var result = excursions.create(input);
        finish(cruiseId);
        return ApiResponse.success(result);
    }

    @PutMapping("/excursions/{id}")
    public ApiResponse<ShoreExcursionResponse> updateExcursion(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody ShoreExcursionRequest input) {
        start(cruiseId, expected);
        price(input.price(), input.currencyCode());
        stopScope(cruiseId, input.cruiseStopId());
        scope(
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e JOIN"
                                    + " \"CruiseStop\" s USING(cruise_stop_id) JOIN \"Itinerary\" i"
                                    + " USING(itinerary_id) WHERE shore_excursion_id=? AND"
                                    + " cruise_id=?)",
                                Boolean.class,
                                id,
                                cruiseId)));
        var result = excursions.update(id, input);
        finish(cruiseId);
        return ApiResponse.success(result);
    }

    @PostMapping("/packages")
    public ApiResponse<PackageView> createPackage(
            @PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody PackageInput input) {
        start(cruiseId, expected);
        TourPackage p = new TourPackage();
        p.setOwnerCruiseId(cruiseId);
        apply(p, input);
        p = packages.savePackage(p);
        em.flush();
        jdbc.update(
                "INSERT INTO"
                    + " \"CruiseTourPackage\"(cruise_tour_package_id,cruise_id,tour_package_id,is_active,is_mandatory,entitlement_type,created_at)"
                    + " VALUES(?,?,?,false,false,'OPTIONAL_ADDON',now())",
                UUID.randomUUID(),
                cruiseId,
                p.getTourPackageId());
        finish(cruiseId);
        return ApiResponse.success(view(p));
    }

    @PutMapping("/packages/{id}")
    public ApiResponse<PackageView> updatePackage(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody PackageInput input) {
        start(cruiseId, expected);
        TourPackage p = packages.tourPackage(id);
        scope(cruiseId.equals(p.getOwnerCruiseId()));
        apply(p, input);
        p = packages.savePackage(p);
        finish(cruiseId);
        return ApiResponse.success(view(p));
    }

    private void apply(TourPackage p, PackageInput r) {
        p.setPackageName(r.name());
        p.setDescription(r.description());
        p.setPackageType(r.type());
        p.setPrice(r.price());
        p.setCurrencyCode(r.currency());
    }

    private PackageView view(TourPackage p) {
        return new PackageView(
                p.getTourPackageId(),
                p.getOwnerCruiseId(),
                p.getPackageName(),
                p.getStatus().name(),
                p.getPrice(),
                p.getCurrencyCode());
    }

    @PostMapping("/packages/{id}/{kind:services|activities|excursions}")
    public ApiResponse<Void> component(
            @PathVariable UUID cruiseId,
            @PathVariable UUID id,
            @PathVariable String kind,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody Component input) {
        start(cruiseId, expected);
        scope(cruiseId.equals(packages.tourPackage(id).getOwnerCruiseId()));
        String duplicateSql =
                switch (kind) {
                    case "services" ->
                            "SELECT EXISTS(SELECT 1 FROM \"TourPackageService\" WHERE"
                                    + " tour_package_id=? AND service_id=?)";
                    case "activities" ->
                            "SELECT EXISTS(SELECT 1 FROM \"TourPackageActivity\" WHERE"
                                    + " tour_package_id=? AND onboard_activity_id=?)";
                    case "excursions" ->
                            "SELECT EXISTS(SELECT 1 FROM \"TourPackageExcursion\" WHERE"
                                    + " tour_package_id=? AND shore_excursion_id=?)";
                    default -> throw new IllegalArgumentException("Unknown component kind");
                };
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(duplicateSql, Boolean.class, id, input.referenceId())))
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "PACKAGE_COMPONENT_DUPLICATE",
                    "Component already belongs to this package");
        switch (kind) {
            case "services" ->
                    packages.addPackageService(id, input.referenceId(), input.benefitType());
            case "activities" -> {
                var occurrence = activities.activity(input.referenceId());
                scope(occurrence.getCruise() != null && cruiseId.equals(occurrence.getCruise().getCruiseId()));
                packages.addPackageActivity(id, input.referenceId(), input.benefitType());
            }
            case "excursions" -> {
                scope(
                        Boolean.TRUE.equals(
                                jdbc.queryForObject(
                                        "SELECT EXISTS(SELECT 1 FROM \"ShoreExcursion\" e JOIN"
                                                + " \"CruiseStop\" s USING(cruise_stop_id) JOIN"
                                                + " \"Itinerary\" i USING(itinerary_id) WHERE"
                                                + " shore_excursion_id=? AND cruise_id=?)",
                                        Boolean.class,
                                        input.referenceId(),
                                        cruiseId)));
                packages.addPackageExcursion(id, input.referenceId(), input.benefitType());
            }
            default -> throw new IllegalArgumentException("Unknown component kind");
        }
        finish(cruiseId);
        return ApiResponse.success(null);
    }

    @PreAuthorize("@cruiseWorkHandoffService.coordinator(#cruiseId, authentication.principal) and hasAuthority('CRUISE_UPDATE_DRAFT')")
    @PutMapping("/pricing-policy")
    public ApiResponse<CruisePricingPolicyResponse> policy(
            @PathVariable UUID cruiseId,
            @RequestHeader("If-Match") Long expected,
            @Valid @RequestBody CruisePricingPolicyRequest input,
            @AuthenticationPrincipal CasmsPrincipal principal) {
        startPricing(cruiseId, expected);
        var result = pricing.savePricingPolicy(cruiseId, input, principal.getUserId(), false);
        finish(cruiseId);
        return ApiResponse.success(result);
    }
}
