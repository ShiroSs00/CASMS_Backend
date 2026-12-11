package com.casms.activity.service;

import com.casms.activity.dto.request.TourGroupRequest;
import com.casms.activity.dto.response.TourGroupResponse;
import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.entity.TourGroup;
import com.casms.activity.entity.TourGroupPassenger;
import com.casms.activity.enums.RegistrationStatus;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.TourGroupPassengerAssignmentStatus;
import com.casms.activity.enums.TourGroupStatus;
import com.casms.activity.repository.RegistrationRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.TourGroupPassengerRepository;
import com.casms.activity.repository.TourGroupRepository;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.enums.UserStatus;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.casms.common.exception.BusinessException;
import java.util.Objects;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import com.casms.security.principal.CasmsPrincipal;

@Service
@RequiredArgsConstructor
@Transactional
public class TourGroupService {

    private final TourGroupRepository tourGroupRepository;
    private final AssignedOnboardWorkScope onboardWorkScope;
    private final TourGroupPassengerRepository passengerAssignmentRepository;
    private final ShoreExcursionRepository shoreExcursionRepository;
    private final RegistrationRepository registrationRepository;
    private final PassengerRepository passengerRepository;
    private final UserRepository userRepository;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final JdbcTemplate jdbc;
    private final com.casms.ship.service.ItineraryProgramPolicy programPolicy;

    private static final List<TourGroupPassengerAssignmentStatus> CAPACITY_STATUSES =
            List.of(
                    TourGroupPassengerAssignmentStatus.ASSIGNED,
                    TourGroupPassengerAssignmentStatus.CHECKED_IN,
                    TourGroupPassengerAssignmentStatus.COMPLETED);

    // ==================== CRUD ====================

    public TourGroupResponse create(TourGroupRequest request) {
        TourGroup group = new TourGroup();

        applyRequest(group, request);
        group.setStatus(TourGroupStatus.PLANNED);

        validateGroup(group, null);

        return toResponse(tourGroupRepository.save(group));
    }

    @Transactional(readOnly = true)
    public List<TourGroupResponse> list(UUID excursionId, UUID guideId, TourGroupStatus status) {
        List<TourGroup> groups;

        if (excursionId != null && guideId != null) {
            groups =
                    tourGroupRepository.findByShoreExcursion_ShoreExcursionIdAndGuideId(
                            excursionId, guideId);
        } else if (excursionId != null && status != null) {
            groups =
                    tourGroupRepository.findByShoreExcursion_ShoreExcursionIdAndStatus(
                            excursionId, status);
        } else if (excursionId != null) {
            groups = tourGroupRepository.findByShoreExcursion_ShoreExcursionId(excursionId);
        } else if (guideId != null) {
            groups = tourGroupRepository.findByGuideId(guideId);
        } else if (status != null) {
            groups = tourGroupRepository.findByStatus(status);
        } else {
            groups = tourGroupRepository.findAll();
        }

        return groups.stream()
                .filter(g -> !AssignedOnboardWorkScope.restricted() || onboardWorkScope.group(g.getTourGroupId()))
                .filter(g -> status == null || g.getStatus() == status)
                .filter(g -> guideId == null || guideId.equals(g.getGuideId()))
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public TourGroupResponse detail(UUID id) {
        return toResponse(getById(id));
    }

    public TourGroupResponse update(UUID id, TourGroupRequest request) {
        TourGroup group = getById(id);

        if (group.getStatus() != TourGroupStatus.PLANNED) {
            throw new IllegalStateException("Only PLANNED groups can be updated.");
        }

        applyRequest(group, request);
        validateGroup(group, id);

        return toResponse(tourGroupRepository.save(group));
    }

    // ==================== PASSENGER ASSIGNMENT ====================

    public TourGroupResponse assignPassenger(UUID groupId, UUID passengerId) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.PLANNED);

        Passenger passenger =
                passengerRepository
                        .findById(passengerId)
                        .orElseThrow(() -> new EntityNotFoundException("Passenger not found."));

