package com.casms.ship.service;

import com.casms.ship.ShipDeckCount;

import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.common.service.BusinessCodeGenerator;
import com.casms.ship.dto.request.*;
import com.casms.ship.dto.response.*;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.enums.ShipStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.LocationDeviceRepository;
import com.casms.ship.repository.ShipModelRepository;
import com.casms.ship.repository.ShipRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShipService {

    private static final jakarta.validation.Validator PROFILE_VALIDATOR = jakarta.validation.Validation
            .byDefaultProvider().configure().clockProvider(() -> java.time.Clock.system(
                    com.casms.ship.util.PortTimeZoneHelper.SHIP_TIME_ZONE))
            .buildValidatorFactory().getValidator();

    private final ShipRepository shipRepository;
    private final CruiseRepository cruiseRepository;
    private final DeckRepository deckRepository;
    private final CabinRepository cabinRepository;
    private final ShipModelRepository shipModelRepository;
    private final LocationDeviceRepository locationDeviceRepository;
    private final BusinessCodeGenerator businessCodeGenerator;
    private final ShipModelAssetService modelAssets;
    private final ShipAreaService shipAreas;

    @Transactional
    public ShipResponse create(ShipCreateRequest request) {
        if (request.getModelKey() != null) {
            var registered = modelAssets.createShipFromManifest(request.getModelKey(), request);
            return mapToResponse(getShipById(registered.shipId()));
        }
        if (request.getShipName() == null || request.getShipName().isBlank())
            throw new BusinessException("INVALID_SHIP_NAME", "Ship name is required");
        String shipName = request.getShipName().trim();
        String shipCode = businessCodeGenerator.next("SH");
        ShipStatus status = request.getStatus() == null ? ShipStatus.READY : request.getStatus();
        if (status == ShipStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "INVALID_SHIP_STATUS",
                    "Tàu mới khởi tạo ở trạng thái Sẵn sàng hoạt động (READY), không sử dụng trạng thái Đang thiết lập (DRAFT).");
        }
        validateShipDimensions(request.getTotalCapacity(), request.getTotalDecks());
        validateHullDimensions(request.getLengthMeters(), request.getBeamMeters());
        validateCommissionDate(request.getCommissionDate());

        log.info("Creating new ship with code: {}", shipCode);
        Ship ship = new Ship();
        ship.setShipCode(shipCode);
        ship.setShipName(shipName);
        ship.setStatus(status);
        ship.setTotalCapacity(request.getTotalCapacity());
        ship.setTotalDecks(request.getTotalDecks());
        ship.setDeckNumberLimit(request.getTotalDecks());
        ship.setLengthMeters(request.getLengthMeters());
        ship.setBeamMeters(request.getBeamMeters());
        ship.setCommissionDate(request.getCommissionDate());
        ship.setManufacturerName(request.getManufacturerName());
        ship.setOrigin(request.getOrigin());
        ship.setProductionYear(request.getProductionYear());
        ship.setEngineType(request.getEngineType());

        ship = shipRepository.save(ship);
        return mapToResponse(ship);
    }

    @Transactional(readOnly = true)
    public Page<ShipResponse> list(Pageable pageable) {
        UUID manager = CruisePlanOperationsAccess.currentShipManager();
        if (manager != null)
            return shipRepository.findManagedShips(manager, pageable).map(this::mapToResponse);
        return shipRepository.findAll(pageable).map(this::mapToResponse);
    }

    @Transactional(readOnly = true)
    public Page<ShipResponse> list(Pageable pageable, String q, ShipStatus status, UUID typeId, boolean legacy) {
        return list(pageable, q, status, typeId, legacy, false);
    }

    @Transactional(readOnly = true)
    public Page<ShipResponse> list(Pageable pageable, String q, ShipStatus status, UUID typeId, boolean legacy,
            boolean archived) {
        if (archived) ShipArchiveService.requireActor();
        String term = q == null ? "" : q.strip();
        if (term.length() > 100 || (legacy && typeId != null)) {
            throw new BusinessException(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_SHIP_FILTER",
                    "Use a search term of at most 100 characters and either a ship type or the legacy filter");
        }
        if (term.isEmpty() && status == null && typeId == null && !legacy && !archived) return list(pageable);
        String pattern = term.isEmpty() ? "" : "%" + term.replace("!", "!!")
                .replace("%", "!%").replace("_", "!_") + "%";
        UUID manager = CruisePlanOperationsAccess.currentShipManager();
        Page<Ship> ships = manager == null
                ? shipRepository.findFilteredShips(pattern, status, typeId, legacy, archived, pageable)
                : shipRepository.findFilteredManagedShips(manager, pattern, status, typeId, legacy, archived, pageable);
        return ships.map(this::mapToResponse);
    }

    @Transactional(readOnly = true)
    public ShipResponse detail(UUID shipId) {
        Ship ship = getShipById(shipId);
        ShipResponse response = mapToResponse(ship);
        if (ship.getDesignModelKey() != null) {
            response.setDesignReference(modelAssets.designReference(ship.getDesignModelKey(), ship.getDesignAssetVersion()));
        }
        return response;
    }

    @Transactional
    public ShipResponse update(UUID shipId, ShipUpdateRequest request) {
        Ship ship = getShipById(shipId);
        ShipArchiveService.requireUnarchived(ship);
        if (ship.getShipType() != null
                && (changes(request.getTotalCapacity(), ship.getTotalCapacity())
                    || changes(request.getTotalDecks(), ship.getTotalDecks())
                    || changes(request.getLengthMeters(), ship.getLengthMeters())
                    || changes(request.getBeamMeters(), ship.getBeamMeters())
                    || changes(request.getManufacturerName(), ship.getManufacturerName())
                    || changes(request.getOrigin(), ship.getOrigin())
                    || changes(request.getProductionYear(), ship.getProductionYear())
                    || changes(request.getEngineType(), ship.getEngineType()))) {
            throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT,
                    "SHIP_TYPE_DESIGN_LOCKED", "Inherited ship design fields cannot be changed on a physical ship");
        }
        Double proposedLength =
                request.getLengthMeters() == null
                        ? ship.getLengthMeters()
                        : request.getLengthMeters();
        Double proposedBeam =
                request.getBeamMeters() == null ? ship.getBeamMeters() : request.getBeamMeters();
        validateHullDimensions(proposedLength, proposedBeam);
        if (request.getShipName() != null) {
            String shipName = request.getShipName().trim();
            if (shipName.isEmpty()) {
                throw new BusinessException("INVALID_SHIP_NAME", "Ship name must not be blank");
            }
            ship.setShipName(shipName);
        }
        if (request.getTotalCapacity() != null) {
            if (request.getTotalCapacity() < 1) {
                throw new BusinessException(
                        "INVALID_SHIP_CAPACITY", "Total capacity must be greater than zero");
            }
            Long configuredCabinCapacity = cabinRepository.sumCapacityByShipId(shipId);
            if (configuredCabinCapacity != null
                    && request.getTotalCapacity() < configuredCabinCapacity) {
                throw new BusinessException(
                        "SHIP_CAPACITY_BELOW_CABIN_CAPACITY",
                        "Total ship capacity cannot be lower than the combined capacity of its"
                            + " cabins");
            }
            ship.setTotalCapacity(request.getTotalCapacity());
        }
        if (request.getTotalDecks() != null) {
            validateDeckCount(request.getTotalDecks());
            long configuredDeckCount = deckRepository.countByShipShipIdAndServiceLevelFalse(shipId);
            if (request.getTotalDecks() < configuredDeckCount) {
                throw new BusinessException(
                        "TOTAL_DECKS_BELOW_CONFIGURED_DECK",
                        "Total decks cannot be lower than the number of configured business decks");
            }
            ship.setTotalDecks(request.getTotalDecks());
        }
        if (request.getCommissionDate() != null) {
            validateCommissionDate(request.getCommissionDate());
            ship.setCommissionDate(request.getCommissionDate());
        }
        if (request.getLengthMeters() != null) ship.setLengthMeters(request.getLengthMeters());
        if (request.getBeamMeters() != null) ship.setBeamMeters(request.getBeamMeters());

        if (request.getManufacturerName() != null) {
            ship.setManufacturerName(request.getManufacturerName());
        }
        if (request.getOrigin() != null) {
            ship.setOrigin(request.getOrigin());
        }
        if (request.getProductionYear() != null) {
            ship.setProductionYear(request.getProductionYear());
        }
        if (request.getEngineType() != null) {
            ship.setEngineType(request.getEngineType());
        }

        ship = shipRepository.save(ship);
        return mapToResponse(ship);
    }

    @Transactional
    public ShipResponse renameTypedShip(UUID shipId, String name) {
        Ship ship = shipRepository.findByIdForUpdate(shipId)
                .orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        ShipArchiveService.requireUnarchived(ship);
        if (ship.getShipType() == null) {
            throw new BusinessException(org.springframework.http.HttpStatus.CONFLICT, "SHIP_TYPE_REQUIRED",
                    "This operation is available to managers of ships created from a ship type");
        }
        ship.setShipName(name.strip());
        return mapToResponse(ship);
    }

    private static boolean changes(Object proposed, Object current) {
        return proposed != null && !proposed.equals(current);
    }

    @Transactional
    public void deleteUnused(UUID shipId) {
        Ship ship = getShipById(shipId);
        ShipArchiveService.requireUnarchived(ship);

        // Check if used in any Cruise
        if (cruiseRepository.existsByShip(ship)) {
            throw new BusinessException(
                    "SHIP_IN_USE",
                    "Cannot delete ship because it is assigned to one or more cruises");
        }
        if (deckRepository.countByShipShipId(shipId) > 0
                || cabinRepository.countByShipShipId(shipId) > 0) {
            throw new BusinessException(
                    "SHIP_HAS_CONFIGURATION",
                    "Cannot delete a ship while decks or cabins are configured");
        }
        if (!shipModelRepository.findByShipShipIdOrderByCreatedAtDesc(shipId).isEmpty()
                || !locationDeviceRepository.findByShipShipId(shipId).isEmpty()) {
            throw new BusinessException(
                    "SHIP_HAS_CONFIGURATION",
                    "Cannot delete a ship while 3D models or BLE devices are configured");
        }

        shipRepository.delete(ship);
        log.info("Deleted unused ship: {}", shipId);
    }

    @Transactional
    public ShipResponse changeStatus(UUID shipId, ShipStatus newStatus) {
        Ship ship = shipRepository.findByIdForUpdate(shipId)
                .orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
        ShipArchiveService.requireUnarchived(ship);
        if (newStatus == null) {
            throw new BusinessException("INVALID_SHIP_STATUS", "Ship status is required");
        }
        if (ship.getStatus() == newStatus) {
            return mapToResponse(ship);
        }

        if (ship.getStatus() == ShipStatus.RETIRED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "INVALID_SHIP_STATUS_TRANSITION",
                    "Tàu đã ngừng hoạt động (RETIRED) không thể chuyển sang trạng thái khác.");
        }
        if (newStatus == ShipStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "INVALID_SHIP_STATUS_TRANSITION",
                    "Không thể chuyển tàu về trạng thái Đang thiết lập (DRAFT).");
        }
        if (newStatus == ShipStatus.IN_SERVICE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SYSTEM_MANAGED_STATUS",
                    "Trạng thái Đang khai thác (IN_SERVICE) do hệ thống tự động cập nhật khi chuyến bắt đầu.");
        }
        // Legacy DRAFT ships may only move to READY
        if (ship.getStatus() == ShipStatus.DRAFT && newStatus != ShipStatus.READY) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "INVALID_SHIP_STATUS_TRANSITION",
                    "Tàu đang thiết lập chỉ có thể chuyển sang Sẵn sàng hoạt động (READY).");
        }
        if (ship.getStatus() == ShipStatus.IN_SERVICE && newStatus == ShipStatus.READY) {
            Optional<Cruise> currentCruise =
                    cruiseRepository.findCurrentActiveCruise(shipId, Instant.now());
            if (currentCruise.isPresent()) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "SHIP_ACTIVE_CRUISE",
                        "Tàu đang chạy chuyến; hệ thống sẽ tự động đưa về Sẵn sàng hoạt động sau khi chuyến hoàn tất.");
            }
        }

        // Entering READY requires complete operational profile + valid classification + structural decks/cabins
        if (newStatus == ShipStatus.READY) {
            if (ship.getShipType() != null) {
                requireOperationalProfile(ship);
            }
            if (deckRepository.countByShipShipId(shipId) == 0 || cabinRepository.countByShipShipId(shipId) == 0) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "SHIP_STRUCTURE_INCOMPLETE",
                        "Tàu cần có tối thiểu 1 boong và 1 cabin trước khi chuyển sang Sẵn sàng hoạt động.");
            }
        }

        // A ship on a current cruise cannot move to a non-operational state
        if (!ShipStatus.isOperational(newStatus)) {
            Optional<Cruise> currentCruise =
                    cruiseRepository.findCurrentActiveCruise(shipId, Instant.now());
            if (currentCruise.isPresent()) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "SHIP_ACTIVE_CRUISE",
                        "Không thể chuyển sang trạng thái " + newStatus + " khi tàu đang khai thác chuyến.");
            }
        }

        if (newStatus == ShipStatus.RETIRED && shipRepository.hasActiveOrScheduledCruise(shipId)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SHIP_HAS_SCHEDULED_CRUISES",
                    "Không thể ngừng khai thác vĩnh viễn khi tàu vẫn còn chuyến đang hoặc sắp khai thác.");
        }

        ship.setStatus(newStatus);
        ship = shipRepository.save(ship);
        return mapToResponse(ship);
    }

    @Transactional(readOnly = true)
    public boolean checkScheduleAvailability(UUID shipId, Instant start, Instant end) {
        getShipById(shipId); // Ensure ship exists

        validateScheduleRange(start, end);
        return !cruiseRepository.existsOverlappingCruises(shipId, start, end);
    }

    @Transactional(readOnly = true)
    public ShipCapacitySummaryResponse getCapacitySummary(UUID shipId) {
        Ship ship = getShipById(shipId);

        long actualDecks = deckRepository.countByShipShipId(shipId);
        long actualCabins = cabinRepository.countByShipShipId(shipId);
        long availableCabins =
                cabinRepository.countByShipShipIdAndStatus(shipId, CabinStatus.AVAILABLE);

        ShipCapacitySummaryResponse response = new ShipCapacitySummaryResponse();
        response.setShipId(ship.getShipId());
        response.setShipName(ship.getShipName());
        response.setConfiguredTotalCapacity(ship.getTotalCapacity());
        response.setConfiguredTotalDecks(ship.getTotalDecks());
        response.setActualDeckCount(actualDecks);
        response.setActualServiceAreaCount(shipAreas.count(shipId));
        response.setActualCabinCount(actualCabins);
        response.setAvailableCabinCount(availableCabins);

        return response;
    }

    @Transactional(readOnly = true)
    public List<CruiseSummaryResponse> getAffectedCruises(UUID shipId, Instant start, Instant end) {
        getShipById(shipId);
        validateScheduleRange(start, end);
        return cruiseRepository.findAffectedCruises(shipId, start, end).stream()
                .map(this::mapToCruiseResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public CruiseSummaryResponse getCurrentCruise(UUID shipId) {
        getShipById(shipId);
        return cruiseRepository
                .findCurrentActiveCruise(shipId, Instant.now())
                .map(this::mapToCruiseResponse)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public void validateShip(UUID shipId) {
        Ship ship = getShipById(shipId);
        // Basic entity validation is handled by DB constraints.
        // Example check: totalDecks vs actual registered decks in DB
        long actualDecks = deckRepository.countByShipShipIdAndServiceLevelFalse(shipId);
        if (actualDecks > ship.getTotalDecks()) {
            throw new BusinessException(
                    "SHIP_VALIDATION_FAILED",
                    "Actual configured decks exceed ship's total deck limit");
        }
    }

    @Transactional(readOnly = true)
    public boolean validateOperationalReadiness(UUID shipId) {
        return assessOperationalReadiness(shipId).readiness().equals("READY");
    }

    @Transactional(readOnly = true)
    public ShipReadinessAssessmentResponse assessOperationalReadiness(UUID shipId) {
        Ship ship = getShipById(shipId);
        long deckCount = deckRepository.countByShipShipId(shipId);
        long cabinCount = cabinRepository.countByShipShipId(shipId);
        List<ShipReadinessAssessmentResponse.Issue> issues = new ArrayList<>();
        String readiness;
        if (!ShipStatus.isOperational(ship.getStatus())) {
            readiness = "BLOCKED";
            issues.add(
                    new ShipReadinessAssessmentResponse.Issue(
                            "SHIP_NOT_ACTIVE",
                            "Ship lifecycle status must be READY or IN_SERVICE for operational"
                                + " readiness"));
        } else {
            readiness = "READY";
            if (deckCount == 0) {
                readiness = "NOT_READY";
                issues.add(
                        new ShipReadinessAssessmentResponse.Issue(
                                "NO_CONFIGURED_DECKS", "Configure at least one deck"));
            }
            if (cabinCount == 0) {
                readiness = "NOT_READY";
                issues.add(
                        new ShipReadinessAssessmentResponse.Issue(
                                "NO_CONFIGURED_CABINS", "Configure at least one cabin"));
            }
            try {
                requireOperationalProfile(ship);
            } catch (BusinessException invalid) {
                readiness = "NOT_READY";
                issues.add(new ShipReadinessAssessmentResponse.Issue(invalid.getCode(), invalid.getMessage()));
            }
        }
        return new ShipReadinessAssessmentResponse(
                shipId,
                ship.getStatus().name(),
                readiness,
                deckCount,
                cabinCount,
                List.copyOf(issues),
                "Structural readiness only. Cruise schedule, regulatory approval, and cabin vacancy"
                    + " are not assessed.");
    }

    private void validateShipDimensions(Integer totalCapacity, Integer totalDecks) {
        if (totalCapacity == null || totalCapacity < 1) {
            throw new BusinessException(
                    "INVALID_SHIP_CAPACITY", "Total capacity must be greater than zero");
        }
        validateDeckCount(totalDecks);
    }

    private void validateDeckCount(Integer count) {
        if (!ShipDeckCount.isValid(count)) {
            throw new BusinessException("INVALID_TOTAL_DECKS", ShipDeckCount.MESSAGE);
        }
    }

    private void validateHullDimensions(Double lengthMeters, Double beamMeters) {
        if (lengthMeters != null && (!Double.isFinite(lengthMeters) || lengthMeters <= 0)
                || beamMeters != null && (!Double.isFinite(beamMeters) || beamMeters <= 0)) {
            throw new BusinessException(
                    "INVALID_SHIP_HULL_DIMENSIONS",
                    "Ship dimensions, when supplied, must be finite positive values");
        }
    }

    private void validateCommissionDate(LocalDate commissionDate) {
        if (commissionDate != null && commissionDate.isAfter(LocalDate.now())) {
            throw new BusinessException(
                    "INVALID_COMMISSION_DATE", "Commission date cannot be in the future");
        }
    }

    private void validateScheduleRange(Instant start, Instant end) {
        if (start == null || end == null || !end.isAfter(start)) {
            throw new BusinessException(
                    "INVALID_DATE_RANGE",
                    "Start time and end time are required, and end must be after start");
        }
    }

    private Ship getShipById(UUID shipId) {
        return shipRepository
                .findById(shipId)
                .orElseThrow(() -> new ResourceNotFoundException("Ship", shipId));
    }

    static void requireOperationalProfile(Ship ship) {
        var profile = ship.getOperationalProfile();
        requireCompleteOperationalProfile(profile);
        if (profile.classificationExpiryDate().isBefore(
                LocalDate.now(com.casms.ship.util.PortTimeZoneHelper.SHIP_TIME_ZONE))) {
            throw new BusinessException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "SHIP_CLASSIFICATION_EXPIRED",
                    "Đăng kiểm tàu đã hết hạn. Vui lòng gia hạn trước khi đưa tàu vào khai thác.");
        }
    }

    static void requireCompleteOperationalProfile(ShipOperationalProfile profile) {
        var missing = profile == null ? List.of("deliveryDate", "imoNumber", "registrationCountry",
                "registrationNumber", "classificationSociety", "classificationDate", "classificationExpiryDate")
                : profile.missingRequiredFields();
        if (!missing.isEmpty()) {
            throw new BusinessException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "SHIP_OPERATIONAL_PROFILE_INCOMPLETE", "Hồ sơ vận hành tàu chưa đủ thông tin bắt buộc.",
                    java.util.Map.of("missingFields", missing));
        }
        // Also enforce domain constraints for internal callers, outside MVC @Valid.
        var violations = PROFILE_VALIDATOR.validate(profile);
        if (!violations.isEmpty()) {
            throw new BusinessException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "SHIP_OPERATIONAL_PROFILE_INVALID", "Hồ sơ vận hành tàu không hợp lệ.",
                    java.util.Map.of("violations", violations.stream()
                            .map(v -> java.util.Map.of("field", v.getPropertyPath().toString(), "message", v.getMessage()))
                            .toList()));
        }
    }

    ShipResponse mapToResponse(Ship ship) {
        ShipResponse res = new ShipResponse();
        var shipType = ship.getShipType();
        if (shipType != null) {
            res.setShipTypeId(shipType.getShipTypeId());
            res.setShipTypeName(shipType.getName());
            res.setShipTypeCode(shipType.getCode());
        }
        res.setShipId(ship.getShipId());
        res.setArchivedAt(ship.getArchivedAt());
        res.setArchivedBy(ship.getArchivedBy());
        res.setShipCode(ship.getShipCode());
        res.setShipName(ship.getShipName());
        res.setStatus(ship.getStatus());
        res.setClassificationExpiryDate(ship.getOperationalProfile() == null ? null
                : ship.getOperationalProfile().classificationExpiryDate());
        res.setTotalCapacity(ship.getTotalCapacity());
        res.setTotalDecks(ship.getTotalDecks());
        res.setDeckNumberLimit(
                ship.getDeckNumberLimit() == null
                        ? ship.getTotalDecks()
                        : ship.getDeckNumberLimit());
        res.setManifestModelId(ship.getManifestModelId());
        res.setLengthMeters(ship.getLengthMeters());
        res.setBeamMeters(ship.getBeamMeters());
        res.setCommissionDate(ship.getCommissionDate());
        res.setManufacturerName(ship.getManufacturerName());
        res.setOrigin(ship.getOrigin());
        res.setProductionYear(ship.getProductionYear());
        res.setEngineType(ship.getEngineType());
        res.setCreatedAt(ship.getCreatedAt());
        res.setUpdatedAt(ship.getUpdatedAt());
        return res;
    }

    private CruiseSummaryResponse mapToCruiseResponse(Cruise cruise) {
        CruiseSummaryResponse res = new CruiseSummaryResponse();
        res.setCruiseId(cruise.getCruiseId());
        res.setCruiseCode(cruise.getCruiseCode());
        res.setCruiseName(cruise.getCruiseName());
        res.setStatus(cruise.getStatus());
        res.setDepartureDatetime(cruise.getDepartureDatetime());
        res.setReturnDatetime(cruise.getReturnDatetime());
        return res;
    }
}
