package com.casms.ship.service;

import org.springframework.security.access.AccessDeniedException;
import com.casms.identity.enums.Role;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.staffing.AssignedCruiseManagers;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.servicepackage.service.ShipServiceAvailability;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CruiseStaffWorkService {
    private final JdbcTemplate jdbc;
    private final ShipServiceAvailability shipServices;

    public enum ActivityKind {
        ONBOARD("onboard_activity_id", "\"OnboardActivity\""),
        SHORE("shore_excursion_id", "\"ShoreExcursion\"");

        private final String column;
        private final String table;

        ActivityKind(String column, String table) {
            this.column = column;
            this.table = table;
        }
    }

    public enum AssignmentKind { SERVICE, ONBOARD, SHORE }
    public enum CandidateStatus { AVAILABLE, ALREADY_ASSIGNED, MISSING_QUALIFICATION, SCHEDULE_CONFLICT }
    public record Candidate(UUID userId, String username, String fullName, CandidateStatus status) {
        public Candidate(UUID userId, String username, CandidateStatus status) {
            this(userId, username, null, status);
        }
    }

    public record Qualification(ActivityKind kind, UUID activityId) {}

    public record StaffDisplay(UUID userId, String fullName) {}

    public record WorkWindow(
            UUID windowId, UUID resourceId, UUID definitionId, String kind, String name,
            Instant startsAt, Instant endsAt, List<UUID> userIds, int requiredStaffCount,
            List<StaffDisplay> staff, boolean operationalWindow) {}

    public record ServiceDuty(UUID userId, UUID serviceId, String serviceName, String fullName, UUID operationalWindowId) {
        public ServiceDuty(UUID userId, UUID serviceId, String serviceName, String fullName) {
            this(userId, serviceId, serviceName, fullName, null);
        }
    }

    public record WorkPlan(List<WorkWindow> windows, List<ServiceDuty> serviceAssignments, List<String> allowedActions) {}
    public record InternalWorkCruise(UUID cruiseId, String cruiseCode, String cruiseName) {}

    @Transactional(readOnly = true)
    public List<InternalWorkCruise> internalWorkInbox() {
        return jdbc.query("""
                SELECT DISTINCT c.cruise_id,c.cruise_code,c.cruise_name FROM "Cruise" c
                JOIN "StaffingRequest" r USING(cruise_id)
                WHERE r.workflow_version='V3' AND r.status='SHIP_REVIEWED' AND c.status='DRAFT'
                  AND EXISTS (SELECT 1 FROM "CruiseInternalStaffWorkWindow" w WHERE w.cruise_id=c.cruise_id)
                ORDER BY c.cruise_code
                """, (rs, i) -> new InternalWorkCruise(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3)));
    }

    @Transactional(readOnly = true)
    public WorkPlan workPlan(UUID cruiseId, CasmsPrincipal actor) {
        if (!actor.hasRole(Role.ADMIN) && !actor.hasRole(Role.HR_MANAGER)) {
            if (actor.hasRole(Role.OPERATIONS_MANAGER)) {
                if (!AssignedCruiseManagers.mayReadReceivedDossier(jdbc, cruiseId, actor.getUserId()))
                    throw new AccessDeniedException("Cruise dossier is outside assigned review scope");
            } else if (actor.hasRole(Role.CRUISE_MANAGER) || actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER)) {
                throw new AccessDeniedException("Cruise coordination / ASM has no staff work-plan access");
            }
        }
        return workPlan(cruiseId);
    }

    @Transactional(readOnly = true)
    public WorkPlan workPlan(UUID cruiseId) {
        if (!exists("SELECT EXISTS (SELECT 1 FROM \"Cruise\" WHERE cruise_id = ?)", cruiseId)) {
            throw new ResourceNotFoundException("Cruise", cruiseId);
        }
        boolean v3 = InternalStaffingStage.isV3(jdbc, cruiseId);
        var windows = jdbc.query("""
                SELECT w.*, ARRAY(
                    SELECT DISTINCT d.user_id FROM "CruiseStaffDutyWindow" d
                    WHERE d.cruise_id = w.cruise_id AND d.kind = w.kind AND d.window_id = w.window_id
                      AND NOT %s
                    UNION SELECT c.user_id FROM "CruiseInternalStaffCoverage" c
                    WHERE %s AND c.cruise_id=w.cruise_id AND c.window_id=w.window_id
                    ORDER BY user_id
                ) AS staff_ids,
                COALESCE(ow.required_staff_count, ss.required_staff_count, oa.required_staff_count, se.required_staff_count, 1) AS required_staff_count, (ow.operational_window_id IS NOT NULL) AS operational_window
                FROM %s w
                LEFT JOIN "CruiseServiceOperationalWindow" ow ON w.kind = 'SERVICE' AND ow.operational_window_id = w.window_id
                LEFT JOIN "ServiceSchedule" ss ON w.kind = 'SERVICE' AND ss.service_schedule_id = w.window_id
                LEFT JOIN "OnboardActivity" oa ON w.kind = 'ONBOARD' AND oa.onboard_activity_id = w.window_id
                LEFT JOIN "ShoreExcursion" se ON w.kind = 'SHORE' AND se.shore_excursion_id = w.window_id
                WHERE w.cruise_id = ?
                ORDER BY w.starts_at, w.ends_at, w.kind, w.window_id
                """.formatted(v3, v3, v3 ? "\"CruiseInternalStaffWorkWindow\"" : "\"CruiseStaffWorkWindow\""), (rs, row) -> new WorkWindow(
                rs.getObject("window_id", UUID.class),
                rs.getObject("resource_id", UUID.class),
                rs.getObject("definition_id", UUID.class),
                rs.getString("kind"), rs.getString("name"),
                rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                rs.getObject("ends_at", OffsetDateTime.class).toInstant(),
                List.of((UUID[]) rs.getArray("staff_ids").getArray()),
                rs.getInt("required_staff_count"), List.of(), rs.getBoolean("operational_window")), cruiseId);
        var staffNames = jdbc.query("""
                SELECT cs.user_id, e.full_name
                FROM "CruiseStaff" cs JOIN "User" u USING(user_id)
                LEFT JOIN "Employee" e USING(user_id)
                WHERE cs.cruise_id=? AND cs.status='ACTIVE' AND u.status='ACTIVE'
                """, (rs, row) -> new StaffDisplay(rs.getObject(1, UUID.class), rs.getString(2)), cruiseId)
                .stream().collect(java.util.stream.Collectors.toMap(StaffDisplay::userId, value -> value));
        windows = windows.stream().map(window -> new WorkWindow(window.windowId(), window.resourceId(),
                window.definitionId(), window.kind(), window.name(), window.startsAt(), window.endsAt(),
                window.userIds(), window.requiredStaffCount(), window.userIds().stream()
                        .map(id -> staffNames.getOrDefault(id, new StaffDisplay(id, null))).toList(), window.operationalWindow())).toList();
        var services = jdbc.query("""
                SELECT cs.user_id, d.service_id, s.service_name, e.full_name, d.operational_window_id
                FROM "CruiseStaffDuty" d JOIN "CruiseStaff" cs USING (cruise_staff_id)
                JOIN "Service" s USING (service_id)
                JOIN "User" u ON u.user_id = cs.user_id
                LEFT JOIN "Employee" e ON e.user_id = cs.user_id
                WHERE cs.cruise_id = ? AND cs.status = 'ACTIVE' AND u.status = 'ACTIVE'
                    AND d.ended_at IS NULL
                ORDER BY s.service_name, cs.user_id
                """, (rs, row) -> new ServiceDuty(rs.getObject("user_id", UUID.class),
                rs.getObject("service_id", UUID.class), rs.getString("service_name"), rs.getString(4),
                rs.getObject("operational_window_id", UUID.class)), cruiseId);
        return new WorkPlan(windows, services, (!v3 || InternalStaffingStage.editable(jdbc, cruiseId))
                ? List.of("ASSIGN_INTERNAL_STAFF") : List.of());
    }

    @Transactional(readOnly = true)
    public List<Candidate> candidates(UUID cruiseId, AssignmentKind kind, UUID resourceId) {
        return candidates(cruiseId, kind, resourceId, null);
    }

    @Transactional(readOnly = true)
    public List<Candidate> candidates(UUID cruiseId, AssignmentKind kind, UUID resourceId, UUID windowId) {
        InternalStaffingStage.requireEditable(jdbc, cruiseId);
        requireInternalResource(cruiseId, kind.name(), resourceId, windowId);
        boolean v3 = InternalStaffingStage.isV3(jdbc, cruiseId);
        boolean plannedHrService = kind == AssignmentKind.SERVICE && exists("""
                    SELECT EXISTS (SELECT 1 FROM "StaffingRequest" r
                        JOIN "StaffingPlannedOnboardService" p USING(cruise_id)
                        JOIN "Service" s USING(service_id)
                        WHERE r.cruise_id=? AND p.service_id=? AND r.hr_before_ship
                          AND r.status='SENT_TO_HR' AND s.status='ACTIVE')
                    """, cruiseId, resourceId);
        if (kind == AssignmentKind.SERVICE) {
            if (!plannedHrService) shipServices.requireServiceForRequest(cruiseId, resourceId);
            if (isServiceSupplierExecuted(cruiseId, resourceId)) {
                return List.of();
            }
        } else {
            if (!exists("""
                    SELECT EXISTS (SELECT 1 FROM "CruiseStaffWorkWindow"
                        WHERE cruise_id=? AND kind=? AND resource_id=?)
                    """, cruiseId, kind.name(), resourceId)) {
                throw new ResourceNotFoundException("Scheduled activity on cruise", resourceId);
            }
            if (kind == AssignmentKind.ONBOARD && isOnboardActivitySupplierExecuted(cruiseId, resourceId)) {
                return List.of();
            }
        }
        return jdbc.query("""
                WITH target AS (
                    SELECT * FROM "CruiseStaffWorkWindow" WHERE cruise_id=? AND kind=? AND resource_id=?
                      AND (?::uuid IS NULL OR window_id=?)
                )
                SELECT u.user_id, u.username, e.full_name, CASE
                    WHEN EXISTS (
                        SELECT 1 FROM "CruiseStaffDuty" d WHERE d.cruise_staff_id=crew.cruise_staff_id
                        AND d.ended_at IS NULL AND (? AND d.service_id = ?
                            AND (?::uuid IS NULL OR d.operational_window_id IS NULL OR d.operational_window_id=?)
                            OR NOT ? AND ? IN (d.onboard_activity_id, d.shore_excursion_id))
                    ) THEN 'ALREADY_ASSIGNED'
                    WHEN EXISTS (SELECT 1 FROM "StaffingServiceAssignment" a
                        JOIN "StaffingRequest" r USING(request_id)
                        WHERE ? AND r.cruise_id=voyage.cruise_id AND r.status='SENT_TO_HR'
                          AND a.cruise_staff_id=crew.cruise_staff_id AND a.service_id=?)
                        THEN 'ALREADY_ASSIGNED'
                    WHEN EXISTS (SELECT 1 FROM "StaffingServiceAssignment" a
                        JOIN "StaffingRequest" r USING(request_id)
                        WHERE ? AND r.cruise_id=voyage.cruise_id AND r.status='SENT_TO_HR'
                          AND a.cruise_staff_id=crew.cruise_staff_id AND a.service_id<>?)
                        THEN 'SCHEDULE_CONFLICT'
                    WHEN EXISTS (SELECT 1 FROM "CruiseStaff" other JOIN "Cruise" c USING(cruise_id)
                        WHERE ? AND other.user_id=u.user_id AND other.cruise_id<>voyage.cruise_id
                          AND other.status='ACTIVE' AND c.status NOT IN ('CANCELLED','COMPLETED')
                          AND voyage.departure_datetime<c.return_datetime AND c.departure_datetime<voyage.return_datetime)
                        THEN 'SCHEDULE_CONFLICT'
                    WHEN NOT ? AND NOT EXISTS (
                        SELECT 1 FROM target t JOIN "StaffActivityQualification" q
                          ON (t.kind='ONBOARD' AND q.onboard_activity_id=t.definition_id
                            OR t.kind='SHORE' AND q.shore_excursion_id=t.definition_id)
                        WHERE q.user_id=u.user_id AND q.ended_at IS NULL
                    ) THEN 'MISSING_QUALIFICATION'
                    WHEN EXISTS (
                        SELECT 1 FROM target t JOIN (SELECT user_id,cruise_id,kind,resource_id,window_id,definition_id,name,starts_at,ends_at FROM "CruiseStaffDutyWindow"
                         UNION SELECT * FROM "CruiseInternalStaffDutyWindow") d ON d.user_id=u.user_id
                          AND t.starts_at < d.ends_at AND d.starts_at < t.ends_at
                    ) THEN 'SCHEDULE_CONFLICT'
                    ELSE 'AVAILABLE' END AS availability
                FROM "Cruise" voyage CROSS JOIN "User" u
                LEFT JOIN "CruiseStaff" crew ON crew.user_id=u.user_id AND crew.cruise_id=voyage.cruise_id
                    AND crew.status='ACTIVE'
                JOIN "Employee" e ON e.user_id=u.user_id AND e.status='ACTIVE'
                WHERE voyage.cruise_id=? AND (crew.role_in_cruise='ONBOARD_STAFF'
                    OR (? AND crew.cruise_staff_id IS NULL))
                    AND u.status='ACTIVE'
                    AND EXISTS (SELECT 1 FROM "UserRole" r WHERE r.user_id=u.user_id AND r.role='ONBOARD_STAFF')
                    AND NOT EXISTS (SELECT 1 FROM "UserRole" r WHERE r.user_id=u.user_id AND r.role='ADMIN')
                ORDER BY e.full_name NULLS LAST, u.user_id
                """, (rs, row) -> new Candidate(rs.getObject(1, UUID.class), rs.getString(2),
                rs.getString(3), CandidateStatus.valueOf(rs.getString(4))), cruiseId, kind.name(), resourceId, windowId, windowId,
                kind == AssignmentKind.SERVICE, resourceId, windowId, windowId, kind == AssignmentKind.SERVICE, resourceId,
                plannedHrService, resourceId, plannedHrService, resourceId,
                !v3, kind == AssignmentKind.SERVICE, cruiseId, plannedHrService);
    }

    @Transactional(readOnly = true)
    public List<Qualification> qualifications(UUID userId) {
        return jdbc.query("""
                SELECT onboard_activity_id, shore_excursion_id FROM "StaffActivityQualification" q
                WHERE user_id = ? AND ended_at IS NULL
                    AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id = q.user_id AND ur.role = 'ADMIN')
                ORDER BY assigned_at, qualification_id
                """, (rs, row) -> {
                    UUID onboard = rs.getObject("onboard_activity_id", UUID.class);
                    return onboard != null ? new Qualification(ActivityKind.ONBOARD, onboard)
                            : new Qualification(ActivityKind.SHORE,
                                    rs.getObject("shore_excursion_id", UUID.class));
                }, userId);
    }

    @Transactional
    public void addQualification(UUID userId, ActivityKind kind, UUID definitionId, UUID actorId) {
        lockEmployee(userId);
        if (!exists("SELECT EXISTS (SELECT 1 FROM " + kind.table + " WHERE "
                + kind.column + " = ? AND status <> 'CANCELLED')", definitionId)) {
            throw new ResourceNotFoundException("Activity definition", definitionId);
        }
        jdbc.update("""
                INSERT INTO "StaffActivityQualification" (user_id, %s, assigned_by)
                VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                """.formatted(kind.column), userId, definitionId, actorId);
    }

    @Transactional
    public void removeQualification(UUID userId, ActivityKind kind, UUID definitionId, UUID actorId) {
        lockUser(userId);
        if (exists("""
                SELECT EXISTS (SELECT 1 FROM "CruiseStaffDutyWindow" d
                    WHERE user_id = ? AND kind = ? AND definition_id = ? AND ends_at > now())
                """, userId, kind.name(), definitionId)) {
            throw conflict("STAFF_QUALIFICATION_IN_USE", "Nhân viên đang có ca hoạt động dùng năng lực này.");
        }
        jdbc.update("""
                UPDATE "StaffActivityQualification" SET ended_at = now(), ended_by = ?
                WHERE user_id = ? AND %s = ? AND ended_at IS NULL
                """.formatted(kind.column), actorId, userId, definitionId);
    }

    @Transactional
    public void assignService(UUID cruiseId, UUID userId, UUID serviceId, UUID actorId) {
        UUID staffId = activeStaff(cruiseId, userId, true);
        requireInternalResource(cruiseId, "SERVICE", serviceId);
        shipServices.requireServiceForRequest(cruiseId, serviceId);
        requireServiceNotSupplierExecuted(cruiseId, serviceId);
        if (hasDuty(staffId, "service_id", serviceId)) {
            return;
        }
        requireSameVoyageService(staffId, serviceId);
        requireNoOverlap(cruiseId, userId, "SERVICE", serviceId, false);
        insertDuty(staffId, "service_id", serviceId, actorId);
    }

    @Transactional
    public void assignOperationalWindow(UUID cruiseId, UUID userId, UUID operationalWindowId, UUID actorId) {
        UUID staffId = activeStaff(cruiseId, userId, true);
        var windowRows = jdbc.queryForList("""
                SELECT service_id FROM "CruiseServiceOperationalWindow"
                WHERE operational_window_id = ? AND cruise_id = ? AND status = 'ACTIVE'
                """, UUID.class, operationalWindowId, cruiseId);
        if (windowRows.isEmpty()) {
            throw new ResourceNotFoundException("CruiseServiceOperationalWindow", operationalWindowId);
        }
        UUID serviceId = windowRows.getFirst();
        requireInternalResource(cruiseId, "SERVICE", serviceId, operationalWindowId);
        requireServiceNotSupplierExecuted(cruiseId, serviceId);
        if (!InternalStaffingStage.isV3(jdbc, cruiseId)) requireSameVoyageService(staffId, serviceId);
        if (exists("""
                SELECT EXISTS (SELECT 1 FROM "CruiseStaffDuty"
                    WHERE cruise_staff_id = ? AND operational_window_id = ? AND ended_at IS NULL)
                """, staffId, operationalWindowId)) {
            return;
        }
        if (exists("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseServiceOperationalWindow" target
                    JOIN (SELECT user_id,cruise_id,kind,resource_id,window_id,definition_id,name,starts_at,ends_at FROM "CruiseStaffDutyWindow"
                         UNION SELECT * FROM "CruiseInternalStaffDutyWindow") existing ON existing.user_id = ?
                        AND target.starts_at < existing.ends_at AND existing.starts_at < target.ends_at
                    WHERE target.operational_window_id = ? AND target.cruise_id = ? AND target.status = 'ACTIVE'
                )
                """, userId, operationalWindowId, cruiseId)) {
            throw conflict("STAFF_WORK_TIME_CONFLICT", "Thời gian khung vận hành bị trùng với ca đã phân công cho nhân viên.");
        }
        jdbc.update("""
                INSERT INTO "CruiseStaffDuty" (cruise_staff_id, service_id, operational_window_id, assigned_by)
                VALUES (?, ?, ?, ?)
                """, staffId, serviceId, operationalWindowId, actorId);
    }

    @Transactional
    public void removeOperationalWindow(UUID cruiseId, UUID userId, UUID operationalWindowId, UUID actorId) {
        UUID staffId = activeStaff(cruiseId, userId, false);
        jdbc.update("""
                UPDATE "CruiseStaffDuty" SET ended_at = now(), ended_by = ?
                WHERE cruise_staff_id = ? AND operational_window_id = ? AND ended_at IS NULL
                """, actorId, staffId, operationalWindowId);
    }

    private void requireSameVoyageService(UUID staffId, UUID serviceId) {
        if (exists("""
                SELECT EXISTS (SELECT 1 FROM "CruiseStaffDuty"
                    WHERE cruise_staff_id=? AND service_id<>? AND ended_at IS NULL)
                """, staffId, serviceId)) {
            throw conflict("STAFF_VOYAGE_SERVICE_CONFLICT", "Nhân viên đã được phân công cho dịch vụ khác trên chuyến này.");
        }
    }

    @Transactional
    public void removeService(UUID cruiseId, UUID userId, UUID actorId) {
        endService(activeStaff(cruiseId, userId, false), actorId);
    }

    @Transactional
    public void assignActivity(
            UUID cruiseId, UUID userId, ActivityKind kind, UUID occurrenceId, UUID actorId) {
        UUID staffId = activeStaff(cruiseId, userId, true);
        requireInternalResource(cruiseId, kind.name(), occurrenceId);
        var definitions = jdbc.queryForList("""
                SELECT definition_id FROM "CruiseStaffWorkWindow"
                WHERE cruise_id = ? AND kind = ? AND resource_id = ?
                """, UUID.class, cruiseId, kind.name(), occurrenceId);
        if (definitions.isEmpty()) {
            throw new ResourceNotFoundException("Scheduled activity on cruise", occurrenceId);
        }
        if (kind == ActivityKind.ONBOARD && isOnboardActivitySupplierExecuted(cruiseId, occurrenceId)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "ACTIVITY_SUPPLIER_EXECUTED",
                    "Hoạt động này do nhà cung cấp thực hiện; không phân công nhân sự nội bộ thực hiện trực tiếp.");
        }
        if (hasDuty(staffId, kind.column, occurrenceId)) {
            return;
        }
        if (!exists("""
                SELECT EXISTS (SELECT 1 FROM "StaffActivityQualification"
                    WHERE user_id = ? AND %s = ? AND ended_at IS NULL)
                """.formatted(kind.column), userId, definitions.getFirst())) {
            throw conflict("STAFF_QUALIFICATION_REQUIRED", "Nhân viên chưa được đăng ký năng lực cho hoạt động này.");
        }
        requireNoOverlap(cruiseId, userId, kind.name(), occurrenceId, false);
        insertDuty(staffId, kind.column, occurrenceId, actorId);
    }

    @Transactional
    public void removeActivity(
            UUID cruiseId, UUID userId, ActivityKind kind, UUID occurrenceId, UUID actorId) {
        UUID staffId = activeStaff(cruiseId, userId, false);
        jdbc.update("""
                UPDATE "CruiseStaffDuty" SET ended_at = now(), ended_by = ?
                WHERE cruise_staff_id = ? AND %s = ? AND ended_at IS NULL
                """.formatted(kind.column), actorId, staffId, occurrenceId);
    }

    private UUID activeStaff(UUID cruiseId, UUID userId, boolean assigning) {
        var cruises = jdbc.queryForList("""
                SELECT status::text FROM "Cruise" WHERE cruise_id = ? FOR UPDATE
                """, String.class, cruiseId);
        if (cruises.isEmpty()) {
            throw new ResourceNotFoundException("Cruise", cruiseId);
        }
        if (List.of("COMPLETED", "CANCELLED").contains(cruises.getFirst())) {
            throw conflict("CRUISE_STAFF_WORK_CLOSED", "Chuyến đã kết thúc hoặc đã bị hủy.");
        }
        InternalStaffingStage.requireEditable(jdbc, cruiseId);
        if (assigning) {
            lockEmployee(userId);
        } else {
            lockUser(userId);
        }
        var staff = jdbc.queryForList("""
                SELECT cruise_staff_id FROM "CruiseStaff"
                WHERE cruise_id = ? AND user_id = ? AND status = 'ACTIVE'
                    AND role_in_cruise = 'ONBOARD_STAFF'
                FOR UPDATE
                """, UUID.class, cruiseId, userId);
        if (staff.isEmpty()) {
            throw conflict("ONBOARD_STAFF_ASSIGNMENT_REQUIRED", "Cần phân công nhân viên vào chuyến trước.");
        }
        return staff.getFirst();
    }

    private void requireInternalResource(UUID cruiseId, String kind, UUID resourceId) {
        requireInternalResource(cruiseId,kind,resourceId,null);
    }

    private void requireInternalResource(UUID cruiseId, String kind, UUID resourceId, UUID windowId) {
        if (InternalStaffingStage.isV3(jdbc, cruiseId) && !exists("""
                SELECT EXISTS (SELECT 1 FROM "CruiseInternalStaffWorkWindow"
                    WHERE cruise_id=? AND kind=? AND resource_id=? AND (?::uuid IS NULL OR window_id=?))
                """, cruiseId, kind, resourceId, windowId, windowId)) {
            throw conflict("STAFF_INTERNAL_TASK_REQUIRED", "Chỉ phân công nhân sự cho nhiệm vụ nội bộ có nhu cầu thực tế.");
        }
    }

    private boolean isServiceSupplierExecuted(UUID cruiseId, UUID serviceId) {
        return exists("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseSupplyAssignment" csa
                    LEFT JOIN "ServiceSchedule" ss ON ss.service_schedule_id = csa.service_schedule_id
                    WHERE csa.cruise_id = ?
                      AND (csa.service_id = ? OR ss.service_id = ?)
                      AND csa.source_type = 'OUTSOURCED'
                      AND csa.status <> 'CANCELLED'
                )
                """, cruiseId, serviceId, serviceId);
    }

    private boolean isOnboardActivitySupplierExecuted(UUID cruiseId, UUID activityId) {
        return exists("""
                SELECT EXISTS (
                    SELECT 1 FROM "CruiseSupplyAssignment" csa
                    JOIN "OnboardActivity" oa ON oa.onboard_activity_id = csa.activity_id
                    WHERE csa.cruise_id = ? AND csa.activity_id = ?
                      AND csa.source_type = 'OUTSOURCED' AND csa.status <> 'CANCELLED'
                      AND NOT COALESCE(oa.internal_guidance_source, false)
                )
                """, cruiseId, activityId);
    }

    private void requireServiceNotSupplierExecuted(UUID cruiseId, UUID serviceId) {
        if (isServiceSupplierExecuted(cruiseId, serviceId)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "SERVICE_SUPPLIER_EXECUTED",
                    "Dịch vụ này thuộc phạm vi thực hiện của nhà cung cấp; không phân công nhân sự nội bộ thực hiện trực tiếp.");
        }
    }

    private void lockEmployee(UUID userId) {
        if (!"ACTIVE".equals(lockUser(userId)) || !exists("""
                SELECT EXISTS (SELECT 1 FROM "UserRole" WHERE user_id = ? AND role = 'ONBOARD_STAFF')
                """, userId)) {
            throw conflict("ACTIVE_ONBOARD_STAFF_REQUIRED", "Cần tài khoản nhân viên trên tàu đang hoạt động.");
        }
        if (!exists("""
                SELECT EXISTS (SELECT 1 FROM "Employee" WHERE user_id = ? AND status = 'ACTIVE')
                """, userId)) {
            throw conflict("EMPLOYEE_PROFILE_REQUIRED",
                    "Nhân viên này hiện không đủ điều kiện phân công. Hồ sơ nhân viên không hoạt động hoặc chưa được thiết lập.");
        }
    }

    private String lockUser(UUID userId) {
        var users = jdbc.queryForList("""
                SELECT status::text FROM "User" u WHERE user_id = ?
                    AND NOT EXISTS (SELECT 1 FROM "UserRole" ur WHERE ur.user_id = u.user_id AND ur.role = 'ADMIN')
                FOR UPDATE
                """, String.class, userId);
        if (users.isEmpty()) {
            throw new ResourceNotFoundException("User", userId);
        }
        return users.getFirst();
    }

    private void requireNoOverlap(
            UUID cruiseId, UUID userId, String kind, UUID resourceId, boolean replaceService) {
        if (exists("""
                SELECT EXISTS (SELECT 1 FROM "CruiseStaffWorkWindow" target
                    JOIN (SELECT user_id,cruise_id,kind,resource_id,window_id,definition_id,name,starts_at,ends_at FROM "CruiseStaffDutyWindow"
                         UNION SELECT * FROM "CruiseInternalStaffDutyWindow") existing ON existing.user_id = ?
                        AND target.starts_at < existing.ends_at AND existing.starts_at < target.ends_at
                    WHERE target.cruise_id = ? AND target.kind = ? AND target.resource_id = ?
                        AND NOT (? AND existing.kind = 'SERVICE' AND existing.cruise_id = target.cruise_id))
                """, userId, cruiseId, kind, resourceId, replaceService)) {
            throw conflict("STAFF_WORK_TIME_CONFLICT", "Thời gian bị trùng với ca đã phân công cho nhân viên.");
        }
    }

    private boolean hasDuty(UUID staffId, String column, UUID resourceId) {
        return exists("""
                SELECT EXISTS (SELECT 1 FROM "CruiseStaffDuty"
                    WHERE cruise_staff_id = ? AND %s = ? AND ended_at IS NULL)
                """.formatted(column), staffId, resourceId);
    }

    private void insertDuty(UUID staffId, String column, UUID resourceId, UUID actorId) {
        jdbc.update("""
                INSERT INTO "CruiseStaffDuty" (cruise_staff_id, %s, assigned_by)
                VALUES (?, ?, ?)
                """.formatted(column), staffId, resourceId, actorId);
    }

    private void endService(UUID staffId, UUID actorId) {
        jdbc.update("""
                UPDATE "CruiseStaffDuty" SET ended_at = now(), ended_by = ?
                WHERE cruise_staff_id = ? AND service_id IS NOT NULL AND ended_at IS NULL
                """, actorId, staffId);
    }

    private boolean exists(String sql, Object... parameters) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, parameters));
    }

    private BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }
}