        UUID excursionId = group.getShoreExcursion().getShoreExcursionId();

        boolean hasConfirmedRegistration =
                registrationRepository
                        .existsByPassenger_PassengerIdAndShoreExcursion_ShoreExcursionIdAndStatus(
                                passengerId, excursionId, RegistrationStatus.CONFIRMED);

        if (!hasConfirmedRegistration) {
            throw new IllegalStateException(
                    "Passenger must have a CONFIRMED registration " + "for this shore excursion.");
        }

        if (passengerAssignmentRepository
                .existsByPassenger_PassengerIdAndTourGroup_ShoreExcursion_ShoreExcursionIdAndAssignmentStatusIn(
                        passengerId, excursionId, CAPACITY_STATUSES)) {
            throw new IllegalStateException(
                    "Passenger is already assigned to a group " + "for this excursion.");
        }

        checkCapacity(groupId);

        TourGroupPassenger assignment = new TourGroupPassenger();
        assignment.setTourGroup(group);
        assignment.setPassenger(passenger);
        assignment.setAssignmentStatus(TourGroupPassengerAssignmentStatus.ASSIGNED);
        assignment.setAssignedAt(Instant.now());

        passengerAssignmentRepository.save(assignment);

        return toResponse(group);
    }

    public TourGroupResponse removePassenger(UUID groupId, UUID passengerId) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.PLANNED);

        TourGroupPassenger assignment =
                passengerAssignmentRepository.findByTourGroup_TourGroupId(groupId).stream()
                        .filter(a -> a.getPassenger().getPassengerId().equals(passengerId))
                        .filter(
                                a ->
                                        a.getAssignmentStatus()
                                                != TourGroupPassengerAssignmentStatus.CANCELLED)
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        new EntityNotFoundException(
                                                "Passenger assignment not found."));

        assignment.setAssignmentStatus(TourGroupPassengerAssignmentStatus.CANCELLED);

        passengerAssignmentRepository.save(assignment);
        return toResponse(group);
    }

    // ==================== GUIDE (EXTERNAL SUPPLIER) & INTERNAL COORDINATOR ====================

    public record GuideOption(UUID id, String name, String roleInCruise) {}

    private UUID groupCruise(TourGroup group) {
        if (group.getShoreExcursion() == null || group.getShoreExcursion().getCruiseStop() == null) {
            throw new BusinessException("GUIDE_NOT_AVAILABLE",
                    "Cần chọn lần tham quan thuộc chuyến khởi hành trước khi phân công nhân sự.");
        }
        return jdbc.queryForObject(
                "SELECT i.cruise_id FROM \"CruiseStop\" p JOIN \"Itinerary\" i USING(itinerary_id) WHERE p.cruise_stop_id=?",
                UUID.class,
                group.getShoreExcursion().getCruiseStop().getCruiseStopId());
    }

    private UUID excursionSupplierId(ShoreExcursion excursion) {
        if (excursion == null || excursion.getShoreExcursionId() == null) {
            return null;
        }
        return jdbc.query(
                "SELECT supplier_id FROM \"ShoreExcursion\" WHERE shore_excursion_id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null,
                excursion.getShoreExcursionId());
    }

    /**
     * HF-10: External supplier guide options (SupplierWorkforceMember of the excursion's supplier only).
     * Never returns internal CASMS User accounts. Returns empty list when supplier manages guides by contract coverage only.
     */
    @Transactional(readOnly = true)
    public List<GuideOption> guideOptions(UUID groupId) {
        var group = getById(groupId);
        UUID supplierId = excursionSupplierId(group.getShoreExcursion());
        if (supplierId == null) {
            return List.of();
        }
        return jdbc.query("""
                SELECT m.member_id,
                       COALESCE(NULLIF(m.full_name, ''), m.member_code) AS display_name,
                       COALESCE(NULLIF(m.position_code, ''), 'TOUR_GUIDE') AS position_code
                FROM "SupplierWorkforceMember" m
                WHERE m.supplier_id = ?
                  AND upper(coalesce(m.status::text, '')) = 'ACTIVE'
                ORDER BY display_name
                """,
                (rs, n) -> new GuideOption(
                        rs.getObject("member_id", UUID.class),
                        rs.getString("display_name"),
                        rs.getString("position_code")),
                supplierId);
    }

    /**
     * HF-11: Internal CASMS passenger coordinator options (ACTIVE Employee + ACTIVE CruiseStaff on this cruise, non-ADMIN).
     */
    @Transactional(readOnly = true)
    public List<GuideOption> coordinatorOptions(UUID groupId) {
        var group = getById(groupId);
        var rows = jdbc.query("""
                SELECT u.user_id,
                       COALESCE(NULLIF(e.full_name, ''), u.username) AS display_name,
                       string_agg(DISTINCT s.role_in_cruise, ', ') AS duties
                FROM "CruiseStaff" s
                JOIN "User" u USING(user_id)
                JOIN "Employee" e ON e.user_id = u.user_id AND e.status = 'ACTIVE'
                WHERE s.cruise_id=? AND s.status='ACTIVE' AND s.ended_at IS NULL AND u.status='ACTIVE'
                  AND upper(s.role_in_cruise) IN ('ONBOARD_STAFF','TOUR_COORDINATOR','PORT_COORDINATOR','ACTIVITY_SERVICE_MANAGER')
                  AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                GROUP BY u.user_id, display_name
                ORDER BY display_name
                """,
                (rs, n) -> new GuideOption(
                        rs.getObject("user_id", UUID.class),
                        rs.getString("display_name"),
                        rs.getString("duties")),
                groupCruise(group));
        return rows.stream().filter(option -> {
            try {
                validateCoordinatorSchedule(group, option.id());
                return true;
            } catch (IllegalStateException conflict) {
                return false;
            }
        }).toList();
    }

    /**
     * HF-11: Assign internal CASMS passenger coordinator ONLY (never writes legacy archival guide_id).
     */
    public TourGroupResponse assignCoordinator(UUID groupId, UUID coordinatorUserId) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.PLANNED);

        if (coordinatorUserId == null) {
            throw new IllegalArgumentException("Internal coordinator user ID is required.");
        }

        User coordinator = userRepository.findById(coordinatorUserId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Internal coordinator user not found with ID: " + coordinatorUserId));
        if (coordinator.getStatus() != UserStatus.ACTIVE) {
            throw new IllegalStateException("Internal coordinator user is not active.");
        }

        validateCoordinatorAssignment(group, coordinatorUserId);

        group.setInternalCoordinatorUserId(coordinatorUserId);
        return toResponse(tourGroupRepository.save(group));
    }

    /**
     * HF-10: Assign external supplier guide member and/or confirm supplier guide contract coverage.
     * Strictly rejects internal CASMS User IDs and never writes legacy archival guide_id.
     */
    public TourGroupResponse assignSupplierGuide(
            UUID groupId,
            UUID supplierGuideMemberId,
            UUID supplierGuideAssignmentId,
            String evidenceRef,
            String supplierGuideReference) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.PLANNED);

        if (supplierGuideMemberId == null && supplierGuideAssignmentId == null
                && (supplierGuideReference == null || supplierGuideReference.isBlank())) {
            throw new BusinessException("SUPPLIER_GUIDE_PAYLOAD_REQUIRED",
                    "Cần cung cấp supplierGuideMemberId, supplierGuideAssignmentId hoặc supplierGuideReference của nhà cung cấp tour bờ.");
        }

        ShoreExcursion excursion = group.getShoreExcursion();
        UUID excursionSupplierId = excursionSupplierId(excursion);
        UUID cruiseId = groupCruise(group);

        if (supplierGuideMemberId != null) {
            if (excursionSupplierId == null) {
                throw new BusinessException("EXCURSION_SUPPLIER_REQUIRED",
                        "Tour tham quan chưa gắn nhà cung cấp; không thể chọn hướng dẫn viên nhà cung cấp.");
            }
            Boolean validMember = jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "SupplierWorkforceMember" m
                        WHERE m.member_id = ?
                          AND m.supplier_id = ?
                          AND upper(coalesce(m.status::text, '')) = 'ACTIVE'
                    )
                    """, Boolean.class, supplierGuideMemberId, excursionSupplierId);
            if (!Boolean.TRUE.equals(validMember)) {
                throw new BusinessException("SUPPLIER_GUIDE_MEMBER_INVALID",
                        "Hướng dẫn viên phải là SupplierWorkforceMember đang ACTIVE thuộc đúng nhà cung cấp tour bờ (không dùng tài khoản nhân viên CASMS).");
            }
            group.setSupplierGuideMemberId(supplierGuideMemberId);
        }

        if (supplierGuideAssignmentId != null) {
            if (excursionSupplierId == null) {
                throw new BusinessException("EXCURSION_SUPPLIER_REQUIRED",
                        "Tour tham quan chưa gắn nhà cung cấp; không thể xác nhận phân công hướng dẫn viên.");
            }
            Boolean validAssignment = jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM "CruiseSupplyAssignment" a
                        LEFT JOIN "SupplierContractOffering" o ON o.offering_id = a.offering_id
                        WHERE a.assignment_id = ?
                          AND a.cruise_id = ?
                          AND a.supplier_id = ?
                          AND upper(coalesce(a.status::text, '')) <> 'CANCELLED'
                          AND (
                              a.excursion_id = ?
                              OR (
                                  a.excursion_id IS NULL
                                  AND o.excursion_id IS NOT NULL
                                  AND o.excursion_id = (
                                      SELECT e.source_excursion_id
                                      FROM "ShoreExcursion" e
                                      WHERE e.shore_excursion_id = ?
                                  )
                              )
                          )
                    )
                    """, Boolean.class, supplierGuideAssignmentId, cruiseId, excursionSupplierId,
                    excursion.getShoreExcursionId(), excursion.getShoreExcursionId());
            if (!Boolean.TRUE.equals(validAssignment)) {
                throw new BusinessException("SUPPLIER_GUIDE_ASSIGNMENT_INVALID",
                        "supplierGuideAssignmentId không khớp với phân công nhà cung cấp hợp lệ của tour trên chuyến này.");
            }
            UUID actorUserId = currentActorUserId();
            if (actorUserId == null) {
                throw new AccessDeniedException("Authenticated user required to confirm supplier guide coverage.");
            }
            group.setSupplierGuideAssignmentId(supplierGuideAssignmentId);
            group.setSupplierGuideConfirmedBy(actorUserId);
            group.setSupplierGuideConfirmedAt(Instant.now());
            group.setSupplierGuideEvidenceRef(
                    evidenceRef == null || evidenceRef.isBlank() ? null : evidenceRef.trim());
        } else if (evidenceRef != null && !evidenceRef.isBlank()) {
            group.setSupplierGuideEvidenceRef(evidenceRef.trim());
        }

        if (supplierGuideReference != null) {
            group.setSupplierGuideReference(
                    supplierGuideReference.isBlank() ? null : supplierGuideReference.trim());
        }

        return toResponse(tourGroupRepository.save(group));
    }

    /**
     * Backward-compatible delegate for callers invoking assignGuide(groupId, memberId) directly:
     * routes strictly to external supplier guide assignment (never internal User or legacy guide_id).
     */
    public TourGroupResponse assignGuide(UUID groupId, UUID supplierGuideMemberId) {
        return assignSupplierGuide(groupId, supplierGuideMemberId, null, null, null);
    }

    private UUID currentActorUserId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal) {
            return principal.getUserId();
        }
        return null;
    }

    private void validateCoordinatorAssignment(TourGroup group, UUID coordinatorUserId) {
        var users = jdbc.queryForList("""
                SELECT u.user_id FROM "User" u
                JOIN "Employee" e ON e.user_id = u.user_id AND e.status = 'ACTIVE'
                WHERE u.user_id=? AND u.status='ACTIVE'
                  AND NOT EXISTS (SELECT 1 FROM "UserRole" adm WHERE adm.user_id=u.user_id AND adm.role='ADMIN')
                FOR UPDATE OF u
                """, UUID.class, coordinatorUserId);
        if (users.isEmpty()) {
            throw new BusinessException("COORDINATOR_NOT_ELIGIBLE", "Điều phối viên nội bộ phải là nhân viên CASMS đang hoạt động (Employee ACTIVE, không phải ADMIN).");
        }
        var assignments = jdbc.queryForList("""
                SELECT cruise_staff_id FROM "CruiseStaff"
                WHERE cruise_id=? AND user_id=? AND status='ACTIVE' AND ended_at IS NULL
                  AND upper(role_in_cruise) IN ('ONBOARD_STAFF','TOUR_COORDINATOR','PORT_COORDINATOR','ACTIVITY_SERVICE_MANAGER')
                FOR UPDATE
                """, UUID.class, groupCruise(group), coordinatorUserId);
        if (assignments.isEmpty()) {
            throw new BusinessException("COORDINATOR_NOT_ASSIGNED_TO_CRUISE", "Điều phối viên nội bộ cần có phân công ACTIVE (ONBOARD_STAFF/TOUR_COORDINATOR/PORT_COORDINATOR) trên đúng chuyến.");
        }
        validateCoordinatorSchedule(group, coordinatorUserId);
    }

    private void validateCoordinatorSchedule(TourGroup group, UUID coordinatorUserId) {
        if (group.getPlannedDepartureTime() == null || group.getPlannedReturnTime() == null) {
            return;
        }

        Boolean conflict = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM "TourGroup" other
                    WHERE other.internal_coordinator_user_id = ?
                      AND (?::uuid IS NULL OR other.tour_group_id <> ?::uuid)
                      AND other.status NOT IN ('CANCELLED', 'RETURNED')
                      AND other.planned_departure_time IS NOT NULL
                      AND other.planned_return_time IS NOT NULL
                      AND ? < other.planned_return_time
                      AND ? > other.planned_departure_time
                )
                """, Boolean.class,
                coordinatorUserId,
                group.getTourGroupId(), group.getTourGroupId(),
                java.sql.Timestamp.from(group.getPlannedDepartureTime()),
                java.sql.Timestamp.from(group.getPlannedReturnTime()));

        if (Boolean.TRUE.equals(conflict)) {
            throw new IllegalStateException("Coordinator has another group scheduled during this time.");
        }
    }

    // ==================== VALIDATION / CAPACITY ====================

    public void validateGroup(UUID groupId) {
        validateGroup(getById(groupId), groupId);
    }

    private void validateGroup(TourGroup group, UUID excludeId) {
        if (group.getShoreExcursion() == null
                || group.getShoreExcursion().getShoreExcursionId() == null) {
            throw new IllegalArgumentException("Shore excursion is required.");
        }

        ShoreExcursion excursion =
                shoreExcursionRepository
                        .findById(group.getShoreExcursion().getShoreExcursionId())
                        .orElseThrow(() -> new EntityNotFoundException("Excursion not found."));

        if (excursion.getCruiseStop() == null || excursion.getMaximumCapacity() == null
                || excursion.getStartTime() == null || excursion.getPlannedReturnTime() == null) {
            throw new BusinessException("EXCURSION_OCCURRENCE_REQUIRED",
                    "Chọn lần tham quan đã có chuyến, thời gian và sức chứa; không thể phân nhóm từ nội dung dùng chung.");
        }

        if (excursion.getStatus() == ShoreExcursionStatus.CANCELLED
                || excursion.getStatus() == ShoreExcursionStatus.COMPLETED
                || excursion.getStatus() == ShoreExcursionStatus.CLOSED) {
            throw new IllegalStateException("Cannot create or prepare a group for this excursion.");
        }

        if (group.getGroupCode() == null || group.getGroupCode().isBlank()) {
            throw new IllegalArgumentException("Group code is required.");
        }

        if (group.getMaximumCapacity() == null || group.getMaximumCapacity() <= 0) {
            throw new IllegalArgumentException("Maximum capacity must be greater than zero.");
        }

        if (group.getMaximumCapacity() > excursion.getMaximumCapacity()) {
            throw new IllegalArgumentException("Group capacity cannot exceed excursion capacity.");
        }

        boolean duplicate =
                excludeId == null
                        ? tourGroupRepository
                                .existsByShoreExcursion_ShoreExcursionIdAndGroupCodeIgnoreCase(
                                        excursion.getShoreExcursionId(), group.getGroupCode())
                        : tourGroupRepository
                                .existsByShoreExcursion_ShoreExcursionIdAndGroupCodeIgnoreCaseAndTourGroupIdNot(
                                        excursion.getShoreExcursionId(),
                                        group.getGroupCode(),
                                        excludeId);

        if (duplicate) {
            throw new IllegalStateException("Group code already exists for this excursion.");
        }

        validateTimes(group, excursion);
        if (group.getInternalCoordinatorUserId() != null) {
            validateCoordinatorAssignment(group, group.getInternalCoordinatorUserId());
        }
        checkCapacityAgainstExcursion(group);
    }

    public long checkCapacity(UUID groupId) {
        TourGroup group = getById(groupId);

        long assigned = countAssigned(groupId);

        if (assigned >= group.getMaximumCapacity()) {
            throw new IllegalStateException("Tour group has reached its maximum capacity.");
        }

        return group.getMaximumCapacity() - assigned;
    }

    private void checkCapacityAgainstExcursion(TourGroup group) {
        long totalAssignedAcrossGroups =
                tourGroupRepository
                        .findByShoreExcursion_ShoreExcursionId(
                                group.getShoreExcursion().getShoreExcursionId())
                        .stream()
                        .filter(other -> !other.getStatus().equals(TourGroupStatus.CANCELLED))
                        .mapToLong(other -> countAssigned(other.getTourGroupId()))
                        .sum();

        if (totalAssignedAcrossGroups > group.getShoreExcursion().getMaximumCapacity()) {
            throw new IllegalStateException("Assigned passengers exceed excursion capacity.");
        }
    }

    private long countAssigned(UUID groupId) {
        return passengerAssignmentRepository.countAssignedPassengers(groupId, CAPACITY_STATUSES);
    }

    private void validateTimes(TourGroup group, ShoreExcursion excursion) {
        Instant assembly = group.getAssemblyTime();
        Instant departure = group.getPlannedDepartureTime();
        Instant returning = group.getPlannedReturnTime();

        if (departure != null && returning != null && !returning.isAfter(departure)) {
            throw new IllegalArgumentException("Planned return time must be after departure time.");
        }

        if (assembly != null && departure != null && assembly.isAfter(departure)) {
            throw new IllegalArgumentException("Assembly time must not be after departure time.");
        }

        if (departure != null && departure.isBefore(excursion.getStartTime())) {
            throw new IllegalArgumentException(
                    "Group departure cannot be before excursion start time.");
        }

        if (returning != null && returning.isAfter(excursion.getPlannedReturnTime())) {
            throw new IllegalArgumentException(
                    "Group return cannot be after excursion return time.");
        }

        if (group.getMeetingPoint() == null || group.getMeetingPoint().isBlank()) {
            throw new IllegalArgumentException("Meeting point is required.");
        }
    }

    // ==================== LIFECYCLE ====================

    public TourGroupResponse confirm(UUID groupId) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.PLANNED);

        validateGroup(group, groupId);

        // WF-DEC-04 / WF-DEC-05: Tour Guide belongs to the shore excursion supplier.
        // An internal coordinator is optional passenger support and NEVER substitutes for confirmed supplier excursion coverage.
        if (!programPolicy.hasConfirmedExcursionSupply(group.getShoreExcursion().getShoreExcursionId())) {
            throw new IllegalStateException(
                    "Nhà cung cấp chưa hoàn tất xác nhận cung ứng cho tour tham quan trên bờ này. Không thể xác nhận nhóm tour.");
        }

        if (group.getMeetingPoint() == null
                || group.getMeetingPoint().isBlank()
                || group.getAssemblyTime() == null
                || group.getPlannedDepartureTime() == null
                || group.getPlannedReturnTime() == null) {
            throw new IllegalStateException("Meeting point and group schedule must be completed.");
        }

        group.setStatus(TourGroupStatus.ASSEMBLING);
        return toResponse(tourGroupRepository.save(group));
    }

    public TourGroupResponse cancel(UUID groupId, String reason) {
        TourGroup group = getById(groupId);

        if (group.getStatus() == TourGroupStatus.DEPARTED
                || group.getStatus() == TourGroupStatus.RETURNED
                || group.getStatus() == TourGroupStatus.CANCELLED) {
            throw new IllegalStateException(
                    "This group cannot be cancelled in its current status.");
        }

        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Cancellation reason is required.");
        }

        group.setStatus(TourGroupStatus.CANCELLED);

        String existingNotes = group.getNotes();
        String cancellationNote = "Cancellation reason: " + reason.trim();

        group.setNotes(
                existingNotes == null || existingNotes.isBlank()
                        ? cancellationNote
                        : existingNotes + "\n" + cancellationNote);

        List<TourGroupPassenger> assignments =
                passengerAssignmentRepository.findByTourGroup_TourGroupId(groupId);

        for (TourGroupPassenger assignment : assignments) {
            if (assignment.getAssignmentStatus() != TourGroupPassengerAssignmentStatus.CANCELLED) {
                assignment.setAssignmentStatus(TourGroupPassengerAssignmentStatus.CANCELLED);
            }
        }

        passengerAssignmentRepository.saveAll(assignments);
        return toResponse(tourGroupRepository.save(group));
    }

    public TourGroupResponse start(UUID groupId) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.ASSEMBLING);

        validateGroup(group, groupId);

        long assigned = countAssigned(groupId);
        if (assigned == 0) {
            throw new IllegalStateException("Cannot start a group without assigned passengers.");
        }

        Instant now = Instant.now();

        if (group.getPlannedDepartureTime() != null
                && now.isBefore(group.getPlannedDepartureTime())) {
            throw new IllegalStateException("Cannot depart before planned departure time.");
        }

        group.setActualDepartureTime(now);
        group.setStatus(TourGroupStatus.DEPARTED);

        return toResponse(tourGroupRepository.save(group));
    }

    public TourGroupResponse complete(UUID groupId) {
        TourGroup group = getById(groupId);
        requireStatus(group, TourGroupStatus.DEPARTED);

        Instant now = Instant.now();

        if (group.getActualDepartureTime() != null
                && now.isBefore(group.getActualDepartureTime())) {
            throw new IllegalStateException("Return time cannot be before departure time.");
        }

        group.setActualReturnTime(now);
        group.setStatus(TourGroupStatus.RETURNED);

        List<TourGroupPassenger> assignments =
                passengerAssignmentRepository.findByTourGroup_TourGroupId(groupId);

        for (TourGroupPassenger assignment : assignments) {
            if (assignment.getAssignmentStatus() == TourGroupPassengerAssignmentStatus.CHECKED_IN) {
                assignment.setAssignmentStatus(TourGroupPassengerAssignmentStatus.COMPLETED);
                assignment.setReturnedAt(now);
            }
        }

        passengerAssignmentRepository.saveAll(assignments);
        return toResponse(tourGroupRepository.save(group));
    }

    // ==================== HELPERS ====================

    private void applyRequest(
            TourGroup group,
            TourGroupRequest request
    ) {
        UUID requestedCoordinatorId = request.internalCoordinatorUserId() != null
                ? request.internalCoordinatorUserId()
                : request.guideId();
        if (!Objects.equals(group.getInternalCoordinatorUserId(), requestedCoordinatorId)) {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || authentication.getAuthorities().stream()
                    .noneMatch(authority -> "TOUR_GROUP_GUIDE_ASSIGN".equals(authority.getAuthority()))) {
                throw new AccessDeniedException("Tour coordinator assignment permission is required.");
            }
        }
        ShoreExcursion excursion = shoreExcursionRepository
                .findById(request.shoreExcursionId())
                .orElseThrow(() ->
                        new EntityNotFoundException("Excursion not found.")
                );

        group.setShoreExcursion(excursion);
        if (group.getTourGroupId() == null) group.setGroupCode(businessCodeGenerator.next("TG"));
        group.setMaximumCapacity(
                request.maximumCapacity() == null || request.maximumCapacity() < 1
                        ? excursion.getMaximumCapacity()
                        : request.maximumCapacity());
        // HF-10/HF-11: Never write legacy archival guide_id; set canonical internalCoordinatorUserId only.
        group.setInternalCoordinatorUserId(requestedCoordinatorId);
        group.setSupplierGuideReference(
                request.supplierGuideReference() == null || request.supplierGuideReference().isBlank()
                        ? null
                        : request.supplierGuideReference().trim());
        group.setVehicleId(request.vehicleId());
        group.setMeetingPoint(
                (request.meetingPoint() == null || request.meetingPoint().isBlank())
                        ? excursion.getMeetingPoint()
                        : request.meetingPoint());
        group.setAssemblyTime(
                request.assemblyTime() == null ? excursion.getStartTime() : request.assemblyTime());
        group.setPlannedDepartureTime(
                request.plannedDepartureTime() == null
                        ? excursion.getStartTime()
                        : request.plannedDepartureTime());
        group.setPlannedReturnTime(
                request.plannedReturnTime() == null
                        ? excursion.getPlannedReturnTime()
                        : request.plannedReturnTime());
        group.setNotes(request.notes());
    }

    private TourGroup getById(UUID id) {
        if (AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireGroup(id);
        return tourGroupRepository
                .findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Tour group not found: " + id));
    }

    private TourGroupResponse toResponse(TourGroup group) {
        String coordinatorName = null;
        if (group.getInternalCoordinatorUserId() != null) {
            var coordNames = jdbc.queryForList("""
                    SELECT COALESCE(NULLIF(e.full_name, ''), u.username)
                    FROM "User" u
                    LEFT JOIN "Employee" e ON e.user_id = u.user_id AND e.status = 'ACTIVE'
                    WHERE u.user_id = ?
                    """, String.class, group.getInternalCoordinatorUserId());
            if (!coordNames.isEmpty()) {
                coordinatorName = coordNames.getFirst();
            }
        }
        String guideName = null;
        if (group.getSupplierGuideMemberId() != null) {
            var memberNames = jdbc.queryForList("""
                    SELECT COALESCE(NULLIF(full_name, ''), member_code)
                    FROM "SupplierWorkforceMember"
                    WHERE member_id = ?
                    """, String.class, group.getSupplierGuideMemberId());
            if (!memberNames.isEmpty()) {
                guideName = memberNames.getFirst();
            }
        }
        if (guideName == null && group.getSupplierGuideReference() != null && !group.getSupplierGuideReference().isBlank()) {
            guideName = group.getSupplierGuideReference();
        }
        return TourGroupResponse.from(
                group,
                countAssigned(group.getTourGroupId()),
                guideName,
                coordinatorName,
                programPolicy.hasConfirmedExcursionSupply(group.getShoreExcursion().getShoreExcursionId())
        );
    }

    private void requireStatus(TourGroup group, TourGroupStatus expected) {
        if (group.getStatus() != expected) {
            throw new IllegalStateException(
                    "Expected status " + expected + ", actual status " + group.getStatus());
        }
    }
}
