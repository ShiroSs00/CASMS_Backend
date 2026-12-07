package com.casms.activity.service;

import com.casms.common.exception.BusinessException;

import com.casms.activity.dto.request.ShoreExcursionRequest;
import com.casms.activity.dto.request.ShoreExcursionDefinitionRequest;
import com.casms.activity.dto.request.ScheduleShoreExcursionRequest;
import com.casms.activity.dto.response.ShoreExcursionResponse;
import com.casms.activity.dto.response.ShoreExcursionDefinitionResponse;
import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.entity.Supplier;
import com.casms.activity.enums.RegistrationStatus;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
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

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.casms.activity.entity.Registration;
import com.casms.ship.enums.DestinationStatus;
import com.casms.ship.enums.CruiseStopStatus;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.service.ActivityTimingPolicy;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class ShoreExcursionService {

    private final ShoreExcursionRepository excursionRepository;
    private final RegistrationRepository registrationRepository;
    private final SupplierRepository supplierRepository;
    private final CruiseStopRepository cruiseStopRepository;
    private final DestinationRepository destinationRepository;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final AssignedOnboardWorkScope onboardWorkScope;
    private final JdbcTemplate jdbcTemplate;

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

    @Transactional(readOnly = true)
    public Page<ShoreExcursionDefinitionResponse> listDefinitions(
            UUID destinationId, UUID portId, UUID supplierId,
            ShoreExcursionDefinitionStatus status, String keyword, Pageable pageable) {
        Page<ShoreExcursion> matches = excursionRepository.findDefinitions(destinationId, portId, supplierId,
                        status == null ? null : status.name(),
                        keyword == null || keyword.isBlank() ? null : keyword.trim(), pageable);
        if (matches.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, matches.getTotalElements());
        }

        List<UUID> ids = matches.getContent().stream().map(ShoreExcursion::getShoreExcursionId).toList();
        Map<UUID, ShoreExcursion> referenced = excursionRepository.findDefinitionsWithReferences(ids).stream()
                .collect(Collectors.toMap(ShoreExcursion::getShoreExcursionId, Function.identity()));
        Map<UUID, DefinitionPlanningMeta> planningMeta = loadDefinitionPlanningMeta(ids);
        List<ShoreExcursionDefinitionResponse> content = ids.stream()
                .map(referenced::get)
                .map(row -> toDefinitionResponse(row, planningMeta.get(row.getShoreExcursionId())))
                .toList();
        return new PageImpl<>(content, pageable, matches.getTotalElements());
    }

    @Transactional(readOnly = true)
    public ShoreExcursionDefinitionResponse getDefinition(UUID id) {
        ShoreExcursion row = requireDefinition(id);
        Map<UUID, DefinitionPlanningMeta> planningMeta = loadDefinitionPlanningMeta(List.of(id));
        return toDefinitionResponse(row, planningMeta.get(id));
    }

    private record DefinitionPlanningMeta(
            boolean hasPlanEvidence, Integer returnBufferMinutes, boolean hasActivePortAccess, boolean hasActiveContract) {}

    private Map<UUID, DefinitionPlanningMeta> loadDefinitionPlanningMeta(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        String sql = """
                SELECT se.shore_excursion_id,
                       EXISTS (
                           SELECT 1 FROM public."MasterDataSourceEvidence" e
                           WHERE e.entity_kind = 'PLAN_SHORE'
                             AND e.entity_code = se.excursion_code
                             AND e.source_kind IN ('ESTIMATE', 'VERIFIED')
                       ) AS has_plan_evidence,
                       t.return_buffer_minutes,
                       EXISTS (
                           SELECT 1 FROM public."PortDestinationAccess" pda
                           WHERE pda.destination_id = se.destination_id
                       ) AS has_active_port_access,
                       EXISTS (
                           SELECT 1 FROM public."SupplierContractOffering" o
                           JOIN public."SupplierContract" c ON c.contract_id = o.contract_id
                           WHERE o.excursion_id = se.shore_excursion_id
                             AND c.status = 'ACTIVE'
                       ) AS has_active_contract
                FROM public."ShoreExcursion" se
                LEFT JOIN public."ShoreExcursionScheduleTemplate" t
                    ON t.shore_excursion_id = se.shore_excursion_id
                WHERE se.shore_excursion_id IN (%s)
                """.formatted(placeholders);
        Map<UUID, DefinitionPlanningMeta> out = new HashMap<>();
        jdbcTemplate.query(sql, rs -> {
            UUID id = rs.getObject("shore_excursion_id", UUID.class);
            boolean hasEvidence = rs.getBoolean("has_plan_evidence");
            Integer buffer = (Integer) rs.getObject("return_buffer_minutes");
            boolean hasPortAccess = rs.getBoolean("has_active_port_access");
            boolean hasActiveContract = rs.getBoolean("has_active_contract");
            out.put(id, new DefinitionPlanningMeta(hasEvidence, buffer, hasPortAccess, hasActiveContract));
        }, ids.toArray());
        return out;
    }

    private ShoreExcursionDefinitionResponse toDefinitionResponse(ShoreExcursion row, DefinitionPlanningMeta meta) {
        boolean activeDef = row.getDefinitionStatus() == ShoreExcursionDefinitionStatus.ACTIVE;
        boolean verifiedSupplier = row.getSupplier() != null
                && row.getSupplier().getStatus() == SupplierStatus.ACTIVE
                && row.getSupplier().getVerificationStatus() == SupplierVerificationStatus.VERIFIED;
        boolean hasFields = row.getDestination() != null
                && row.getEstimatedDurationMinutes() != null && row.getEstimatedDurationMinutes() > 0
                && row.getMaximumCapacity() != null && row.getMaximumCapacity() > 0
                && row.getPrice() != null && row.getPrice().compareTo(BigDecimal.ZERO) > 0;
        boolean hasActivePort = meta != null && meta.hasActivePortAccess();
        boolean hasActiveContract = meta != null && meta.hasActiveContract();
        boolean hasTemplate = meta != null && meta.returnBufferMinutes() != null;
        boolean hasPlanEvidence = meta != null && meta.hasPlanEvidence();

        boolean operationalReady = activeDef && verifiedSupplier && hasFields && hasActivePort && hasActiveContract;
        boolean planningReady = operationalReady || (hasPlanEvidence && hasFields && hasActivePort && hasTemplate);
        String dataOrigin = operationalReady ? "VERIFIED" : (planningReady ? "ESTIMATE" : "UNVERIFIED");

        List<String> blockers = new ArrayList<>();
        if (!activeDef) blockers.add("DEFINITION_NOT_ACTIVE");
        if (!verifiedSupplier) blockers.add("SUPPLIER_NOT_VERIFIED");
        if (!hasActivePort) blockers.add("PORT_DESTINATION_ACCESS_MISSING");
        if (!hasActiveContract) blockers.add("ACTIVE_CONTRACT_MISSING");
        if (!hasFields) blockers.add("DEFINITION_FIELDS_INCOMPLETE");

        return ShoreExcursionDefinitionResponse.from(
                row,
                meta == null ? null : meta.returnBufferMinutes(),
                planningReady,
                operationalReady,
                dataOrigin,
                blockers);
    }

    public ShoreExcursionDefinitionResponse createDefinition(ShoreExcursionDefinitionRequest request) {
        ShoreExcursion row = new ShoreExcursion();
        row.setExcursionCode(businessCodeGenerator.next("EX"));
        applyDefinition(row, request);
        row.setStatus(ShoreExcursionStatus.PLANNED);
        row.setDefinitionStatus(request.status() == null
                ? ShoreExcursionDefinitionStatus.DRAFT : request.status());
        return ShoreExcursionDefinitionResponse.from(excursionRepository.save(row));
    }

    public ShoreExcursionDefinitionResponse updateDefinition(UUID id, ShoreExcursionDefinitionRequest request) {
        ShoreExcursion row = excursionRepository.lockById(id)
                .filter(e -> e.getCruiseStop() == null && e.getSourceDefinition() == null)
                .orElseThrow(() -> new EntityNotFoundException("Shore excursion definition not found: " + id));
        applyDefinition(row, request);
        if (request.status() != null) row.setDefinitionStatus(request.status());
        return ShoreExcursionDefinitionResponse.from(excursionRepository.save(row));
    }

    public ShoreExcursionDefinitionResponse changeDefinitionStatus(UUID id, ShoreExcursionDefinitionStatus status) {
        ShoreExcursion row = excursionRepository.lockById(id)
                .filter(e -> e.getCruiseStop() == null && e.getSourceDefinition() == null)
                .orElseThrow(() -> new EntityNotFoundException("Shore excursion definition not found: " + id));
        row.setDefinitionStatus(status);
        return ShoreExcursionDefinitionResponse.from(excursionRepository.save(row));
    }

    public ShoreExcursionResponse createFromDefinition(ScheduleShoreExcursionRequest request) {
        ShoreExcursion definition = excursionRepository.lockSelectableDefinition(request.definitionId())
                .orElseThrow(() -> unavailableDefinition(request.definitionId()));
        ShoreExcursionRequest scheduled = new ShoreExcursionRequest(
                request.cruiseStopId(), definition.getDestination().getDestinationId(),
                definition.getSupplier().getSupplierId(), definition.getExcursionName(),
                request.startTime(), request.plannedReturnTime(), request.meetingPoint(),
                request.minimumParticipants() == null ? defaultValue(definition.getMinimumParticipants(), 1)
                        : request.minimumParticipants(),
                request.maximumCapacity() == null ? definition.getMaximumCapacity() : request.maximumCapacity(),
                request.price() == null ? definition.getPrice() : request.price(),
                request.currencyCode() == null ? definition.getCurrencyCode() : request.currencyCode(),
                request.requiredStaffCount() == null ? defaultValue(definition.getRequiredStaffCount(), 1)
                        : request.requiredStaffCount());
        ActivityTimingPolicy.requireEstimatedExcursionDuration(definition.getEstimatedDurationMinutes(),
                scheduled.startTime(), scheduled.plannedReturnTime());
        if (scheduled.maximumCapacity() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_CAPACITY_REQUIRED", "Cần nhập sức chứa thực tế hoặc cấu hình sức chứa mặc định trong danh mục.");
        }
        if (scheduled.price() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_PRICE_REQUIRED", "Cần nhập giá áp dụng hoặc cấu hình giá tham chiếu trong danh mục.");
        }
        ShoreExcursionResponse created = create(scheduled);
        ShoreExcursion row = excursionRepository.lockById(created.shoreExcursionId()).orElseThrow();
        row.setSourceDefinition(definition);
        row.setDescription(definition.getDescription());
        row.setEstimatedDurationMinutes(definition.getEstimatedDurationMinutes());
        row.setNotes(definition.getNotes());
        return toResponse(excursionRepository.save(row));
    }

    private BusinessException unavailableDefinition(UUID definitionId) {
        ShoreExcursion definition = requireDefinition(definitionId);
        if (definition.getDefinitionStatus() != ShoreExcursionDefinitionStatus.ACTIVE
                || definition.getStatus() != ShoreExcursionStatus.PLANNED) {
            return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DEFINITION_INACTIVE", "Chỉ danh mục tour đang ACTIVE mới được bố trí.");
        }
        if (definition.getDestination() == null) {
            return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DESTINATION_REQUIRED", "Danh mục tour chưa được gắn địa điểm.");
        }
        return new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                "EXCURSION_DEFINITION_NOT_SELECTABLE",
                "Danh mục tour phải có địa điểm, nhà cung cấp đủ điều kiện.");
    }

    private int defaultValue(Integer value, int fallback) { return value == null ? fallback : value; }

    private ShoreExcursion requireDefinition(UUID id) {
        return excursionRepository.findDefinitionById(id)
                .orElseThrow(() -> new EntityNotFoundException("Shore excursion definition not found: " + id));
    }

    private void applyDefinition(ShoreExcursion row, ShoreExcursionDefinitionRequest request) {
        Supplier supplier = supplierRepository.findById(request.supplierId())
                .orElseThrow(() -> new EntityNotFoundException("Supplier not found: " + request.supplierId()));
        Destination destination = requireActiveDestination(request.destinationId());
        if (request.defaultMinimumParticipants() != null && request.defaultMaximumCapacity() != null
                && request.defaultMinimumParticipants() > request.defaultMaximumCapacity()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_MINIMUM_EXCEEDS_CAPACITY", "Số khách tối thiểu không được vượt sức chứa mặc định.");
        }
        if (request.defaultPrice() != null && request.currencyCode() == null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_CURRENCY_REQUIRED", "Cần khai báo currencyCode khi có giá tham chiếu.");
        }
        row.setExcursionName(request.excursionName().trim());
        row.setDescription(request.description());
        row.setDestination(destination);
        row.setSupplier(supplier);
        row.setEstimatedDurationMinutes(request.estimatedDurationMinutes());
        row.setMinimumParticipants(request.defaultMinimumParticipants());
        row.setMaximumCapacity(request.defaultMaximumCapacity());
        row.setRequiredStaffCount(request.defaultRequiredStaffCount());
        row.setPrice(request.defaultPrice());
        row.setCurrencyCode(request.currencyCode() == null ? null : requireSupportedCurrency(request.currencyCode()));
        row.setMeetingPoint(request.defaultMeetingPoint() == null || request.defaultMeetingPoint().isBlank()
                ? null : request.defaultMeetingPoint().trim());
        row.setNotes(request.notes());
    }

    public ShoreExcursion linkDefinitionDestination(UUID id, UUID destinationId) {
        ShoreExcursion excursion = excursionRepository.lockById(id)
                .filter(e -> e.getCruiseStop() == null && e.getStatus() == ShoreExcursionStatus.PLANNED)
                .orElseThrow(() -> new EntityNotFoundException("Excursion definition not found: " + id));
        if (excursion.getDestination() != null) {
            if (excursion.getDestination().getDestinationId().equals(destinationId)) {
                return excursion;
            }
            throw new BusinessException(
                    HttpStatus.CONFLICT,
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
        excursion.setDefinitionStatus(ShoreExcursionDefinitionStatus.DRAFT);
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
                        .filter(e -> e.getCruiseStop() != null)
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
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CAPACITY_BELOW_ALLOCATED",
                    "Excursion capacity cannot be below reserved participants",
                    Map.of(
                            "fieldPath", "maximumCapacity", "allocatedParticipants", allocated));
        Instant previousStart = excursion.getStartTime();
        Instant previousReturn = excursion.getPlannedReturnTime();
        CruiseStop previousStop = excursion.getCruiseStop();
        applyRequest(excursion, request);
        ActivityTimingPolicy.requireEstimatedExcursionDuration(excursion.getEstimatedDurationMinutes(),
                excursion.getStartTime(), excursion.getPlannedReturnTime());
        validateExcursion(excursion, id);
        if (!Objects.equals(previousStart, excursion.getStartTime())
                || !Objects.equals(previousReturn, excursion.getPlannedReturnTime())
                || !Objects.equals(previousStop, excursion.getCruiseStop())) {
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
                        .filter(e -> e.getCruiseStop() != null)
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
            throw new BusinessException(
                    "PROGRAM_PRICE_REQUIRED",
                    "Explicit capacity, nonnegative price and currency required");
        if (maximumCapacity < allocated)
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "CAPACITY_BELOW_ALLOCATED",
                    "Excursion capacity cannot be below reserved participants",
                    Map.of(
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
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_MINIMUM_EXCEEDS_CAPACITY", "Số khách tối thiểu phải từ 1 và không vượt sức chứa tối đa.");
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
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_SUPPLIER_INVALID", "Nhà cung cấp đã ngừng hoạt động. Chọn nhà cung cấp đang hoạt động và đã xác minh.");
        }

        if (supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_SUPPLIER_INVALID", "Nhà cung cấp chưa được xác minh. Chọn nhà cung cấp đã xác minh để tổ chức tour.");
        }
    }

    /** The destination must be planned for the exact call at an active port. */
    private void validateDestination(ShoreExcursion excursion) {
        CruiseStop stop = cruiseStopRepository.findById(excursion.getCruiseStop().getCruiseStopId())
                .orElseThrow(() -> new EntityNotFoundException("Cruise stop not found."));
        UUID destinationId = excursion.getDestination().getDestinationId();
        requireActiveDestination(destinationId);
        if (stop.getPort() == null || stop.getPort().getStatus() != PortStatus.ACTIVE) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_PORT_INACTIVE",
                    "The excursion must be assigned to a call at an active port");
        }
        boolean plannedForStop =
                (stop.getDestination() != null
                                && destinationId.equals(stop.getDestination().getDestinationId()))
                        || (stop.getVisits() != null
                                && stop.getVisits().stream()
                                        .anyMatch(
                                                v ->
                                                        v.getDestination() != null
                                                                && destinationId.equals(
                                                                        v.getDestination()
                                                                                .getDestinationId())));
        if (!plannedForStop || stop.getStatus() == CruiseStopStatus.OMITTED
                || stop.getStatus() == CruiseStopStatus.SUBSTITUTED) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DESTINATION_NOT_PLANNED",
                    "The destination must be planned for this exact port call");
        }
    }

    private Destination requireActiveDestination(UUID destinationId) {
        Destination destination = destinationRepository.findById(destinationId)
                .orElseThrow(() -> new EntityNotFoundException("Destination not found: " + destinationId));
        if (destination.getStatus() != DestinationStatus.ACTIVE) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "EXCURSION_DESTINATION_INACTIVE", "Excursion destination must be active");
        }
        return destination;
    }

    private void requireActivitySlot(ShoreExcursion excursion) {
        CruiseStop call = excursion.getCruiseStop();
        Instant disembarkation = call.validDisembarkationStart();
        var parent = call.getItinerary() == null ? null : call.getItinerary().getCruise();
        boolean finalPort = parent != null && cruiseStopRepository.findFirstByItineraryCruiseCruiseIdOrderByStopOrderDesc(parent.getCruiseId())
                .filter(last -> Objects.equals(last.getCruiseStopId(), call.getCruiseStopId()))
                .filter(last -> parent.getReturnPort() != null && Objects.equals(last.getPort().getPortId(), parent.getReturnPort().getPortId())).isPresent();
        if (finalPort && disembarkation == null)
            throw new BusinessException("DISEMBARKATION_PLAN_REQUIRED", "Cần nhập giờ trả khách trước khi thêm tour.");
        ActivityTimingPolicy.requireShoreExcursionBeforeDisembarkation(
                call.getPlannedArrival(), disembarkation);
        Instant cutoff = call.getAllAboardTime() != null ? call.getAllAboardTime() : call.getPlannedDeparture();
        var cruise = call.getItinerary() == null ? null : call.getItinerary().getCruise();
        if (disembarkation != null && cruise != null && cruise.getReturnDatetime() != null) {
            cutoff = cruise.getReturnDatetime();
        }
        ActivityTimingPolicy.requireNewSlot(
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
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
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

    private static void requireNotInPreparation(ShoreExcursion excursion) {
        var stop = excursion.getCruiseStop();
        var itinerary = stop == null ? null : stop.getItinerary();
        var cruise = itinerary == null ? null : itinerary.getCruise();
        if (cruise != null && cruise.getStatus() == com.casms.ship.enums.CruiseStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "EXCURSION_LIFECYCLE_FORBIDDEN_IN_PREPARATION",
                    "Không thể mở đăng ký hoặc vận hành tour tham quan khi chuyến khởi hành đang trong giai đoạn chuẩn bị.");
        }
    }

    public ShoreExcursionResponse confirm(UUID id) {
        ShoreExcursion excursion = getById(id);

        requireNotInPreparation(excursion);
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

        requireNotInPreparation(excursion);
        if (excursion.getStatus() != ShoreExcursionStatus.CLOSED) {
            throw new IllegalStateException("Only CLOSED excursions can be reopened.");
        }

        excursion.setStatus(ShoreExcursionStatus.OPEN);
        refreshCapacityStatus(excursion);
        return toResponse(excursionRepository.save(excursion));
    }

    public ShoreExcursionResponse start(UUID id) {
        ShoreExcursion excursion = getById(id);

        requireNotInPreparation(excursion);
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
        List<Registration> activeRegs =
                registrationRepository.findByShoreExcursion_ShoreExcursionId(id);
        if (activeRegs != null) {
            for (Registration reg : activeRegs) {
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
        throw new BusinessException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "DESTINATION_REQUIRED",
                "Điểm dừng chưa được gắn điểm đến hoạt động. Vui lòng chọn điểm đến hoặc cập nhật lịch trình.");
    }

    private String requireSupportedCurrency(String currencyCode) {
        String normalized =
                (currencyCode == null || currencyCode.isBlank())
                        ? "VND"
                        : currencyCode.trim().toUpperCase(Locale.ROOT);
        if (!"VND".equals(normalized) && !"USD".equals(normalized)) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "UNSUPPORTED_CURRENCY",
                    "Chỉ hỗ trợ đơn vị tiền tệ VND hoặc USD cho chuyến tham quan.");
        }
        return normalized;
    }

    private ShoreExcursion getById(UUID id) {
        if (AssignedOnboardWorkScope.restricted()) onboardWorkScope.requireExcursion(id);
        ShoreExcursion row = excursionRepository
                .findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Shore excursion not found: " + id));
        if (row.getCruiseStop() == null) {
            throw new EntityNotFoundException("Scheduled shore excursion not found: " + id);
        }
        return row;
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
