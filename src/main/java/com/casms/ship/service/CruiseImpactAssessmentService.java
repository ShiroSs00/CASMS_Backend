package com.casms.ship.service;

import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.repository.UserRepository;
import com.casms.ship.dto.request.CruiseChangeImpactRequest;
import com.casms.ship.dto.response.CruiseChangeImpactResponse;
import com.casms.ship.dto.response.CruiseImpactTaskResponse;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseImpactTask;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinType;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseImpactTaskRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseTourPackageRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.ShipRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import com.casms.trip.service.TripDepartureWindow;

@Slf4j
@Service
@RequiredArgsConstructor
public class CruiseImpactAssessmentService {

    private final CruiseRepository cruiseRepository;
    private final ShipRepository shipRepository;
    private final DeckRepository deckRepository;
    private final CabinRepository cabinRepository;
    private final BookingRepository bookingRepository;
    private final BookingPassengerRepository bookingPassengerRepository;
    private final CabinAssignmentRepository cabinAssignmentRepository;
    private final OnboardActivityRepository onboardActivityRepository;
    private final ShoreExcursionRepository shoreExcursionRepository;
    private final CruiseImpactTaskRepository cruiseImpactTaskRepository;
    private final CruiseTourPackageRepository cruiseTourPackageRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public CruiseChangeImpactResponse previewChangeImpact(
            UUID cruiseId, CruiseChangeImpactRequest request) {
        Cruise cruise =
                cruiseRepository
                        .findById(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        if (request.getExpectedRevision() != null
                && !request.getExpectedRevision().equals(cruise.getRevision())) {
            throw new BusinessException(
                    "STALE_REVISION",
                    String.format(
                            "Cruise revision đã thay đổi (hiện tại: %d, mong đợi: %d). Vui lòng tải"
                                + " lại trang trước khi tiếp tục.",
                            cruise.getRevision(), request.getExpectedRevision()));
        }

        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<CruiseImpactTaskResponse> tasks = new ArrayList<>();

        var window = CruiseChangeWindow.resolve(cruise, request);
        boolean scheduleImpacted = window.differsFrom(cruise);
        long dateShiftDays = cruise.getDepartureDatetime() == null || window.departure() == null
                ? 0
                : Math.round(Duration.between(cruise.getDepartureDatetime(), window.departure()).toSeconds()
                        / 86400.0);
        if (scheduleImpacted && !window.valid()) {
            blockers.add("Thời điểm trở về mới phải sau thời điểm khởi hành mới");
        }
        if (!Objects.equals(window.departure(), cruise.getDepartureDatetime())
                && !TripDepartureWindow.includes(cruise.getSourceTrip(), window.departure())) {
            blockers.add("Giờ khởi hành mới nằm ngoài khung giờ được phép của lịch trình");
        }

        long bookedPassengers =
                bookingPassengerRepository.countActivePassengersByCruiseId(cruiseId);
        long affectedBookings = bookingRepository.countByCruiseCruiseId(cruiseId);
        long affectedActivities = onboardActivityRepository.countByCruise_CruiseId(cruiseId);
        long affectedExcursions = shoreExcursionRepository.countByCruiseId(cruiseId);

        boolean shipImpacted = false;
        UUID newShipId = request.getNewShipId();
        Ship effectiveShip = cruise.getShip();

        String eventIdentity =
                (request.getEventIdentity() != null && !request.getEventIdentity().isBlank())
                        ? request.getEventIdentity()
                        : "EVT-"
                                + cruise.getCruiseCode()
                                + "-"
                                + (request.getNewShipId() != null ? "SHIP" : "DATE")
                                + "-"
                                + (window.departure() != null
                                        ? window.departure().getEpochSecond()
                                        : (cruise.getDepartureDatetime() != null
                                                ? cruise.getDepartureDatetime().getEpochSecond()
                                                : 0));

        if (newShipId != null
                && (cruise.getShip() == null || !cruise.getShip().getShipId().equals(newShipId))) {
            shipImpacted = true;
            Ship newShip =
                    shipRepository
                            .findById(newShipId)
                            .orElseThrow(() -> new ResourceNotFoundException("Ship", newShipId));
            effectiveShip = newShip;

            if (newShip.getStatus() == ShipStatus.MAINTENANCE) {
                blockers.add("Tàu mới đang trong trạng thái bảo trì (MAINTENANCE)");
            } else if (newShip.getStatus() == ShipStatus.SUSPENDED) {
                blockers.add("Tàu mới đang không hoạt động (INACTIVE)");
            } else if (!ShipStatus.isOperational(newShip.getStatus())) {
                blockers.add(
                        "Tàu mới không ở trạng thái ACTIVE (hiện tại: "
                                + newShip.getStatus()
                                + ")");
            }

            if (newShip.getTotalCapacity() < bookedPassengers) {
                blockers.add(
                        String.format(
                                "Sức chứa tàu mới (%d) nhỏ hơn số khách đã đặt (%d)",
                                newShip.getTotalCapacity(), bookedPassengers));
            }

            // BE-05: Kiểm tra chi tiết cấu hình phòng (Cabin Configuration) theo từng hạng phòng đã
            // đặt
            for (CabinType type : CabinType.values()) {
                long bookedSlotsForType =
                        cabinAssignmentRepository.countActiveAssignmentsByCabinTypeAndCruise(
                                type, cruiseId);
                if (bookedSlotsForType > 0) {
                    Long newShipCapacityForType =
                            cabinRepository.sumCapacityByShipIdAndCabinType(newShipId, type);
                    if (newShipCapacityForType == null) {
                        newShipCapacityForType = 0L;
                    }
                    if (newShipCapacityForType < bookedSlotsForType) {
                        blockers.add(
                                String.format(
                                        "Tàu mới không đủ sức chứa cho hạng phòng %s (đã xếp chỗ:"
                                            + " %d, sức chứa tàu mới: %d)",
                                        type.name(), bookedSlotsForType, newShipCapacityForType));
                    }
                }
            }

            long decks = deckRepository.countByShipShipId(newShipId);
            long cabins = cabinRepository.countByShipShipId(newShipId);
            if (decks == 0 || cabins == 0) {
                blockers.add("Tàu mới chưa được cấu hình đầy đủ boong hoặc phòng");
            }

            if (bookedPassengers > 0) {
                warnings.add(
                        "Cần phân bổ lại phòng cho "
                                + bookedPassengers
                                + " khách đã đặt khi đổi tàu");
                String taskSuffix =
                        Integer.toHexString(
                                Math.abs(
                                        Objects.hash(
                                                eventIdentity, cruiseId, "CABIN_REASSIGNMENT")));
                tasks.add(
                        CruiseImpactTaskResponse.builder()
                                .cruiseId(cruiseId)
                                .taskCode(
                                        "TASK-" + cruise.getCruiseCode() + "-CABINS-" + taskSuffix)
                                .eventIdentity(eventIdentity)
                                .targetType("CABIN")
                                .targetId(newShip.getShipId().toString())
                                .category("CABIN_REASSIGNMENT")
                                .title("Phân bổ lại phòng sau khi đổi tàu")
                                .description(
                                        "Tàu được đổi từ "
                                                + (cruise.getShip() != null
                                                        ? cruise.getShip().getShipName()
                                                        : "None")
                                                + " sang "
                                                + newShip.getShipName()
                                                + ". Cần xếp lại phòng cho khách đã đặt.")
                                .status("PENDING")
                                .severity("BLOCKING")
                                .evidence(
                                        "Số khách bị ảnh hưởng: "
                                                + bookedPassengers
                                                + "; Tàu mới: "
                                                + newShip.getShipName())
                                .revision(1L)
                                .createdAt(Instant.now())
                                .updatedAt(Instant.now())
                                .build());
            }

            long activitiesOnDeck =
                    onboardActivityRepository.countByCruise_CruiseIdAndDeckIsNotNull(cruiseId);
            if (activitiesOnDeck > 0) {
                warnings.add(
                        "Có "
                                + activitiesOnDeck
                                + " hoạt động trên tàu cần định cấu hình lại vị trí tầng/phòng trên"
                                + " tàu mới");
            }
        }

        UUID effectiveShipId = effectiveShip == null ? null : effectiveShip.getShipId();
        if (effectiveShipId != null && (scheduleImpacted || shipImpacted) && window.valid()
                && cruiseRepository.existsOverlappingCruisesExcluding(
                        effectiveShipId, cruiseId, window.departure(), window.arrival())) {
            blockers.add("Tàu bị trùng lịch vận hành với chuyến khởi hành khác trong khoảng thời gian này");
        }
        if (scheduleImpacted && !shipImpacted && effectiveShip != null) {
            if (!ShipStatus.isOperational(effectiveShip.getStatus())) {
                blockers.add("Tàu được gán không ở trạng thái vận hành");
            }
            if (deckRepository.countByShipShipId(effectiveShipId) == 0
                    || cabinRepository.countByShipShipId(effectiveShipId) == 0) {
                blockers.add("Tàu được gán chưa được cấu hình đầy đủ boong hoặc phòng");
            }
        }
        if ((scheduleImpacted || shipImpacted) && effectiveShip != null
                && cruise.getExpectedPassengerCount() != null) {
            if (effectiveShip.getTotalCapacity() == null
                    || effectiveShip.getTotalCapacity() < cruise.getExpectedPassengerCount()) {
                blockers.add("Tàu không đủ chỗ cho số khách dự kiến");
            }
        }

        if (scheduleImpacted && bookedPassengers > 0) {
            warnings.add(
                    "Lịch khởi hành thay đổi "
                            + dateShiftDays
                            + " ngày ảnh hưởng tới "
                            + bookedPassengers
                            + " khách đã đặt");
            String taskSuffix =
                    Integer.toHexString(
                            Math.abs(
                                    Objects.hash(
                                            eventIdentity, cruiseId, "PASSENGER_NOTIFICATION")));
            tasks.add(
                    CruiseImpactTaskResponse.builder()
                            .cruiseId(cruiseId)
                            .taskCode("TASK-" + cruise.getCruiseCode() + "-NOTIFY-" + taskSuffix)
                            .eventIdentity(eventIdentity)
                            .targetType("CRUISE")
                            .targetId(cruiseId.toString())
                            .category("PASSENGER_NOTIFICATION")
                            .title("Thông báo dời lịch khởi hành cho hành khách")
                            .description(
                                    "Chuyến khởi hành thay đổi ngày khởi hành từ "
                                            + cruise.getDepartureDatetime()
                                            + " sang "
                                            + window.departure()
                                            + ". Cần liên hệ thông báo hành khách.")
                            .status("PENDING")
                            .severity("WARNING")
                            .evidence(
                                    "Số booking: "
                                            + affectedBookings
                                            + ", Số hành khách: "
                                            + bookedPassengers)
                            .revision(1L)
                            .createdAt(Instant.now())
                            .updatedAt(Instant.now())
                            .build());
        }

        if (scheduleImpacted && affectedExcursions > 0) {
            warnings.add(
                    "Có "
                            + affectedExcursions
                            + " tour tham quan cần điều chỉnh lại giờ đón/trả với nhà cung cấp");
            String taskSuffix =
                    Integer.toHexString(
                            Math.abs(
                                    Objects.hash(eventIdentity, cruiseId, "EXCURSION_RESCHEDULE")));
            tasks.add(
                    CruiseImpactTaskResponse.builder()
                            .cruiseId(cruiseId)
                            .taskCode("TASK-" + cruise.getCruiseCode() + "-EXC-" + taskSuffix)
                            .eventIdentity(eventIdentity)
                            .targetType("EXCURSION")
                            .targetId(cruiseId.toString())
                            .category("EXCURSION_RESCHEDULE")
                            .title("Xác nhận lại lịch tour tham quan với nhà cung cấp")
                            .description(
                                    "Lịch ghé cảng thay đổi, cần xác nhận lại dịch vụ và thời gian"
                                        + " đón với đối tác tour.")
                            .status("PENDING")
                            .severity("WARNING")
                            .evidence("Số tour bị ảnh hưởng: " + affectedExcursions)
                            .revision(1L)
                            .createdAt(Instant.now())
                            .updatedAt(Instant.now())
                            .build());
        }

        boolean canProceed = blockers.isEmpty();
        long affectedCabins =
                shipImpacted
                        ? cabinAssignmentRepository.countActiveAssignmentsByCruiseId(cruiseId)
                        : 0L;
        long affectedPackages =
                cruiseTourPackageRepository.countByCruise_CruiseIdAndActiveTrue(cruiseId);
        long requiredNotifications = (scheduleImpacted || shipImpacted) ? affectedBookings : 0L;

        return CruiseChangeImpactResponse.builder()
                .cruiseId(cruiseId)
                .currentRevision(cruise.getRevision())
                .scheduleImpacted(scheduleImpacted)
                .dateShiftDays(dateShiftDays)
                .shipImpacted(shipImpacted)
                .bookedPassengersCount(bookedPassengers)
                .affectedBookingsCount(affectedBookings)
                .affectedActivitiesCount(affectedActivities)
                .affectedExcursionsCount(affectedExcursions)
                .affectedCabinsCount(affectedCabins)
                .affectedPackagesCount(affectedPackages)
                .requiredNotificationsCount(requiredNotifications)
                .blockers(blockers)
                .warnings(warnings)
                .generatedTasks(tasks)
                .canProceed(canProceed)
                .build();
    }

    @Transactional
    public List<CruiseImpactTaskResponse> generateAndPersistImpactTasks(
            UUID cruiseId, CruiseChangeImpactResponse preview) {
        Cruise cruise =
                cruiseRepository
                        .findById(cruiseId)
                        .orElseThrow(() -> new ResourceNotFoundException("Cruise", cruiseId));

        List<CruiseImpactTaskResponse> persisted = new ArrayList<>();
        for (CruiseImpactTaskResponse taskDto : preview.getGeneratedTasks()) {
            Optional<CruiseImpactTask> existing =
                    cruiseImpactTaskRepository.findByTaskCode(taskDto.getTaskCode());
            if (existing.isPresent()) {
                CruiseImpactTask existingTask = existing.get();
                // BE-R07: Retry cùng sự kiện không tạo lặp; nếu đã RESOLVED thì giữ nguyên
                persisted.add(toTaskResponse(existingTask));
                continue;
            }

            CruiseImpactTask task = new CruiseImpactTask();
            task.setCruise(cruise);
            task.setTaskCode(taskDto.getTaskCode());
            task.setEventIdentity(taskDto.getEventIdentity());
            task.setTargetType(taskDto.getTargetType());
            task.setTargetId(taskDto.getTargetId());
            task.setCategory(taskDto.getCategory());
            task.setTitle(taskDto.getTitle());
            task.setDescription(taskDto.getDescription());
            task.setStatus("PENDING");
            task.setSeverity(taskDto.getSeverity());
            task.setEvidence(taskDto.getEvidence());

            CruiseImpactTask saved = cruiseImpactTaskRepository.save(task);
            persisted.add(toTaskResponse(saved));
        }

        return persisted;
    }

    @Transactional
    public List<CruiseImpactTaskResponse> generateAndPersistImpactTasks(
            UUID cruiseId, CruiseChangeImpactRequest request) {
        CruiseChangeImpactResponse preview = previewChangeImpact(cruiseId, request);
        return generateAndPersistImpactTasks(cruiseId, preview);
    }

    @Transactional(readOnly = true)
    public List<CruiseImpactTaskResponse> listTasks(UUID cruiseId, String status) {
        if (!cruiseRepository.existsById(cruiseId)) {
            throw new ResourceNotFoundException("Cruise", cruiseId);
        }

        List<CruiseImpactTask> tasks =
                (status != null && !status.isBlank())
                        ? cruiseImpactTaskRepository
                                .findByCruiseCruiseIdAndStatusOrderByCreatedAtDesc(
                                        cruiseId, status.trim().toUpperCase())
                        : cruiseImpactTaskRepository.findByCruiseCruiseIdOrderByCreatedAtDesc(
                                cruiseId);

        return tasks.stream().map(this::toTaskResponse).toList();
    }

    @Transactional
    public CruiseImpactTaskResponse resolveTask(
            UUID cruiseId,
            UUID taskId,
            String resolutionNotes,
            Long expectedRevision,
            UUID actorId) {
        CruiseImpactTask task =
                cruiseImpactTaskRepository
                        .findById(taskId)
                        .orElseThrow(
                                () -> new ResourceNotFoundException("CruiseImpactTask", taskId));

        // BE-R07: Resolve kiểm task thuộc Cruise trong URL
        if (cruiseId != null && !task.getCruise().getCruiseId().equals(cruiseId)) {
            throw new BusinessException(
                    "TASK_CRUISE_MISMATCH",
                    "Công việc "
                            + taskId
                            + " không thuộc chuyến khởi hành được chỉ định trong URL ("
                            + cruiseId
                            + ")");
        }

        // BE-R07: Task đã xong không ghi đè lại
        if ("RESOLVED".equals(task.getStatus())) {
            throw new BusinessException(
                    "TASK_ALREADY_RESOLVED",
                    "Công việc đã được hoàn tất trước đó, không thể ghi đè");
        }

        // BE-R07: Mutation stale bị từ chối
        if (expectedRevision != null && !expectedRevision.equals(task.getRevision())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STALE_REVISION",
                    String.format(
                            "Task revision đã thay đổi (hiện tại: %d, mong đợi: %d)",
                            task.getRevision(), expectedRevision));
        }

        // BE-R07: Bằng chứng hoàn tất theo loại việc đã chốt; không tạo "resolved by staff" giả
        if (resolutionNotes == null
                || resolutionNotes.trim().length() < 5
                || "Resolved by operations staff".equalsIgnoreCase(resolutionNotes.trim())) {
            throw new BusinessException(
                    "INSUFFICIENT_RESOLUTION_EVIDENCE",
                    "Bắt buộc phải cung cấp ghi chú giải quyết hoặc bằng chứng cụ thể; không dùng"
                        + " mẫu mặc định 'Resolved by operations staff'");
        }

        // BE-R07: Không tự thay assignedTo bằng người resolve; owner và actor là hai ý nghĩa riêng
        if (actorId != null) {
            userRepository.findById(actorId).ifPresent(task::setResolvedBy);
        }
        task.setResolvedAt(Instant.now());
        task.setStatus("RESOLVED");
        task.setResolutionNotes(resolutionNotes.trim());

        CruiseImpactTask saved = cruiseImpactTaskRepository.save(task);
        return toTaskResponse(saved);
    }

