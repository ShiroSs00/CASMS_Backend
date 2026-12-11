package com.casms.ship.service;

import com.casms.staffing.AssignedCruiseManagers;
import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.UserRepository;
import com.casms.notification.service.StaffAssignmentEmailService;
import com.casms.notification.entity.Notification;
import com.casms.notification.repository.NotificationRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.dto.request.CruiseStaffRequest;
import com.casms.ship.dto.response.CruiseStaffResponse;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStaff;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseStaffRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CruiseStaffService {

    public static final Set<String> INTERNAL_GUIDANCE_ROLES =
            Set.of("ONBOARD_STAFF", "ACTIVITY_SERVICE_MANAGER", "TOUR_COORDINATOR", "PORT_COORDINATOR");

    public static String internalGuidanceBlocker(CruiseStaff staff) {
        if (staff == null || !"ACTIVE".equalsIgnoreCase(staff.getStatus())) {
            return "STAFF_ASSIGNMENT_INACTIVE";
        }
        User u = staff.getUser();
        if (u == null || u.getStatus() != UserStatus.ACTIVE) {
            return "USER_INACTIVE";
        }
        if (u.hasRole(Role.ADMIN)) {
            return "ADMIN_NOT_ELIGIBLE";
        }
        String role = staff.getRoleInCruise() == null ? "" : staff.getRoleInCruise().trim().toUpperCase(Locale.ROOT);
        if (!INTERNAL_GUIDANCE_ROLES.contains(role)) {
            return "ROLE_NOT_ELIGIBLE_FOR_GUIDANCE";
        }
        return null;
    }

    private static final List<String> SHIPBOARD_ROLES =
            List.of("SHIP_MANAGER", "ONBOARD_STAFF", "FINANCE_OFFICER");

    private static final Set<String> ALLOWED_ASSIGNMENT_ROLES =
            Set.of(
                    "SHIP_MANAGER",
                    "OPERATIONS_MANAGER",
                    "ONBOARD_STAFF",
                    "ACTIVITY_SERVICE_MANAGER",
                    "TOUR_COORDINATOR",
                    "PORT_COORDINATOR",
                    "BOOKING_AGENT",
                    "FINANCE_OFFICER");
    private static final Set<Role> STAFF_ROLES =
            Set.of(
                    Role.OPERATIONS_MANAGER,
                    Role.BOOKING_AGENT,
                    Role.SHIP_MANAGER,
                    Role.ONBOARD_STAFF,
                    Role.FINANCE_OFFICER,
                    Role.ACTIVITY_SERVICE_MANAGER);

    private final CruiseStaffRepository cruiseStaffRepository;
    private final CruiseRepository cruiseRepository;
    private final UserRepository userRepository;
    private final CruisePreparationService cruisePreparationService;
    private final StaffAssignmentEmailService assignmentEmail;
    private final NotificationRepository notifications;
    private final AuditRepository audit;
    @Autowired(required = false)
    private JdbcTemplate jdbc;

    public record StaffCandidate(UUID userId, String username, String fullName, List<String> allowedRoles) {
        public StaffCandidate(UUID userId, String username, List<String> allowedRoles) {
            this(userId, username, null, allowedRoles);
        }
    }

    public record StaffOptions(List<String> roles, List<StaffCandidate> users) {}

    @Transactional(readOnly = true)
    public StaffOptions staffOptions(UUID cruiseId, boolean shipboardOnly) {
        Cruise target = cruiseRepository.findById(cruiseId).orElseThrow(
                () -> new ResourceNotFoundException("Cruise not found with id: " + cruiseId));
        String stage = hrBeforeShipStage(cruiseId);
        if (jdbc != null && InternalStaffingStage.isV3(jdbc, cruiseId) && !InternalStaffingStage.editable(jdbc, cruiseId)) return new StaffOptions(List.of(), List.of());
        boolean windowBased = jdbc != null && InternalStaffingStage.isV3(jdbc, cruiseId);
        List<String> roles = windowBased ? List.of("ONBOARD_STAFF", "TOUR_COORDINATOR", "PORT_COORDINATOR") : shipboardOnly
                ? SHIPBOARD_ROLES
                : ALLOWED_ASSIGNMENT_ROLES.stream().sorted().toList();
        if (target.getStatus() == CruiseStatus.COMPLETED || target.getStatus() == CruiseStatus.CANCELLED
                || stage != null && !"SENT_TO_HR".equals(stage)) {
            return new StaffOptions(roles, List.of());
        }
        Set<UUID> activeEmployeeUserIds = jdbc == null ? null
                : new HashSet<>(jdbc.queryForList("""
                        SELECT user_id FROM "Employee" WHERE status='ACTIVE'
                        """, UUID.class));
        var assignedUsers = new HashSet<>(cruiseStaffRepository.findUnavailableUserIds(
                cruiseId, target.getDepartureDatetime(), target.getReturnDatetime()));
        List<StaffCandidate> candidates = userRepository.findByStatus(UserStatus.ACTIVE).stream()
                .filter(CruiseStaffService::canReceiveAssignment)
                .filter(user -> activeEmployeeUserIds == null || activeEmployeeUserIds.contains(user.getUserId()))
                .filter(user -> !assignedUsers.contains(user.getUserId()) || windowBased && canReceiveRole(user,"ONBOARD_STAFF"))
                .sorted(Comparator.comparing(User::getUsername, String.CASE_INSENSITIVE_ORDER))
                .map(user -> new StaffCandidate(user.getUserId(), user.getUsername(), user.getUsername(),
                        roles.stream().filter(role -> canReceiveRole(user, role))
                                .filter(role -> !assignedUsers.contains(user.getUserId()) || windowBased && "ONBOARD_STAFF".equals(role)).toList()))
                .filter(candidate -> !candidate.allowedRoles().isEmpty())
                .toList();
        if (candidates.isEmpty()) return new StaffOptions(roles, candidates);
        var fullNames = userRepository.findEmployeeNames(candidates.stream().map(StaffCandidate::userId).toList())
                .stream().collect(java.util.stream.Collectors.toMap(
                        UserRepository.EmployeeNameProjection::getUserId,
                        UserRepository.EmployeeNameProjection::getFullName));
        // OQ-13: Employee.full_name is primary identity; never fabricate real name from username.
        return new StaffOptions(roles, candidates.stream().map(candidate -> {
            String realName = fullNames.get(candidate.userId());
            return new StaffCandidate(
                    candidate.userId(),
                    candidate.username(),
                    realName != null && !realName.isBlank() ? realName : null,
                    candidate.allowedRoles());
        }).sorted(Comparator.comparing(
                (StaffCandidate c) -> c.fullName() == null ? "\uFFFF" : c.fullName(),
                String.CASE_INSENSITIVE_ORDER).thenComparing(StaffCandidate::username, String.CASE_INSENSITIVE_ORDER)).toList());
    }

    private static boolean canReceiveAssignment(User user) {
        return user.getRoles() != null && !user.hasRole(Role.ADMIN) && user.isStaff()
                && user.getRoles().stream().anyMatch(STAFF_ROLES::contains);
    }

    private static boolean canReceiveRole(User user, String role) {
        if (Set.of("TOUR_COORDINATOR", "PORT_COORDINATOR").contains(role)) {
            return user.hasRole(Role.ONBOARD_STAFF);
        }
        if (SHIPBOARD_ROLES.contains(role)
                || Set.of("OPERATIONS_MANAGER", "ACTIVITY_SERVICE_MANAGER", "BOOKING_AGENT").contains(role)) {
            return user.hasRole(Role.valueOf(role));
        }
        return true;
    }

    @Transactional
    public void selectV3Manager(UUID cruiseId, String role, UUID userId, CasmsPrincipal actor) {
        requirePermission(actor, "CRUISE_PREPARATION_SUBMIT");
        Cruise cruise = lockCruise(cruiseId);
        if (!actor.hasRole(Role.CRUISE_MANAGER) || cruise.getStatus()!=CruiseStatus.DRAFT
                || cruise.getPreparationCoordinator()==null
                || !actor.getUserId().equals(cruise.getPreparationCoordinator().getUserId())
                || !Set.of("FINANCE_OFFICER","SHIP_MANAGER","OPERATIONS_MANAGER").contains(role)) {
            throw new AccessDeniedException("Only the cruise coordinator can select V3 managers in draft");
        }
        if (userId != null && userId.equals(cruise.getPreparationCoordinator().getUserId())) {
            throw conflict("CRUISE_COORDINATOR_CANNOT_BE_MANAGER",
                    "Người quản lý lịch trình chuyến không thể đồng thời giữ vai trò quản lý được phân công cho chuyến này.");
        }
        var existing = jdbc.query("""
                SELECT cruise_staff_id, user_id FROM "CruiseStaff"
                WHERE cruise_id=? AND role_in_cruise=? AND status='ACTIVE'
                """, (rs, i) -> java.util.Map.entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), cruiseId, role);
        // Saving the exact same current manager is a pure no-op and must not fail even after staffing dispatch.
        if (existing.size() == 1 && userId.equals(existing.getFirst().getValue())) {
            return;
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "StaffingRequest" WHERE cruise_id=?
                    AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId))) {
            throw conflict("CRUISE_STAFFING_ALREADY_DISPATCHED", "Hồ sơ đã được bàn giao; không thể thay đổi người phụ trách.");
        }
        for (var prev : existing) {
            removeStaff(cruiseId, prev.getValue(), prev.getKey(), "CRM cập nhật người phụ trách V3", actor.getUserId());
        }
        var request = new CruiseStaffRequest();
        request.setRoleInCruise(role);
        request.setUserId(userId);
        assignStaff(cruiseId, request, actor.getUserId());
    }

    @Transactional
    public CruiseStaffResponse selectV3CompanyStaff(UUID cruiseId, UUID userId, String roleInCruise, CasmsPrincipal actor) {
        requirePermission(actor, "CRUISE_PREPARATION_SUBMIT");
        Cruise cruise = lockCruise(cruiseId);
        String normalizedRole = roleInCruise == null ? "" : roleInCruise.trim().toUpperCase(Locale.ROOT);
        Set<String> companyRoles = Set.of("ONBOARD_STAFF", "TOUR_COORDINATOR", "PORT_COORDINATOR",
                "BOOKING_AGENT", "ACTIVITY_SERVICE_MANAGER", "FINANCE_OFFICER", "SHIP_MANAGER", "OPERATIONS_MANAGER");
        if (!actor.hasRole(Role.CRUISE_MANAGER) || cruise.getStatus() != CruiseStatus.DRAFT
                || cruise.getPreparationCoordinator() == null
                || !actor.getUserId().equals(cruise.getPreparationCoordinator().getUserId())) {
            throw new AccessDeniedException("Only the cruise coordinator can manage V3 company staff in draft");
        }
        if ("CAPTAIN".equals(normalizedRole) || "DECK_OFFICER".equals(normalizedRole)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPTAIN_SUPPLIER_OWNED",
                    "Thuyền trưởng và sĩ quan boong thuộc gói SHIP_CREW của nhà cung cấp, không phân công nhân viên nội bộ.");
        }
        if ("TOUR_GUIDE".equals(normalizedRole)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "TOUR_GUIDE_SUPPLIER_OWNED",
                    "Hướng dẫn viên thuộc nhà cung cấp tour bờ; vui lòng chọn TOUR_COORDINATOR cho điều phối viên nội bộ.");
        }
        if (!companyRoles.contains(normalizedRole)) {
            throw new BusinessException("INVALID_CRUISE_STAFF_ROLE", "Vai trò nhân viên công ty không hợp lệ.");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "StaffingRequest" WHERE cruise_id=?
                    AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId))) {
            throw conflict("CRUISE_STAFFING_ALREADY_DISPATCHED", "Hồ sơ đã được bàn giao.");
        }
        if (Set.of("FINANCE_OFFICER", "SHIP_MANAGER", "OPERATIONS_MANAGER").contains(normalizedRole)) {
            selectV3Manager(cruiseId, normalizedRole, userId, actor);
            return listStaff(cruiseId, false).stream()
                    .filter(item -> userId.equals(item.getUserId()) && "ACTIVE".equals(item.getStatus()))
                    .findFirst().orElseThrow();
        }
        var existing = jdbc.query("""
                SELECT cruise_staff_id, role_in_cruise FROM "CruiseStaff"
                WHERE cruise_id=? AND user_id=? AND status='ACTIVE'
                """, (rs, i) -> java.util.Map.entry(rs.getObject(1, UUID.class), rs.getString(2)), cruiseId, userId);
        if (!existing.isEmpty()) {
            if (normalizedRole.equals(existing.getFirst().getValue())) {
                return listStaff(cruiseId, false).stream()
                        .filter(item -> userId.equals(item.getUserId()) && "ACTIVE".equals(item.getStatus()))
                        .findFirst().orElseThrow();
            }
            for (var prev : existing) {
                removeStaff(cruiseId, userId, prev.getKey(), "CRM cập nhật vai trò nhân viên công ty V3", actor.getUserId());
            }
        }
        var request = new CruiseStaffRequest();
        request.setRoleInCruise(normalizedRole);
        request.setUserId(userId);
        lockCruise(cruiseId);
        InternalStaffingStage.requireEditable(jdbc, cruiseId);
        if (InternalStaffingStage.isV3(jdbc, cruiseId)
                && !Set.of("ONBOARD_STAFF", "TOUR_COORDINATOR", "PORT_COORDINATOR").contains(request.getRoleInCruise().trim().toUpperCase(Locale.ROOT))) {
            throw conflict("INVALID_CRUISE_STAFF_ROLE", "Chỉ phân công nhân sự thực hiện nhiệm vụ nội bộ tại bước này.");
        }
        return assignStaff(cruiseId, request, actor.getUserId());
    }

    @Transactional
    public void removeV3CompanyStaff(UUID cruiseId, UUID userId, CasmsPrincipal actor) {
        requirePermission(actor, "CRUISE_PREPARATION_SUBMIT");
        Cruise cruise = lockCruise(cruiseId);
        if (!actor.hasRole(Role.CRUISE_MANAGER) || cruise.getStatus() != CruiseStatus.DRAFT
                || cruise.getPreparationCoordinator() == null
                || !actor.getUserId().equals(cruise.getPreparationCoordinator().getUserId())) {
            throw new AccessDeniedException("Only the cruise coordinator can remove V3 company staff in draft");
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM "StaffingRequest" WHERE cruise_id=?
                    AND status NOT IN ('CANCELLED','RETURNED'))
                """, Boolean.class, cruiseId))) {
            throw conflict("CRUISE_STAFFING_ALREADY_DISPATCHED", "Hồ sơ đã được bàn giao.");
        }
        var active = cruiseStaffRepository.findFirstByCruise_CruiseIdAndUser_UserIdAndStatusOrderByAssignedAtDesc(
                cruiseId, userId, "ACTIVE");
        if (active.isEmpty()) {
            throw new ResourceNotFoundException("Cruise staff assignment", userId);
        }
        removeStaff(cruiseId, userId, active.get().getCruiseStaffId(), "CRM hủy phân công nhân viên công ty V3", actor.getUserId());
    }

    @Transactional
    public CruiseStaffResponse assignStaff(UUID cruiseId, CruiseStaffRequest request, CasmsPrincipal actor) {
        requirePermission(actor, "CRUISE_STAFF_ASSIGN");
        if (!actor.hasRole(Role.HR_MANAGER)) {
            throw new AccessDeniedException("Only HR can manage cruise staffing");
        }
        return assignStaff(cruiseId, request, actor.getUserId());
    }

    @Transactional
    CruiseStaffResponse assignStaff(
            UUID cruiseId, CruiseStaffRequest request, UUID actorId) {
        log.info(
                "Assigning staff user {} to cruise {} with role {}",
                request.getUserId(),
                cruiseId,
                request.getRoleInCruise());

        Cruise cruise = lockCruise(cruiseId);
        if (cruise.getStatus() == CruiseStatus.COMPLETED || cruise.getStatus() == CruiseStatus.CANCELLED) {
            throw conflict("CRUISE_STAFF_CRUISE_CLOSED", "Chuyến đã hoàn thành hoặc đã bị hủy.");
        }

        userRepository.lockForStaffAssignment(request.getUserId());
        User user =
                userRepository
                        .findById(request.getUserId())
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "User not found with id: " + request.getUserId()));

        if (user.hasRole(Role.ADMIN)) {
            throw new AccessDeniedException("Admin account cannot be managed through cruise staff assignment");
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(
                    "INACTIVE_USER", "Cannot assign inactive user as cruise staff");
        }

        if (cruiseStaffRepository.existsByCruise_CruiseIdAndUser_UserIdAndStatus(
                cruiseId, user.getUserId(), "ACTIVE")) {
            throw new BusinessException(
                    "DUPLICATE_STAFF_ASSIGNMENT",
                    "Staff member is already assigned to this cruise");
        }

        String assignmentRole = request.getRoleInCruise().trim().toUpperCase(Locale.ROOT);
        if ("CAPTAIN".equals(assignmentRole) || "DECK_OFFICER".equals(assignmentRole)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "CAPTAIN_SUPPLIER_OWNED",
                    "Thuyền trưởng và sĩ quan boong thuộc đội vận hành tàu của nhà cung cấp, không phân công nhân sự nội bộ.");
        }
        if ("TOUR_GUIDE".equals(assignmentRole)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "TOUR_GUIDE_SUPPLIER_OWNED",
                    "Hướng dẫn viên du lịch thuộc nhà cung cấp tour tham quan trên bờ; vui lòng chọn điều phối viên tour cho nhiệm vụ điều phối nội bộ.");
        }
        String stage = hrBeforeShipStage(cruiseId);
        if (stage != null) {
            requireHrStaffingStage(stage);
            if (Set.of("SHIP_MANAGER", "OPERATIONS_MANAGER").contains(assignmentRole)
                    && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM "CruiseStaff" WHERE cruise_id=? AND role_in_cruise=? AND status='ACTIVE')
                        """, Boolean.class, cruiseId, assignmentRole))) {
                throw conflict("CRUISE_MANAGER_ALREADY_ASSIGNED", "Chuyến đã có nhân sự giữ vai trò này.");
            }
        }
        if (!ALLOWED_ASSIGNMENT_ROLES.contains(assignmentRole)) {
            throw new BusinessException(
                    "INVALID_CRUISE_STAFF_ROLE",
                    "Unsupported operational role in cruise assignment");
        }
        if (!canReceiveAssignment(user)) {
            throw new BusinessException(
                    "INVALID_CRUISE_STAFF_ROLE",
                    "Only an existing staff account can receive a cruise assignment; assignment"
                        + " does not grant system roles");
        }

        if (!canReceiveRole(user, assignmentRole)) {
            throw new BusinessException(
                    "INVALID_CRUISE_STAFF_ROLE",
                    "Shipboard assignment requires the matching account role: " + assignmentRole);
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM "Employee" WHERE user_id=? AND status='ACTIVE')
                    """, Boolean.class, user.getUserId()))) {
            throw conflict("EMPLOYEE_PROFILE_REQUIRED", "Nhân viên nội bộ phải có hồ sơ nhân sự đang hoạt động (Employee ACTIVE).");
        }

        // Validate schedule conflict across other active cruises
        List<CruiseStaff> conflicts =
                cruiseStaffRepository.findConflictingAssignments(
                        user.getUserId(),
                        cruise.getDepartureDatetime(),
                        cruise.getReturnDatetime(),
                        cruiseId);

        boolean windowBasedStaff = "ONBOARD_STAFF".equals(assignmentRole) && InternalStaffingStage.isV3(jdbc, cruiseId);
        if (!windowBasedStaff && !conflicts.isEmpty()) {
            Cruise conflictCruise = conflicts.get(0).getCruise();
            throw new BusinessException(
                    "SHIP_STAFF_SCHEDULE_CONFLICT",
                    String.format(
                            "Staff member %s is already assigned to conflicting cruise %s (%s to"
                                + " %s)",
                            user.getUsername(),
                            conflictCruise.getCruiseCode(),
                            conflictCruise.getDepartureDatetime(),
                            conflictCruise.getReturnDatetime()));
        }

        CruiseStaff staff = new CruiseStaff();
        staff.setCruise(cruise);
        staff.setUser(user);
        staff.setRoleInCruise(assignmentRole);
        staff.setAssignedAt(Instant.now());
        staff.setStatus("ACTIVE");
        staff.setNotes(request.getNotes());
        staff.setAssignedBy(
                userRepository
                        .findById(actorId)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("Assigning user not found")));

        CruiseStaff saved = cruiseStaffRepository.saveAndFlush(staff);
        return toResponse(saved, assignmentEmail.enqueue(saved), userRepository.findEmployeeName(user.getUserId())
                .orElse(user.getUsername()));
    }

    @Transactional(readOnly = true)
    public List<CruiseStaffResponse> listStaff(UUID cruiseId, CasmsPrincipal actor) {
        requirePermission(actor, "CRUISE_STAFF_READ");
        if (!actor.hasRole(Role.ADMIN) && !actor.hasRole(Role.HR_MANAGER)) {
            if (actor.hasRole(Role.OPERATIONS_MANAGER)) {
                if (!AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId()))
                    throw new AccessDeniedException("Cruise dossier is outside assigned review scope");
            } else if (actor.hasRole(Role.CRUISE_MANAGER)) {
                boolean allowed = jdbc != null
                        && AssignedCruiseManagers.isCruiseCoordinator(jdbc, cruiseId, actor.getUserId());
                if (!allowed) {
                    throw new AccessDeniedException("Cruise staff list is outside assigned coordinator scope");
                }
            } else if (actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)) {
                boolean allowed = jdbc != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1 FROM "CruiseWorkHandoff"
                            WHERE cruise_id=? AND work_group='ASM' AND assignee_id=?
                        ) OR EXISTS (
                            SELECT 1 FROM "CruiseStaff"
                            WHERE cruise_id=? AND user_id=? AND status='ACTIVE'
                              AND upper(role_in_cruise)='ACTIVITY_SERVICE_MANAGER'
                        )
                        """, Boolean.class, cruiseId, actor.getUserId(), cruiseId, actor.getUserId()));
                if (!allowed) {
                    throw new AccessDeniedException("Cruise staff list is outside assigned ASM scope");
                }
            }
        }
        boolean includeAdmins = actor.hasRole(Role.ADMIN)
                || (!actor.hasRole(Role.HR_MANAGER) && !actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER));
        return listStaff(cruiseId, includeAdmins);
    }

    @Transactional(readOnly = true)
    public List<CruiseStaffResponse> listStaff(UUID cruiseId) {
        return listStaff(cruiseId, true);
    }

    private List<CruiseStaffResponse> listStaff(UUID cruiseId, boolean includeAdmins) {
        if (!cruiseRepository.existsById(cruiseId)) {
            throw new ResourceNotFoundException("Cruise not found with id: " + cruiseId);
        }
        var rows = cruiseStaffRepository.findByCruise_CruiseId(cruiseId).stream()
                .filter(staff -> includeAdmins || !staff.getUser().hasRole(Role.ADMIN))
                .toList();
        if (rows.isEmpty()) return List.of();
        var fullNames = userRepository.findEmployeeNames(rows.stream().map(row -> row.getUser().getUserId()).toList())
                .stream().collect(java.util.stream.Collectors.toMap(
                        UserRepository.EmployeeNameProjection::getUserId,
                        UserRepository.EmployeeNameProjection::getFullName));
        return rows.stream().map(staff -> toResponse(staff, null,
                fullNames.getOrDefault(staff.getUser().getUserId(), staff.getUser().getUsername()))).toList();
    }

    @Transactional
    public void removeStaff(UUID cruiseId, UUID userId, UUID assignmentId, String reason, CasmsPrincipal actor) {
        requirePermission(actor, "CRUISE_STAFF_REMOVE");
        if (!actor.hasRole(Role.HR_MANAGER)) {
            throw new AccessDeniedException("Only HR can manage cruise staffing");
        }
        lockCruise(cruiseId);
        InternalStaffingStage.requireEditable(jdbc, cruiseId);
        String stage = hrBeforeShipStage(cruiseId);
        if (stage != null) requireHrStaffingStage(stage);
        removeStaff(cruiseId, userId, assignmentId, reason, actor.getUserId());
    }

    private String hrBeforeShipStage(UUID cruiseId) {
        if (jdbc == null) return null;
        return jdbc.queryForList("""
                SELECT status FROM "StaffingRequest" WHERE cruise_id=? AND hr_before_ship
                    AND status NOT IN ('CANCELLED','RETURNED') ORDER BY requested_at DESC, request_id DESC LIMIT 1
                """, String.class, cruiseId).stream().findFirst().orElse(null);
    }

    private void requireHrStaffingStage(String stage) {
        if (!"SENT_TO_HR".equals(stage)) {
            throw conflict("CRUISE_STAFFING_NOT_WITH_HR", "Chuyến chưa đến bước phân công nhân sự hoặc đã được bàn giao.");
        }
    }

    @Transactional
    public void removeForInactivation(UUID cruiseId, UUID userId, String reason, CasmsPrincipal actor) {
        requirePermission(actor, "USER_STATUS_CHANGE");
        if (!actor.hasAnyRole(Role.HR_MANAGER, Role.ADMIN)) {
            throw new AccessDeniedException("Employee administration permission required");
        }
        var active = cruiseStaffRepository.findFirstByCruise_CruiseIdAndUser_UserIdAndStatusOrderByAssignedAtDesc(
                cruiseId, userId, "ACTIVE");
        active.ifPresent(row -> removeStaff(cruiseId, userId, row.getCruiseStaffId(), reason, actor.getUserId()));
    }

    void removeStaff(UUID cruiseId, UUID userId, UUID assignmentId, String reason, UUID actorId) {
        Cruise cruise = lockCruise(cruiseId);
        userRepository.lockForStaffAssignment(userId);
        var assignment = assignmentId == null
                ? cruiseStaffRepository.findFirstByCruise_CruiseIdAndUser_UserIdOrderByAssignedAtDesc(cruiseId, userId)
                : cruiseStaffRepository.findById(assignmentId).filter(row ->
                        cruiseId.equals(row.getCruise().getCruiseId()) && userId.equals(row.getUser().getUserId()));
        CruiseStaff staff = assignment.orElseThrow(() -> new ResourceNotFoundException("Cruise staff assignment", userId));
        if (staff.getUser().hasRole(Role.ADMIN)) {
            throw new AccessDeniedException("Admin account cannot be managed through cruise staff assignment");
        }
        if ("REMOVED".equals(staff.getStatus())) return;
        if (!"ACTIVE".equals(staff.getStatus()) || cruise.getActualDepartureDatetime() != null
                || (cruise.getStatus() != CruiseStatus.DRAFT && cruise.getStatus() != CruiseStatus.PUBLISHED)) {
            throw conflict("CRUISE_STAFF_REMOVAL_NOT_ALLOWED",
                    "Chỉ gỡ phân công đang hiệu lực khi chuyến chưa khởi hành.");
        }
        if (assignmentId == null && cruiseStaffRepository.existsByCruise_CruiseIdAndUser_UserIdAndStatus(
                cruiseId, userId, "REMOVED")) {
            throw conflict("CRUISE_STAFF_ASSIGNMENT_ID_REQUIRED",
                    "Cần assignmentId khi nhân viên đã từng được gỡ khỏi chuyến này.");
        }
        User actor = userRepository.findById(actorId)
                .orElseThrow(() -> new ResourceNotFoundException("Removing user not found"));
        String removalReason = reason == null || reason.isBlank() ? null : reason.trim();
        if (removalReason != null && removalReason.length() > 500) {
            throw new BusinessException("STAFF_REMOVAL_REASON_TOO_LONG", "Lý do gỡ tối đa 500 ký tự.");
        }
        staff.setStatus("REMOVED");
        staff.setEndedAt(Instant.now());
        staff.setEndedBy(actor);
        staff.setRemovalReason(removalReason);
        cruiseStaffRepository.saveAndFlush(staff);
        cleanupRemovedStaffWorkAssignments(staff.getCruiseStaffId());
        recordRemoval(staff, actor);
        if (!cruiseStaffRepository.existsActiveOnboardStaff(cruiseId)) {
            cruisePreparationService.invalidateSignoffs(
                    cruiseId,
                    "SAFETY_CREW",
                    "Gỡ bỏ phân công nhân sự: "
                            + staff.getUser().getUsername()
                            + " dẫn đến thiếu Onboard Staff");
        }
        log.info("Relieved staff user {} from cruise {}", userId, cruiseId);
    }

    private void cleanupRemovedStaffWorkAssignments(UUID cruiseStaffId) {
        if (jdbc == null || cruiseStaffId == null) return;
        jdbc.update("""
                UPDATE "PosSession" ps SET revoked_at=now()
                FROM "AreaStaffAssignment" asa
                WHERE ps.area_staff_assignment_id=asa.assignment_id
                  AND asa.cruise_staff_id=? AND ps.revoked_at IS NULL
                """, cruiseStaffId);
        jdbc.update("""
                UPDATE "StaffServiceAssignment" ssa SET enabled=false
                FROM "AreaStaffAssignment" asa
                WHERE ssa.assignment_id=asa.assignment_id
                  AND asa.cruise_staff_id=? AND ssa.enabled
                """, cruiseStaffId);
        jdbc.update("""
                UPDATE "AreaStaffAssignment" SET enabled=false, updated_at=now()
                WHERE cruise_staff_id=? AND enabled
                """, cruiseStaffId);
        jdbc.update("""
                UPDATE "CruiseStaffDuty" SET ended_at=now()
                WHERE cruise_staff_id=? AND ended_at IS NULL
                """, cruiseStaffId);
        jdbc.update("""
                DELETE FROM "StaffingNeedAssignment" sna
                USING "StaffingRequest" req
                WHERE sna.request_id=req.request_id AND sna.cruise_staff_id=?
                  AND req.status IN ('SENT_TO_HR', 'PENDING_SHIP_REVIEW')
                """, cruiseStaffId);
        jdbc.update("""
                DELETE FROM "StaffingServiceAssignment" ssa
                USING "StaffingRequest" req
                WHERE ssa.request_id=req.request_id AND ssa.cruise_staff_id=?
                  AND req.status IN ('SENT_TO_HR', 'PENDING_SHIP_REVIEW')
                """, cruiseStaffId);
    }

    private void recordRemoval(CruiseStaff staff, User actor) {
        String detail = "Nhân viên " + staff.getUser().getUsername() + " đã được gỡ khỏi chuyến "
                + staff.getCruise().getCruiseCode() + " lúc " + staff.getEndedAt() + " bởi "
                + actor.getUsername() + ". "
                + (staff.getRemovalReason() == null ? "" : "Lý do: " + staff.getRemovalReason() + ". ")
                + "Vui lòng bổ sung nhân viên thay thế cho vị trí " + staff.getRoleInCruise() + ".";
        var event = new AuditLog();
        event.setActorUserId(actor.getUserId());
        event.setEntityType("CruiseStaff");
        event.setEntityId(staff.getCruiseStaffId());
        event.setAction("CRUISE_STAFF_REMOVED");
        event.setResult("SUCCESS");
        event.setDetail(detail);
        audit.save(event);
        var recipients = actor.hasRole(Role.HR_MANAGER) ? List.of(actor)
                : userRepository.findByStatus(UserStatus.ACTIVE).stream()
                        .filter(user -> user.hasRole(Role.HR_MANAGER) && !user.hasRole(Role.ADMIN)).toList();
        for (User recipient : recipients) {
            var notice = new Notification();
            notice.setRecipientUser(recipient);
            notice.setNotificationType("EMPLOYEE_REPLACEMENT_REQUIRED");
            notice.setTitle("Cần bổ sung nhân viên cho chuyến");
            notice.setContent(detail);
            notifications.saveAndFlush(notice);
        }
    }

    private Cruise lockCruise(UUID cruiseId) {
        return cruiseRepository.findByIdForUpdate(cruiseId)
                .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));
    }

    private void requirePermission(CasmsPrincipal actor, String permission) {
        if (actor == null || !actor.isEnabled() || !actor.hasAuthority(permission)) {
            throw new AccessDeniedException("Cruise staff permission required");
        }
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }

    private CruiseStaffResponse toResponse(CruiseStaff staff, StaffAssignmentEmailService.Status emailStatus) {
        String realName = userRepository.findEmployeeName(staff.getUser().getUserId())
                .filter(name -> !name.isBlank())
                .orElse(null);
        return toResponse(staff, emailStatus, realName);
    }

    private CruiseStaffResponse toResponse(CruiseStaff staff, StaffAssignmentEmailService.Status emailStatus,
            String fullName) {
        return CruiseStaffResponse.builder()
                .cruiseStaffId(staff.getCruiseStaffId())
                .cruiseId(staff.getCruise().getCruiseId())
                .cruiseCode(staff.getCruise().getCruiseCode())
                .userId(staff.getUser().getUserId())
                .username(staff.getUser().getUsername())
                .fullName(fullName)
                .roleInCruise(staff.getRoleInCruise())
                .assignedAt(staff.getAssignedAt())
                .assignedBy(staff.getAssignedBy() == null ? null : staff.getAssignedBy().getUserId())
                .assignedByName(staff.getAssignedBy() == null ? null : staff.getAssignedBy().getUsername())
                .endedAt(staff.getEndedAt())
                .endedBy(staff.getEndedBy() == null ? null : staff.getEndedBy().getUserId())
                .endedByName(staff.getEndedBy() == null ? null : staff.getEndedBy().getUsername())
                .removalReason(staff.getRemovalReason())
                .status(staff.getStatus())
                .notes(staff.getNotes())
                .eligibleForInternalGuidance(internalGuidanceBlocker(staff) == null)
                .internalGuidanceBlocker(internalGuidanceBlocker(staff))
                .assignmentEmailStatus(emailStatus)
                .build();
    }
}
