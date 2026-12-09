package com.casms.pos;

import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.common.exception.BusinessException;
import com.casms.edge.EdgeModeProperties;
import com.casms.edge.EdgeOwnershipService;
import com.casms.edge.EdgeSyncService;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.util.NewWriteCurrency;
import com.casms.identity.enums.Permission;
import com.casms.identity.enums.Role;
import com.casms.payment.entity.*;
import com.casms.payment.enums.*;
import com.casms.payment.repository.*;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.controller.ServicepackageController.ServiceRequestView;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.repository.*;
import com.casms.servicepackage.service.ServiceRequestService;
import com.casms.ship.service.ApprovedProgramPriceService;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.DeckServiceAssignmentRepository;
import com.casms.ship.service.DeckServiceAssignmentService;

import lombok.RequiredArgsConstructor;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import com.casms.booking.entity.BookingPassenger;
import com.casms.identity.entity.Passenger;
import com.casms.servicepackage.controller.ServicepackageController;
import java.security.NoSuchAlgorithmException;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class PosService {
    private final PosRepository repository;
    private final PosAccessService accessRules;
    private final PosDeviceAccountService deviceAccounts;
    private final PosStaffResourceService employeeResources;
    private final ResourceOperationService operationPolicies;
    private final ServiceRepository services;
    private final DeckServiceAssignmentRepository deckServices;
    private final DeckServiceAssignmentService deckServiceAssignments;
    private final ServiceRequestService serviceRequests;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovedProgramPriceService approvedProgramPrices;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ServiceRequestRepository requests;
    private final ServiceScheduleRepository schedules;
    private final BookingPassengerRepository passengers;
    private final OnboardAccountRepository accounts;
    private final ChargeRepository charges;
    private final PosLedgerService ledger;
    private final OnboardTransactionRepository transactions;
    private final PasswordEncoder encoder;
    private final AuditRepository auditRepository;

    @Value("${casms.pos.session-ttl:PT30M}")
    private Duration sessionTtl;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<PosPermission> SERVICE_POS_PERMISSIONS =
            EnumSet.of(
                    PosPermission.SERVICE_READ,
                    PosPermission.SERVICE_REQUEST_READ,
                    PosPermission.SERVICE_REQUEST_ASSIGN,
                    PosPermission.SERVICE_REQUEST_EXECUTE,
                    PosPermission.SERVICE_SALE);

    private static boolean hasServicePermission(Set<PosPermission> permissions) {
        return permissions != null && permissions.stream().anyMatch(SERVICE_POS_PERMISSIONS::contains);
    }

    record Access(
            PosDtos.Terminal terminal,
            PosRepository.Area area,
            CasmsPrincipal employee,
            PosDtos.AreaStaff assignment) {}

    public List<PosDtos.AreaService> assignments(UUID ship, UUID area) {
        area(ship, area, false);
        return repository.assignments(area);
    }

    public PosDtos.AreaService assign(
            UUID ship, UUID id, UUID service, PosDtos.AssignmentInput input) {
        var area = area(ship, id, true);
        if ("ACTIVITY_SPACE".equals(area.areaUsage())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_AREA_CONFLICT",
                    "Khu vực hoạt động không được gắn dịch vụ bán hàng.");
        }
        requireServiceClassification(area);
        if (deckServices.findByDeckDeckIdAndServiceServiceId(area.deckId(), service).isEmpty()) {
            deckServiceAssignments.assign(area.deckId(), service, ship);
        }
        validateAreaServiceAssignment(area, service, input.permissions());
        repository.assign(id, service, input);
        return repository.assignments(id).stream()
                .filter(a -> a.serviceId().equals(service))
                .findFirst()
                .orElseThrow();
    }

    private void validateAreaServiceAssignment(PosRepository.Area area, UUID service,
                                               Set<PosPermission> permissions) {
        requireServiceClassification(area);
        services.findById(service)
                .orElseThrow(() -> new ResourceNotFoundException("Service", service));
        if (deckServices.findByDeckDeckIdAndServiceServiceId(area.deckId(), service).isEmpty())
            throw invalid(
                    "SERVICE_NOT_ON_AREA_DECK", "Assign the service to this area's deck first");
        ResourceOperationService.validate(
                PosPermission.ResourceType.SERVICE,
                permissions,
                operationPolicies.get(PosPermission.ResourceType.SERVICE, service).permissions());
    }

    public void enableAreaServiceForPlacement(UUID ship, UUID areaId, UUID service) {
        var area = area(ship, areaId, true);
        if ("ACTIVITY_SPACE".equals(area.areaUsage())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_AREA_CONFLICT",
                    "Khu vực hoạt động không được gắn dịch vụ bán hàng.");
        }
        requireServiceClassification(area);
        var configured = configuredAreaService(areaId, service);
        if (configured.isEmpty()) {
            validateAreaServiceAssignment(area, service, Set.of(PosPermission.SERVICE_READ));
            if (repository.insertAreaServiceForPlacement(areaId, service) == 1) return;
            configured = configuredAreaService(areaId, service);
        }
        if (configured.isEmpty() || !configured.get().enabled()) {
            throw new BusinessException(HttpStatus.CONFLICT, "POS_AREA_SERVICE_DISABLED",
                    "The area-service link is disabled or no longer available");
        }
    }

    private Optional<PosDtos.AreaService> configuredAreaService(UUID area, UUID service) {
        return repository.assignments(area).stream()
                .filter(assignment -> assignment.serviceId().equals(service)).findFirst();
    }

    public void unassign(UUID ship, UUID area, UUID service) {
        area(ship, area, true);
        repository.unassign(area, service);
    }

    public List<PosDtos.Terminal> terminals(UUID ship) {
        requireCatalogOperator();
        return repository.devices(ship);
    }

    public PosDtos.Credential create(UUID ship, PosDtos.TerminalInput input) {
        requireCatalogOperator();
        if (!repository.shipExists(ship)) throw new ResourceNotFoundException("Ship", ship);
        var area = input.areaId() == null ? null : area(ship, input.areaId(), true);
        if (area != null && "ACTIVITY_SPACE".equals(area.areaUsage()) && hasServicePermission(input.permissions())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_AREA_SERVICE_POS_CONFLICT",
                    "Khu vực hoạt động chỉ cho phép cấu hình máy POS điểm danh/quản lý hoạt động, không gán quyền bán dịch vụ.");
        }
        var t =
                new PosDtos.Terminal(
                        UUID.randomUUID(),
                        ship,
                        input.areaId(),
                        input.code().trim(),
                        input.name().trim(),
                        input.permissions(),
                        input.enabled());
        String secret = secret();
        repository.createDevice(t, encoder.encode(secret));
        return new PosDtos.Credential(t, secret);
    }

    public PosDtos.Terminal update(UUID id, PosDtos.TerminalUpdate input) {
        requireCatalogOperator();
        device(id);
        if (hasServicePermission(input.permissions()) && repository.terminalLinkedToActivitySpace(id)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_AREA_SERVICE_POS_CONFLICT",
                    "Máy POS đang gắn với khu vực hoạt động không được cấp quyền bán dịch vụ.");
        }
        repository.updateDevice(id, input);
        return device(id).terminal();
    }

    public PosDtos.Credential rotate(UUID id) {
        requireCatalogOperator();
        var d = device(id);
        String secret = secret();
        repository.rotate(id, encoder.encode(secret));
        return new PosDtos.Credential(d.terminal(), secret);
    }

    public PosDtos.TerminalRelocationResult relocateTerminal(
            UUID terminalId, PosDtos.TerminalRelocateInput input, CasmsPrincipal actor) {
        requireCatalogOperator(actor);
        var current = device(terminalId).terminal();
        UUID previousAreaId = current.areaId();
        UUID targetAreaId = input.targetAreaId();
        if (Objects.equals(previousAreaId, targetAreaId)) {
            throw conflict("POS_RELOCATION_SAME_AREA", "Máy POS đã được lắp đặt tại khu vực này.");
        }
        var targetArea = area(current.shipId(), targetAreaId, true);
        if ("ACTIVITY_SPACE".equals(targetArea.areaUsage()) && hasServicePermission(current.permissions())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "ACTIVITY_AREA_SERVICE_POS_CONFLICT",
                    "Khu vực hoạt động chỉ cho phép máy POS hoạt động, không thể di chuyển máy POS có quyền bán dịch vụ vào đây.");
        }
        int activeCruises = repository.countActiveOrOpenCruisesUsingTerminal(terminalId);
        accessRules.requireNoBlockingUsage(terminalId,null);
        String trimmedReason = input.reason().trim();
        repository.relocateDevice(terminalId, targetAreaId);
        // Sync all affected non-completed cruise supply assignments & open staffing requests
        if (jdbc != null) {
            jdbc.update("""
                    UPDATE "CruiseSupplyAssignment" a
                    SET terminal_id=NULL, revision=a.revision+1
                    FROM "Cruise" c
                    WHERE a.cruise_id=c.cruise_id AND a.terminal_id=? AND a.area_id IS DISTINCT FROM ?
                      AND a.status<>'CANCELLED' AND c.status NOT IN ('COMPLETED','CANCELLED')
                    """, terminalId, targetAreaId);
            jdbc.update("""
                    UPDATE "StaffingActiveArea" aa
                    SET terminal_id=NULL
                    FROM "StaffingRequest" sr
                    JOIN "Cruise" c ON c.cruise_id=sr.cruise_id
                    WHERE aa.request_id=sr.request_id AND aa.terminal_id=? AND aa.area_id IS DISTINCT FROM ?
                      AND sr.status NOT IN ('CANCELLED','RETURNED') AND c.status NOT IN ('COMPLETED','CANCELLED')
                    """, terminalId, targetAreaId);
            jdbc.update("""
                    UPDATE "StaffingRequest" sr
                    SET revision=sr.revision+1, updated_at=now()
                    FROM "Cruise" c
                    WHERE sr.cruise_id=c.cruise_id AND c.ship_id=?
                      AND sr.status IN ('PENDING_SHIP_REVIEW','SHIP_REVIEWED','OPS_APPROVED')
                      AND c.status NOT IN ('COMPLETED','CANCELLED')
                    """, current.shipId());
        }
        AuditLog audit = new AuditLog();
        audit.setActorUserId(actor.getUserId());
        audit.setAction("POS_TERMINAL_RELOCATED");
        audit.setEntityType("PosTerminal");
        audit.setEntityId(terminalId);
        audit.setResult("SUCCESS");
        audit.setDetail(
                "shipId="
                        + current.shipId()
                        + ";previousAreaId="
                        + previousAreaId
                        + ";targetAreaId="
                        + targetAreaId
                        + ";affectedActiveCruises="
                        + activeCruises
                        + ";reason="
                        + trimmedReason);
        audit.setOccurredAt(Instant.now());
        auditRepository.save(audit);
        var updated =
                new PosDtos.Terminal(
                        current.terminalId(),
                        current.shipId(),
                        targetAreaId,
                        current.code(),
                        current.name(),
                        current.permissions(),
                        current.enabled());
        return new PosDtos.TerminalRelocationResult(
                updated, previousAreaId, targetAreaId, activeCruises, trimmedReason);
    }

    public PosDtos.Session login(UUID id, PosDtos.LoginInput input, CasmsPrincipal user) {
        employee(user);
        var d = device(id);
        if (!d.terminal().enabled()) throw denied("Invalid or inactive POS device");
        if (d.terminal().areaId() == null) throw denied("POS device has no assigned serving area");
        Instant deviceExpiry = deviceAccounts.authenticate(id, input);
        if (deviceExpiry == null
                && (input.deviceSecret() == null
                        || !encoder.matches(input.deviceSecret(), d.secretHash())))
            throw denied("Invalid POS device secret");
        var assignment = accessRules.login(d.terminal(), input, user);
        if (sessionTtl.isNegative()
                || sessionTtl.isZero()
                || sessionTtl.compareTo(Duration.ofHours(8)) > 0)
            throw new IllegalStateException(
                    "POS session TTL must be positive and at most eight hours");
        String token = secret();
        Instant expiry = Instant.now().plus(sessionTtl);
        if (deviceExpiry != null && deviceExpiry.isBefore(expiry)) expiry = deviceExpiry;
        repository.session(
                hash(token),
                id,
                user.getUserId(),
                expiry,
                assignment.assignmentId(),
                assignment.areaId(),
                assignment.cruiseId());
        return new PosDtos.Session(
                token,
                expiry,
                scopedTerminal(d.terminal(), assignment.areaId()),
                assignment.cruiseId(),
                assignment.assignmentId());
    }

    public PosDtos.Context context(String token, CasmsPrincipal user) {
        var a = access(token, user);
        return new PosDtos.Context(
                a.terminal(),
                available(a),
                a.assignment().cruiseId(),
                a.assignment().assignmentId());
    }

    public void logout(String token, CasmsPrincipal user) {
        access(token, user);
        repository.logout(hash(token));
    }

    public List<PosDtos.AvailableService> available(String token, CasmsPrincipal user) {
        return available(access(token, user)).stream()
                .filter(s -> s.permissions().contains(PosPermission.SERVICE_READ))
                .toList();
    }

    public List<ServiceRequestView> requests(String token, CasmsPrincipal user) {
        var a = access(token, user);
        requireTerminal(a, PosPermission.SERVICE_REQUEST_READ);
        var allowed =
                available(a).stream()
                        .filter(s -> s.permissions().contains(PosPermission.SERVICE_REQUEST_READ))
                        .map(PosDtos.AvailableService::serviceId)
                        .collect(Collectors.toSet());
        return repository
                .requestIds(
                        a.terminal().terminalId(),
                        a.area().id(),
                        a.area().shipId(),
                        a.assignment().cruiseId())
                .stream()
                .map(id -> serviceRequests.get(id, user.getUserId(), true))
                .filter(r -> allowed.contains(r.getService().getServiceId()))
                .map(PosService::requestView)
                .toList();
    }

    public ServiceRequestView action(
            String token, CasmsPrincipal user, UUID request, String action) {
        return action(token, user, request, action, null);
    }

    public ServiceRequestView action(
            String token, CasmsPrincipal user, UUID request, String action,
            ServicepackageController.ServiceFulfillmentDto fulfillment) {
        var a = access(token, user);
        PosPermission permission =
                switch (action) {
                    case "assign" -> PosPermission.SERVICE_REQUEST_ASSIGN;
                    case "accept", "reject", "start", "complete", "cancel" ->
                            PosPermission.SERVICE_REQUEST_EXECUTE;
                    default ->
                            throw invalid(
                                    "INVALID_POS_ACTION", "Unsupported service request action");
                };
        var r =
                requests.lockById(request)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Service request", request));
        require(a, r.getService().getServiceId(), permission);
        if (r.getBooking() == null
                || !a.assignment().cruiseId().equals(r.getBooking().getCruise().getCruiseId())
                || r.getBooking().getCruise().getShip() == null
                || !a.area().shipId().equals(r.getBooking().getCruise().getShip().getShipId()))
            throw denied("Request is outside this POS ship");
        return requestView(serviceRequests.transitionFromRequestApi(
                request, user.getUserId(), true, action,
                fulfillment == null ? null : fulfillment.fulfilledQuantity(),
                fulfillment == null ? null : fulfillment.unitCode()));
    }

    private record LiveMenuCheck(boolean available, String blockerCode, String blockerMessage, int soldQuantity) {}

    private LiveMenuCheck checkLiveMenuAvailability(
            UUID cruiseId, UUID terminalId, UUID areaId,
            ApprovedProgramPriceService.ApprovedMenuPrice item,
            Instant atTime, boolean lockSelection) {
        if (!terminalId.equals(item.terminalId()) || !areaId.equals(item.areaId())) {
            return new LiveMenuCheck(false, "POS_MENU_TERMINAL_MISMATCH",
                    "Menu này không được phân công phục vụ tại khu vực/POS hiện tại.", 0);
        }
        String sql = """
                SELECT cmi.selection_id, cmi.status AS sel_status,
                       a.status AS assign_status, a.starts_at AS assign_start, a.ends_at AS assign_end,
                       COALESCE(a.area_id, oa.area_object_id) AS assign_area,
                       COALESCE(a.terminal_id, oa.pos_terminal_id) AS assign_term,
                       COALESCE(ss.status::text, oa.status::text) AS sched_status,
                       COALESCE(ss.starts_at, oa.start_time) AS sched_start,
                       COALESCE(ss.ends_at, oa.end_time) AS sched_end,
                       smi.enabled AS item_enabled,
                       p.status::text AS product_status,
                       m.status AS menu_status, m.version AS menu_version,
                       m.supplier_id AS menu_supplier, m.offering_id AS menu_offering,
                       m.effective_from AS menu_eff_from, m.effective_to AS menu_eff_to,
                       k.status AS contract_status, k.valid_from AS contract_from, k.valid_to AS contract_to,
                       s.status AS supplier_status, s.verification_status,
                       st.area_id AS station_area, st.terminal_id AS station_term
                FROM "CruiseSupplierMenuItem" cmi
                JOIN "CruiseSupplyAssignment" a ON a.assignment_id=cmi.supply_assignment_id
                JOIN "Cruise" c ON c.cruise_id=a.cruise_id
                LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                LEFT JOIN "OnboardActivity" oa ON oa.onboard_activity_id=a.activity_id
                JOIN "SupplierMenuItem" smi ON smi.menu_item_id=cmi.menu_item_id
                JOIN "SupplierMenu" m ON m.menu_id=smi.menu_id
                JOIN "Product" p ON p.product_id=smi.product_id
                JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                JOIN "SupplierContract" k ON k.contract_id=o.contract_id
                JOIN "Supplier" s ON s.supplier_id=a.supplier_id
                LEFT JOIN "SupplierServiceStation" st
                    ON st.offering_id=a.offering_id AND st.ship_id=c.ship_id AND st.active
                WHERE cmi.selection_id=? AND a.cruise_id=? AND (ss.service_schedule_id IS NOT NULL OR oa.onboard_activity_id IS NOT NULL)
                """ + (lockSelection ? " FOR UPDATE OF cmi" : "");
        var rows = jdbc.queryForList(sql, item.selectionId(), cruiseId);
        if (rows.isEmpty()) {
            return new LiveMenuCheck(false, "MENU_PRICE_NOT_APPROVED", "Không tìm thấy lựa chọn menu trên chuyến.", 0);
        }
        var r = rows.getFirst();
        if (!Set.of("DRAFT", "CONFIRMED").contains(String.valueOf(r.get("assign_status")))) {
            return new LiveMenuCheck(false, "POS_ASSIGNMENT_CANCELLED", "Phân công nguồn cung của menu đã bị hủy.", 0);
        }
        if ("CANCELLED".equals(String.valueOf(r.get("sel_status")))) {
            return new LiveMenuCheck(false, "POS_MENU_SELECTION_CANCELLED", "Lựa chọn mặt hàng menu đã bị hủy.", 0);
        }
        if (!Boolean.TRUE.equals(r.get("item_enabled"))) {
            return new LiveMenuCheck(false, "POS_MENU_ITEM_DISABLED", "Mặt hàng menu đang bị tắt.", 0);
        }
        if (!"ACTIVE".equals(String.valueOf(r.get("product_status")))) {
            return new LiveMenuCheck(false, "POS_PRODUCT_INACTIVE", "Sản phẩm không còn ở trạng thái ACTIVE.", 0);
        }
        if (!"ACTIVE".equals(String.valueOf(r.get("menu_status")))
                || !item.supplierId().equals(r.get("menu_supplier"))
                || (!item.offeringId().equals(r.get("menu_offering"))
                    && !Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM \"SupplierMenuProgramItem\" WHERE menu_id=? AND offering_id=?)",
                            Boolean.class, item.menuId(), item.offeringId())))
                || !"ACTIVE".equals(String.valueOf(r.get("contract_status")))
                || !"ACTIVE".equals(String.valueOf(r.get("supplier_status")))
                || !"VERIFIED".equals(String.valueOf(r.get("verification_status")))) {
            return new LiveMenuCheck(false, "POS_SUPPLIER_OR_MENU_INACTIVE",
                    "Nhà cung cấp, hợp đồng hoặc menu không còn hiệu lực.", 0);
        }
        // Check effective dates of contract & menu at time of usage
        java.time.LocalDate usageDate = atTime.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
        java.time.LocalDate kFrom = toLocalDateVal(r.get("contract_from"));
        java.time.LocalDate kTo = toLocalDateVal(r.get("contract_to"));
        if (kFrom == null || kTo == null || usageDate.isBefore(kFrom) || usageDate.isAfter(kTo)) {
            return new LiveMenuCheck(false, "POS_CONTRACT_EXPIRED",
                    "Hợp đồng nhà cung cấp không còn hiệu lực tại thời điểm bán.", 0);
        }
        java.time.LocalDate mFrom = toLocalDateVal(r.get("menu_eff_from"));
        java.time.LocalDate mTo = toLocalDateVal(r.get("menu_eff_to"));
        if (mFrom == null || usageDate.isBefore(mFrom) || (mTo != null && usageDate.isAfter(mTo))) {
            return new LiveMenuCheck(false, "POS_MENU_EXPIRED",
                    "Menu không còn hiệu lực tại thời điểm bán.", 0);
        }
        // Check schedule & supply operating window
        if ("CANCELLED".equals(String.valueOf(r.get("sched_status")))) {
            return new LiveMenuCheck(false, "POS_SCHEDULE_CANCELLED", "Lịch phục vụ dịch vụ đã bị hủy.", 0);
        }
        Instant schedStart = toInstantVal(r.get("sched_start"));
        Instant schedEnd = toInstantVal(r.get("sched_end"));
        if ((schedStart != null && atTime.isBefore(schedStart)) || (schedEnd != null && atTime.isAfter(schedEnd))) {
            return new LiveMenuCheck(false, "POS_OUTSIDE_SERVICE_WINDOW",
                    "Ngoài khung giờ phục vụ của lịch cung ứng.", 0);
        }
        // Verify live per-assignment placement AND real physical terminal-area-ship link
        UUID liveArea = r.get("assign_area") != null ? (UUID) r.get("assign_area") : (UUID) r.get("station_area");
        UUID liveTerm = r.get("assign_term") != null ? (UUID) r.get("assign_term") : (UUID) r.get("station_term");
        if ((liveArea != null && !areaId.equals(liveArea)) || (liveTerm != null && !terminalId.equals(liveTerm))) {
            return new LiveMenuCheck(false, "POS_MENU_TERMINAL_MISMATCH",
                    "Menu không còn được phân công tại khu vực/POS hiện tại.", 0);
        }
        boolean physicallyValid = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "Cruise" c
                    JOIN "ShipModel" sm ON sm.ship_id=c.ship_id AND sm.status='READY'
                    JOIN "ShipModelObject" o ON o.ship_model_id=sm.ship_model_id AND o.ship_model_object_id=? AND o.cabin_id IS NULL
                    JOIN "PosTerminal" pt ON pt.terminal_id=? AND pt.ship_id=c.ship_id AND pt.enabled
                        AND (pt.area_object_id=o.ship_model_object_id OR EXISTS (
                            SELECT 1 FROM "PosTerminalArea" pta
                            WHERE pta.terminal_id=pt.terminal_id
                              AND pta.area_object_id=o.ship_model_object_id
                              AND pta.enabled
                        ))
                        AND 'SERVICE_SALE'=ANY(pt.permissions)
                    WHERE c.cruise_id=?
                )
                """, Boolean.class, areaId, terminalId, cruiseId));
        if (!physicallyValid) {
            return new LiveMenuCheck(false, "POS_MENU_TERMINAL_MISMATCH",
                    "Liên kết vật lý tàu – khu vực – máy POS không còn hợp lệ hoặc máy POS đã bị vô hiệu/di chuyển.", 0);
        }
        // Count consumed stock: REFUND_ONLY (restock_on_reversal=false) restores 0;
        // PHYSICAL_RETURN restores only the actually returned quantity (restocked_quantity).
        Integer soldObj = jdbc.queryForObject("""
                SELECT COALESCE(SUM(
                    CASE
                        WHEN reversed_at IS NOT NULL AND restock_on_reversal
                            THEN GREATEST(0, quantity - CASE WHEN restocked_quantity > 0 THEN restocked_quantity ELSE quantity END)
                        ELSE quantity
                    END
                ), 0) FROM "PosSale"
                WHERE menu_item_selection_id=?
                """, Integer.class, item.selectionId());
        int sold = soldObj == null ? 0 : soldObj;
        return new LiveMenuCheck(true, null, null, sold);
    }

    private static java.time.LocalDate toLocalDateVal(Object v) {
        if (v == null) return null;
        if (v instanceof java.time.LocalDate ld) return ld;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        return java.time.LocalDate.parse(v.toString());
    }

    private static Instant toInstantVal(Object v) {
        if (v == null) return null;
        if (v instanceof Instant inst) return inst;
        if (v instanceof java.sql.Timestamp ts) return ts.toInstant();
        if (v instanceof java.time.OffsetDateTime odt) return odt.toInstant();
        return Instant.parse(v.toString());
    }

    public List<PosDtos.AvailableMenuItem> availableMenuItems(String token, CasmsPrincipal user) {
        var a = access(token, user);
        if (!a.terminal().permissions().contains(PosPermission.SERVICE_READ)
                && !a.terminal().permissions().contains(PosPermission.SERVICE_SALE)) {
            throw denied("POS terminal lacks permission to read menu items");
        }
        if (approvedProgramPrices == null || jdbc == null) return List.of();
        UUID cruiseId = a.assignment().cruiseId();
        UUID terminalId = a.terminal().terminalId();
        UUID areaId = a.area().id();
        Instant now = Instant.now();
        var approved = approvedProgramPrices.listApprovedMenuPrices(cruiseId);
        List<PosDtos.AvailableMenuItem> out = new ArrayList<>();
        for (var item : approved) {
            if (!terminalId.equals(item.terminalId()) || !areaId.equals(item.areaId())) continue;
            LiveMenuCheck check = checkLiveMenuAvailability(cruiseId, terminalId, areaId, item, now, false);
            if (!check.available()) continue;
            int sold = check.soldQuantity();
            Integer remaining = item.stockLimit() == null ? null : Math.max(0, item.stockLimit() - sold);
            boolean avail = remaining == null || remaining > 0;
            // Never expose unitCostVnd to POS!
            out.add(new PosDtos.AvailableMenuItem(
                    item.selectionId(), item.menuId(), item.menuCode(), item.menuVersion(),
                    item.menuItemId(), item.productId(), item.productCode(), item.itemCode(),
                    item.displayName(), item.portionDescription(), item.unitCode(),
                    item.supplierId(), item.supplierName(), item.serviceId(),
                    item.areaId(), item.terminalId(), item.saleAmountVnd(), item.currency(),
                    item.taxCode(), item.taxIncluded(), item.stockLimit(), sold, remaining,
                    avail, item.approvalRevision()));
        }
        return out;
    }

    public PosDtos.Sale sellReviewed(String token, CasmsPrincipal user, PosDtos.SaleInput input) {
        PosDtos.SaleKind kind = input.saleKind() == null ? PosDtos.SaleKind.SERVICE : input.saleKind();
        if (kind == PosDtos.SaleKind.PRODUCT) {
            BigDecimal reviewed = input.reviewedUnitPrice() != null ? input.reviewedUnitPrice() : input.expectedUnitPrice();
            if (reviewed == null) {
                throw invalid("POS_REVIEWED_PRICE_REQUIRED", "Submit the reviewed unit price");
            }
            return sellProduct(token, user, input);
        }
        if (input.expectedUnitPrice() == null || input.expectedCurrency() == null)
            throw invalid("POS_REVIEWED_PRICE_REQUIRED", "Submit the reviewed unit price and currency");
        return sell(token, user, input);
    }

    public PosDtos.Sale sell(String token, CasmsPrincipal user, PosDtos.SaleInput input) {
        PosDtos.SaleKind kind = input.saleKind() == null ? PosDtos.SaleKind.SERVICE : input.saleKind();
        if (kind == PosDtos.SaleKind.PRODUCT) {
            return sellProduct(token, user, input);
        }
        if (input.serviceId() == null)
            throw invalid("POS_SERVICE_REQUIRED", "serviceId is required for SERVICE sales");
        if (input.quantity() == null || input.quantity() != 1)
            throw invalid("POS_SERVICE_QUANTITY_INVALID", "SERVICE sales require quantity = 1");
        var a = access(token, user);
        require(a, input.serviceId(), PosPermission.SERVICE_SALE);
        if ((input.expectedUnitPrice() == null) != (input.expectedCurrency() == null))
            throw invalid("POS_PRICE_CONFIRMATION_INVALID", "Supply both reviewed price and currency");
        String reviewedCurrency = input.expectedCurrency() == null ? null
                : NewWriteCurrency.requireSupportedCurrency(input.expectedCurrency());
        String fingerprint =
                hash(
                        input.serviceId()
                                + "|"
                                + input.bookingPassengerId()
                                + "|"
                                + input.onboardAccountId()
                                + "|"
                                + input.scheduleId()
                                + "|"
                                + input.quantity()
                                + (reviewedCurrency == null ? "" : "|" + reviewedCurrency + "|"
                                        + input.expectedUnitPrice().stripTrailingZeros().toPlainString()));
        var existing = repository.sale(a.terminal().terminalId(), input.idempotencyKey().trim());
        if (existing.isPresent()) {
            if (!user.getUserId().equals(existing.get().sale().employeeId()))
                throw denied("Sale belongs to another employee");
            if (!fingerprint.equals(existing.get().fingerprint()))
                throw conflict("POS_IDEMPOTENCY_CONFLICT", "Key was used for a different sale");
            if (!a.area().id().equals(existing.get().sale().areaId()))
                throw denied("Sale belongs to another POS area context");
            checkSaleCruise(a, existing.get().sale());
            return existing.get().sale();
        }
        // All internal allowance writes serialize on the account; no money is collected at POS.
        ledger.lockAccount(input.onboardAccountId());
        var account =
                accounts.findById(input.onboardAccountId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Onboard account", input.onboardAccountId()));
        var bp =
                passengers
                        .findById(input.bookingPassengerId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Booking passenger", input.bookingPassengerId()));
        var cruise = bp.getBooking().getCruise();
        if (cruise.getShip() == null
                || !a.assignment().cruiseId().equals(cruise.getCruiseId())
                || !a.area().shipId().equals(cruise.getShip().getShipId())
                || !cruise.getCruiseId().equals(account.getCruise().getCruiseId()))
            throw denied("Passenger/account is outside this POS ship or cruise");
        requireBookingAccount(bp, account);
        if (account.getStatus() != OnboardAccountStatus.ACTIVE
                || cruise.getStatus() != CruiseStatus.IN_PROGRESS
                || bp.getBooking().getBookingStatus() != BookingStatus.Confirmed
                || bp.getParticipationStatus() != BookingPassengerParticipationStatus.Active)
            throw invalid(
                    "POS_PASSENGER_NOT_ELIGIBLE",
                    "An active account and passenger on an in-progress confirmed cruise are"
                        + " required");
        var catalog =
                services.findByIdForUpdate(input.serviceId())
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Service", input.serviceId()));
        // Deck unlink/status updates also lock the service. Re-check scope after that lock,
        // including when the request waited for a concurrent configuration change.
        require(a, input.serviceId(), PosPermission.SERVICE_SALE);
        if (!catalog.isCanSellIndependently() || !catalog.isCanBuyOnboard())
            throw invalid(
                    "SERVICE_NOT_RETAIL_ONBOARD", "Service cannot be sold independently onboard");
        if (input.scheduleId() != null) {
            var schedule =
                    schedules
                            .findById(input.scheduleId())
                            .orElseThrow(
                                    () ->
                                            new ResourceNotFoundException(
                                                    "Service schedule", input.scheduleId()));
            if (schedule.getCruise() == null
                    || !schedule.getCruise().getCruiseId().equals(cruise.getCruiseId()))
                throw denied("Schedule belongs to another cruise");
            if (schedule.getService() == null
                    || !schedule.getService().getServiceId().equals(input.serviceId()))
                throw invalid("POS_SCHEDULE_SERVICE_MISMATCH", "Lịch dịch vụ không khớp với dịch vụ đang bán.");
        }
        BigDecimal effectiveUnitPrice = catalog.getPrice();
        String effectiveCurrencyRaw = catalog.getCurrencyCode();
        Long priceApprovalRevision = null;
        boolean v3Approved = approvedProgramPrices != null
                && approvedProgramPrices.hasApprovedV3ProgramPrices(cruise.getCruiseId());
        if (v3Approved && jdbc != null) {
            // Check fulfillment_mode strictly for the targeted schedule/POS assignment;
            // never block the whole Service if another supplier on the same cruise uses SERVICE_ONLY or HYBRID.
            boolean blockedMenuOnly;
            if (input.scheduleId() != null) {
                blockedMenuOnly = Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM "CruiseSupplyAssignment" a
                            JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                            WHERE a.cruise_id=? AND a.service_schedule_id=? AND a.status IN ('DRAFT','CONFIRMED')
                              AND o.fulfillment_mode='MENU_ONLY'
                        )
                        """, Boolean.class, cruise.getCruiseId(), input.scheduleId()));
            } else {
                // Check if this POS/area has an assignment for this service: if so, check THAT assignment's mode;
                // otherwise block only if ALL active assignments for this service on this cruise are MENU_ONLY.
                List<String> posModes = jdbc.queryForList("""
                        SELECT COALESCE(o.fulfillment_mode, 'SERVICE_ONLY')
                        FROM "CruiseSupplyAssignment" a
                        JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                        LEFT JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                        WHERE a.cruise_id=? AND ss.service_id=? AND a.status IN ('DRAFT','CONFIRMED')
                          AND (a.terminal_id=? OR (a.terminal_id IS NULL AND a.area_id=?))
                        """, String.class, cruise.getCruiseId(), input.serviceId(),
                        a.terminal().terminalId(), a.area().id());
                if (!posModes.isEmpty()) {
                    blockedMenuOnly = posModes.stream().allMatch("MENU_ONLY"::equals);
                } else {
                    List<String> allModes = jdbc.queryForList("""
                            SELECT COALESCE(o.fulfillment_mode, 'SERVICE_ONLY')
                            FROM "CruiseSupplyAssignment" a
                            JOIN "ServiceSchedule" ss ON ss.service_schedule_id=a.service_schedule_id
                            LEFT JOIN "SupplierContractOffering" o ON o.offering_id=a.offering_id
                            WHERE a.cruise_id=? AND ss.service_id=? AND a.status IN ('DRAFT','CONFIRMED')
                            """, String.class, cruise.getCruiseId(), input.serviceId());
                    blockedMenuOnly = !allModes.isEmpty() && allModes.stream().allMatch("MENU_ONLY"::equals);
                }
            }
            if (blockedMenuOnly) {
                throw conflict("SERVICE_MENU_ONLY_USE_PRODUCT_SALE",
                        "Nguồn cung dịch vụ tại POS/lịch này bán theo menu (MENU_ONLY). Vui lòng dùng saleKind=PRODUCT với menuItemSelectionId.");
            }
        }
        if (v3Approved) {
            var approvedOpt = input.scheduleId() != null
                    ? approvedProgramPrices.resolveServiceSchedulePrice(cruise.getCruiseId(), input.scheduleId())
                    : approvedProgramPrices.resolveSingleServicePrice(cruise.getCruiseId(), input.serviceId());
            if (approvedOpt.isEmpty()) {
                throw conflict("PROGRAM_PRICE_NOT_APPROVED",
                        "Dịch vụ chưa có giá bán chính thức được OPS phê duyệt trên chuyến.");
            }
            effectiveUnitPrice = approvedOpt.get().amount();
            effectiveCurrencyRaw = approvedOpt.get().currency();
            priceApprovalRevision = approvedOpt.get().approvalRevision();
        }
        String currency = NewWriteCurrency.requireSupportedCurrency(effectiveCurrencyRaw);
        if (!currency.equals(NewWriteCurrency.requireSupportedCurrency(account.getBaseCurrency()))
                || !currency.equals(NewWriteCurrency.requireSupportedCurrency(cruise.getBaseCurrency())))
            throw conflict("POS_ACCOUNT_CURRENCY_MISMATCH", "Catalogue and account currency must match");
        if (effectiveUnitPrice == null || effectiveUnitPrice.signum() <= 0)
            throw invalid("POS_PRICE_REQUIRED", "A positive approved price is required");
        if (reviewedCurrency != null && (!reviewedCurrency.equals(currency)
                || input.expectedUnitPrice().compareTo(effectiveUnitPrice) != 0))
            throw conflict("POS_PRICE_CHANGED", "Review the current approved price before recording the sale");
        var passenger = bp.getPassenger();
        BigDecimal baseTotal = effectiveUnitPrice.multiply(BigDecimal.valueOf(input.quantity()));
        BigDecimal taxRate = BigDecimal.ZERO;
        String taxCode = null;
        String taxBasis = "ZERO_RATED";
        if (v3Approved && jdbc != null) {
            java.time.LocalDate effectiveDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
            String svcType = catalog.getServiceType() == null ? "GENERAL" : catalog.getServiceType().toString().trim().toUpperCase(java.util.Locale.ROOT);
            Set<String> excludedTypes = Set.of(
                    "TELECOM", "WIFI", "INTERNET", "FINANCE", "BANKING", "INSURANCE",
                    "REAL_ESTATE", "CASINO", "ALCOHOL", "TOBACCO", "EXCISE", "RETAIL_LUXURY");
            List<String> preferredCodes = excludedTypes.contains(svcType)
                    ? List.of("VAT_STANDARD")
                    : List.of("VAT_REDUCED_ELIGIBLE", "VAT_STANDARD");
            Map<String, Object> matchedTax = null;
            for (String code : preferredCodes) {
                var taxRows = jdbc.queryForList("""
                        SELECT tax_code, rate FROM "TaxRateCatalog"
                        WHERE active AND country_code='VN'
                          AND tax_code=?
                          AND effective_from <= ?
                          AND (effective_to IS NULL OR ? < effective_to)
                        ORDER BY effective_from DESC
                        LIMIT 1
                        """, code, java.sql.Date.valueOf(effectiveDate), java.sql.Date.valueOf(effectiveDate));
                if (!taxRows.isEmpty()) {
                    matchedTax = taxRows.getFirst();
                    break;
                }
            }
            if (matchedTax == null) {
                throw invalid("TAX_CATALOG_POLICY_MISSING",
                        "Thiếu chính sách thuế trong TaxRateCatalog cho dịch vụ " + svcType + " ngày " + effectiveDate + ".");
            }
            taxCode = String.valueOf(matchedTax.get("tax_code"));
            taxRate = (BigDecimal) matchedTax.get("rate");
            taxBasis = taxRate.signum() == 0 ? "ZERO_RATED" : "EXCLUSIVE";
        }
        int moneyScale = "VND".equals(currency) ? 0 : 2;
        BigDecimal taxAmount = baseTotal.multiply(taxRate).setScale(moneyScale, java.math.RoundingMode.HALF_UP);
        BigDecimal payableTotal = baseTotal.add(taxAmount);
        if (payableTotal.precision() - payableTotal.scale() > 15)
            throw invalid("POS_AMOUNT_TOO_LARGE", "Sale exceeds supported monetary precision");
        ledger.assertCanSpend(account, passenger.getPassengerId(), payableTotal);
        var request =
                serviceRequests.createForPos(
                        input.bookingPassengerId(),
                        input.serviceId(),
                        input.scheduleId(),
                        input.quantity());
        UUID saleId = UUID.randomUUID();
        Instant now = Instant.now();
        var transaction =
                transaction(
                        account,
                        passenger,
                        user,
                        payableTotal,
                        currency,
                        TransactionType.CHARGE,
                        "POS_SALE",
                        saleId,
                        now);
        var charge = new Charge();
        charge.setTransaction(transaction);
        charge.setPassenger(passenger);
        charge.setSourceType("POS_SALE");
        charge.setSourceReferenceId(saleId);
        charge.setQuantity(BigDecimal.valueOf(input.quantity()));
        charge.setUnitPrice(effectiveUnitPrice);
        charge.setGrossAmount(baseTotal);
        charge.setDiscountAmount(BigDecimal.ZERO);
        charge.setNetAmount(payableTotal);
        charge.setTaxAmount(taxAmount);
        charge.setTaxCode(taxCode);
        charge.setTaxRateSnapshot(taxRate);
        charge.setTaxIncludedSnapshot(false);
        charge.setTaxBasisSnapshot(taxBasis);
        charge.setPriceApprovalRevision(priceApprovalRevision);
        charge.setChargedAt(now);
        charge.setCreatedByUser(user.getUser());
        charges.saveAndFlush(charge);
        var sale =
                new PosDtos.Sale(
                        saleId,
                        a.terminal().terminalId(),
                        a.area().id(),
                        input.serviceId(),
                        request.getServiceRequestId(),
                        account.getOnboardAccountId(),
                        bp.getBookingPassengerId(),
                        input.quantity(),
                        effectiveUnitPrice,
                        payableTotal,
                        currency,
                        user.getUserId(),
                        charge.getChargeId(),
                        now,
                        null);
        repository.sale(sale, input.idempotencyKey().trim(), fingerprint);
        return sale;
    }

    private PosDtos.Sale sellProduct(String token, CasmsPrincipal user, PosDtos.SaleInput input) {
        var a = access(token, user);
        if (!a.terminal().permissions().contains(PosPermission.SERVICE_SALE)) {
            throw denied("POS terminal lacks SERVICE_SALE permission");
        }
        if (input.menuItemSelectionId() == null) {
            throw invalid("POS_MENU_SELECTION_REQUIRED", "menuItemSelectionId is required for PRODUCT sales");
        }
        if (input.serviceId() != null || input.scheduleId() != null) {
            throw invalid("POS_PRODUCT_SALE_INVALID_FIELDS", "PRODUCT sales must not specify serviceId or scheduleId");
        }
        if (input.quantity() == null || input.quantity() <= 0) {
            throw invalid("POS_QUANTITY_INVALID", "Quantity must be a positive integer");
        }
        BigDecimal reviewedPrice = input.reviewedUnitPrice() != null ? input.reviewedUnitPrice() : input.expectedUnitPrice();
        String reviewedCurrency = input.expectedCurrency() == null ? null
                : NewWriteCurrency.requireSupportedCurrency(input.expectedCurrency());
        String fingerprint = hash("PRODUCT|"
                + input.menuItemSelectionId() + "|"
                + input.quantity() + "|"
                + input.bookingPassengerId() + "|"
                + input.onboardAccountId() + "|"
                + (input.expectedApprovalRevision() == null ? "" : input.expectedApprovalRevision()) + "|"
                + (reviewedPrice == null ? "" : reviewedPrice.stripTrailingZeros().toPlainString()) + "|"
                + (reviewedCurrency == null ? "" : reviewedCurrency));

        var existing = repository.sale(a.terminal().terminalId(), input.idempotencyKey().trim());
        if (existing.isPresent()) {
            if (!user.getUserId().equals(existing.get().sale().employeeId()))
                throw denied("Sale belongs to another employee");
            if (!fingerprint.equals(existing.get().fingerprint()))
                throw conflict("POS_IDEMPOTENCY_CONFLICT", "Key was used for a different sale");
            if (!a.area().id().equals(existing.get().sale().areaId()))
                throw denied("Sale belongs to another POS area context");
            checkSaleCruise(a, existing.get().sale());
            return existing.get().sale();
        }

        ledger.lockAccount(input.onboardAccountId());
        var account = accounts.findById(input.onboardAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboard account", input.onboardAccountId()));
        var bp = passengers.findById(input.bookingPassengerId())
                .orElseThrow(() -> new ResourceNotFoundException("Booking passenger", input.bookingPassengerId()));
        var cruise = bp.getBooking().getCruise();
        if (cruise.getShip() == null
                || !a.assignment().cruiseId().equals(cruise.getCruiseId())
                || !a.area().shipId().equals(cruise.getShip().getShipId())
                || !cruise.getCruiseId().equals(account.getCruise().getCruiseId())) {
            throw denied("Passenger/account is outside this POS ship or cruise");
        }
        requireBookingAccount(bp, account);
        if (account.getStatus() != OnboardAccountStatus.ACTIVE
                || cruise.getStatus() != CruiseStatus.IN_PROGRESS
                || bp.getBooking().getBookingStatus() != BookingStatus.Confirmed
                || bp.getParticipationStatus() != BookingPassengerParticipationStatus.Active) {
            throw invalid("POS_PASSENGER_NOT_ELIGIBLE",
                    "An active account and passenger on an in-progress confirmed cruise are required");
        }

        if (approvedProgramPrices == null || jdbc == null) {
            throw conflict("MENU_PRICE_NOT_APPROVED", "OPS-approved menu pricing service unavailable");
        }
        var menuPrice = approvedProgramPrices.findApprovedMenuPrice(cruise.getCruiseId(), input.menuItemSelectionId())
                .orElseThrow(() -> conflict("MENU_PRICE_NOT_APPROVED",
                        "Mặt hàng menu chưa được OPS phê duyệt trong hồ sơ chuyến này."));

        if (!a.terminal().terminalId().equals(menuPrice.terminalId())
                || !a.area().id().equals(menuPrice.areaId())) {
            throw conflict("POS_MENU_TERMINAL_MISMATCH",
                    "Menu này không được phân công phục vụ tại khu vực/POS hiện tại.");
        }
        if (input.expectedApprovalRevision() != null
                && !input.expectedApprovalRevision().equals(menuPrice.approvalRevision())) {
            throw conflict("POS_PRICE_CHANGED", "Approval revision changed; reload approved menu prices");
        }
        String currency = NewWriteCurrency.requireSupportedCurrency(menuPrice.currency());
        if (!currency.equals(NewWriteCurrency.requireSupportedCurrency(account.getBaseCurrency()))
                || !currency.equals(NewWriteCurrency.requireSupportedCurrency(cruise.getBaseCurrency()))) {
            throw conflict("POS_ACCOUNT_CURRENCY_MISMATCH", "Menu and account currency must match");
        }
        if (menuPrice.saleAmountVnd() == null || menuPrice.saleAmountVnd().signum() <= 0) {
            throw invalid("POS_PRICE_REQUIRED", "A positive approved menu price is required");
        }
        if (reviewedPrice != null && (reviewedPrice.compareTo(menuPrice.saleAmountVnd()) != 0
                || (reviewedCurrency != null && !reviewedCurrency.equals(currency)))) {
            throw conflict("POS_PRICE_CHANGED", "Reviewed unit price does not match OPS-approved menu price");
        }

        // Unified live availability check with FOR UPDATE lock on CruiseSupplierMenuItem
        Instant now = Instant.now();
        LiveMenuCheck liveCheck = checkLiveMenuAvailability(
                cruise.getCruiseId(), a.terminal().terminalId(), a.area().id(), menuPrice, now, true);
        if (!liveCheck.available()) {
            if ("POS_PRODUCT_INACTIVE".equals(liveCheck.blockerCode())
                    || "POS_MENU_ITEM_DISABLED".equals(liveCheck.blockerCode())) {
                throw invalid(liveCheck.blockerCode(), liveCheck.blockerMessage());
            }
            throw conflict(liveCheck.blockerCode(), liveCheck.blockerMessage());
        }
        if (menuPrice.stockLimit() != null) {
            int sold = liveCheck.soldQuantity();
            if (sold + input.quantity() > menuPrice.stockLimit()) {
                throw conflict("POS_STOCK_EXHAUSTED",
                        "Số lượng vượt quá tồn kho khả dụng (còn " + Math.max(0, menuPrice.stockLimit() - sold) + ").");
            }
        }

        // Resolve tax strictly from TaxRateCatalog at transaction date:
        // Never silently default to VAT_REDUCED_ELIGIBLE for unclassified products;
        // if explicit taxCode is set, it MUST be active & in-effect on effectiveDate (no silent rate switching).
        java.time.LocalDate effectiveDate = now.atZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
        String targetTaxCode = (menuPrice.taxCode() != null && !menuPrice.taxCode().isBlank())
                ? menuPrice.taxCode().trim()
                : "VAT_STANDARD";
        var taxRows = jdbc.queryForList("""
                SELECT tax_code, rate FROM "TaxRateCatalog"
                WHERE active AND country_code='VN'
                  AND tax_code=?
                  AND effective_from <= ?
                  AND (effective_to IS NULL OR ? < effective_to)
                ORDER BY effective_from DESC LIMIT 1
                """, targetTaxCode, java.sql.Date.valueOf(effectiveDate), java.sql.Date.valueOf(effectiveDate));
        if (taxRows.isEmpty()) {
            throw invalid("TAX_CATALOG_POLICY_MISSING",
                    "Chính sách thuế '" + targetTaxCode + "' không tồn tại hoặc đã hết hiệu lực ngày "
                            + effectiveDate + " cho mặt hàng " + menuPrice.itemCode() + ".");
        }
        var matchedTax = taxRows.getFirst();
        String taxCode = String.valueOf(matchedTax.get("tax_code"));
        BigDecimal taxRate = (BigDecimal) matchedTax.get("rate");
        int moneyScale = "VND".equals(currency) ? 0 : 2;
        BigDecimal unitPrice = menuPrice.saleAmountVnd();
        BigDecimal lineGross = unitPrice.multiply(BigDecimal.valueOf(input.quantity()));
        BigDecimal baseTotal;
        BigDecimal taxAmount;
        BigDecimal payableTotal;
        String taxBasis;
        if (menuPrice.taxIncluded()) {
            payableTotal = lineGross.setScale(moneyScale, java.math.RoundingMode.HALF_UP);
            BigDecimal divisor = BigDecimal.ONE.add(taxRate);
            baseTotal = payableTotal.divide(divisor, moneyScale, java.math.RoundingMode.HALF_UP);
            taxAmount = payableTotal.subtract(baseTotal);
            taxBasis = "INCLUSIVE";
        } else {
            baseTotal = lineGross.setScale(moneyScale, java.math.RoundingMode.HALF_UP);
            taxAmount = baseTotal.multiply(taxRate).setScale(moneyScale, java.math.RoundingMode.HALF_UP);
            payableTotal = baseTotal.add(taxAmount);
            taxBasis = taxRate.signum() == 0 ? "ZERO_RATED" : "EXCLUSIVE";
        }
        if (payableTotal.precision() - payableTotal.scale() > 15) {
            throw invalid("POS_AMOUNT_TOO_LARGE", "Sale exceeds supported monetary precision");
        }
        var passenger = bp.getPassenger();
        ledger.assertCanSpend(account, passenger.getPassengerId(), payableTotal);

        UUID saleId = UUID.randomUUID();
        var transaction = transaction(
                account, passenger, user, payableTotal, currency,
                TransactionType.CHARGE, "POS_SALE", saleId, now);
        var charge = new Charge();
        charge.setTransaction(transaction);
        charge.setPassenger(passenger);
        charge.setSourceType("POS_SALE");
        charge.setSourceReferenceId(saleId);
        charge.setQuantity(BigDecimal.valueOf(input.quantity()));
        charge.setUnitPrice(unitPrice);
        charge.setGrossAmount(baseTotal);
        charge.setDiscountAmount(BigDecimal.ZERO);
        charge.setNetAmount(payableTotal);
        charge.setTaxAmount(taxAmount);
        charge.setTaxCode(taxCode);
        charge.setTaxRateSnapshot(taxRate);
        charge.setTaxIncludedSnapshot(menuPrice.taxIncluded());
        charge.setTaxBasisSnapshot(taxBasis);
        charge.setPriceApprovalRevision(menuPrice.approvalRevision());
        charge.setChargedAt(now);
        charge.setCreatedByUser(user.getUser());
        charges.saveAndFlush(charge);

        Map<String, Object> snapshot = new java.util.LinkedHashMap<>();
        snapshot.put("selectionId", menuPrice.selectionId());
        snapshot.put("assignmentId", menuPrice.assignmentId());
        snapshot.put("supplierId", menuPrice.supplierId());
        snapshot.put("supplierName", menuPrice.supplierName());
        snapshot.put("offeringId", menuPrice.offeringId());
        snapshot.put("menuId", menuPrice.menuId());
        snapshot.put("menuCode", menuPrice.menuCode());
        snapshot.put("menuVersion", menuPrice.menuVersion());
        snapshot.put("menuItemId", menuPrice.menuItemId());
        snapshot.put("productId", menuPrice.productId());
        snapshot.put("productCode", menuPrice.productCode());
        snapshot.put("itemCode", menuPrice.itemCode());
        snapshot.put("displayName", menuPrice.displayName());
        snapshot.put("portionDescription", menuPrice.portionDescription());
        snapshot.put("unitCode", menuPrice.unitCode());
        snapshot.put("unitCostVnd", menuPrice.unitCostVnd());
        snapshot.put("costComponent", menuPrice.costComponent());
        snapshot.put("saleUnitPriceVnd", unitPrice);
        snapshot.put("quantity", input.quantity());
        snapshot.put("baseAmountVnd", baseTotal);
        snapshot.put("taxCode", taxCode);
        snapshot.put("taxRate", taxRate);
        snapshot.put("taxIncluded", menuPrice.taxIncluded());
        snapshot.put("taxBasis", taxBasis);
        snapshot.put("taxAmountVnd", taxAmount);
        snapshot.put("payableTotalVnd", payableTotal);
        snapshot.put("currency", currency);
        snapshot.put("approvalRevision", menuPrice.approvalRevision());
        snapshot.put("areaId", menuPrice.areaId());
        snapshot.put("terminalId", menuPrice.terminalId());

        var sale = new PosDtos.Sale(
                saleId,
                a.terminal().terminalId(),
                a.area().id(),
                null,
                null,
                account.getOnboardAccountId(),
                bp.getBookingPassengerId(),
                input.quantity(),
                unitPrice,
                payableTotal,
                currency,
                user.getUserId(),
                charge.getChargeId(),
                now,
                null,
                PosDtos.SaleKind.PRODUCT,
                menuPrice.productId(),
                menuPrice.selectionId(),
                snapshot);
        repository.sale(sale, input.idempotencyKey().trim(), fingerprint);
        return sale;
    }

    public PosDtos.Sale reverseProductSale(String token, CasmsPrincipal user, UUID saleId,
                                           PosDtos.ReverseSaleInput input) {
        var a = access(token, user);
        if (!a.terminal().permissions().contains(PosPermission.SERVICE_SALE)) {
            throw denied("POS terminal lacks SERVICE_SALE permission");
        }
        String reason = input == null || input.reason() == null ? "" : input.reason().trim();
        if (reason.isEmpty()) {
            throw invalid("POS_REVERSAL_REASON_REQUIRED", "Vui lòng nhập lý do hoàn tiền / trả hàng.");
        }
        PosDtos.ReversalKind kind = (input == null || input.reversalKind() == null)
                ? PosDtos.ReversalKind.REFUND_ONLY : input.reversalKind();
        var sale = scopedSale(a, saleId);
        if (sale.saleKind() != PosDtos.SaleKind.PRODUCT) {
            throw invalid("POS_REVERSE_PRODUCT_ONLY", "Chỉ dùng endpoint này cho giao dịch bán sản phẩm (PRODUCT).");
        }

        // Serialize on OnboardAccount and PosSale row to prevent duplicate concurrent refunds
        ledger.lockAccount(sale.onboardAccountId());
        var lockedRows = jdbc.queryForList("""
                SELECT sale_id, charge_id, quantity, amount, currency, reversed_at
                FROM "PosSale" WHERE sale_id=? FOR UPDATE
                """, saleId);
        if (lockedRows.isEmpty()) {
            throw new ResourceNotFoundException("POS sale", saleId);
        }
        if (lockedRows.getFirst().get("reversed_at") != null) {
            throw conflict("POS_SALE_ALREADY_REVERSED", "Giao dịch đã được hoàn/hủy trước đó.");
        }
        var account = accounts.findById(sale.onboardAccountId())
                .orElseThrow(() -> new ResourceNotFoundException("Onboard account", sale.onboardAccountId()));
        if (account.getStatus() == OnboardAccountStatus.CLOSED) {
            throw conflict("POS_ACCOUNT_CLOSED", "Tài khoản trên tàu đã đóng/quyết toán, không thể hoàn tiền tại POS.");
        }
        var bp = passengers.findById(sale.bookingPassengerId())
                .orElseThrow(() -> new ResourceNotFoundException("Booking passenger", sale.bookingPassengerId()));

        int restockedQty = 0;
        boolean restock = false;
        if (kind == PosDtos.ReversalKind.PHYSICAL_RETURN) {
            int reqQty = input.returnedQuantity() != null ? input.returnedQuantity() : sale.quantity();
            if (reqQty <= 0 || reqQty > sale.quantity()) {
                throw invalid("POS_RETURN_QUANTITY_INVALID",
                        "Số lượng hàng trả thực tế phải từ 1 đến " + sale.quantity() + ".");
            }
            restock = true;
            restockedQty = reqQty;
        }

        // Fetch original Charge & OnboardTransaction (never delete historical Charge or OnboardTransaction)
        Charge originalCharge = sale.chargeId() == null ? null : charges.findById(sale.chargeId()).orElse(null);
        OnboardTransaction originalTx = originalCharge != null ? originalCharge.getTransaction() : null;
        if (originalTx != null) {
            boolean alreadyReversedInLedger = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "OnboardTransaction"
                        WHERE original_transaction_id=? AND status='POSTED'
                          AND transaction_type IN ('VOID','REVERSAL','REFUND')
                    )
                    """, Boolean.class, originalTx.getTransactionId()));
            if (alreadyReversedInLedger) {
                throw conflict("POS_SALE_ALREADY_REVERSED", "Giao dịch gốc đã có bút toán đảo trên sổ cái.");
            }
        }

        Instant now = Instant.now();
        var revTx = new OnboardTransaction();
        revTx.setOnboardAccount(account);
        revTx.setPassenger(bp.getPassenger());
        revTx.setTransactionType(TransactionType.VOID);
        revTx.setAmount(sale.amount().negate());
        revTx.setCurrencyCode(sale.currency());
        revTx.setTransactionTime(now);
        revTx.setPostedAt(now);
        revTx.setStatus(TransactionStatus.POSTED);
        revTx.setSourceType("POS_PRODUCT_REVERSAL");
        revTx.setSourceReferenceId(saleId);
        revTx.setOriginalTransaction(originalTx);
        revTx.setDescription(kind.name() + " (restock=" + restockedQty + "): " + reason);
        revTx.setCreatedByUser(user.getUser());
        applyEdgeSyncStatus(revTx, now);
        revTx = transactions.saveAndFlush(revTx);
        recordPosTransactionOutbox(revTx, bp.getBooking() != null && bp.getBooking().getCruise() != null
                ? bp.getBooking().getCruise().getCruiseId() : null, user.getUserId());

        int updated = jdbc.update("""
                UPDATE "PosSale"
                SET reversed_at=?, reversal_transaction_id=?, reversal_kind=?, restock_on_reversal=?, restocked_quantity=?
                WHERE sale_id=? AND reversed_at IS NULL
                """, java.sql.Timestamp.from(now), revTx.getTransactionId(), kind.name(), restock, restockedQty, saleId);
        if (updated != 1) {
            throw conflict("POS_SALE_ALREADY_REVERSED", "Giao dịch đã được hoàn/hủy trước đó.");
        }

        AuditLog audit = new AuditLog();
        audit.setActorUserId(user.getUserId());
        audit.setAction("POS_PRODUCT_SALE_REVERSED");
        audit.setEntityType("PosSale");
        audit.setEntityId(saleId);
        audit.setResult("SUCCESS");
        audit.setDetail(
                "kind=" + kind.name()
                        + "; restockedQuantity=" + restockedQty
                        + "; amount=" + sale.amount().toPlainString() + " " + sale.currency()
                        + "; originalTx=" + (originalTx != null ? originalTx.getTransactionId() : "none")
                        + "; reversalTx=" + revTx.getTransactionId()
                        + "; reason=" + reason);
        audit.setOccurredAt(now);
        auditRepository.save(audit);

        return repository.sale(saleId).orElseThrow().sale();
    }

    public PosDtos.Sale sale(String token, CasmsPrincipal user, UUID id) {
        var a = access(token, user);
        var sale = scopedSale(a, id);
        if (sale.saleKind() == PosDtos.SaleKind.PRODUCT) {
            if (!a.terminal().permissions().contains(PosPermission.SERVICE_SALE))
                throw denied("Sale access denied");
        } else if (!has(a, sale.serviceId(), PosPermission.SERVICE_SALE)) {
            throw denied("Sale access denied");
        }
        return sale;
    }

    public PosDtos.Sale recoverSale(String token, CasmsPrincipal user, String key) {
        var a = access(token, user);
        if (key == null || key.isBlank() || key.length() > 100)
            throw invalid("POS_IDEMPOTENCY_KEY_INVALID", "Enter a valid sale idempotency key");
        var sale = repository.sale(a.terminal().terminalId(), key.trim())
                .orElseThrow(() -> new ResourceNotFoundException("POS sale not found")).sale();
        if (!a.area().id().equals(sale.areaId()) || !user.getUserId().equals(sale.employeeId()))
            throw denied("Sale belongs to another POS area or employee");
        checkSaleCruise(a, sale);
        if (sale.saleKind() == PosDtos.SaleKind.PRODUCT) {
            if (!a.terminal().permissions().contains(PosPermission.SERVICE_SALE))
                throw denied("Sale access denied");
        } else {
            require(a, sale.serviceId(), PosPermission.SERVICE_SALE);
        }
        return sale;
    }

    public PosDtos.Statement statement(
            String token, CasmsPrincipal user, UUID id, UUID bookingPassengerId) {
        var a = access(token, user);
        if (available(a).stream()
                .noneMatch(s -> s.permissions().contains(PosPermission.SERVICE_SALE)))
            throw denied("Account access denied");
        ledger.lockAccount(id);
        var account =
                accounts.findById(id)
                        .orElseThrow(() -> new ResourceNotFoundException("Onboard account", id));
        var bp =
                passengers
                        .findById(bookingPassengerId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "Booking passenger", bookingPassengerId));
        if (!a.assignment().cruiseId().equals(account.getCruise().getCruiseId())
                || account.getCruise().getShip() == null
                || !a.area().shipId().equals(account.getCruise().getShip().getShipId())
                || !bp.getBooking()
                        .getCruise()
                        .getCruiseId()
                        .equals(account.getCruise().getCruiseId()))
            throw denied("Account or passenger is outside this POS ship/cruise");
        requireBookingAccount(bp, account);
        return new PosDtos.Statement(
                ledger.budget(account, bp.getPassenger().getPassengerId()), ledger.history(id));
    }

    private void requireBookingAccount(
            BookingPassenger passenger, OnboardAccount account) {
        var linked = passenger.getBooking().getSettlementOnboardAccount();
        if (linked != null && !account.getOnboardAccountId().equals(linked.getOnboardAccountId()))
            throw denied("Account does not match the passenger's booking");
    }

    private PosDtos.Sale scopedSale(Access a, UUID id) {
        var sale =
                repository
                        .sale(id)
                        .orElseThrow(() -> new ResourceNotFoundException("POS sale", id))
                        .sale();
        if (!sale.terminalId().equals(a.terminal().terminalId())
                || !sale.areaId().equals(a.area().id()))
            throw denied("Sale belongs to another POS");
        checkSaleCruise(a, sale);
        return sale;
    }

    private void checkSaleCruise(Access a, PosDtos.Sale sale) {
        var account = accounts.findById(sale.onboardAccountId()).orElseThrow();
        var passenger = passengers.findById(sale.bookingPassengerId()).orElseThrow();
        if (!a.assignment().cruiseId().equals(account.getCruise().getCruiseId())
                || !a.assignment().cruiseId().equals(passenger.getBooking().getCruise().getCruiseId()))
            throw denied("Sale belongs to another POS cruise context");
    }

    private OnboardTransaction transaction(
            OnboardAccount account,
            Passenger passenger,
            CasmsPrincipal user,
            BigDecimal amount,
            String currency,
            TransactionType type,
            String source,
            UUID reference,
            Instant now) {
        var t = new OnboardTransaction();
        t.setOnboardAccount(account);
        t.setPassenger(passenger);
        t.setTransactionType(type);
        t.setAmount(amount);
        t.setCurrencyCode(currency);
        t.setTransactionTime(now);
        t.setPostedAt(now);
        t.setStatus(TransactionStatus.POSTED);
        t.setSourceType(source);
        t.setSourceReferenceId(reference);
        t.setCreatedByUser(user.getUser());
        applyEdgeSyncStatus(t, now);
        OnboardTransaction saved = transactions.saveAndFlush(t);
        UUID cruiseId = account.getCruise() != null ? account.getCruise().getCruiseId() : null;
        recordPosTransactionOutbox(saved, cruiseId, user.getUserId());
        return saved;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EdgeModeProperties edgeModeProperties;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EdgeSyncService edgeSyncService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EdgeOwnershipService edgeOwnershipService;

    private void applyEdgeSyncStatus(OnboardTransaction tx, Instant now) {
        if (edgeModeProperties != null && edgeModeProperties.isEdgeMode()) {
            tx.setSyncStatus(TransactionSyncStatus.PENDING);
            tx.setSyncedAt(null);
        } else {
            tx.setSyncStatus(TransactionSyncStatus.SYNCED);
            tx.setSyncedAt(now);
        }
    }

    private void recordPosTransactionOutbox(OnboardTransaction tx, UUID cruiseId, UUID actorId) {
        if (edgeOwnershipService != null && cruiseId != null) {
            edgeOwnershipService.requireWriteAllowed(cruiseId);
        }
        if (edgeModeProperties != null && edgeModeProperties.isEdgeMode()
                && edgeSyncService != null && cruiseId != null && tx.getTransactionId() != null) {
            java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
            payload.put("transactionId", tx.getTransactionId().toString());
            payload.put("onboardAccountId", tx.getOnboardAccount().getOnboardAccountId().toString());
            if (tx.getPassenger() != null) payload.put("passengerId", tx.getPassenger().getPassengerId().toString());
            payload.put("transactionType", tx.getTransactionType().name());
            payload.put("amount", tx.getAmount().toPlainString());
            payload.put("currencyCode", tx.getCurrencyCode());
            payload.put("transactionTime", tx.getTransactionTime().toString());
            payload.put("postedAt", tx.getPostedAt() != null ? tx.getPostedAt().toString() : tx.getTransactionTime().toString());
            payload.put("status", tx.getStatus().name());
            payload.put("sourceType", tx.getSourceType());
            if (tx.getSourceReferenceId() != null) payload.put("sourceReferenceId", tx.getSourceReferenceId().toString());
            if (tx.getOriginalTransaction() != null) payload.put("originalTransactionId", tx.getOriginalTransaction().getTransactionId().toString());
            if (tx.getDescription() != null) payload.put("description", tx.getDescription());
            if (actorId != null) payload.put("createdByUserId", actorId.toString());
            edgeSyncService.recordOutboxEvent(
                    cruiseId, "ONBOARD_TRANSACTION_POSTED", "ONBOARD_TRANSACTION",
                    tx.getTransactionId(), 1L, actorId, payload);
        }
    }

    Access access(String token, CasmsPrincipal user) {
        employee(user);
        if (token == null || token.length() > 128) throw denied("POS session is required");
        var session =
                repository.session(hash(token)).orElseThrow(() -> denied("Invalid POS session"));
        if (!session.userId().equals(user.getUserId()))
            throw denied("POS session belongs to another employee");
        var d = device(session.terminalId()).terminal();
        deviceAccounts.requireActive(d.terminalId());
        // Re-read after locking the terminal so concurrent disable/rotation cannot revive a
        // session.
        session = repository.session(hash(token)).orElseThrow();
        if (session.revokedAt() != null
                || !session.expiresAt().isAfter(Instant.now())
                || !d.enabled()) throw denied("POS session expired or revoked");
        var assignment =
                PosStaffResourceService.manager(user)
                        ? accessRules.managerContext(
                                d, session.areaId(), session.cruiseId(), user.getUserId())
                        : accessRules.sessionAssignment(
                                session.staffAssignmentId(), d, user.getUserId());
        // Area assignment changes can revoke sessions while this request waits for the area lock.
        session = repository.session(hash(token)).orElseThrow();
        if (session.revokedAt() != null || !session.expiresAt().isAfter(Instant.now()))
            throw denied("POS session expired or revoked");
        var scoped = scopedTerminal(d, assignment.areaId());
        return new Access(scoped, area(d.shipId(), assignment.areaId(), true), user, assignment);
    }

    static void requireCatalogOperator() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        requireCatalogOperator(auth != null && auth.getPrincipal() instanceof CasmsPrincipal actor ? actor : null);
    }

    private static void requireCatalogOperator(CasmsPrincipal actor) {
        if (actor == null || !actor.isEnabled() || !actor.isAccountNonLocked()
                || !actor.hasAnyRole(Role.ADMIN, Role.OPERATIONS_MANAGER)
                || !actor.hasPermission(Permission.POS_MANAGE)) {
            throw denied("POS catalog requires an active ADMIN or OPERATIONS_MANAGER with POS_MANAGE");
        }
    }

    private static void employee(CasmsPrincipal user) {
        if (user == null
                || !user.isEnabled()
                || !user.isAccountNonLocked()
                || !user.isStaff()
                || !user.hasPermission(Permission.POS_ACCESS))
            throw denied("An active employee with POS_ACCESS is required");
    }

    private PosRepository.Device device(UUID id) {
        return repository
                .device(id, true)
                .orElseThrow(() -> new ResourceNotFoundException("POS terminal", id));
    }

    private PosRepository.Area area(UUID ship, UUID id, boolean lock) {
        var a =
                repository
                        .area(ship, id, lock)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Physical area in ship", id));
        if (!"READY".equals(a.modelStatus()))
            throw invalid(
                    "POS_AREA_NOT_PUBLISHED", "POS requires a physical area in a READY model");
        if (!Set.of("SERVICE", "ACTIVITY_SPACE").contains(a.areaUsage()))
            throw invalid("POS_AREA_CLASSIFICATION_REQUIRED",
                    "Khu vực chưa được phân loại để vận hành. Hoàn tất phân loại trên mô hình nháp và kiểm tra Sẵn sàng trước khi gắn dịch vụ hoặc POS.");
        return a;
    }

    private static void requireServiceClassification(PosRepository.Area area) {
        if (!"SERVICE".equals(area.areaUsage()))
            throw invalid("POS_AREA_CLASSIFICATION_REQUIRED",
                    "Chỉ gắn dịch vụ vào khu vực đã được phân loại phục vụ dịch vụ trên mô hình Sẵn sàng.");
    }

    private static PosDtos.Terminal scopedTerminal(PosDtos.Terminal d, UUID area) {
        return new PosDtos.Terminal(
                d.terminalId(), d.shipId(), area, d.code(), d.name(), d.permissions(), d.enabled());
    }

    private List<PosDtos.AvailableService> available(Access a) {
        return repository
                .available(a.terminal().terminalId(), a.area().id(), a.terminal().permissions())
                .stream()
                .map(
                        s ->
                                new PosDtos.AvailableService(
                                        s.serviceId(),
                                        s.code(),
                                        s.name(),
                                        s.unitPrice(),
                                        s.currency(),
                                        employeeResources.restrict(
                                                a,
                                                PosPermission.ResourceType.SERVICE,
                                                s.serviceId(),
                                                s.permissions())))
                .filter(s -> !s.permissions().isEmpty())
                .toList();
    }

    private boolean has(Access a, UUID service, PosPermission p) {
        return available(a).stream()
                .anyMatch(s -> s.serviceId().equals(service) && s.permissions().contains(p));
    }

    private void require(Access a, UUID service, PosPermission p) {
        if (!has(a, service, p)) throw denied("Service or permission is unavailable at this POS");
    }

    private static void requireTerminal(Access a, PosPermission p) {
        if (!a.terminal().permissions().contains(p))
            throw denied("Operation unavailable at this POS");
    }

    static ServiceRequestView requestView(ServiceRequest r) {
        return ServiceRequestView.of(r);
    }

    private static String secret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static AccessDeniedException denied(String message) {
        return new AccessDeniedException(message);
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(code, message);
    }

    private static BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }
}