    // Overload for backward compatibility
    @Transactional
    public CruiseImpactTaskResponse resolveTask(UUID taskId, String resolutionNotes, UUID actorId) {
        return resolveTask(null, taskId, resolutionNotes, null, actorId);
    }

    private CruiseImpactTaskResponse toTaskResponse(CruiseImpactTask task) {
        return CruiseImpactTaskResponse.builder()
                .taskId(task.getTaskId())
                .cruiseId(task.getCruise().getCruiseId())
                .taskCode(task.getTaskCode())
                .eventIdentity(task.getEventIdentity())
                .targetType(task.getTargetType())
                .targetId(task.getTargetId())
                .category(task.getCategory())
                .title(task.getTitle())
                .description(task.getDescription())
                .status(task.getStatus())
                .severity(task.getSeverity())
                .assignedToUserId(
                        task.getAssignedTo() != null ? task.getAssignedTo().getUserId() : null)
                .assignedToUsername(
                        task.getAssignedTo() != null ? task.getAssignedTo().getUsername() : null)
                .resolvedByUserId(
                        task.getResolvedBy() != null ? task.getResolvedBy().getUserId() : null)
                .resolvedByUsername(
                        task.getResolvedBy() != null ? task.getResolvedBy().getUsername() : null)
                .resolvedAt(task.getResolvedAt())
                .evidence(task.getEvidence())
                .resolutionNotes(task.getResolutionNotes())
                .revision(task.getRevision())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .build();
    }
}
