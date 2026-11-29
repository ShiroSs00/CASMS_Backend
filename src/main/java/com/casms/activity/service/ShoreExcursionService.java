package com.casms.activity.service;

import com.casms.common.exception.BusinessException;

import com.casms.activity.dto.request.ShoreExcursionRequest;
import com.casms.activity.dto.response.ShoreExcursionResponse;
import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.RegistrationStatus;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.RegistrationRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.activity.repository.SupplierRepository;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.entity.Destination;
import com.casms.ship.repository.CruiseStopRepository;
import com.casms.ship.repository.DestinationRepository;
import com.casms.ship.repository.PortRepository;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class ShoreExcursionService {

    private final ShoreExcursionRepository excursionRepository;
    private final RegistrationRepository registrationRepository;
    private final SupplierRepository supplierRepository;
    private final CruiseStopRepository cruiseStopRepository;
    private final DestinationRepository destinationRepository;
    private final PortRepository portRepository;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final AssignedOnboardWorkScope onboardWorkScope;

    private static final List<RegistrationStatus> CAPACITY_STATUSES =
            List.of(
                    RegistrationStatus.CONFIRMED,
                    RegistrationStatus.PENDING,
                    RegistrationStatus.COMPLETED);

    private static final List<ShoreExcursionStatus> SCHEDULE_STATUSES =
            List.of(
                    ShoreExcursionStatus.PLANNED,
                    ShoreExcursionStatus.OPEN,
                    ShoreExcursionStatus.FULL,
                    ShoreExcursionStatus.CLOSED,
                    ShoreExcursionStatus.IN_PROGRESS);

    // ==================== CRUD ====================

    public ShoreExcursion createDefinition(
            String name, UUID supplierId, String meetingPoint, UUID destinationId) {
        var supplier = supplierRepository.findById(supplierId)
                .orElseThrow(() -> new EntityNotFoundException("Supplier not found"));
        if (supplier.getStatus() != SupplierStatus.ACTIVE
                || supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED) {
            throw new IllegalStateException("Supplier must be active and verified");
        }
        Destination destination = requireActiveDestination(destinationId);
        var excursion = new ShoreExcursion();
        excursion.setExcursionCode(businessCodeGenerator.next("EX"));
        excursion.setExcursionName(name.trim());
        excursion.setSupplier(supplier);
        excursion.setMeetingPoint(meetingPoint.trim());
        excursion.setDestination(destination);
        excursion.setStatus(ShoreExcursionStatus.PLANNED);
        return excursionRepository.save(excursion);
    }

    public ShoreExcursion linkDefinitionDestination(UUID id, UUID destinationId) {
        ShoreExcursion excursion = excursionRepository.lockById(id)
                .filter(e -> e.getCruiseStop() == null && e.getStatus() == ShoreExcursionStatus.PLANNED)
                .orElseThrow(() -> new EntityNotFoundException("Excursion definition not found: " + id));
        if (excursion.getDestination() != null) {
            if (excursion.getDestination().getDestinationId().equals(destinationId)) {
                return excursion;
            }
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "EXCURSION_DEFINITION_DESTINATION_ALREADY_SET",
                    "The excursion definition is already linked to a destination");
        }
        excursion.setDestination(requireActiveDestination(destinationId));
        return excursionRepository.save(excursion);
    }
    public ShoreExcursionResponse create(ShoreExcursionRequest request) {
        ShoreExcursion excursion = new ShoreExcursion();
        excursion.setExcursionCode(businessCodeGenerator.next("EX"));
        applyRequest(excursion, request);

        excursion.setStatus(ShoreExcursionStatus.PLANNED);
        excursion.setCancellationReason(null);

        validateExcursion(excursion, null);
        requireActivitySlot(excursion);

        ShoreExcursion saved = excursionRepository.save(excursion);
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<ShoreExcursionResponse> list(
            UUID cruiseStopId, UUID supplierId, ShoreExcursionStatus status) {
        List<ShoreExcursion> excursions;

        if (cruiseStopId != null) {
            excursions = excursionRepository.findByCruiseStop_CruiseStopId(cruiseStopId);
        } else if (supplierId != null) {
            excursions = excursionRepository.findBySupplier_SupplierId(supplierId);
        } else if (status != null) {
            excursions = excursionRepository.findByStatus(status);
        } else {
            excursions = excursionRepository.findAll();
        }

        return excursions.stream()
                .filter(e -> !AssignedOnboardWorkScope.restricted() || onboardWorkScope.excursion(e.getShoreExcursionId()))
                .filter(e -> e.getCruiseStop()!=null)
                .filter(e -> supplierId == null
                        || e.getSupplier().getSupplierId().equals(supplierId))
                .filter(e -> status == null || e.getStatus() == status)
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ShoreExcursionResponse detail(UUID id) {
        return toResponse(getById(id));
    }

    public ShoreExcursionResponse update(UUID id, ShoreExcursionRequest request) {
        ShoreExcursion excursion =
                excursionRepository
                        .lockById(id)
                        .orElseThrow(
                                () -> new EntityNotFoundException("Excursion not found: " + id));

        if (excursion.getStatus() != ShoreExcursionStatus.PLANNED
                && excursion.getStatus() != ShoreExcursionStatus.OPEN
                && excursion.getStatus() != ShoreExcursionStatus.FULL
                && excursion.getStatus() != ShoreExcursionStatus.CLOSED) {
            throw new IllegalStateException(
                    "Excursion cannot be edited in status " + excursion.getStatus());
        }

        long allocated = countRegisteredParticipants(id);
        if (request.maximumCapacity() != null && request.maximumCapacity() < allocated)
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "CAPACITY_BELOW_ALLOCATED",
                    "Excursion capacity cannot be below reserved participants",
                    java.util.Map.of(
                            "fieldPath", "maximumCapacity", "allocatedParticipants", allocated));
        Instant previousStart = excursion.getStartTime();
        Instant previousReturn = excursion.getPlannedReturnTime();
        CruiseStop previousStop = excursion.getCruiseStop();
        applyRequest(excursion, request);
        validateExcursion(excursion, id);
        if (!java.util.Objects.equals(previousStart, excursion.getStartTime())
                || !java.util.Objects.equals(previousReturn, excursion.getPlannedReturnTime())
                || !java.util.Objects.equals(previousStop, excursion.getCruiseStop())) {
            requireActivitySlot(excursion);
        }

        // Chỉ tự cập nhật sức chứa; không tự mở lại excursion đã CLOSED.
        refreshCapacityStatus(excursion);

        return toResponse(excursionRepository.save(excursion));
    }

    public void deleteDraft(UUID id) {
        ShoreExcursion excursion = getById(id);

        if (excursion.getStatus() != ShoreExcursionStatus.PLANNED) {
            throw new IllegalStateException("Only PLANNED excursions can be deleted.");
        }

        if (registrationRepository.existsByShoreExcursion_ShoreExcursionId(id)) {
            throw new IllegalStateException("Cannot delete an excursion with registrations.");
        }

        excursionRepository.delete(excursion);
    }

    /**
     * Commercial configuration keeps the source occurrence, supplier, threshold and timing
     * unchanged.
     */
    public ShoreExcursionResponse updateCommercial(
            UUID id, Integer maximumCapacity, BigDecimal price, String currencyCode) {
        String normalizedCurrency = requireSupportedCurrency(currencyCode);
        ShoreExcursion excursion =
                excursionRepository
                        .lockById(id)
                        .orElseThrow(
                                () -> new EntityNotFoundException("Excursion not found: " + id));
        if (!List.of(
                        ShoreExcursionStatus.PLANNED,
                        ShoreExcursionStatus.OPEN,
                        ShoreExcursionStatus.FULL,
                        ShoreExcursionStatus.CLOSED)
                .contains(excursion.getStatus()))
            throw new IllegalStateException(
                    "Excursion cannot be commercially edited in its current status");
        long allocated = countRegisteredParticipants(id);
        if (maximumCapacity == null
                || maximumCapacity < 1
                || price == null
                || price.signum() < 0
                || currencyCode == null
                || !currencyCode.matches("[A-Z]{3}"))
            throw new com.casms.common.exception.BusinessException(
                    "PROGRAM_PRICE_REQUIRED",
                    "Explicit capacity, nonnegative price and currency required");
        if (maximumCapacity < allocated)
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "CAPACITY_BELOW_ALLOCATED",
                    "Excursion capacity cannot be below reserved participants",
                    java.util.Map.of(
                            "fieldPath", "maximumCapacity", "allocatedParticipants", allocated));
        excursion.setMaximumCapacity(maximumCapacity);
        excursion.setPrice(price);
        excursion.setCurrencyCode(normalizedCurrency);
        validateExcursion(excursion, id);
        refreshCapacityStatus(excursion);
        return toResponse(excursionRepository.save(excursion));
    }

    // ==================== VALIDATION ====================

    public void validateExcursion(UUID id) {
        ShoreExcursion excursion = getById(id);
        validateExcursion(excursion, id);
    }

    private void validateExcursion(ShoreExcursion excursion, UUID excludeId) {
        if (excursion.getCruiseStop() == null
                || excursion.getCruiseStop().getCruiseStopId() == null) {
            throw new IllegalArgumentException("Cruise stop is required.");
        }

        if (excursion.getDestination() == null
                || excursion.getDestination().getDestinationId() == null) {
            throw new IllegalArgumentException("Excursion destination is required.");
        }

        if (excursion.getSupplier() == null || excursion.getSupplier().getSupplierId() == null) {
            throw new IllegalArgumentException("Supplier is required.");
        }

        if (excursion.getExcursionName() == null || excursion.getExcursionName().isBlank()) {
            throw new IllegalArgumentException("Excursion name is required.");
        }

        if (excursion.getStartTime() == null || excursion.getPlannedReturnTime() == null) {
            throw new IllegalArgumentException("Excursion times are required.");
        }

        if (excursion.getMeetingPoint() == null || excursion.getMeetingPoint().isBlank()) {
            throw new IllegalArgumentException("Meeting point is required.");
        }

        if (excursion.getMaximumCapacity() == null || excursion.getMaximumCapacity() <= 0) {
            throw new IllegalArgumentException("Maximum capacity must be greater than zero.");
        }

        if (excursion.getMinimumParticipants() != null
                && (excursion.getMinimumParticipants() < 1
                        || excursion.getMinimumParticipants() > excursion.getMaximumCapacity())) {
            throw new IllegalArgumentException(
                    "Minimum participants must be between 1 " + "and maximum capacity.");
        }

        if (!excursion.getPlannedReturnTime().isAfter(excursion.getStartTime())) {
            throw new IllegalArgumentException("Return time must be after start time.");
        }

        validateSupplier(excursion.getSupplier().getSupplierId());
        validateDestination(excursion);
        validateSchedule(excursion, excludeId);
        validateReturnTime(excursion);
        validateUniqueCode(excursion, excludeId);
    }

    private void validateSupplier(UUID supplierId) {
        Supplier supplier =
                supplierRepository
                        .findById(supplierId)
                        .orElseThrow(
                                () ->
                                        new EntityNotFoundException(
                                                "Supplier not found: " + supplierId));

        if (supplier.getStatus() != SupplierStatus.ACTIVE) {
            throw new IllegalStateException("Supplier is not active.");
        }

        if (supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED) {
            throw new IllegalStateException("Supplier must be verified before use.");
        }
    }

    /** Destination is the tour subject; the port is only the access point for its cruise call. */
    private void validateDestination(ShoreExcursion excursion) {
        CruiseStop stop = cruiseStopRepository.findById(excursion.getCruiseStop().getCruiseStopId())
                .orElseThrow(() -> new EntityNotFoundException("Cruise stop not found."));
        UUID destinationId = excursion.getDestination().getDestinationId();
        requireActiveDestination(destinationId);
        if (stop.getPort() == null || !portRepository.servesActiveDestination(
                stop.getPort().getPortId(), destinationId)) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DESTINATION_NOT_SERVED",
                    "The selected destination is not served from this port call");
        }
        boolean noExplicitStopDestinations =
                stop.getDestination() == null
                        && (stop.getVisits() == null || stop.getVisits().isEmpty());
        boolean matchesPortPrimaryDestination =
                noExplicitStopDestinations
                        && stop.getPort() != null
                        && stop.getPort().getDestination() != null
                        && destinationId.equals(stop.getPort().getDestination().getDestinationId());
        boolean plannedForStop =
                matchesPortPrimaryDestination
                        || (stop.getDestination() != null
                                && destinationId.equals(stop.getDestination().getDestinationId()))
                        || (stop.getVisits() != null
                                && stop.getVisits().stream()
                                        .anyMatch(
                                                v ->
                                                        v.getDestination() != null
                                                                && destinationId.equals(
                                                                        v.getDestination()
                                                                                .getDestinationId())));
        if (!plannedForStop) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DESTINATION_NOT_PLANNED",
                    "The destination must be planned for this exact port call");
        }
    }

    private Destination requireActiveDestination(UUID destinationId) {
        Destination destination = destinationRepository.findById(destinationId)
                .orElseThrow(() -> new EntityNotFoundException("Destination not found: " + destinationId));
        if (destination.getStatus() != com.casms.ship.enums.DestinationStatus.ACTIVE) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DESTINATION_INACTIVE", "Excursion destination must be active");
        }
        return destination;
    }

    private void requireActivitySlot(ShoreExcursion excursion) {
        CruiseStop call = excursion.getCruiseStop();
        Instant disembarkation = call.validDisembarkationStart();
        var parent = call.getItinerary() == null ? null : call.getItinerary().getCruise();
        boolean finalPort = parent != null && cruiseStopRepository.findFirstByItineraryCruiseCruiseIdOrderByStopOrderDesc(parent.getCruiseId())
                .filter(last -> java.util.Objects.equals(last.getCruiseStopId(), call.getCruiseStopId()))
                .filter(last -> parent.getReturnPort() != null && java.util.Objects.equals(last.getPort().getPortId(), parent.getReturnPort().getPortId())).isPresent();
        if (finalPort && disembarkation == null)
            throw new BusinessException("DISEMBARKATION_PLAN_REQUIRED", "Cần nhập giờ trả khách trước khi thêm tour.");
        com.casms.ship.service.ActivityTimingPolicy.requireShoreExcursionBeforeDisembarkation(
                call.getPlannedArrival(), disembarkation);
        Instant cutoff = call.getAllAboardTime() != null ? call.getAllAboardTime() : call.getPlannedDeparture();
        var cruise = call.getItinerary() == null ? null : call.getItinerary().getCruise();
        if (disembarkation != null && cruise != null && cruise.getReturnDatetime() != null) {
            cutoff = cruise.getReturnDatetime();
        }
        com.casms.ship.service.ActivityTimingPolicy.requireNewSlot(
                excursion.getStartTime(), excursion.getPlannedReturnTime(), cutoff, Instant.now());
    }

    private void validateSchedule(ShoreExcursion excursion, UUID excludeId) {
        CruiseStop stop =
                cruiseStopRepository
                        .findByIdForUpdate(excursion.getCruiseStop().getCruiseStopId())
                        .orElseThrow(() -> new EntityNotFoundException("Cruise stop not found."));

        if (excursion.getStartTime().isBefore(stop.getPlannedArrival())) {
            throw new IllegalArgumentException(
                    "Excursion cannot start before cruise stop arrival.");
        }

        Instant latestReturn =
                stop.getAllAboardTime() != null
                        ? stop.getAllAboardTime()
                        : stop.getPlannedDeparture();

        Instant disembarkation = stop.validDisembarkationStart();
        if (disembarkation != null && excursion.getPlannedReturnTime().isAfter(disembarkation)) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DISEMBARKATION_OVERLAP",
                    "Tour bờ phải kết thúc trước hoặc đúng giờ bắt đầu trả khách.");
        }

        if (excursion.getPlannedReturnTime().isAfter(latestReturn)) {
            throw new IllegalArgumentException(
                    "Excursion must return before all-aboard/departure time.");
        }

        // Independent shore programs may run concurrently at the same port call.

        if (stop.getTenderTransferMinutes() != null && stop.getTenderTransferMinutes() > 0) {
            Instant earliestStart =
                    stop.getPlannedArrival().plusSeconds(stop.getTenderTransferMinutes() * 60L);

            if (excursion.getStartTime().isBefore(earliestStart)) {
                throw new IllegalArgumentException(
                        "Excursion starts too soon after arrival " + "for tender transfer.");
            }
        }
    }

    private void validateReturnTime(ShoreExcursion excursion) {
        CruiseStop stop = excursion.getCruiseStop();

        Instant deadline =
                stop.getAllAboardTime() != null
                        ? stop.getAllAboardTime()
                        : stop.getPlannedDeparture();

        if (!excursion.getPlannedReturnTime().isBefore(deadline)) {
            throw new IllegalArgumentException(
                    "Planned return time must be before all-aboard time.");
        }
    }

    private void validateUniqueCode(ShoreExcursion excursion, UUID excludeId) {
        String code = excursion.getExcursionCode();

        if (code == null || code.isBlank()) {
            return;
        }

        UUID stopId = excursion.getCruiseStop().getCruiseStopId();

        boolean exists =
                excludeId == null
                        ? excursionRepository
                                .existsByExcursionCodeIgnoreCaseAndCruiseStop_CruiseStopId(
                                        code, stopId)
                        : excursionRepository
                                .existsByExcursionCodeIgnoreCaseAndCruiseStop_CruiseStopIdAndShoreExcursionIdNot(
                                        code, stopId, excludeId);

        if (exists) {
            throw new IllegalStateException("Excursion code already exists at this cruise stop.");
        }
    }

    // ==================== CAPACITY ====================

    @Transactional(readOnly = true)
    public ShoreExcursionResponse checkAvailability(UUID id, int requestedParticipants) {
        if (requestedParticipants <= 0) {
            throw new IllegalArgumentException("Requested participants must be greater than zero.");
        }

        ShoreExcursion excursion = getById(id);
        long registered = countRegisteredParticipants(id);
        long available = excursion.getMaximumCapacity() == null
                ? 0 : Math.max(0, excursion.getMaximumCapacity() - registered);

        if (excursion.getStatus() != ShoreExcursionStatus.OPEN
                || requestedParticipants > available) {
            throw new IllegalStateException(
                    "Excursion is unavailable or has insufficient capacity. "
                            + "Available capacity: "
                            + Math.max(0, available));
        }

        return toResponse(excursion);
    }

    public ShoreExcursionResponse refreshCapacity(UUID id) {
        ShoreExcursion excursion = getById(id);
        refreshCapacityStatus(excursion);
        return toResponse(excursionRepository.save(excursion));
    }

    private void refreshCapacityStatus(ShoreExcursion excursion) {
        if (excursion.getStatus() != ShoreExcursionStatus.OPEN
                && excursion.getStatus() != ShoreExcursionStatus.FULL) {
            return;
        }

        long registered = countRegisteredParticipants(excursion.getShoreExcursionId());

        if (registered >= excursion.getMaximumCapacity()) {
            excursion.setStatus(ShoreExcursionStatus.FULL);
        } else if (excursion.getStatus() == ShoreExcursionStatus.FULL) {
            excursion.setStatus(ShoreExcursionStatus.OPEN);
        }
    }

    private long countRegisteredParticipants(UUID excursionId) {
        Long total = registrationRepository.sumParticipants(excursionId, CAPACITY_STATUSES);

        return total == null ? 0 : total;
    }

    // ==================== LIFECYCLE ====================

    public ShoreExcursionResponse confirm(UUID id) {
        ShoreExcursion excursion = getById(id);

        requireStatus(excursion, ShoreExcursionStatus.PLANNED);
        validateExcursion(excursion, id);

        excursion.setStatus(ShoreExcursionStatus.OPEN);
        refreshCapacityStatus(excursion);

        return toResponse(excursionRepository.save(excursion));
    }

    public ShoreExcursionResponse close(UUID id) {
        ShoreExcursion excursion = getById(id);

        if (excursion.getStatus() != ShoreExcursionStatus.OPEN
                && excursion.getStatus() != ShoreExcursionStatus.FULL) {
            throw new IllegalStateException("Only OPEN or FULL excursions can be closed.");
        }

        excursion.setStatus(ShoreExcursionStatus.CLOSED);
        return toResponse(excursionRepository.save(excursion));
    }

    public ShoreExcursionResponse reopen(UUID id) {
        ShoreExcursion excursion = getById(id);

        if (excursion.getStatus() != ShoreExcursionStatus.CLOSED) {
            throw new IllegalStateException("Only CLOSED excursions can be reopened.");
        }

        excursion.setStatus(ShoreExcursionStatus.OPEN);
        refreshCapacityStatus(excursion);
        return toResponse(excursionRepository.save(excursion));
    }

    public ShoreExcursionResponse start(UUID id) {
        ShoreExcursion excursion = getById(id);

        if (excursion.getStatus() != ShoreExcursionStatus.OPEN
                && excursion.getStatus() != ShoreExcursionStatus.FULL
                && excursion.getStatus() != ShoreExcursionStatus.CLOSED) {
            throw new IllegalStateException("Only OPEN, FULL, or CLOSED excursions can start.");
        }

        Instant now = Instant.now();

        if (now.isBefore(excursion.getStartTime())
                || !now.isBefore(excursion.getPlannedReturnTime())) {
            throw new IllegalStateException("Current time is outside the excursion time window.");
        }

        excursion.setStatus(ShoreExcursionStatus.IN_PROGRESS);
        return toResponse(excursionRepository.save(excursion));
    }

    public ShoreExcursionResponse complete(UUID id) {
        ShoreExcursion excursion = getById(id);
        requireStatus(excursion, ShoreExcursionStatus.IN_PROGRESS);

        excursion.setStatus(ShoreExcursionStatus.COMPLETED);
        return toResponse(excursionRepository.save(excursion));
    }

    public ShoreExcursionResponse cancel(UUID id, String reason) {
        ShoreExcursion excursion = getById(id);

        if (excursion.getStatus() == ShoreExcursionStatus.COMPLETED
                || excursion.getStatus() == ShoreExcursionStatus.CANCELLED) {
            throw new IllegalStateException(
                    "Completed or cancelled excursion cannot be cancelled.");
        }

        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Cancellation reason is required.");
        }

        excursion.setStatus(ShoreExcursionStatus.CANCELLED);
        excursion.setCancellationReason(reason.trim());

        // Cascade cancel active registrations for this excursion (CASMS-EXCURSION-001)
        List<com.casms.activity.entity.Registration> activeRegs =
                registrationRepository.findByShoreExcursion_ShoreExcursionId(id);
        if (activeRegs != null) {
            for (com.casms.activity.entity.Registration reg : activeRegs) {
                if (reg.getStatus() == RegistrationStatus.PENDING
                        || reg.getStatus() == RegistrationStatus.CONFIRMED) {
                    reg.setStatus(RegistrationStatus.CANCELLED);
                    registrationRepository.save(reg);
                }
            }
        }

        return toResponse(excursionRepository.save(excursion));
    }

    // ==================== HELPERS ====================

    private void applyRequest(ShoreExcursion excursion, ShoreExcursionRequest request) {
        CruiseStop stop =
                cruiseStopRepository
                        .findById(request.cruiseStopId())
                        .orElseThrow(() -> new EntityNotFoundException("Cruise stop not found."));

        Supplier supplier =
                supplierRepository
                        .findById(request.supplierId())
                        .orElseThrow(() -> new EntityNotFoundException("Supplier not found."));
        Destination destination = resolveExcursionDestination(stop, request.destinationId());

        String normalizedCurrency = requireSupportedCurrency(request.currencyCode());
        excursion.setCruiseStop(stop);
        excursion.setPort(stop.getPort());
        excursion.setDestination(destination);
        excursion.setSupplier(supplier);
        excursion.setExcursionName(request.excursionName().trim());
        excursion.setStartTime(request.startTime());
        excursion.setPlannedReturnTime(request.plannedReturnTime());
        excursion.setMeetingPoint(request.meetingPoint().trim());
        excursion.setMinimumParticipants(
                request.minimumParticipants() == null ? 1 : request.minimumParticipants());
        excursion.setMaximumCapacity(request.maximumCapacity());
        if (request.requiredStaffCount() != null) {
            excursion.setRequiredStaffCount(request.requiredStaffCount());
        } else if (excursion.getRequiredStaffCount() == null || excursion.getRequiredStaffCount() < 1) {
            excursion.setRequiredStaffCount(1);
        }
        excursion.setPrice(request.price() == null ? BigDecimal.ZERO : request.price());
        excursion.setCurrencyCode(normalizedCurrency);
    }

    private Destination resolveExcursionDestination(CruiseStop stop, UUID requestedDestinationId) {
        if (requestedDestinationId != null) {
            return destinationRepository
                    .findById(requestedDestinationId)
                    .orElseThrow(() -> new EntityNotFoundException("Destination not found."));
        }
        if (stop.getDestination() != null) {
            return stop.getDestination();
        }
        if (stop.getVisits() != null) {
            for (var visit : stop.getVisits()) {
                if (visit != null && visit.getDestination() != null) {
                    return visit.getDestination();
                }
            }
        }
        if (stop.getPort() != null && stop.getPort().getDestination() != null) {
            return stop.getPort().getDestination();
        }
        throw new com.casms.common.exception.BusinessException(
                org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                "DESTINATION_REQUIRED",
                "Điểm dừng chưa được gắn điểm đến hoạt động. Vui lòng chọn điểm đến hoặc cập nhật lịch trình.");
    }

    private String requireSupportedCurrency(String currencyCode) {
        String normalized =
                (currencyCode == null || currencyCode.isBlank())
                        ? "VND"
                        : currencyCode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!"VND".equals(normalized) && !"USD".equals(normalized)) {
            throw new com.casms.common.exception.BusinessException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "UNSUPPORTED_CURRENCY",
                    "Chỉ hỗ trợ đơn vị tiền tệ VND hoặc USD cho chuyến tham quan.");
        }
        return normalized;
    }

    private ShoreExcursion getById(UUID id) {
        if (AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireExcursion(id);
        return excursionRepository
                .findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Shore excursion not found: " + id));
    }

    private ShoreExcursionResponse toResponse(ShoreExcursion excursion) {
        return ShoreExcursionResponse.from(
                excursion, countRegisteredParticipants(excursion.getShoreExcursionId()));
    }

    private void requireStatus(ShoreExcursion excursion, ShoreExcursionStatus expected) {
        if (excursion.getStatus() != expected) {
            throw new IllegalStateException(
                    "Expected status " + expected + ", actual status " + excursion.getStatus());
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
