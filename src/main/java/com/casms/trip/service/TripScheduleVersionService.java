package com.casms.trip.service;

import com.casms.activity.entity.ShoreExcursion;
import com.casms.activity.enums.OnboardActivityStatus;
import com.casms.activity.enums.ShoreExcursionStatus;
import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.enums.ShoreExcursionDefinitionStatus;
import com.casms.activity.repository.OnboardActivityRepository;
import com.casms.activity.repository.ShoreExcursionRepository;
import com.casms.audit.AuditLog;
import com.casms.audit.AuditRepository;
import com.casms.audit.AuditService;
import com.casms.common.exception.BusinessException;
import com.casms.common.exception.ResourceNotFoundException;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.ship.service.PortCallSequenceRules;
import com.casms.ship.entity.Destination;
import com.casms.ship.entity.Port;
import com.casms.ship.enums.CruiseStopArrivalMethod;
import com.casms.ship.enums.CruiseStopCallType;
import com.casms.ship.enums.ItineraryDayRole;
import com.casms.ship.enums.ItineraryDayType;
import com.casms.ship.enums.ItineraryType;
import com.casms.ship.enums.PortStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.DeckRepository;
import com.casms.ship.repository.DestinationRepository;
import com.casms.ship.repository.PortRepository;
import com.casms.trip.dto.request.*;
import com.casms.trip.dto.response.*;
import com.casms.trip.entity.*;
import com.casms.trip.enums.TripPlanEntryKind;
import com.casms.trip.enums.TripScheduleVersionStatus;
import com.casms.trip.enums.TripStatus;
import com.casms.trip.repository.*;

import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;
import com.casms.identity.enums.Role;
import com.casms.ship.dto.PortFacts;
import com.casms.ship.enums.DestinationStatus;
import java.time.ZoneId;
import java.util.stream.IntStream;

@Slf4j
@Service
@RequiredArgsConstructor
public class TripScheduleVersionService {

    private final TripRepository tripRepository;
    private final TripScheduleVersionRepository versionRepository;
    private final TripPlanDayRepository dayRepository;
    private final TripPlanStopRepository stopRepository;
    private final TripPlanEntryRepository entryRepository;
    private final PortRepository portRepository;
    private final DestinationRepository destinationRepository;
    private final UserRepository userRepository;
    private final AuditRepository auditRepository;
    private final AuditService auditService;

    @Autowired
    @Setter
    private TripGeographyCatalog geographyCatalog;

    @Autowired(required = false)
    @Setter
    private OnboardActivityRepository onboardActivityRepository;

    @Autowired(required = false)
    @Setter
    private ShoreExcursionRepository shoreExcursionRepository;

    @Autowired(required = false)
    @Setter
    private DeckRepository deckRepository;

    @Autowired(required = false)
    @Setter
    private CabinRepository cabinRepository;

    @Transactional(readOnly = true)
    public TripScheduleVersionDetailResponse getVersionDetail(UUID tripId, Integer versionNumber) {
        TripScheduleVersion version = getVersion(tripId, versionNumber);
        return mapToDetailResponse(version);
    }

    @Transactional(readOnly = true)
    public TripScheduleVersionDetailResponse getLatestVersionDetail(UUID tripId) {
        List<TripScheduleVersion> versions =
                versionRepository.findByTrip_TripIdOrderByVersionNumberAsc(tripId);
        if (versions.isEmpty()) {
            throw new ResourceNotFoundException("TripScheduleVersion", tripId);
        }
        // Prioritize active working version (DRAFT, IN_REVIEW), then PUBLISHED, then fallback to
        // highest version
        TripScheduleVersion version =
                versions.stream()
                        .filter(
                                v ->
                                        v.getStatus() == TripScheduleVersionStatus.DRAFT
                                                || v.getStatus()
                                                        == TripScheduleVersionStatus.IN_REVIEW)
                        .reduce((first, second) -> second)
                        .orElseGet(
                                () ->
                                        versions.stream()
                                                .filter(
                                                        v ->
                                                                v.getStatus()
                                                                        == TripScheduleVersionStatus
                                                                                .PUBLISHED)
                                                .reduce((first, second) -> second)
                                                .orElse(versions.get(versions.size() - 1)));
        return mapToDetailResponse(version);
    }

    @Transactional(readOnly = true)
    public TripScheduleVersionDetailResponse getVersionDetailById(UUID versionId) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));
        return mapToDetailResponse(version);
    }

    @Transactional
    public TripScheduleVersionDetailResponse saveDraft(
            UUID tripId, Integer versionNumber, ScheduleDraftSaveRequest request, UUID actorId) {
        TripScheduleVersion version = getVersion(tripId, versionNumber);
        return executeSaveDraft(version, request, actorId, "OPTIMISTIC_LOCK_CONFLICT");
    }

    @Transactional
    public TripScheduleVersionDetailResponse saveDraftById(
            UUID versionId, ScheduleDraftSaveRequest request, UUID actorId) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));
        return executeSaveDraft(version, request, actorId, "STALE_REVISION");
    }

    @Transactional
    public TripScheduleVersionDetailResponse saveIdea(
            UUID versionId, int dayNumber, Long expectedRevision, String description) {
        var version = versionRepository.findById(versionId)
                .orElseThrow(() -> new ResourceNotFoundException("TripScheduleVersion", versionId));
        requireEditableRevision(version, expectedRevision, "STALE_REVISION");
        if (geographyCatalog != null) geographyCatalog.selection().requireAvailable(version);
        var day = version.getDays().stream().filter(row -> row.getDayNumber() == dayNumber).findFirst()
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "DAY_NOT_FOUND",
                        "Ngày này không còn trong lịch trình."));
        if (!Objects.equals(day.getDescription(), description.strip())) {
            day.setDescription(description.strip());
            version.setContentHash(computeContentHash(version));
            version.setUpdatedAt(Instant.now());
            versionRepository.flush();
        }
        return mapToDetailResponse(version);
    }

    private void requireEditableRevision(TripScheduleVersion version, Long expectedRevision, String lockConflictCode) {
        if (version.getTrip().getStatus() == TripStatus.ARCHIVED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "TRIP_ARCHIVED",
                    "Không thể chỉnh sửa phiên bản của Trip đã được lưu trữ (ARCHIVED)");
        }

        if (version.getStatus() != TripScheduleVersionStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "VERSION_FROZEN",
                    "Không thể chỉnh sửa phiên bản đang ở trạng thái: " + version.getStatus());
        }

        if (expectedRevision == null || !expectedRevision.equals(version.getRevision())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    lockConflictCode,
                    "Dữ liệu phiên bản đã bị thay đổi bởi phiên làm việc khác. Expected revision: "
                            + expectedRevision
                            + ", current: "
                            + version.getRevision());
        }

    }

    private void validateDraftVisits(List<TripPlanStopDraftDto> stops) {
        for (int index = 0; index < stops.size(); index++) {
            var stop = stops.get(index);
            if (stop.getVisits() == null) continue;

            Set<String> visitKeys = new HashSet<>();
            Set<Integer> visitOrders = new HashSet<>();
            Set<UUID> destinationIds = new HashSet<>();
            for (var dto : stop.getVisits()) {
                if (dto == null
                        || dto.clientKey() == null
                        || dto.clientKey().isBlank()
                        || dto.clientKey().length() > 100
                        || !visitKeys.add(dto.clientKey())
                        || dto.sequence() == null
                        || dto.sequence() < 1
                        || !visitOrders.add(dto.sequence())
                        || dto.destinationId() == null)
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "INVALID_DESTINATION_VISIT",
                            "Mỗi lượt tham quan cần điểm đến, khóa riêng và thứ tự dương không"
                                + " trùng trong lần ghé.");
                if (!destinationIds.add(dto.destinationId())) {
                    String key = stop.getClientKey();
                    throw new BusinessException(
                            HttpStatus.UNPROCESSABLE_ENTITY,
                            "DUPLICATE_DESTINATION_VISIT",
                            "Điểm tham quan này đã có trong lần ghé cảng. Không thể thêm hai lần.",
                            Map.of("stopClientKey", key == null ? "" : key,
                                    "destinationId", dto.destinationId(),
                                    "fieldPath", "stops[" + index + "].visits",
                                    "entityType", "STOP"));
                }
            }
        }
    }

    private TripScheduleVersionDetailResponse executeSaveDraft(
            TripScheduleVersion version, ScheduleDraftSaveRequest request, UUID actorId, String lockConflictCode) {
        requireEditableRevision(version, request.getExpectedRevision(), lockConflictCode);
        var geography = geographyCatalog == null ? null : geographyCatalog.selection();
        if (geography != null) geography.requireAvailable(version);
        List<TripPlanEntry> preservedLegacy =
                LegacyTemplateContentPolicy.protectSave(version, request);
        List<TripPlanStopDraftDto> stopDtos =
                request.getStops() != null ? request.getStops() : List.of();
        validateDraftVisits(stopDtos);
        Trip trip = version.getTrip();
        if (request.getDays() == null || request.getDays().size() != trip.getDurationDays()) {
            throw new BusinessException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_DAY_COUNT",
                    "Số lượng ngày trong bản dự thảo ("
                            + (request.getDays() != null ? request.getDays().size() : 0)
                            + ") phải khớp chính xác với số ngày của Trip ("
                            + trip.getDurationDays()
                            + ")");
        }

        // Validate distinct day numbers
        Set<Integer> dayNumbers =
                request.getDays().stream()
                        .map(TripPlanDayDraftDto::getDayNumber)
                        .collect(Collectors.toSet());
        for (int i = 1; i <= trip.getDurationDays(); i++) {
            if (!dayNumbers.contains(i)) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_DAY_SEQUENCE",
                        "Các ngày phải tuần tự từ 1 đến "
                                + trip.getDurationDays()
                                + ". Thiếu ngày: "
                                + i);
            }
        }

        for (TripPlanDayDraftDto dayDto : request.getDays()) {
            ItineraryDayRole expectedRole =
                    ItineraryDayRole.forDay(dayDto.getDayNumber(), trip.getDurationDays());
            if (dayDto.getDayRole() != null && dayDto.getDayRole() != expectedRole) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_DAY_ROLE",
                        "Vai trò ngày không khớp vị trí trong lịch trình.");
            }
            if (dayDto.getDayNumber() != 1
                    && (dayDto.getDeparturePortId() != null
                            || dayDto.getPlannedDepartureTime() != null)) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "DEPARTURE_DETAILS_ONLY_DAY_ONE",
                        "Cảng và giờ khởi hành chỉ được cấu hình ở ngày 1.");
            }
            if (expectedRole.isEnding() && dayDto.getDayType() == ItineraryDayType.SEA_DAY) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "END_DAY_REQUIRES_PORT",
                        "Ngày kết thúc phải chọn cảng trả khách.");
            }
        }

        // 1. Reconcile Days
        Map<Integer, TripPlanDay> dayMap =
                version.getDays().stream()
                        .collect(Collectors.toMap(TripPlanDay::getDayNumber, d -> d));

        for (TripPlanDayDraftDto dayDto : request.getDays()) {
            TripPlanDay day = dayMap.get(dayDto.getDayNumber());
            if (day == null) {
                day = new TripPlanDay();
                day.setVersion(version);
                day.setDayNumber(dayDto.getDayNumber());
                version.getDays().add(day);
                dayMap.put(day.getDayNumber(), day);
            }
            day.setDayRole(ItineraryDayRole.forDay(day.getDayNumber(), trip.getDurationDays()));
            day.setDayType(
                    day.getDayRole().isEnding() ? ItineraryDayType.PORT_DAY : dayDto.getDayType());
            if (dayDto.getShipTimeZoneId() != null && !dayDto.getShipTimeZoneId().isBlank()) {
                day.setShipTimeZoneId(dayDto.getShipTimeZoneId().trim());
            }
            Port departurePort =
                    dayDto.getDeparturePortId() == null
                            ? null
                            : portRepository
                                    .findById(dayDto.getDeparturePortId())
                                    .orElseThrow(
                                            () ->
                                                    new ResourceNotFoundException(
                                                            "Port", dayDto.getDeparturePortId()));
            if (departurePort != null) {
                if (departurePort.getStatus() != PortStatus.ACTIVE)
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "INACTIVE_PORT",
                            "Cảng khởi hành không còn hoạt động.");
                CountryScopeValidator.validatePort(departurePort, trip, "Cảng khởi hành");
                if (geography != null) geography.requireAvailable(departurePort);
                if (CountryScopeValidator.isDomestic(trip)
                        && trip.getDomesticRegions() != null
                        && !trip.getDomesticRegions().isEmpty()
                        && !trip.getDomesticRegions()
                                .contains(resolveDomesticRegion(departurePort)))
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "PORT_OUTSIDE_DOMESTIC_REGION",
                            "Cảng khởi hành không thuộc miền đã chọn.");
            }
            day.setDeparturePort(departurePort);
            day.setPlannedDepartureTime(dayDto.getPlannedDepartureTime());
            day.setTitle(dayDto.getTitle());
            day.setDescription(dayDto.getDescription());
        }

        // 2. Reconcile Stops
        Set<String> stopKeys = new HashSet<>();
        Set<Integer> stopOrders = new HashSet<>();
        Map<UUID, Port> portCache = new HashMap<>();

        for (TripPlanStopDraftDto stopDto : stopDtos) {
            if (stopDto.getClientKey() == null || stopDto.getClientKey().isBlank()) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "CLIENT_KEY_REQUIRED",
                        "clientKey của điểm dừng cảng không được để trống.");
            }
            if (!stopKeys.add(stopDto.getClientKey())) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "DUPLICATE_CLIENT_KEY",
                        "clientKey bị trùng lặp trong danh sách điểm dừng: "
                                + stopDto.getClientKey());
            }
            if (!stopOrders.add(stopDto.getStopOrder())) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "DUPLICATE_STOP_ORDER",
                        "stopOrder bị trùng lặp: " + stopDto.getStopOrder());
            }

            if (!portCache.containsKey(stopDto.getPortId())) {
                Port port =
                        portRepository
                                .findById(stopDto.getPortId())
                                .orElseThrow(
                                        () ->
                                                new ResourceNotFoundException(
                                                        "Port", stopDto.getPortId()));
                if (port.getStatus() != PortStatus.ACTIVE) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "INACTIVE_PORT",
                            "Cảng " + port.getPortCode() + " hiện không ở trạng thái ACTIVE.");
                }

                if (geography != null) geography.requireAvailable(port);
                // BE-11.2: Validate port country against Trip scope
                if (CountryScopeValidator.isDomestic(trip)) {
                    if (port.getCountryCode() != null
                            && !"VN".equalsIgnoreCase(port.getCountryCode().trim())) {
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "PORT_OUTSIDE_COUNTRY_SCOPE",
                                "Cảng '"
                                        + port.getPortName()
                                        + "' (mã: "
                                        + port.getPortCode()
                                        + ", quốc gia: "
                                        + port.getCountryCode()
                                        + ") không thuộc phạm vi quốc gia Việt Nam (VN) của chuyến"
                                        + " nội địa.");
                    }
                    if (trip.getDomesticRegions() != null && !trip.getDomesticRegions().isEmpty()) {
                        String region = resolveDomesticRegion(port);
                        if (region == null || !trip.getDomesticRegions().contains(region)) {
                            throw new BusinessException(
                                    HttpStatus.BAD_REQUEST,
                                    "PORT_OUTSIDE_DOMESTIC_REGION",
                                    "Cảng '"
                                            + port.getPortName()
                                            + "' (miền: "
                                            + (region != null ? region : "Chưa xác định")
                                            + ") không thuộc các miền đã đăng ký: "
                                            + String.join(", ", trip.getDomesticRegions()));
                        }
                    }
                } else if (CountryScopeValidator.isInternational(trip)) {
                    List<String> registeredCountries = trip.getCountryCodes();
                    if (registeredCountries == null || registeredCountries.isEmpty()) {
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "SCOPE_COUNTRY_REQUIRED",
                                "Chuyến đi quốc tế "
                                        + trip.getTripCode()
                                        + " chưa được cấu hình danh sách quốc gia (countryCodes).");
                    }
                    String country =
                            port.getCountryCode() != null
                                    ? port.getCountryCode().trim().toUpperCase()
                                    : "";
                    List<String> upperReg =
                            registeredCountries.stream().map(c -> c.trim().toUpperCase()).toList();
                    if (!upperReg.contains(country)) {
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "PORT_OUTSIDE_COUNTRY_SCOPE",
                                "Cảng '"
                                        + port.getPortName()
                                        + "' (mã: "
                                        + port.getPortCode()
                                        + ", quốc gia: "
                                        + country
                                        + ") không thuộc danh sách quốc gia đăng ký của Trip: "
                                        + String.join(", ", upperReg));
                    }
                }

                portCache.put(stopDto.getPortId(), port);
            }
        }

        var routeViolations = PortCallSequenceRules.validate(stopDtos.stream()
                .map(stop -> new PortCallSequenceRules.Call(stop.getClientKey(), stop.getStopOrder(),
                        stop.getPortId(), Boolean.TRUE.equals(stop.getIsDisembarkation())))
                .toList());
        if (!routeViolations.isEmpty()) {
            var violation = routeViolations.getFirst();
            throw new BusinessException(HttpStatus.BAD_REQUEST, violation.code(), violation.message(),
                    Map.of("clientKey", violation.call().key(), "field", violation.field()));
        }
        for (TripPlanStopDraftDto stop : stopDtos) {
            if (stop.getPlannedArrivalTime() == null || stop.getPlannedDepartureTime() == null) {
                String field = stop.getPlannedArrivalTime() == null
                        ? "plannedArrivalTime" : "plannedDepartureTime";
                throw new BusinessException(HttpStatus.BAD_REQUEST, "PORT_CALL_TIME_REQUIRED",
                        "Mỗi lượt ghé phải có giờ cập và giờ rời cảng cụ thể.",
                        Map.of("clientKey", stop.getClientKey(), "field", field));
            }
            if (invalidTerminalCallType(stop.getIsDisembarkation(), stop.getCallType())) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_TERMINAL_CALL_TYPE",
                        "Chọn kiểu ghé Thông thường cho cảng kết thúc.",
                        Map.of("clientKey", stop.getClientKey(), "field", "callType"));
            }
        }

        // BE-12: Port Call Timeline, Overlap, and Transit Time Invariants
        for (int i = 0; i < stopDtos.size(); i++) {
            TripPlanStopDraftDto stopA = stopDtos.get(i);
            Port portA = portCache.get(stopA.getPortId());
            long arrivalSecondA =
                    toTimelineSeconds(
                            stopA.getArrivalDayNumber(), stopA.getPlannedArrivalTime(), false);
            long departureSecondA =
                    toTimelineSeconds(
                            stopA.getDepartureDayNumber(), stopA.getPlannedDepartureTime(), true);

            // Invariant: departure must be strictly after arrival
            if (departureSecondA <= arrivalSecondA) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_PORT_CALL_TIMES",
                        "Tại điểm dừng '"
                                + stopA.getClientKey()
                                + "' ("
                                + (portA != null ? portA.getPortName() : "")
                                + "), thời điểm rời cảng (Ngày "
                                + stopA.getDepartureDayNumber()
                                + " "
                                + (stopA.getPlannedDepartureTime() != null
                                        ? stopA.getPlannedDepartureTime()
                                        : "")
                                + ") phải sau thời điểm cập cảng (Ngày "
                                + stopA.getArrivalDayNumber()
                                + " "
                                + (stopA.getPlannedArrivalTime() != null
                                        ? stopA.getPlannedArrivalTime()
                                        : "")
                                + ").");
            }

            for (int j = i + 1; j < stopDtos.size(); j++) {
                TripPlanStopDraftDto stopB = stopDtos.get(j);
                Port portB = portCache.get(stopB.getPortId());
                long arrivalSecondB =
                        toTimelineSeconds(
                                stopB.getArrivalDayNumber(), stopB.getPlannedArrivalTime(), false);
                long departureSecondB =
                        toTimelineSeconds(
                                stopB.getDepartureDayNumber(),
                                stopB.getPlannedDepartureTime(),
                                true);

                // Invariant: Overlap check arrA < depB && arrB < depA
                if (arrivalSecondA < departureSecondB && arrivalSecondB < departureSecondA) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "PORT_CALL_OVERLAP",
                            "Khoảng thời gian lưu cảng "
                                    + (portA != null ? portA.getPortName() : stopA.getClientKey())
                                    + " (Ngày "
                                    + stopA.getArrivalDayNumber()
                                    + " "
                                    + stopA.getPlannedArrivalTime()
                                    + " - Ngày "
                                    + stopA.getDepartureDayNumber()
                                    + " "
                                    + stopA.getPlannedDepartureTime()
                                    + ") chồng lấn với cảng "
                                    + (portB != null ? portB.getPortName() : stopB.getClientKey())
                                    + " (Ngày "
                                    + stopB.getArrivalDayNumber()
                                    + " "
                                    + stopB.getPlannedArrivalTime()
                                    + " - Ngày "
                                    + stopB.getDepartureDayNumber()
                                    + " "
                                    + stopB.getPlannedDepartureTime()
                                    + ").");
                }

                // Invariant: Non-positive transit time between two distinct ports on boundary
                if (departureSecondA == arrivalSecondB || departureSecondB == arrivalSecondA) {
                    if (!stopA.getPortId().equals(stopB.getPortId())) {
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "NON_POSITIVE_TRANSIT_TIME",
                                "Thời gian di chuyển giữa hai cảng khác nhau ("
                                        + (portA != null
                                                ? portA.getPortName()
                                                : stopA.getClientKey())
                                        + " -> "
                                        + (portB != null
                                                ? portB.getPortName()
                                                : stopB.getClientKey())
                                        + ") phải lớn hơn 0 (không thể cập cảng mới ngay tại thời"
                                        + " điểm rời cảng cũ mà không có thời gian di chuyển).");
                    }
                }

                // Invariant: stopOrder chronological sequence
                if (stopA.getStopOrder() != null && stopB.getStopOrder() != null) {
                    if (stopA.getStopOrder() < stopB.getStopOrder() && departureSecondA > arrivalSecondB) {
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "INVALID_STOP_SEQUENCE_TIME",
                                "Thứ tự điểm dừng ("
                                        + stopA.getStopOrder()
                                        + " -> "
                                        + stopB.getStopOrder()
                                        + ") không khớp với trình tự thời gian di chuyển (Cảng "
                                        + (portA != null
                                                ? portA.getPortName()
                                                : stopA.getClientKey())
                                        + " rời sau khi Cảng "
                                        + (portB != null
                                                ? portB.getPortName()
                                                : stopB.getClientKey())
                                        + " cập).");
                    } else if (stopB.getStopOrder() < stopA.getStopOrder() && departureSecondB > arrivalSecondA) {
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "INVALID_STOP_SEQUENCE_TIME",
                                "Thứ tự điểm dừng ("
                                        + stopB.getStopOrder()
                                        + " -> "
                                        + stopA.getStopOrder()
                                        + ") không khớp với trình tự thời gian di chuyển (Cảng "
                                        + (portB != null
                                                ? portB.getPortName()
                                                : stopB.getClientKey())
                                        + " rời sau khi Cảng "
                                        + (portA != null
                                                ? portA.getPortName()
                                                : stopA.getClientKey())
                                        + " cập).");
                    }
                }
            }
        }

        // BE-12b: Chronological sequence between Day 1 Departure (Cảng khởi hành) and stops
        TripPlanDay depDay = dayMap.get(1);
        LocalTime saveEffectiveDepTime =
                depDay != null && depDay.getPlannedDepartureTime() != null
                        ? depDay.getPlannedDepartureTime()
                        : (version.getTrip() != null ? version.getTrip().getEarliestDeparture() : null);
        if (depDay != null && depDay.getDeparturePort() != null && saveEffectiveDepTime != null
                && stopDtos.stream().noneMatch(s -> Boolean.TRUE.equals(s.getIsEmbarkation()))) {
            String day1Zone = depDay.getShipTimeZoneId() != null ? depDay.getShipTimeZoneId() : "Asia/Ho_Chi_Minh";
            for (TripPlanStopDraftDto stopDto : stopDtos) {
                Port stopPort = portCache.get(stopDto.getPortId());
                DepartureConflict conflict = checkDepartureStopSequence(
                        saveEffectiveDepTime,
                        day1Zone,
                        stopDto.getArrivalDayNumber(),
                        stopDto.getPlannedArrivalTime(),
                        stopPort != null ? stopPort.getTimeZoneId() : null,
                        stopPort != null ? stopPort.getPortName() : stopDto.getClientKey());
                if (conflict != null) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            conflict.code(),
                            conflict.message(),
                            Map.of("clientKey", stopDto.getClientKey(), "field", "plannedArrivalTime"));
                }
            }
        }

        // Map<String, TripPlanStop> existingStopMap
        Map<String, TripPlanStop> existingStopMap =
                version.getStops().stream()
                        .collect(Collectors.toMap(TripPlanStop::getClientKey, s -> s));

        List<TripPlanStop> updatedStops = new ArrayList<>();
        Map<String, TripPlanStop> activeStopKeyMap = new HashMap<>();

        for (TripPlanStopDraftDto stopDto : stopDtos) {
            TripPlanStop stop = existingStopMap.get(stopDto.getClientKey());
            if (stop == null) {
                stop = new TripPlanStop();
                stop.setVersion(version);
                stop.setClientKey(stopDto.getClientKey());
            }
            stop.setPort(portCache.get(stopDto.getPortId()));
            if (stopDto.getDestinationId() != null) {
                Destination dest =
                        destinationRepository
                                .findById(stopDto.getDestinationId())
                                .orElseThrow(
                                        () ->
                                                new ResourceNotFoundException(
                                                        "Destination", stopDto.getDestinationId()));
                stop.setDestination(dest);
            } // Legacy destinationId is independent of visits; omission must preserve it.
            stop.setStopOrder(stopDto.getStopOrder());
            stop.setArrivalDayNumber(stopDto.getArrivalDayNumber());
            stop.setPlannedArrivalTime(stopDto.getPlannedArrivalTime());
            stop.setDepartureDayNumber(stopDto.getDepartureDayNumber());
            stop.setPlannedDepartureTime(stopDto.getPlannedDepartureTime());
            stop.setCallType(
                    stopDto.getCallType() != null
                            ? stopDto.getCallType()
                            : CruiseStopCallType.NORMAL);
            stop.setArrivalMethod(
                    stopDto.getArrivalMethod() != null
                            ? stopDto.getArrivalMethod()
                            : CruiseStopArrivalMethod.BERTH);
            stop.setAllAboardDayNumber(stopDto.getAllAboardDayNumber());
            stop.setAllAboardTime(stopDto.getAllAboardTime());
            stop.setIsEmbarkation(Boolean.TRUE.equals(stopDto.getIsEmbarkation()));
            stop.setIsDisembarkation(Boolean.TRUE.equals(stopDto.getIsDisembarkation()));
            stop.setDisembarkationDayNumber(stopDto.getDisembarkationDayNumber());
            stop.setDisembarkationStartTime(stopDto.getDisembarkationStartTime());
            stop.setDisembarkationMinutes(stopDto.getDisembarkationMinutes());
            TemplateDisembarkationPolicy.validate(stop, false);

            // Older clients omitting visits must not erase children they do not understand.
            if (stopDto.getVisits() != null) {
                var oldVisits =
                        stop.getVisits().stream()
                                .collect(
                                        Collectors.toMap(
                                                DestinationVisit
                                                        ::getClientKey,
                                                v -> v));
                var nextVisits = new ArrayList<DestinationVisit>();
                for (var dto : stopDto.getVisits()) {
                    var visit = oldVisits.get(dto.clientKey());
                    if (dto.visitId() != null
                            && (visit == null || !dto.visitId().equals(visit.getVisitId())))
                        throw new BusinessException(
                                HttpStatus.BAD_REQUEST,
                                "VISIT_PARENT_MISMATCH",
                                "Lượt tham quan không thuộc lần ghé trong phiên bản này.");
                    if (visit == null) {
                        visit = new DestinationVisit();
                        visit.setStop(stop);
                        visit.setClientKey(dto.clientKey());
                    }
                    var destination =
                            destinationRepository
                                    .findById(dto.destinationId())
                                    .orElseThrow(
                                            () ->
                                                    new ResourceNotFoundException(
                                                            "Destination", dto.destinationId()));
                    boolean same =
                            visit.getDestination() != null
                                    && visit.getDestination()
                                            .getDestinationId()
                                            .equals(dto.destinationId());
                    if (!same
                            && destination.getStatus()
                                    != DestinationStatus.ACTIVE)
                        throw new BusinessException(
                                "INACTIVE_DESTINATION",
                                "Chọn điểm đến đang hoạt động cho lượt tham quan mới.");
                    visit.setDestination(destination);
                    visit.setSequence(dto.sequence());
                    visit.setDestinationNameSnapshot(null);
                    nextVisits.add(visit);
                }
                stop.getVisits().clear();
                stop.getVisits().addAll(nextVisits);
            }
            updatedStops.add(stop);
            activeStopKeyMap.put(stop.getClientKey(), stop);
        }

        // 3. Reconcile Entries
        List<TripPlanEntryDraftDto> entryDtos =
                request.getEntries() == null
                        ? List.of()
                        : request.getEntries().stream()
                                .filter(e -> e.getKind() != TripPlanEntryKind.SERVING_WINDOW)
                                .toList();
        Set<String> entryKeys = new HashSet<>();
        Map<String, ShoreDraftDetails> shoreDrafts = new HashMap<>();

        for (TripPlanEntryDraftDto entryDto : entryDtos) {
            if (entryDto.getClientKey() == null || entryDto.getClientKey().isBlank()) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "CLIENT_KEY_REQUIRED",
                        "clientKey của mục kế hoạch không được để trống.");
            }
            if (!entryKeys.add(entryDto.getClientKey())) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "DUPLICATE_CLIENT_KEY",
                        "clientKey bị trùng lặp trong mục kế hoạch: " + entryDto.getClientKey());
            }

            if (entryDto.getKind() == TripPlanEntryKind.SHORE_EXCURSION) {
                if (entryDto.getStopClientKey() == null
                        || !activeStopKeyMap.containsKey(entryDto.getStopClientKey())) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "SHORE_REQUIRES_STOP",
                            "Mục tham quan trên bờ '"
                                    + entryDto.getTitle()
                                    + "' bắt buộc phải liên kết với một điểm dừng cảng hợp lệ"
                                    + " (stopClientKey: "
                                    + entryDto.getStopClientKey()
                                    + ")");
                }

                // BE-12.3: Excursion must be within port call window
                TripPlanStop stop = activeStopKeyMap.get(entryDto.getStopClientKey());
                Port stopPort = stop.getPort();
                int excStartDay = entryDto.getStartDayNumber() != null ? entryDto.getStartDayNumber()
                        : entryDto.getDayNumber() != null ? entryDto.getDayNumber() : stop.getArrivalDayNumber();
                if (!dayMap.containsKey(excStartDay)) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_DAY_REFERENCE",
                            "Không tìm thấy ngày: " + excStartDay);
                }
                var shore = resolveShoreDraft(entryDto, stop, excStartDay);
                shoreDrafts.put(entryDto.getClientKey(), shore);
                int excEndDay = shore.endDay();
                TemplateDisembarkationPolicy.requireTour(stop, excEndDay, shore.endTime());
                long excStartSecond =
                        toTimelineSeconds(excStartDay, entryDto.getPlannedStartTime(), false);
                long excEndSecond = toTimelineSeconds(excEndDay, shore.endTime(), true);

                long stopArrivalSecond =
                        toTimelineSeconds(
                                stop.getArrivalDayNumber(), stop.getPlannedArrivalTime(), false);
                long depSecond =
                        toTimelineSeconds(
                                stop.getDepartureDayNumber(), stop.getPlannedDepartureTime(), true);
                int allAboardDay =
                        stop.getAllAboardDayNumber() != null
                                ? stop.getAllAboardDayNumber()
                                : stop.getDepartureDayNumber();
                long allAboardSecond =
                        stop.getAllAboardTime() != null
                                ? toTimelineSeconds(allAboardDay, stop.getAllAboardTime(), true)
                                : Long.MAX_VALUE;
                boolean useAllAboard = stop.getAllAboardTime() != null && allAboardSecond <= depSecond;
                int deadlineDay = useAllAboard ? allAboardDay : stop.getDepartureDayNumber();
                LocalTime deadlineTime =
                        useAllAboard ? stop.getAllAboardTime() : stop.getPlannedDepartureTime();
                long deadlineSecond = useAllAboard ? allAboardSecond : depSecond;

                if (excStartSecond < stopArrivalSecond) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "SHORE_EXCURSION_OUTSIDE_PORT_WINDOW",
                            "Tour tham quan trên bờ '"
                                    + shore.title()
                                    + "' không thể bắt đầu trước khi tàu cập cảng '"
                                    + (stopPort != null
                                            ? stopPort.getPortName()
                                            : stop.getClientKey())
                                    + "' (Giờ bắt đầu: Ngày "
                                    + excStartDay
                                    + " "
                                    + entryDto.getPlannedStartTime()
                                    + ", Giờ tàu cập: Ngày "
                                    + stop.getArrivalDayNumber()
                                    + " "
                                    + stop.getPlannedArrivalTime()
                                    + ").",
                            Map.of("clientKey", entryDto.getClientKey(), "field", "plannedStartTime"));
                }
                if (excEndSecond >= deadlineSecond) {
                    throw new BusinessException(
                            HttpStatus.BAD_REQUEST,
                            "SHORE_EXCURSION_OUTSIDE_PORT_WINDOW",
                            "Tour tham quan trên bờ '"
                                    + shore.title()
                                    + "' phải kết thúc trước hạn lên tàu / rời cảng '"
                                    + (stopPort != null
                                            ? stopPort.getPortName()
                                            : stop.getClientKey())
                                    + "' (Giờ kết thúc: Ngày "
                                    + excEndDay
                                    + " "
                                    + shore.endTime()
                                    + ", Hạn lên tàu: Ngày "
                                    + deadlineDay
                                    + " "
                                    + deadlineTime
                                    + ").",
                            Map.of("clientKey", entryDto.getClientKey(), "field", "plannedEndTime"));
                }
                if (excEndSecond <= excStartSecond) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST, "SHORE_EXCURSION_TIME_ORDER",
                            "Giờ kết thúc tour phải sau giờ bắt đầu.",
                            Map.of("clientKey", entryDto.getClientKey(), "field", "plannedEndTime"));
                }
            }
        }

        // Check reference integrity: stops to be removed must not have entries referencing them
        for (TripPlanStop existingStop : version.getStops()) {
            if (!activeStopKeyMap.containsKey(existingStop.getClientKey())) {
                boolean hasReferencingEntries =
                        entryDtos.stream()
                                .anyMatch(
                                        e ->
                                                existingStop
                                                        .getClientKey()
                                                        .equals(e.getStopClientKey()));
                if (hasReferencingEntries) {
                    throw new BusinessException(
                            HttpStatus.CONFLICT,
                            "REFERENCE_INTEGRITY_VIOLATION",
                            "Không thể xóa điểm dừng cảng "
                                    + existingStop.getClientKey()
                                    + " vì vẫn còn hoạt động tham quan trên bờ tham chiếu đến nó.");
                }
            }
        }

        version.getStops().clear();
        version.getStops().addAll(updatedStops);

        // Synchronize route type (tripType) based on embarkation/disembarkation ports
        syncTripTypeFromStops(version);

        Map<String, TripPlanEntry> existingEntryMap =
                version.getEntries().stream()
                        .collect(Collectors.toMap(TripPlanEntry::getClientKey, e -> e));

        List<TripPlanEntry> updatedEntries = new ArrayList<>(preservedLegacy);
        for (TripPlanEntryDraftDto entryDto : entryDtos) {
            var shore = shoreDrafts.get(entryDto.getClientKey());
            TripPlanEntry entry = existingEntryMap.get(entryDto.getClientKey());
            UUID sourceActivityId = entryDto.getSourceActivityId();
            if (sourceActivityId != null && (entry == null
                    || !sourceActivityId.equals(entry.getSourceActivityId())
                    || entryDto.getKind() != entry.getKind())) {
                boolean eligible = onboardActivityRepository.findById(sourceActivityId)
                        .filter(activity -> activity.isCatalogEntry() && activity.getCruise() == null
                                && activity.getStatus() != OnboardActivityStatus.CANCELLED)
                        .isPresent();
                if (!eligible) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "SOURCE_ACTIVITY_NOT_CATALOG",
                            "Chọn hoạt động dùng chung từ danh mục cho lịch trình mẫu.",
                            Map.of("clientKey", entryDto.getClientKey(), "field", "sourceActivityId"));
                }
            }
            if (entry == null) {
                entry = new TripPlanEntry();
                entry.setVersion(version);
                entry.setClientKey(entryDto.getClientKey());
            }

            Integer primaryDayNumber =
                    shore != null
                            ? shore.startDay()
                            : entryDto.getStartDayNumber() != null
                            ? entryDto.getStartDayNumber()
                            : entryDto.getDayNumber();
            TripPlanDay day = dayMap.get(primaryDayNumber);
            if (day == null) {
                throw new BusinessException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_DAY_REFERENCE",
                        "Không tìm thấy ngày: " + primaryDayNumber);
            }
            entry.setDay(day);
            entry.setKind(entryDto.getKind());

            if (entryDto.getKind() == TripPlanEntryKind.SHORE_EXCURSION) {
                entry.setStop(activeStopKeyMap.get(entryDto.getStopClientKey()));
            } else if (entryDto.getStopClientKey() != null) {
                entry.setStop(activeStopKeyMap.get(entryDto.getStopClientKey()));
            } else {
                entry.setStop(null);
            }

            entry.setSourceActivityId(entryDto.getSourceActivityId());
            entry.setSourceExcursionId(entryDto.getSourceExcursionId());
            entry.setServiceId(entryDto.getServiceId());
            entry.setSeriesClientKey(entryDto.getSeriesClientKey());
            if (shore != null && shore.sourceDestination() != null) {
                entry.setDestination(shore.sourceDestination());
            } else if (entryDto.getDestinationId() != null) {
                Destination dest =
                        destinationRepository
                                .findById(entryDto.getDestinationId())
                                .orElseThrow(
                                        () ->
                                                new ResourceNotFoundException(
                                                        "Destination",
                                                        entryDto.getDestinationId()));
                entry.setDestination(dest);
            } else {
                entry.setDestination(null);
            }

            entry.setTitle(shore == null ? entryDto.getTitle().trim() : shore.title());
            entry.setStartDayNumber(shore == null ? entryDto.getStartDayNumber() : shore.startDay());
            entry.setPlannedStartTime(entryDto.getPlannedStartTime());
            entry.setEndDayNumber(shore == null ? entryDto.getEndDayNumber() : shore.endDay());
            entry.setPlannedEndTime(shore == null ? entryDto.getPlannedEndTime() : shore.endTime());

            if (entryDto.getTimeZoneId() != null && !entryDto.getTimeZoneId().isBlank()) {
                entry.setTimeZoneId(entryDto.getTimeZoneId().trim());
            } else if (entryDto.getKind() == TripPlanEntryKind.SHORE_EXCURSION
                    && entry.getStop() != null
                    && entry.getStop().getPort() != null
                    && entry.getStop().getPort().getTimeZoneId() != null) {
                entry.setTimeZoneId(entry.getStop().getPort().getTimeZoneId());
            } else {
                entry.setTimeZoneId("Asia/Ho_Chi_Minh");
            }

            entry.setLocationText(shore == null ? entryDto.getLocationText() : shore.location());

            // Gán Deck và Cabin cho mục hoạt động / dịch vụ
            if (entryDto.getDeckId() != null && deckRepository != null) {
                entry.setDeck(deckRepository.findById(entryDto.getDeckId()).orElse(null));
            } else {
                entry.setDeck(null);
            }

            if (entryDto.getCabinId() != null && cabinRepository != null) {
                var cabin = cabinRepository.findById(entryDto.getCabinId()).orElse(null);
                entry.setCabin(cabin);
                if (entry.getDeck() == null && cabin != null && cabin.getDeck() != null) {
                    entry.setDeck(cabin.getDeck());
                }
            } else {
                entry.setCabin(null);
            }

            // Kế thừa vị trí (Deck/Cabin) và danh mục (Category) từ nguồn hoạt động nếu không chọn
            // thủ công
            if (entry.getSourceActivityId() != null && onboardActivityRepository != null) {
                var srcActOpt = onboardActivityRepository.findById(entry.getSourceActivityId());
                if (srcActOpt.isPresent()) {
                    var srcAct = srcActOpt.get();
                    if (entry.getDeck() == null && entry.getCabin() == null) {
                        if (srcAct.getDeck() != null) {
                            entry.setDeck(srcAct.getDeck());
                        }
                        if (srcAct.getCabin() != null) {
                            entry.setCabin(srcAct.getCabin());
                        }
                    }
                    if (entryDto.getCategory() == null && srcAct.getCategory() != null) {
                        entry.setCategory(srcAct.getCategory());
                    }
                }
            }

            if (entryDto.getCategory() != null) {
                entry.setCategory(entryDto.getCategory());
            }

            entry.setMeetingPoint(shore == null ? entryDto.getMeetingPoint() : shore.meetingPoint());
            entry.setNotes(shore == null ? entryDto.getNotes() : shore.notes());

            updatedEntries.add(entry);
        }

        version.getEntries().clear();
        version.getEntries().addAll(updatedEntries);

        // Calculate content hash
        version.setContentHash(computeContentHash(version));
        version.setUpdatedAt(Instant.now());

        version = versionRepository.save(version);
        versionRepository.flush();
        log.info(
                "Saved draft aggregate for Trip {} Version {} with new revision {}",
                trip.getTripCode(),
                version.getVersionNumber(),
                version.getRevision());

        if (auditService != null) {
            auditService.recordAudit(
                    actorId,
                    "SAVE_DRAFT",
                    "TripScheduleVersion",
                    version.getVersionId(),
                    "SUCCESS",
                    "Saved draft content with revision " + version.getRevision());
        }

        return mapToDetailResponse(version);
    }

    @Transactional(readOnly = true)
    public ValidationReport validateVersion(UUID versionId) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));
        List<PlanViolation> violations = validateVersionInternal(version);
        boolean hasErrors =
                violations.stream().anyMatch(v -> "ERROR".equalsIgnoreCase(v.getSeverity()));
        return ValidationReport.builder()
                .versionId(version.getVersionId())
                .revision(version.getRevision())
                .validForSubmit(!hasErrors)
                .violations(violations)
                .deferredChecks(List.of("FLEET_COMPATIBILITY_DEFERRED", "NEEDS_SAILING_DATE"))
                .policyVersion("v1.0")
                .build();
    }

    private BusinessException templateReviewRetired() {
        return new BusinessException(
                HttpStatus.GONE,
                "TEMPLATE_REVIEW_RETIRED",
                "Quy trình duyệt mẫu lịch trình đã dừng. Quản lý lịch trình kiểm tra và chốt mẫu;"
                    + " Quản lý vận hành xét duyệt kế hoạch của chuyến khởi hành riêng.");
    }

    @Transactional
    public TripScheduleVersionDetailResponse submitForReview(
            UUID tripId, Integer versionNumber, UUID actorId) {
        throw templateReviewRetired();
    }

    @Transactional
    public TripScheduleVersionDetailResponse submitForReviewById(
            UUID versionId, Long expectedRevision, UUID actorId) {
        throw templateReviewRetired();
    }

    @Transactional
    public TripScheduleVersionDetailResponse returnToDraft(
            UUID tripId, Integer versionNumber, VersionReturnRequest request, UUID actorId) {
        throw templateReviewRetired();
    }

    @Transactional
    public TripScheduleVersionDetailResponse returnToDraftById(
            UUID versionId, VersionReturnRequest request, UUID actorId) {
        throw templateReviewRetired();
    }

    @Transactional
    public TripScheduleVersionDetailResponse cancelDraft(
            UUID tripId, Integer versionNumber, VersionCancelRequest request, UUID actorId) {
        TripScheduleVersion version = getVersion(tripId, versionNumber);
        return executeCancelDraft(version, request, actorId);
    }

    @Transactional
    public TripScheduleVersionDetailResponse cancelDraftById(
            UUID versionId, VersionCancelRequest request, UUID actorId) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));
        return executeCancelDraft(version, request, actorId);
    }

    private TripScheduleVersionDetailResponse executeCancelDraft(
            TripScheduleVersion version, VersionCancelRequest request, UUID actorId) {
        if (version.getTrip().getStatus() == TripStatus.ARCHIVED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "TRIP_ARCHIVED",
                    "Không thể hủy phiên bản của Trip đã được lưu trữ (ARCHIVED)");
        }

        if (version.getStatus() != TripScheduleVersionStatus.DRAFT) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "INVALID_STATUS",
                    "Chỉ có thể hủy phiên bản ở trạng thái DRAFT.");
        }

        if (request != null
                && request.getExpectedRevision() != null
                && !request.getExpectedRevision().equals(version.getRevision())) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STALE_REVISION",
                    "Revision của phiên bản không khớp (expected: "
                            + request.getExpectedRevision()
                            + ", current: "
                            + version.getRevision()
                            + ")");
        }

        version.setStatus(TripScheduleVersionStatus.CANCELLED);
        if (request != null && request.getReason() != null && !request.getReason().isBlank()) {
            version.setRejectionReason(request.getReason().trim());
        }

        version = versionRepository.save(version);
        versionRepository.flush();
        log.info(
                "Cancelled draft Trip {} Version {} by user {}",
                version.getTrip().getTripCode(),
                version.getVersionNumber(),
                actorId);

        if (auditService != null) {
            String detail =
                    request != null && request.getReason() != null
                            ? request.getReason()
                            : "Cancelled draft version";
            auditService.recordAudit(
                    actorId,
                    "CANCEL_DRAFT",
                    "TripScheduleVersion",
                    version.getVersionId(),
                    "SUCCESS",
                    detail);
        }

        return mapToDetailResponse(version);
    }

    @Transactional
    public TripScheduleVersionDetailResponse withdraw(
            UUID tripId, Integer versionNumber, VersionWithdrawRequest request, UUID actorId) {
        throw templateReviewRetired();
    }

    @Transactional
    public TripScheduleVersionDetailResponse withdrawById(
            UUID versionId, VersionWithdrawRequest request, UUID actorId) {
        throw templateReviewRetired();
    }

    @Deprecated
    public TripScheduleVersionDetailResponse publishVersion(
            UUID tripId, Integer versionNumber, UUID actorId) {
        throw templateReviewRetired();
    }

    @Deprecated
    public TripScheduleVersionDetailResponse publishVersionById(
            UUID versionId, Long expectedRevision, UUID actorId) {
        throw templateReviewRetired();
    }

    /** CRM finalizes its own template. This is never OPS approval of a Cruise Plan. */
    @Transactional
    public TripScheduleVersionDetailResponse finalizeVersion(
            UUID versionId, Long expectedRevision, UUID actorId) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));
        if (actorId == null)
            throw new BusinessException(
                    HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication required");
        User approver =
                userRepository
                        .findById(actorId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                HttpStatus.FORBIDDEN,
                                                "FINALIZE_ROLE_REQUIRED",
                                                "Chỉ Quản lý lịch trình được chốt mẫu lịch"
                                                    + " trình."));
        if (!approver.hasRole(Role.CRUISE_MANAGER)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "FINALIZE_ROLE_REQUIRED",
                    "Chỉ Quản lý lịch trình được chốt mẫu lịch trình.");
        }
        if (version.getTrip().getStatus() == TripStatus.ARCHIVED)
            throw new BusinessException(
                    HttpStatus.CONFLICT, "TRIP_ARCHIVED", "Archived template cannot be finalized");
        if (expectedRevision == null || !expectedRevision.equals(version.getRevision()))
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "STALE_REVISION",
                    "Expected revision is required and must match");
        if (version.getStatus() != TripScheduleVersionStatus.DRAFT)
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "VERSION_FROZEN",
                    "Chỉ chốt mẫu đang soạn (DRAFT). Phiên bản theo quy trình duyệt cũ được giữ"
                        + " nguyên để tra cứu lịch sử.");
        // Revalidate in transaction
        List<PlanViolation> violations = validateVersionInternal(version);
        List<PlanViolation> errorViolations =
                violations.stream()
                        .filter(v -> "ERROR".equalsIgnoreCase(v.getSeverity()))
                        .collect(Collectors.toList());
        if (!errorViolations.isEmpty()) {
            PlanViolation first = errorViolations.get(0);
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    first.getCode(),
                    "Kế hoạch không đạt thẩm định khi xuất bản: " + first.getMessage(),
                    Map.of("violations", errorViolations));
        }

        version.getStops()
                .forEach(
                        stop -> {
                            stop.setPortFacts(PortFacts.capture(stop.getPort()));
                            stop.getVisits()
                                    .forEach(
                                            visit ->
                                                    visit.setDestinationNameSnapshot(
                                                            visit.getDestination()
                                                                    .getDestinationName()));
                        });
        version.getDays()
                .forEach(
                        day ->
                                day.setDeparturePortFacts(
                                        PortFacts.capture(
                                                day.getDeparturePort())));
        version.setContentHash(computeContentHash(version));
        version.setStatus(TripScheduleVersionStatus.PUBLISHED);
        version.setPublishedBy(approver);
        version.setPublishedAt(Instant.now());

        // Trip transitions to READY and durations are permanently locked
        version.getTrip().setStatus(TripStatus.READY);
        version.getTrip().setStructuralLockedAt(Instant.now());

        tripRepository.save(version.getTrip());
        tripRepository.flush();
        version = versionRepository.save(version);
        versionRepository.flush();
        log.info(
                "Published Trip {} Version {} successfully by approver {}",
                version.getTrip().getTripCode(),
                version.getVersionNumber(),
                actorId);

        if (auditService != null) {
            auditService.recordAudit(
                    actorId,
                    "FINALIZE",
                    "TripScheduleVersion",
                    version.getVersionId(),
                    "SUCCESS",
                    "Published version " + version.getVersionNumber());
        }

        return mapToDetailResponse(version);
    }

    @Transactional(readOnly = true)
    public List<TripAuditResponse> getVersionHistory(UUID versionId) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));

        List<AuditLog> logs =
                auditRepository != null
                        ? auditRepository.findByEntityIdOrderByOccurredAtDesc(
                                version.getVersionId())
                        : List.of();

        return logs.stream().map(this::mapToAuditResponse).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Page<TripAuditResponse> getVersionHistory(UUID versionId, Pageable pageable) {
        TripScheduleVersion version =
                versionRepository
                        .findById(versionId)
                        .orElseThrow(
                                () ->
                                        new ResourceNotFoundException(
                                                "TripScheduleVersion", versionId));

        if (auditRepository == null) {
            return Page.empty(pageable);
        }

        if (pageable == null) {
            pageable = PageRequest.of(0, 20);
        }
        if (pageable.getSort().isUnsorted()) {
            pageable =
                    PageRequest.of(
                            pageable.getPageNumber(),
                            pageable.getPageSize(),
                            Sort.by(Sort.Direction.DESC, "occurredAt"));
        }

        Page<AuditLog> logs =
                auditRepository.findByEntityIdOrderByOccurredAtDesc(
                        version.getVersionId(), pageable);
        return logs.map(this::mapToAuditResponse);
    }

    @Transactional(readOnly = true)
    public Page<TripReviewQueueItemResponse> getReviewQueue(Pageable pageable) {
        if (pageable == null) {
            pageable = PageRequest.of(0, 20);
        }
        if (pageable.getSort().isUnsorted()) {
            pageable =
                    PageRequest.of(
                            pageable.getPageNumber(),
                            pageable.getPageSize(),
                            Sort.by(
                                    Sort.Order.desc("submittedAt").nullsLast(),
                                    Sort.Order.asc("versionId")));
        }

        Page<TripScheduleVersion> versions =
                versionRepository.findReviewQueue(
                        TripScheduleVersionStatus.IN_REVIEW, TripStatus.ARCHIVED, pageable);

        return versions.map(
                v ->
                        TripReviewQueueItemResponse.builder()
                                .versionId(v.getVersionId())
                                .versionNumber(v.getVersionNumber())
                                .status(v.getStatus())
                                .revision(v.getRevision())
                                .submittedRevision(v.getSubmittedRevision())
                                .submittedAt(v.getSubmittedAt())
                                .submitterId(
                                        v.getSubmitter() != null
                                                ? v.getSubmitter().getUserId()
                                                : null)
                                .submitterName(
                                        v.getSubmitter() != null
                                                ? v.getSubmitter().getUsername()
                                                : null)
                                .creatorId(
                                        v.getCreator() != null ? v.getCreator().getUserId() : null)
                                .creatorName(
                                        v.getCreator() != null
                                                ? v.getCreator().getUsername()
                                                : null)
                                .tripId(v.getTrip().getTripId())
                                .tripCode(v.getTrip().getTripCode())
                                .tripName(v.getTrip().getName())
                                .durationGroup(v.getTrip().getDurationGroup())
                                .durationDays(v.getTrip().getDurationDays())
                                .durationNights(v.getTrip().getDurationNights())
                                .tripType(v.getTrip().getTripType())
                                .plannedScope(v.getTrip().getPlannedScope())
                                .createdAt(v.getCreatedAt())
                                .updatedAt(v.getUpdatedAt())
                                .build());
    }

    private TripAuditResponse mapToAuditResponse(AuditLog log) {
        String actorName = null;
        if (log.getActorUserId() != null) {
            actorName =
                    userRepository
                            .findById(log.getActorUserId())
                            .map(User::getUsername)
                            .orElse(null);
        }
        return TripAuditResponse.builder()
                .auditId(log.getAuditId())
                .actorUserId(log.getActorUserId())
                .actorName(actorName)
                .action(log.getAction())
                .entityType(log.getEntityType())
                .entityId(log.getEntityId())
                .result(log.getResult())
                .detail(log.getDetail())
                .occurredAt(log.getOccurredAt())
                .build();
    }

    @Transactional
    public TripScheduleVersionDetailResponse createNextDraftVersion(UUID tripId, UUID actorId) {
        Trip trip =
                tripRepository
                        .findById(tripId)
                        .orElseThrow(() -> new ResourceNotFoundException("Trip", tripId));

        if (trip.getStatus() == TripStatus.ARCHIVED) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "TRIP_ARCHIVED",
                    "Không thể tạo phiên bản mới trên Trip đã được lưu trữ (ARCHIVED)");
        }

        boolean hasPublished =
                versionRepository.findByTrip_TripIdOrderByVersionNumberAsc(tripId).stream()
                        .anyMatch(v -> v.getStatus() == TripScheduleVersionStatus.PUBLISHED);

        if (!hasPublished) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "NO_PUBLISHED_VERSION",
                    "Chỉ có thể tạo phiên bản tiếp theo khi đã có ít nhất một phiên bản được xuất"
                        + " bản (PUBLISHED).");
        }

        boolean hasUnfinished =
                versionRepository.existsByTrip_TripIdAndStatusIn(
                        tripId,
                        List.of(
                                TripScheduleVersionStatus.DRAFT,
                                TripScheduleVersionStatus.IN_REVIEW));

        if (hasUnfinished) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "CONCURRENT_UNFINISHED_VERSION",
                    "Đang có một phiên bản chưa hoàn tất (DRAFT hoặc IN_REVIEW). Vui lòng xử lý"
                        + " trước khi tạo phiên bản mới.");
        }

        TripScheduleVersion latestPublished =
                versionRepository.findByTrip_TripIdOrderByVersionNumberAsc(tripId).stream()
                        .filter(v -> v.getStatus() == TripScheduleVersionStatus.PUBLISHED)
                        .reduce((first, second) -> second)
                        .orElseThrow();

        LegacyTemplateContentPolicy.rejectLegacyClone(latestPublished);
        if (geographyCatalog != null) geographyCatalog.selection().requireAvailable(latestPublished);

        User creator = null;
        if (actorId != null) {
            creator = userRepository.findById(actorId).orElse(null);
        }

        int maxVersionNumber =
                versionRepository.findByTrip_TripIdOrderByVersionNumberAsc(tripId).stream()
                        .mapToInt(TripScheduleVersion::getVersionNumber)
                        .max()
                        .orElse(latestPublished.getVersionNumber());

        TripScheduleVersion newVersion = new TripScheduleVersion();
        newVersion.setTrip(trip);
        newVersion.setVersionNumber(maxVersionNumber + 1);
        newVersion.setStatus(TripScheduleVersionStatus.DRAFT);
        newVersion.setRevision(1L);
        newVersion.setCreator(creator);
        newVersion.setSourceVersionId(latestPublished.getVersionId());

        // Deep clone days
        Map<Integer, TripPlanDay> dayMap = new HashMap<>();
        List<TripPlanDay> clonedDays = new ArrayList<>();
        for (TripPlanDay oldDay : latestPublished.getDays()) {
            TripPlanDay newDay = new TripPlanDay();
            newDay.setVersion(newVersion);
            newDay.setDayNumber(oldDay.getDayNumber());
            newDay.setDayType(oldDay.getDayType());
            newDay.setDeparturePort(oldDay.getDeparturePort());
            newDay.setPlannedDepartureTime(oldDay.getPlannedDepartureTime());
            newDay.setShipTimeZoneId(oldDay.getShipTimeZoneId());
            newDay.setTitle(oldDay.getTitle());
            newDay.setDescription(oldDay.getDescription());
            clonedDays.add(newDay);
            dayMap.put(newDay.getDayNumber(), newDay);
        }
        newVersion.setDays(clonedDays);

        // Deep clone stops
        Map<String, TripPlanStop> stopMap = new HashMap<>();
        List<TripPlanStop> clonedStops = new ArrayList<>();
        for (TripPlanStop oldStop : latestPublished.getStops()) {
            TripPlanStop newStop = new TripPlanStop();
            newStop.setVersion(newVersion);
            newStop.setClientKey(oldStop.getClientKey());
            newStop.setPort(oldStop.getPort());
            newStop.setDestination(oldStop.getDestination());
            for (var oldVisit : oldStop.getVisits()) {
                var visit = new DestinationVisit();
                visit.setStop(newStop);
                visit.setClientKey(oldVisit.getClientKey());
                visit.setDestination(oldVisit.getDestination());
                visit.setSequence(oldVisit.getSequence());
                newStop.getVisits().add(visit);
            }
            newStop.setStopOrder(oldStop.getStopOrder());
            newStop.setArrivalDayNumber(oldStop.getArrivalDayNumber());
            newStop.setPlannedArrivalTime(oldStop.getPlannedArrivalTime());
            newStop.setDepartureDayNumber(oldStop.getDepartureDayNumber());
            newStop.setPlannedDepartureTime(oldStop.getPlannedDepartureTime());
            newStop.setCallType(oldStop.getCallType());
            newStop.setArrivalMethod(oldStop.getArrivalMethod());
            newStop.setAllAboardDayNumber(oldStop.getAllAboardDayNumber());
            newStop.setAllAboardTime(oldStop.getAllAboardTime());
            newStop.setIsEmbarkation(oldStop.getIsEmbarkation());
            newStop.setIsDisembarkation(oldStop.getIsDisembarkation());
            newStop.setDisembarkationDayNumber(oldStop.getDisembarkationDayNumber());
            newStop.setDisembarkationStartTime(oldStop.getDisembarkationStartTime());
            newStop.setDisembarkationMinutes(oldStop.getDisembarkationMinutes());
            clonedStops.add(newStop);
            stopMap.put(newStop.getClientKey(), newStop);
        }
        newVersion.setStops(clonedStops);

        // Deep clone entries
        List<TripPlanEntry> clonedEntries = new ArrayList<>();
        for (TripPlanEntry oldEntry : latestPublished.getEntries()) {
            TripPlanEntry newEntry = new TripPlanEntry();
            newEntry.setVersion(newVersion);
            newEntry.setClientKey(oldEntry.getClientKey());
            newEntry.setDay(dayMap.get(oldEntry.getDay().getDayNumber()));
            newEntry.setKind(oldEntry.getKind());
            newEntry.setCategory(oldEntry.getCategory());
            if (oldEntry.getStop() != null) {
                newEntry.setStop(stopMap.get(oldEntry.getStop().getClientKey()));
            }
            newEntry.setSourceActivityId(oldEntry.getSourceActivityId());
            newEntry.setSourceExcursionId(oldEntry.getSourceExcursionId());
            newEntry.setServiceId(oldEntry.getServiceId());
            newEntry.setSeriesClientKey(oldEntry.getSeriesClientKey());
            newEntry.setDestination(oldEntry.getDestination());
            newEntry.setTitle(oldEntry.getTitle());
            newEntry.setStartDayNumber(oldEntry.getStartDayNumber());
            newEntry.setPlannedStartTime(oldEntry.getPlannedStartTime());
            newEntry.setEndDayNumber(oldEntry.getEndDayNumber());
            newEntry.setPlannedEndTime(oldEntry.getPlannedEndTime());
            newEntry.setTimeZoneId(oldEntry.getTimeZoneId());
            newEntry.setLocationText(oldEntry.getLocationText());
            newEntry.setDeck(oldEntry.getDeck());
            newEntry.setCabin(oldEntry.getCabin());
            newEntry.setMeetingPoint(oldEntry.getMeetingPoint());
            newEntry.setNotes(oldEntry.getNotes());
            clonedEntries.add(newEntry);
        }
        newVersion.setEntries(clonedEntries);
        newVersion.setContentHash(computeContentHash(newVersion));

        newVersion = versionRepository.save(newVersion);
        log.info(
                "Created next draft Version {} for Trip {} by user {}",
                newVersion.getVersionNumber(),
                trip.getTripCode(),
                actorId);

        return mapToDetailResponse(newVersion);
    }

    /**
     * Đồng bộ kiểu tuyến (tripType: ROUND_TRIP / ONE_WAY) dựa trên cảng đón và cảng trả thực tế. Tự
     * động cập nhật kiểu tuyến khi đổi cảng đón/trả để người dùng không bị mắc kẹt lỗi
     * TRIP_TYPE_MISMATCH.
     */
    public void syncTripTypeFromStops(TripScheduleVersion version) {
        if (version == null || version.getTrip() == null || version.getStops() == null) {
            return;
        }
        Trip trip = version.getTrip();
        TripPlanStop embarkStop =
                version.getStops().stream()
                        .filter(s -> Boolean.TRUE.equals(s.getIsEmbarkation()))
                        .findFirst()
                        .orElse(null);
        TripPlanStop disembarkStop =
                version.getStops().stream()
                        .filter(s -> Boolean.TRUE.equals(s.getIsDisembarkation()))
                        .findFirst()
                        .orElse(null);

        Port originPort =
                version.getDays().stream()
                        .filter(d -> Integer.valueOf(1).equals(d.getDayNumber()))
                        .map(TripPlanDay::getDeparturePort)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(embarkStop == null ? null : embarkStop.getPort());
        if (originPort != null && disembarkStop != null && disembarkStop.getPort() != null) {
            boolean samePort =
                    Objects.equals(originPort.getPortId(), disembarkStop.getPort().getPortId());
            ItineraryType inferredType =
                    samePort ? ItineraryType.ROUND_TRIP : ItineraryType.ONE_WAY;
            if (trip.getTripType() != inferredType) {
                trip.setTripType(inferredType);
                if (tripRepository != null && trip.getTripId() != null) {
                    tripRepository.save(trip);
                }
            }
        }
    }

    public List<PlanViolation> validateVersionInternal(TripScheduleVersion version) {
        List<PlanViolation> violations = new ArrayList<>();
        if (geographyCatalog != null && version.getStatus() == TripScheduleVersionStatus.DRAFT) {
            List<String> unavailable = geographyCatalog.selection().unavailable(version);
            if (!unavailable.isEmpty()) {
                violations.add(PlanViolation.builder()
                        .code("TRIP_GEOGRAPHY_UNAVAILABLE")
                        .severity("ERROR")
                        .entityType("VERSION")
                        .field("geography")
                        .fieldPath("trip.geography")
                        .actionHint("RECREATE_DRAFT")
                        .message(TripGeographyCatalog.recreateMessage(unavailable))
                        .build());
            }
        }
        Trip trip = version.getTrip();
        List<TripPlanDay> days = version.getDays();
        List<TripPlanStop> stops = version.getStops();
        List<TripPlanEntry> entries = version.getEntries();
        for (var stop : stops) {
            try { TemplateDisembarkationPolicy.validate(stop, true); }
            catch (BusinessException ex) {
                violations.add(PlanViolation.builder().code(ex.getCode()).severity("ERROR")
                        .entityType("STOP").clientKey(stop.getClientKey())
                        .field("disembarkationStartTime").message(ex.getMessage()).build());
            }
        }
        for (var entry : entries) {
            if (entry.getKind() != TripPlanEntryKind.SHORE_EXCURSION || entry.getStop() == null) continue;
            try { TemplateDisembarkationPolicy.requireTour(entry.getStop(), entry.getEndDayNumber(), entry.getPlannedEndTime()); }
            catch (BusinessException ex) {
                violations.add(PlanViolation.builder().code(ex.getCode()).severity("ERROR")
                        .entityType("ENTRY").clientKey(entry.getClientKey())
                        .field("plannedEndTime").message(ex.getMessage()).build());
            }
        }

        Set<Integer> actualDayNumbers =
                days.stream().map(TripPlanDay::getDayNumber).collect(Collectors.toSet());
        if (actualDayNumbers.size() != days.size()
                || IntStream.rangeClosed(1, days.size())
                        .anyMatch(n -> !actualDayNumbers.contains(n))) {
            violations.add(
                    PlanViolation.builder()
                            .code("INVALID_DAY_SEQUENCE")
                            .severity("ERROR")
                            .entityType("VERSION")
                            .field("days")
                            .fieldPath("days")
                            .actionHint("ADJUST_DAY_COUNT")
                            .message(
                                    "Các ngày trong lịch trình phải duy nhất và liên tiếp từ ngày"
                                        + " 1.")
                            .build());
        }

        // Validate the built itinerary, not a duration entered again by the client.
        if (trip.getDurationGroup() == null || !trip.getDurationGroup().isValidDays(days.size())) {
            violations.add(
                    PlanViolation.builder()
                            .code("INVALID_DURATION")
                            .severity("ERROR")
                            .entityType("VERSION")
                            .field("durationGroup")
                            .fieldPath("trip.durationGroup")
                            .actionHint("ADJUST_DAY_COUNT")
                            .message(
                                    "Số ngày trong lịch trình ("
                                            + days.size()
                                            + ") không thuộc nhóm thời lượng đã chọn.")
                            .build());
        }

        // 1. Validate Day Count
        if (days.size() != trip.getDurationDays()) {
            violations.add(
                    PlanViolation.builder()
                            .code("INVALID_DAY_COUNT")
                            .severity("ERROR")
                            .entityType("VERSION")
                            .field("durationDays")
                            .fieldPath("trip.durationDays")
                            .actionHint("ADJUST_DAY_COUNT")
                            .message(
                                    "Số ngày trong lịch trình ("
                                            + days.size()
                                            + ") không khớp với số ngày của Trip ("
                                            + trip.getDurationDays()
                                            + ")")
                            .build());
        }

        // 2. Validate Day Type
        for (TripPlanDay day : days) {
            if (day.getDayType() == null) {
                violations.add(
                        PlanViolation.builder()
                                .code("DAY_TYPE_REQUIRED")
                                .severity("ERROR")
                                .entityType("DAY")
                                .dayNumber(day.getDayNumber())
                                .field("dayType")
                                .fieldPath("days[" + day.getDayNumber() + "].dayType")
                                .actionHint("SELECT_DAY_TYPE")
                                .message(
                                        "Ngày "
                                                + day.getDayNumber()
                                                + " chưa được xác định loại ngày (PORT_DAY hoặc"
                                                + " SEA_DAY)")
                                .build());
            }
        }

        for (TripPlanDay day : days) {
            if (day.getDayNumber() != null
                    && day.getDayNumber().equals(trip.getDurationDays())
                    && day.getDayType() != ItineraryDayType.PORT_DAY) {
                violations.add(
                        PlanViolation.builder()
                                .code("END_DAY_REQUIRES_PORT")
                                .severity("ERROR")
                                .entityType("DAY")
                                .dayNumber(day.getDayNumber())
                                .field("dayType")
                                .fieldPath("days[" + day.getDayNumber() + "].dayType")
                                .actionHint("SELECT_PORT_DAY")
                                .message("Ngày kết thúc phải chọn cảng trả khách.")
                                .build());
            }
        }

        TripPlanDay departureDay =
                days.stream()
                        .filter(d -> Integer.valueOf(1).equals(d.getDayNumber()))
                        .findFirst()
                        .orElse(null);
        if (departureDay != null) {
            if (departureDay.getDeparturePort() == null
                    || departureDay.getDeparturePort().getStatus() != PortStatus.ACTIVE) {
                violations.add(
                        PlanViolation.builder()
                                .code("DEPARTURE_PORT_REQUIRED")
                                .severity("ERROR")
                                .entityType("DAY")
                                .dayNumber(1)
                                .field("departurePortId")
                                .fieldPath("days[1].departurePortId")
                                .actionHint("SELECT_DEPARTURE_PORT")
                                .message(
                                        "Chọn cảng khởi hành đang hoạt động cho ngày 1, kể cả khi ở"
                                            + " trên biển.")
                                .build());
            }
            if (departureDay.getDeparturePort() != null) {
                try {
                    CountryScopeValidator.validatePort(
                            departureDay.getDeparturePort(), trip, "Cảng khởi hành");
                    if (CountryScopeValidator.isDomestic(trip)
                            && trip.getDomesticRegions() != null
                            && !trip.getDomesticRegions().isEmpty()
                            && !trip.getDomesticRegions()
                                    .contains(
                                            resolveDomesticRegion(departureDay.getDeparturePort())))
                        throw new BusinessException(
                                "PORT_OUTSIDE_DOMESTIC_REGION",
                                "Cảng khởi hành không thuộc miền đã chọn.");
                } catch (BusinessException ex) {
                    violations.add(
                            PlanViolation.builder()
                                    .code(ex.getCode())
                                    .severity("ERROR")
                                    .entityType("DAY")
                                    .dayNumber(1)
                                    .field("departurePortId")
                                    .fieldPath("days[1].departurePortId")
                                    .message(ex.getMessage())
                                    .build());
                }
            }
            boolean hasTripDepartureWindow =
                    version.getTrip() != null
                            && version.getTrip().getEarliestDeparture() != null
                            && version.getTrip().getLatestDeparture() != null;
            if (departureDay.getPlannedDepartureTime() == null && !hasTripDepartureWindow) {
                violations.add(
                        PlanViolation.builder()
                                .code("DEPARTURE_TIME_REQUIRED")
                                .severity("ERROR")
                                .entityType("DAY")
                                .dayNumber(1)
                                .field("plannedDepartureTime")
                                .fieldPath("days[1].plannedDepartureTime")
                                .actionHint("SET_DEPARTURE_TIME")
                                .message("Nhập giờ khởi hành dự kiến theo giờ Việt Nam.")
                                .build());
            }
        }

        // 3. Validate Empty Schedule
        if (stops.isEmpty() && entries.isEmpty()) {
            violations.add(
                    PlanViolation.builder()
                            .code("EMPTY_SCHEDULE")
                            .severity("ERROR")
                            .entityType("VERSION")
                            .field("stops")
                            .fieldPath("stops")
                            .actionHint("ADD_STOP")
                            .message("Lịch trình không thể hoàn toàn trống rỗng khi gửi phê duyệt.")
                            .build());
        }

        // Map occupancy of stops per day
        Map<Integer, List<TripPlanStop>> stopsByDay = new HashMap<>();
        for (int i = 1; i <= trip.getDurationDays(); i++) {
            stopsByDay.put(i, new ArrayList<>());
        }

        for (var violation : PortCallSequenceRules.validate(stops.stream()
                .map(stop -> new PortCallSequenceRules.Call(stop.getClientKey(), stop.getStopOrder(),
                        stop.getPort() == null ? null : stop.getPort().getPortId(),
                        Boolean.TRUE.equals(stop.getIsDisembarkation())))
                .toList())) {
            violations.add(PlanViolation.builder()
                    .code(violation.code()).severity("ERROR").entityType("STOP")
                    .clientKey(violation.call().key()).field(violation.field())
                    .fieldPath("stops[clientKey=" + violation.call().key() + "]." + violation.field())
                    .message(violation.message()).build());
        }

        boolean hasEmbarkation = false;
        boolean hasDisembarkation = false;

        for (TripPlanStop stop : stops) {
            if (invalidTerminalCallType(stop.getIsDisembarkation(), stop.getCallType())) {
                violations.add(PlanViolation.builder()
                        .code("INVALID_TERMINAL_CALL_TYPE").severity("ERROR").entityType("STOP")
                        .clientKey(stop.getClientKey()).dayNumber(stop.getArrivalDayNumber())
                        .field("callType").fieldPath("stops[clientKey=" + stop.getClientKey() + "].callType")
                        .message("Chọn kiểu ghé Thông thường cho cảng kết thúc.").build());
            }
            if (stop.getArrivalDayNumber() < 1
                    || stop.getDepartureDayNumber() > trip.getDurationDays()
                    || stop.getArrivalDayNumber() > stop.getDepartureDayNumber()) {
                violations.add(
                        PlanViolation.builder()
                                .code("INVALID_STOP_DAY_INTERVAL")
                                .severity("ERROR")
                                .entityType("STOP")
                                .clientKey(stop.getClientKey())
                                .dayNumber(stop.getArrivalDayNumber())
                                .field("arrivalDayNumber")
                                .fieldPath(
                                        "stops[clientKey="
                                                + stop.getClientKey()
                                                + "].arrivalDayNumber")
                                .actionHint("EDIT_STOP_DAYS")
                                .message(
                                        "Khoảng ngày của điểm dừng "
                                                + stop.getClientKey()
                                                + " không hợp lệ ("
                                                + stop.getArrivalDayNumber()
                                                + " -> "
                                                + stop.getDepartureDayNumber()
                                                + ")")
                                .build());
            } else {
                for (int d = stop.getArrivalDayNumber(); d <= stop.getDepartureDayNumber(); d++) {
                    stopsByDay.get(d).add(stop);
                }
            }

            if (Boolean.TRUE.equals(stop.getIsEmbarkation())) {
                if (stop.getArrivalDayNumber() != 1) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("EMBARKATION_MUST_BE_DAY_1")
                                    .severity("ERROR")
                                    .entityType("STOP")
                                    .clientKey(stop.getClientKey())
                                    .dayNumber(stop.getArrivalDayNumber())
                                    .field("isEmbarkation")
                                    .fieldPath(
                                            "stops[clientKey="
                                                    + stop.getClientKey()
                                                    + "].isEmbarkation")
                                    .actionHint("EDIT_EMBARKATION")
                                    .message(
                                            "Cảng đón khách (Embarkation) chỉ được đặt tại Ngày 1"
                                                + " (hiện tại đặt ở Ngày "
                                                    + stop.getArrivalDayNumber()
                                                    + ")")
                                    .build());
                }
                hasEmbarkation = true;
            }

            if (Boolean.TRUE.equals(stop.getIsDisembarkation())) {
                if (!stop.getDepartureDayNumber().equals(trip.getDurationDays())) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("DISEMBARKATION_MUST_BE_LAST_DAY")
                                    .severity("ERROR")
                                    .entityType("STOP")
                                    .clientKey(stop.getClientKey())
                                    .dayNumber(stop.getDepartureDayNumber())
                                    .field("isDisembarkation")
                                    .fieldPath(
                                            "stops[clientKey="
                                                    + stop.getClientKey()
                                                    + "].isDisembarkation")
                                    .actionHint("EDIT_DISEMBARKATION")
                                    .message(
                                            "Cảng trả khách (Disembarkation) chỉ được đặt tại Ngày"
                                                + " cuối cùng ("
                                                    + trip.getDurationDays()
                                                    + "), hiện tại đặt ở Ngày "
                                                    + stop.getDepartureDayNumber())
                                    .build());
                }
                hasDisembarkation = true;
            }

            if (stop.getPlannedArrivalTime() == null || stop.getPlannedDepartureTime() == null) {
                String field = stop.getPlannedArrivalTime() == null
                        ? "plannedArrivalTime" : "plannedDepartureTime";
                violations.add(PlanViolation.builder().code("PORT_CALL_TIME_REQUIRED")
                        .severity("ERROR").entityType("STOP").clientKey(stop.getClientKey())
                        .dayNumber(stop.getArrivalDayNumber()).field(field)
                        .fieldPath("stops[clientKey=" + stop.getClientKey() + "]." + field)
                        .message("Mỗi lượt ghé phải có giờ cập và giờ rời cảng cụ thể.").build());
            }

            // Time logic for port call (both same day and cross day)
            long stopArrivalSecond =
                    toTimelineSeconds(
                            stop.getArrivalDayNumber(), stop.getPlannedArrivalTime(), false);
            long stopDepartureSecond =
                    toTimelineSeconds(
                            stop.getDepartureDayNumber(), stop.getPlannedDepartureTime(), true);
            if (stopDepartureSecond <= stopArrivalSecond) {
                violations.add(
                        PlanViolation.builder()
                                .code("INVALID_PORT_CALL_TIMES")
                                .severity("ERROR")
                                .entityType("STOP")
                                .clientKey(stop.getClientKey())
                                .dayNumber(stop.getArrivalDayNumber())
                                .field("plannedDepartureTime")
                                .fieldPath(
                                        "stops[clientKey="
                                                + stop.getClientKey()
                                                + "].plannedDepartureTime")
                                .actionHint("EDIT_PORT_CALL_TIMES")
                                .message(
                                        "Tại ngày "
                                                + stop.getArrivalDayNumber()
                                                + " (cảng "
                                                + (stop.getPort() != null
                                                        ? stop.getPort().getPortName()
                                                        : "")
                                                + "), thời điểm rời cảng ("
                                                + stop.getPlannedDepartureTime()
                                                + ") phải sau thời điểm cập cảng ("
                                                + stop.getPlannedArrivalTime()
                                                + ")")
                                .build());
            }

            // All aboard logic: must be strictly after arrival and <= departure
            if (stop.getAllAboardTime() != null) {
                int aaDay =
                        stop.getAllAboardDayNumber() != null
                                ? stop.getAllAboardDayNumber()
                                : stop.getDepartureDayNumber();
                long aaSec = toTimelineSeconds(aaDay, stop.getAllAboardTime(), false);
                boolean invalidAllAboard =
                        (stop.getPlannedArrivalTime() != null && aaSec <= stopArrivalSecond)
                                || (stop.getPlannedDepartureTime() != null && aaSec > stopDepartureSecond);
                if (invalidAllAboard) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("INVALID_ALL_ABOARD_TIME")
                                    .severity("ERROR")
                                    .entityType("STOP")
                                    .clientKey(stop.getClientKey())
                                    .dayNumber(stop.getDepartureDayNumber())
                                    .field("allAboardTime")
                                    .fieldPath(
                                            "stops[clientKey="
                                                    + stop.getClientKey()
                                                    + "].allAboardTime")
                                    .actionHint("SET_ALL_ABOARD_TIME")
                                    .message(
                                            "Giờ tất cả lên tàu phải sau giờ tàu đến và trước hoặc bằng giờ rời cảng.")
                                    .build());
                }
            }

            boolean hasExcursionOnStop =
                    entries.stream()
                            .anyMatch(
                                    e ->
                                            e.getKind() == TripPlanEntryKind.SHORE_EXCURSION
                                                    && e.getStop() != null
                                                    && ((stop.getClientKey() != null
                                                                    && stop.getClientKey()
                                                                            .equals(
                                                                                    e.getStop()
                                                                                            .getClientKey()))
                                                            || (stop.getStopId() != null
                                                                    && stop.getStopId()
                                                                            .equals(
                                                                                    e.getStop()
                                                                                            .getStopId()))));
            if (hasExcursionOnStop && stop.getAllAboardTime() == null) {
                violations.add(
                        PlanViolation.builder()
                                .code("ALL_ABOARD_REQUIRED_FOR_EXCURSION")
                                .severity("ERROR")
                                .entityType("STOP")
                                .clientKey(stop.getClientKey())
                                .dayNumber(stop.getDepartureDayNumber())
                                .field("allAboardTime")
                                .fieldPath(
                                        "stops[clientKey="
                                                + stop.getClientKey()
                                                + "].allAboardTime")
                                .actionHint("SET_ALL_ABOARD_TIME")
                                .message(
                                        "Điểm dừng "
                                                + stop.getClientKey()
                                                + " có tour tham quan trên bờ nhưng chưa thiết lập"
                                                + " giờ tất cả lên tàu (allAboardTime).")
                                .build());
            }
        }

        // BE-12: Overlap check between all pairs of stops
        for (int i = 0; i < stops.size(); i++) {
            TripPlanStop stopA = stops.get(i);
            long arrA =
                    toTimelineSeconds(
                            stopA.getArrivalDayNumber(), stopA.getPlannedArrivalTime(), false);
            long depA =
                    toTimelineSeconds(
                            stopA.getDepartureDayNumber(), stopA.getPlannedDepartureTime(), true);

            for (int j = i + 1; j < stops.size(); j++) {
                TripPlanStop stopB = stops.get(j);
                long arrB =
                        toTimelineSeconds(
                                stopB.getArrivalDayNumber(), stopB.getPlannedArrivalTime(), false);
                long depB =
                        toTimelineSeconds(
                                stopB.getDepartureDayNumber(),
                                stopB.getPlannedDepartureTime(),
                                true);

                if (arrA < depB && arrB < depA) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("PORT_CALL_OVERLAP")
                                    .severity("ERROR")
                                    .entityType("STOP")
                                    .clientKey(stopA.getClientKey())
                                    .dayNumber(stopA.getArrivalDayNumber())
                                    .field("plannedArrivalTime")
                                    .fieldPath(
                                            "stops[clientKey="
                                                    + stopA.getClientKey()
                                                    + "].plannedArrivalTime")
                                    .actionHint("ADJUST_PORT_CALL_SCHEDULE")
                                    .message(
                                            "Khoảng thời gian lưu cảng '"
                                                    + (stopA.getPort() != null
                                                            ? stopA.getPort().getPortName()
                                                            : stopA.getClientKey())
                                                    + "' bị chồng lấn với cảng '"
                                                    + (stopB.getPort() != null
                                                            ? stopB.getPort().getPortName()
                                                            : stopB.getClientKey())
                                                    + "'.")
                                    .build());
                }

                if (depA == arrB || depB == arrA) {
                    if (stopA.getPort() != null
                            && stopB.getPort() != null
                            && !Objects.equals(
                                    stopA.getPort().getPortId(), stopB.getPort().getPortId())) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("NON_POSITIVE_TRANSIT_TIME")
                                        .severity("ERROR")
                                        .entityType("STOP")
                                        .clientKey(stopA.getClientKey())
                                        .dayNumber(stopA.getDepartureDayNumber())
                                        .field("plannedDepartureTime")
                                        .fieldPath(
                                                "stops[clientKey="
                                                        + stopA.getClientKey()
                                                        + "].plannedDepartureTime")
                                        .actionHint("ADD_TRANSIT_BUFFER")
                                        .message(
                                                "Thời gian di chuyển giữa hai cảng khác nhau ("
                                                        + stopA.getPort().getPortName()
                                                        + " -> "
                                                        + stopB.getPort().getPortName()
                                                        + ") phải lớn hơn 0.")
                                        .build());
                    }
                }

                if (stopA.getStopOrder() != null && stopB.getStopOrder() != null) {
                    if (stopA.getStopOrder() < stopB.getStopOrder() && depA > arrB) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("INVALID_STOP_SEQUENCE_TIME")
                                        .severity("ERROR")
                                        .entityType("STOP")
                                        .clientKey(stopA.getClientKey())
                                        .dayNumber(stopA.getDepartureDayNumber())
                                        .field("stopOrder")
                                        .fieldPath(
                                                "stops[clientKey="
                                                        + stopA.getClientKey()
                                                        + "].stopOrder")
                                        .actionHint("REORDER_STOPS_OR_ADJUST_TIMES")
                                        .message(
                                                "Thứ tự điểm dừng ("
                                                        + stopA.getStopOrder()
                                                        + " -> "
                                                        + stopB.getStopOrder()
                                                        + ") không khớp với trình tự thời gian di"
                                                        + " chuyển.")
                                        .build());
                    } else if (stopB.getStopOrder() < stopA.getStopOrder() && depB > arrA) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("INVALID_STOP_SEQUENCE_TIME")
                                        .severity("ERROR")
                                        .entityType("STOP")
                                        .clientKey(stopB.getClientKey())
                                        .dayNumber(stopB.getDepartureDayNumber())
                                        .field("stopOrder")
                                        .fieldPath(
                                                "stops[clientKey="
                                                        + stopB.getClientKey()
                                                        + "].stopOrder")
                                        .actionHint("REORDER_STOPS_OR_ADJUST_TIMES")
                                        .message(
                                                "Thứ tự điểm dừng ("
                                                        + stopB.getStopOrder()
                                                        + " -> "
                                                        + stopA.getStopOrder()
                                                        + ") không khớp với trình tự thời gian di"
                                                        + " chuyển.")
                                        .build());
                    }
                }
            }
        }

        // Validate Day 1 Departure Time against first stops in compatible clock
        LocalTime validateEffectiveDepTime =
                departureDay != null && departureDay.getPlannedDepartureTime() != null
                        ? departureDay.getPlannedDepartureTime()
                        : (version.getTrip() != null ? version.getTrip().getEarliestDeparture() : null);
        if (departureDay != null && departureDay.getDeparturePort() != null
                && validateEffectiveDepTime != null && !hasEmbarkation) {
            String day1Zone = departureDay.getShipTimeZoneId() != null
                    ? departureDay.getShipTimeZoneId() : "Asia/Ho_Chi_Minh";
            for (TripPlanStop stop : stops) {
                Port stopPort = stop.getPort();

                DepartureConflict conflict = checkDepartureStopSequence(
                        validateEffectiveDepTime,
                        day1Zone,
                        stop.getArrivalDayNumber(),
                        stop.getPlannedArrivalTime(),
                        stopPort != null ? stopPort.getTimeZoneId() : null,
                        stopPort != null ? stopPort.getPortName() : stop.getClientKey());
                if (conflict != null) {
                    violations.add(PlanViolation.builder()
                            .code(conflict.code())
                            .severity("ERROR")
                            .entityType("STOP")
                            .clientKey(stop.getClientKey())
                            .dayNumber(stop.getArrivalDayNumber())
                            .field("plannedArrivalTime")
                            .fieldPath("stops[clientKey=" + stop.getClientKey() + "].plannedArrivalTime")
                            .actionHint("ADJUST_PORT_CALL_SCHEDULE")
                            .message(conflict.message())
                            .build());
                }
            }
        }

        // Validate Day Type & Port Day consistency
        for (TripPlanDay day : days) {
            List<TripPlanStop> dayStops = stopsByDay.get(day.getDayNumber());
            if (day.getDayType() == ItineraryDayType.PORT_DAY) {
                if (dayStops == null || dayStops.isEmpty()) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("PORT_DAY_REQUIRES_PORT_CALL")
                                    .severity("ERROR")
                                    .entityType("DAY")
                                    .dayNumber(day.getDayNumber())
                                    .field("dayType")
                                    .fieldPath("days[" + day.getDayNumber() + "].dayType")
                                    .actionHint("ADD_PORT_CALL_OR_CHANGE_TO_SEA")
                                    .message(
                                            "Ngày "
                                                    + day.getDayNumber()
                                                    + " là PORT_DAY nhưng không có điểm dừng cảng"
                                                    + " nào ghé qua.")
                                    .build());
                }
            } else if (day.getDayType() == ItineraryDayType.SEA_DAY) {
                if (dayStops != null && !dayStops.isEmpty()) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("SEA_DAY_FORBIDS_PORT_CALL")
                                    .severity("ERROR")
                                    .entityType("DAY")
                                    .dayNumber(day.getDayNumber())
                                    .field("dayType")
                                    .fieldPath("days[" + day.getDayNumber() + "].dayType")
                                    .actionHint("CHANGE_TO_PORT_DAY_OR_REMOVE_STOP")
                                    .message(
                                            "Ngày "
                                                    + day.getDayNumber()
                                                    + " là SEA_DAY nhưng lại có tàu ghé cảng.")
                                    .build());
                }
            }
        }

        boolean startsAtSea =
                days.stream()
                        .anyMatch(
                                day ->
                                        Integer.valueOf(1).equals(day.getDayNumber())
                                                && day.getDayType() == ItineraryDayType.SEA_DAY);
        if (!hasEmbarkation
                && !startsAtSea
                && (departureDay == null || departureDay.getDeparturePort() == null)
                && !stops.isEmpty()) {
            violations.add(
                    PlanViolation.builder()
                            .code("MISSING_EMBARKATION")
                            .severity("ERROR")
                            .entityType("VERSION")
                            .dayNumber(1)
                            .field("stops")
                            .fieldPath("stops")
                            .actionHint("ADD_EMBARKATION_STOP")
                            .message(
                                    "Lịch trình bắt buộc phải có ít nhất một điểm đón khách"
                                        + " (isEmbarkation = true) tại Ngày 1.")
                            .build());
        }

        if (!hasDisembarkation && !stops.isEmpty()) {
            violations.add(
                    PlanViolation.builder()
                            .code("MISSING_DISEMBARKATION")
                            .severity("ERROR")
                            .entityType("VERSION")
                            .dayNumber(trip.getDurationDays())
                            .field("stops")
                            .fieldPath("stops")
                            .actionHint("ADD_DISEMBARKATION_STOP")
                            .message(
                                    "Lịch trình bắt buộc phải có đúng một lượt ghé kết thúc"
                                        + " (isDisembarkation = true) tại Ngày cuối cùng ("
                                            + trip.getDurationDays()
                                            + ").")
                            .build());
        }

        // Validate or confirm Route Type (tripType)
        TripPlanStop embarkStop =
                stops.stream()
                        .filter(s -> Boolean.TRUE.equals(s.getIsEmbarkation()))
                        .findFirst()
                        .orElse(null);
        TripPlanStop disembarkStop =
                stops.stream()
                        .filter(s -> Boolean.TRUE.equals(s.getIsDisembarkation()))
                        .findFirst()
                        .orElse(null);

        Port originPort =
                version.getDays().stream()
                        .filter(d -> Integer.valueOf(1).equals(d.getDayNumber()))
                        .map(TripPlanDay::getDeparturePort)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(embarkStop == null ? null : embarkStop.getPort());
        if (originPort != null && disembarkStop != null && disembarkStop.getPort() != null) {
            boolean samePort =
                    Objects.equals(originPort.getPortId(), disembarkStop.getPort().getPortId());
            ItineraryType expectedType =
                    samePort ? ItineraryType.ROUND_TRIP : ItineraryType.ONE_WAY;
            if (trip.getTripType() != null && trip.getTripType() != expectedType) {
                violations.add(
                        PlanViolation.builder()
                                .code("TRIP_TYPE_MISMATCH")
                                .severity("ERROR")
                                .entityType("TRIP")
                                .field("tripType")
                                .fieldPath("trip.tripType")
                                .actionHint("MATCH_PORTS_OR_CHANGE_TYPE")
                                .message(
                                        "Tuyến được lưu là "
                                                + trip.getTripType()
                                                + " nhưng cảng đón ("
                                                + originPort.getPortCode()
                                                + ") và cảng trả ("
                                                + disembarkStop.getPort().getPortCode()
                                                + ") tương ứng với kiểu tuyến "
                                                + expectedType
                                                + ".")
                                .build());
            }
        }

        // Validate Planned Scope (BE-06B): Chuyến nội địa không được ghé cảng nước ngoài và phải
        // thuộc miền đã chọn
        if (CountryScopeValidator.isDomestic(trip)) {
            List<String> registeredRegions = trip.getDomesticRegions();
            for (TripPlanStop stop : stops) {
                if (stop.getPort() != null) {
                    if (stop.getPort().getCountryCode() != null
                            && !"VN".equalsIgnoreCase(stop.getPort().getCountryCode().trim())) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("PORT_OUTSIDE_PLANNED_SCOPE")
                                        .severity("ERROR")
                                        .entityType("STOP")
                                        .clientKey(stop.getClientKey())
                                        .dayNumber(stop.getArrivalDayNumber())
                                        .field("port")
                                        .fieldPath(
                                                "stops[clientKey=" + stop.getClientKey() + "].port")
                                        .actionHint("REMOVE_OR_CHANGE_PORT")
                                        .message(
                                                "Cảng '"
                                                        + stop.getPort().getPortName()
                                                        + "' (quốc gia: "
                                                        + stop.getPort().getCountryCode()
                                                        + ") không thuộc phạm vi chuyến nội địa"
                                                        + " (DOMESTIC).")
                                        .build());
                    } else if (registeredRegions != null && !registeredRegions.isEmpty()) {
                        String region = resolveDomesticRegion(stop.getPort());
                        if (region == null || !registeredRegions.contains(region)) {
                            violations.add(
                                    PlanViolation.builder()
                                            .code("PORT_OUTSIDE_DOMESTIC_REGION")
                                            .severity("ERROR")
                                            .entityType("STOP")
                                            .clientKey(stop.getClientKey())
                                            .dayNumber(stop.getArrivalDayNumber())
                                            .field("port")
                                            .fieldPath(
                                                    "stops[clientKey="
                                                            + stop.getClientKey()
                                                            + "].port")
                                            .actionHint("REMOVE_OR_CHANGE_PORT")
                                            .message(
                                                    "Cảng '"
                                                            + stop.getPort().getPortName()
                                                            + "' (miền: "
                                                            + (region != null
                                                                    ? region
                                                                    : "Chưa xác định")
                                                            + ") không thuộc các miền đã đăng ký"
                                                            + " cho Trip: "
                                                            + String.join(", ", registeredRegions))
                                            .build());
                        }
                    }
                }
            }
        } else if (CountryScopeValidator.isInternational(trip)) {
            List<String> registeredCountries = trip.getCountryCodes();
            if (registeredCountries != null && !registeredCountries.isEmpty()) {
                for (TripPlanStop stop : stops) {
                    if (stop.getPort() != null && stop.getPort().getCountryCode() != null) {
                        String country = stop.getPort().getCountryCode().trim().toUpperCase();
                        if (!registeredCountries.contains(country)) {
                            violations.add(
                                    PlanViolation.builder()
                                            .code("PORT_OUTSIDE_COUNTRY_SCOPE")
                                            .severity("ERROR")
                                            .entityType("STOP")
                                            .clientKey(stop.getClientKey())
                                            .dayNumber(stop.getArrivalDayNumber())
                                            .field("port")
                                            .fieldPath(
                                                    "stops[clientKey="
                                                            + stop.getClientKey()
                                                            + "].port")
                                            .actionHint("REMOVE_OR_CHANGE_PORT")
                                            .message(
                                                    "Cảng '"
                                                            + stop.getPort().getPortName()
                                                            + "' (quốc gia: "
                                                            + country
                                                            + ") không thuộc danh sách quốc gia"
                                                            + " đăng ký: "
                                                            + String.join(
                                                                    ", ", registeredCountries))
                                            .build());
                        }
                    }
                }
            }
        }

        // Validate entries
        for (TripPlanEntry entry : entries) {
            if (entry.getKind() != TripPlanEntryKind.SERVING_WINDOW
                    && entry.getStartDayNumber() != null
                    && entry.getEndDayNumber() != null
                    && entry.getPlannedStartTime() != null
                    && entry.getPlannedEndTime() != null
                    && toTimelineSeconds(entry.getEndDayNumber(), entry.getPlannedEndTime(), true)
                            <= toTimelineSeconds(
                                    entry.getStartDayNumber(),
                                    entry.getPlannedStartTime(),
                                    false)) {
                violations.add(
                        PlanViolation.builder()
                                .code("INVALID_ENTRY_TIME")
                                .severity("ERROR")
                                .entityType("ENTRY")
                                .clientKey(entry.getClientKey())
                                .dayNumber(entry.getStartDayNumber())
                                .field("plannedEndTime")
                                .fieldPath(
                                        "entries[clientKey="
                                                + entry.getClientKey()
                                                + "].plannedEndTime")
                                .actionHint("EDIT_FIELD")
                                .message("Thời điểm kết thúc hoạt động phải sau thời điểm bắt đầu.")
                                .build());
            }
            if (entry.getStartDayNumber() == null
                    || entry.getEndDayNumber() == null
                    || entry.getStartDayNumber() < 1
                    || entry.getEndDayNumber() > trip.getDurationDays()
                    || entry.getStartDayNumber() > entry.getEndDayNumber()) {
                violations.add(
                        PlanViolation.builder()
                                .code("INVALID_ENTRY_DAY_INTERVAL")
                                .severity("ERROR")
                                .entityType("ENTRY")
                                .clientKey(entry.getClientKey())
                                .dayNumber(entry.getStartDayNumber())
                                .field("dayNumber")
                                .fieldPath(
                                        "entries[clientKey=" + entry.getClientKey() + "].dayNumber")
                                .actionHint("EDIT_FIELD")
                                .message(
                                        "Khoảng ngày của hoạt động '"
                                                + entry.getTitle()
                                                + "' không hợp lệ ("
                                                + entry.getStartDayNumber()
                                                + " -> "
                                                + entry.getEndDayNumber()
                                                + ")")
                                .build());
            }

            if (entry.getKind() == TripPlanEntryKind.SHORE_EXCURSION) {
                TripPlanStop stop = entry.getStop();
                if (stop == null) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("SHORE_REQUIRES_STOP")
                                    .severity("ERROR")
                                    .entityType("ENTRY")
                                    .clientKey(entry.getClientKey())
                                    .dayNumber(entry.getStartDayNumber())
                                    .field("stopClientKey")
                                    .fieldPath(
                                            "entries[clientKey="
                                                    + entry.getClientKey()
                                                    + "].stopClientKey")
                                    .actionHint("SELECT_STOP")
                                    .message(
                                            "Hoạt động trên bờ '"
                                                    + entry.getTitle()
                                                    + "' bắt buộc phải thuộc một điểm dừng cảng.")
                                    .build());
                } else {
                    if (entry.getStartDayNumber() < stop.getArrivalDayNumber()
                            || (entry.getStartDayNumber().equals(stop.getArrivalDayNumber())
                                    && stop.getPlannedArrivalTime() != null
                                    && entry.getPlannedStartTime() != null
                                    && entry.getPlannedStartTime()
                                            .isBefore(stop.getPlannedArrivalTime()))) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("SHORE_BEFORE_ARRIVAL")
                                        .severity("ERROR")
                                        .entityType("ENTRY")
                                        .clientKey(entry.getClientKey())
                                        .dayNumber(entry.getStartDayNumber())
                                        .field("start")
                                        .fieldPath(
                                                "entries[clientKey="
                                                        + entry.getClientKey()
                                                        + "].start")
                                        .actionHint("EDIT_FIELD")
                                        .message(
                                                "Hoạt động trên bờ '"
                                                        + entry.getTitle()
                                                        + "' không thể bắt đầu trước khi tàu cập"
                                                        + " cảng.")
                                        .build());
                    }

                    int allAboardDay =
                            stop.getAllAboardDayNumber() != null
                                    ? stop.getAllAboardDayNumber()
                                    : stop.getDepartureDayNumber();
                    Long depSec = stop.getDepartureDayNumber() != null && stop.getPlannedDepartureTime() != null
                            ? toTimelineSeconds(stop.getDepartureDayNumber(), stop.getPlannedDepartureTime(), true)
                            : null;
                    Long allAboardSec = stop.getAllAboardTime() != null
                            ? toTimelineSeconds(allAboardDay, stop.getAllAboardTime(), true)
                            : null;
                    boolean useAllAboard = allAboardSec != null && (depSec == null || allAboardSec <= depSec);
                    int deadlineDay = useAllAboard ? allAboardDay : stop.getDepartureDayNumber();
                    LocalTime deadlineTime =
                            useAllAboard ? stop.getAllAboardTime() : stop.getPlannedDepartureTime();

                    if (entry.getEndDayNumber() > deadlineDay
                            || (entry.getEndDayNumber().equals(deadlineDay)
                                    && deadlineTime != null
                                    && entry.getPlannedEndTime() != null
                                    && !entry.getPlannedEndTime().isBefore(deadlineTime))) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("SHORE_AFTER_DEPARTURE")
                                        .severity("ERROR")
                                        .entityType("ENTRY")
                                        .clientKey(entry.getClientKey())
                                        .dayNumber(entry.getEndDayNumber())
                                        .field("end")
                                        .fieldPath(
                                                "entries[clientKey="
                                                        + entry.getClientKey()
                                                        + "].end")
                                        .actionHint("EDIT_FIELD")
                                        .message(
                                                "Hoạt động trên bờ '"
                                                        + entry.getTitle()
                                                        + "' phải kết thúc trước giờ tất cả lên tàu"
                                                        + " / rời cảng.")
                                        .build());
                    }

                    if (entry.getStartDayNumber().equals(entry.getEndDayNumber())
                            && entry.getPlannedStartTime() != null
                            && entry.getPlannedEndTime() != null
                            && !entry.getPlannedEndTime().isAfter(entry.getPlannedStartTime())) {
                        violations.add(
                                PlanViolation.builder()
                                        .code("INVALID_EXCURSION_TIME")
                                        .severity("ERROR")
                                        .entityType("ENTRY")
                                        .clientKey(entry.getClientKey())
                                        .dayNumber(entry.getStartDayNumber())
                                        .field("plannedEndTime")
                                        .fieldPath(
                                                "entries[clientKey="
                                                        + entry.getClientKey()
                                                        + "].plannedEndTime")
                                        .actionHint("EDIT_FIELD")
                                        .message(
                                                "Hoạt động tham quan trên bờ '"
                                                        + entry.getTitle()
                                                        + "' có thời gian kết thúc không sau thời"
                                                        + " gian bắt đầu.")
                                        .build());
                    }
                }
            } else {
                if (entry.getStartDayNumber() > entry.getEndDayNumber()
                        || (entry.getStartDayNumber().equals(entry.getEndDayNumber())
                                && entry.getPlannedStartTime() != null
                                && entry.getPlannedEndTime() != null
                                && !entry.getPlannedEndTime()
                                        .isAfter(entry.getPlannedStartTime()))) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("INVALID_ONBOARD_TIME")
                                    .severity("ERROR")
                                    .entityType("ENTRY")
                                    .clientKey(entry.getClientKey())
                                    .dayNumber(entry.getStartDayNumber())
                                    .field("plannedEndTime")
                                    .fieldPath(
                                            "entries[clientKey="
                                                    + entry.getClientKey()
                                                    + "].plannedEndTime")
                                    .actionHint("EDIT_FIELD")
                                    .message(
                                            "Hoạt động '"
                                                    + entry.getTitle()
                                                    + "' có thời gian kết thúc không sau thời gian"
                                                    + " bắt đầu.")
                                    .build());
                }
            }

            // Shore tour meeting details are resolved during departure preparation.
            // Keep validation for legacy onboard activities already stored in templates.
            if (entry.getKind() == TripPlanEntryKind.ONBOARD_ACTIVITY) {
                boolean hasMeeting =
                        entry.getMeetingPoint() != null
                                && !entry.getMeetingPoint().trim().isEmpty();
                boolean hasLocation =
                        entry.getLocationText() != null
                                && !entry.getLocationText().trim().isEmpty();
                if (!hasMeeting && !hasLocation) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("MEETING_POINT_REQUIRED")
                                    .severity("ERROR")
                                    .entityType("ENTRY")
                                    .clientKey(entry.getClientKey())
                                    .dayNumber(entry.getStartDayNumber())
                                    .field("meetingPoint")
                                    .fieldPath(
                                            "entries[clientKey="
                                                    + entry.getClientKey()
                                                    + "].meetingPoint")
                                    .actionHint("SET_MEETING_POINT")
                                    .message(
                                            "Hoạt động trên tàu '"
                                                    + entry.getTitle()
                                                    + "' cần có địa điểm tổ chức (location) hoặc"
                                                    + " điểm tập trung (meetingPoint).")
                                    .build());
                }
            }

            // BE-07: Kiểm tra tồn tại và tính hợp lệ của hoạt động / tour nguồn (nếu có tham chiếu)
            if (entry.getSourceActivityId() != null && onboardActivityRepository != null) {
                var actOpt = onboardActivityRepository.findById(entry.getSourceActivityId());
                if (actOpt.isEmpty()) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("SOURCE_ACTIVITY_NOT_FOUND")
                                    .severity("ERROR")
                                    .entityType("ENTRY")
                                    .clientKey(entry.getClientKey())
                                    .dayNumber(entry.getStartDayNumber())
                                    .field("sourceActivityId")
                                    .fieldPath(
                                            "entries[clientKey="
                                                    + entry.getClientKey()
                                                    + "].sourceActivityId")
                                    .actionHint("SELECT_VALID_SOURCE")
                                    .message(
                                            "Hoạt động nguồn (sourceActivityId: "
                                                    + entry.getSourceActivityId()
                                                    + ") không tồn tại trong danh mục.")
                                    .build());
                } else if (actOpt.get().getStatus() == OnboardActivityStatus.CANCELLED) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("SOURCE_ACTIVITY_INACTIVE")
                                    .severity("ERROR")
                                    .entityType("ENTRY")
                                    .clientKey(entry.getClientKey())
                                    .dayNumber(entry.getStartDayNumber())
                                    .field("sourceActivityId")
                                    .fieldPath(
                                            "entries[clientKey="
                                                    + entry.getClientKey()
                                                    + "].sourceActivityId")
                                    .actionHint("SELECT_VALID_SOURCE")
                                    .message(
                                            "Hoạt động nguồn '"
                                                    + actOpt.get().getActivityName()
                                                    + "' đã bị hủy / ngừng hoạt động.")
                                    .build());
                }
            }

            if (entry.getKind() == TripPlanEntryKind.SHORE_EXCURSION
                    && entry.getSourceExcursionId() == null) {
                violations.add(PlanViolation.builder()
                        .code("EXCURSION_SOURCE_REQUIRED")
                        .severity("ERROR")
                        .entityType("ENTRY")
                        .clientKey(entry.getClientKey())
                        .dayNumber(entry.getStartDayNumber())
                        .field("sourceExcursionId")
                        .fieldPath("entries[clientKey=" + entry.getClientKey() + "].sourceExcursionId")
                        .actionHint("SELECT_VALID_SOURCE")
                        .message("Chọn mẫu tour bờ thuộc địa điểm đã lên kế hoạch.")
                        .build());
            } else if (entry.getSourceExcursionId() != null && shoreExcursionRepository != null) {
                var excOpt = shoreExcursionRepository.findById(entry.getSourceExcursionId());
                if (excOpt.isEmpty()) {
                    violations.add(
                            PlanViolation.builder()
                                    .code("SOURCE_EXCURSION_NOT_FOUND")
                                    .severity("ERROR")
                                    .entityType("ENTRY")
                                    .clientKey(entry.getClientKey())
                                    .dayNumber(entry.getStartDayNumber())
                                    .field("sourceExcursionId")
                                    .fieldPath(
                                            "entries[clientKey="
                                                    + entry.getClientKey()
                                                    + "].sourceExcursionId")
                                    .actionHint("SELECT_VALID_SOURCE")
                                    .message(
                                            "Tour tham quan nguồn (sourceExcursionId: "
                                                    + entry.getSourceExcursionId()
                                                    + ") không tồn tại trong danh mục.")
                                    .build());
                } else if (entry.getKind() == TripPlanEntryKind.SHORE_EXCURSION) {
                    try {
                        validateExcursionSource(excOpt.get(), entry.getStop(),
                                entry.getDestination() == null ? null : entry.getDestination().getDestinationId(),
                                entry.getClientKey());
                    } catch (BusinessException ex) {
                        violations.add(PlanViolation.builder()
                                .code(ex.getCode())
                                .severity("ERROR")
                                .entityType("ENTRY")
                                .clientKey(entry.getClientKey())
                                .dayNumber(entry.getStartDayNumber())
                                .field("sourceExcursionId")
                                .fieldPath("entries[clientKey=" + entry.getClientKey() + "].sourceExcursionId")
                                .actionHint("SELECT_VALID_SOURCE")
                                .message(ex.getMessage())
                                .build());
                    }
                }
            }
        }

        TemplateScheduleTimingPolicy.validate(version.getTrip(), days, stops, entries, violations);

        return violations;
    }

    private record ShoreDraftDetails(Destination sourceDestination, String title, int startDay,
            int endDay, LocalTime endTime, String location, String meetingPoint, String notes) {}

    private ShoreDraftDetails resolveShoreDraft(TripPlanEntryDraftDto entry, TripPlanStop stop, int startDay) {
        ShoreExcursion source = null;
        Destination sourceDestination = null;
        if (entry.getSourceExcursionId() != null && shoreExcursionRepository != null) {
            source = shoreExcursionRepository.findById(entry.getSourceExcursionId())
                    .orElseThrow(() -> new BusinessException(HttpStatus.BAD_REQUEST,
                            "SOURCE_EXCURSION_NOT_FOUND", "Chọn tour bờ còn trong danh mục.",
                            Map.of("clientKey", entry.getClientKey(), "field", "sourceExcursionId")));
            sourceDestination = source.getDestination();
            UUID destinationId = entry.getDestinationId();
            if (destinationId == null && sourceDestination != null) {
                destinationId = sourceDestination.getDestinationId();
            }
            validateExcursionSource(source, stop, destinationId, entry.getClientKey());
        }

        int endDay = entry.getEndDayNumber() == null ? startDay : entry.getEndDayNumber();
        LocalTime endTime = entry.getPlannedEndTime();
        if (endTime == null) {
            Integer duration = source == null ? null : source.getEstimatedDurationMinutes();
            if (duration == null || duration <= 0) {
                throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_DURATION_REQUIRED",
                        "Tour nguồn cần có thời lượng dự kiến để tính giờ kết thúc.",
                        Map.of("clientKey", entry.getClientKey(), "field", "sourceExcursionId"));
            }
            long seconds = entry.getPlannedStartTime().toSecondOfDay() + duration * 60L;
            endDay = Math.toIntExact(startDay + seconds / 86400);
            endTime = LocalTime.ofSecondOfDay(seconds % 86400);
        }

        String title = entry.getTitle();
        if (title == null || title.isBlank()) {
            if (source == null) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "EXCURSION_SOURCE_REQUIRED",
                        "Chọn tour nguồn để lấy tên tour.",
                        Map.of("clientKey", entry.getClientKey(), "field", "sourceExcursionId"));
            }
            title = source.getExcursionName().trim();
            if (title.codePointCount(0, title.length()) > 200) {
                title = title.substring(0, title.offsetByCodePoints(0, 200));
            }
        }
        return new ShoreDraftDetails(sourceDestination, title.trim(), startDay, endDay, endTime,
                entry.getLocationText() == null && source != null ? source.getLocationText() : entry.getLocationText(),
                entry.getMeetingPoint() == null && source != null ? source.getMeetingPoint() : entry.getMeetingPoint(),
                entry.getNotes() == null && source != null ? source.getNotes() : entry.getNotes());
    }

    private void validateExcursionSource(
            ShoreExcursion source, TripPlanStop stop, UUID destinationId, String clientKey) {
        Map<String, Object> details = Map.of("clientKey", Objects.toString(clientKey, ""), "field", "sourceExcursionId");
        if (source.getStatus() != ShoreExcursionStatus.PLANNED || source.getCruiseStop() != null
                || source.getDefinitionStatus() != ShoreExcursionDefinitionStatus.ACTIVE) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "SOURCE_EXCURSION_INACTIVE",
                    "Chọn mẫu tour bờ đang hoạt động.", details);
        }
        if (destinationId == null || source.getDestination() == null
                || !destinationId.equals(source.getDestination().getDestinationId())) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_SOURCE_DESTINATION_MISMATCH",
                    "Chọn mẫu tour bờ thuộc địa điểm đã chọn.", details);
        }
        if (source.getDestination().getStatus() != DestinationStatus.ACTIVE) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_DESTINATION_INACTIVE",
                    "Điểm tham quan của tour phải đang hoạt động.", details);
        }
        if (stop == null || stop.getPort() == null || stop.getPort().getStatus() != PortStatus.ACTIVE) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_PORT_INACTIVE",
                    "Lần ghé phải dùng cảng đang hoạt động.", details);
        }
        if ((stop.getDestination() == null || !destinationId.equals(stop.getDestination().getDestinationId()))
                && stop.getVisits().stream().noneMatch(visit -> visit.getDestination() != null
                        && destinationId.equals(visit.getDestination().getDestinationId()))) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_DESTINATION_NOT_PLANNED",
                    "Địa điểm phải nằm trong kế hoạch của lần ghé này.", details);
        }
        var supplier = source.getSupplier();
        if (supplier == null || supplier.getStatus() != SupplierStatus.ACTIVE
                || supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EXCURSION_SUPPLIER_INVALID",
                    "Nhà cung cấp tour phải đang hoạt động và đã được xác minh.", details);
        }
    }

    public static String resolveDomesticRegion(Port port) {
        return VietnamGeographyRegistry.resolveDomesticRegion(port);
    }

    private TripScheduleVersion getVersion(UUID tripId, Integer versionNumber) {
        return versionRepository
                .findByTrip_TripIdAndVersionNumber(tripId, versionNumber)
                .orElseThrow(
                        () -> new ResourceNotFoundException("TripScheduleVersion", versionNumber));
    }

    public TripScheduleVersionDetailResponse mapToDetailResponse(TripScheduleVersion version) {
        TripScheduleVersionDetailResponse res = new TripScheduleVersionDetailResponse();
        res.setVersionId(version.getVersionId());
        res.setTripId(version.getTrip().getTripId());
        res.setTripCode(version.getTrip().getTripCode());
        res.setVersionNumber(version.getVersionNumber());
        res.setStatus(version.getStatus());
        res.setRevision(version.getRevision());
        res.setContentHash(version.getContentHash());
        if (version.getCreator() != null) {
            res.setCreatorId(version.getCreator().getUserId());
            res.setCreatorName(version.getCreator().getUsername());
        }
        if (version.getSubmitter() != null) {
            res.setSubmitterId(version.getSubmitter().getUserId());
            res.setSubmitterName(version.getSubmitter().getUsername());
        }
        res.setSubmittedRevision(version.getSubmittedRevision());
        res.setSubmittedAt(version.getSubmittedAt());
        if (version.getPublishedBy() != null) {
            res.setPublishedBy(version.getPublishedBy().getUserId());
            res.setPublishedByName(version.getPublishedBy().getUsername());
        }
        res.setPublishedAt(version.getPublishedAt());
        res.setRejectionReason(version.getRejectionReason());
        res.setSourceVersionId(version.getSourceVersionId());
        res.setTimePolicyVersion(version.getTimePolicyVersion());
        res.setPlanningPolicySnapshot(version.getPlanningPolicySnapshot());
        res.setCreatedAt(version.getCreatedAt());
        res.setUpdatedAt(version.getUpdatedAt());

        res.setDays(
                version.getDays().stream()
                        .map(this::mapToDayResponse)
                        .collect(Collectors.toList()));

        res.setStops(
                version.getStops().stream()
                        .map(this::mapToStopResponse)
                        .collect(Collectors.toList()));

        res.setEntries(
                version.getEntries().stream()
                        .map(this::mapToEntryResponse)
                        .collect(Collectors.toList()));

        return res;
    }

    public TripPlanDayResponse mapToDayResponse(TripPlanDay day) {
        TripPlanDayResponse res = new TripPlanDayResponse();
        res.setDayId(day.getDayId());
        res.setDayNumber(day.getDayNumber());
        res.setDayType(day.getDayType());
        res.setDayRole(day.getDayRole());
        res.setDeparturePortId(
                day.getDeparturePort() == null ? null : day.getDeparturePort().getPortId());
        res.setDeparturePortName(
                day.getVersion().getStatus() == TripScheduleVersionStatus.DRAFT
                        ? (day.getDeparturePort() == null
                                ? null
                                : day.getDeparturePort().getPortName())
                        : day.getDeparturePortFacts() == null
                                ? null
                                : day.getDeparturePortFacts().portName());
        res.setPlannedDepartureTime(day.getPlannedDepartureTime());
        res.setShipTimeZoneId(day.getShipTimeZoneId());
        res.setTitle(day.getTitle());
        res.setDescription(day.getDescription());
        return res;
    }

    public TripPlanStopResponse mapToStopResponse(TripPlanStop stop) {
        TripPlanStopResponse res = new TripPlanStopResponse();
        res.setStopId(stop.getStopId());
        boolean frozen = stop.getVersion().getStatus() != TripScheduleVersionStatus.DRAFT;
        var facts = stop.getPortFacts();
        res.setHistoricalPortFactsCaptured(facts != null);
        res.setVisits(
                stop.getVisits().stream()
                        .sorted(
                                Comparator.comparing(
                                        DestinationVisit::getSequence))
                        .map(
                                v ->
                                        new DestinationVisitResponse(
                                                v.getVisitId(),
                                                v.getClientKey(),
                                                v.getDestination().getDestinationId(),
                                                frozen
                                                        ? v.getDestinationNameSnapshot()
                                                        : v.getDestination().getDestinationName(),
                                                v.getSequence()))
                        .toList());
        res.setClientKey(stop.getClientKey());
        if (stop.getPort() != null) {
            res.setPortId(stop.getPort().getPortId());
            res.setPortCode(stop.getPort().getPortCode());
            res.setPortName(stop.getPort().getPortName());
            res.setCountryCode(stop.getPort().getCountryCode());
            res.setDomesticRegion(resolveDomesticRegion(stop.getPort()));
            res.setTimeZoneId(stop.getPort().getTimeZoneId());
        }
        if (frozen) {
            res.setPortCode(facts == null ? null : facts.portCode());
            res.setPortName(facts == null ? null : facts.portName());
            res.setCountryCode(facts == null ? null : facts.countryCode());
            res.setTimeZoneId(facts == null ? null : facts.timeZoneId());
            res.setDomesticRegion(facts == null ? null : facts.domesticRegion());
        }
        if (stop.getDestination() != null) {
            res.setDestinationId(stop.getDestination().getDestinationId());
            res.setDestinationName(stop.getDestination().getDestinationName());
        }
        res.setStopOrder(stop.getStopOrder());
        res.setArrivalDayNumber(stop.getArrivalDayNumber());
        res.setPlannedArrivalTime(stop.getPlannedArrivalTime());
        res.setDepartureDayNumber(stop.getDepartureDayNumber());
        res.setPlannedDepartureTime(stop.getPlannedDepartureTime());
        res.setCallType(stop.getCallType());
        res.setArrivalMethod(stop.getArrivalMethod());
        res.setAllAboardDayNumber(stop.getAllAboardDayNumber());
        res.setAllAboardTime(stop.getAllAboardTime());
        res.setIsEmbarkation(stop.getIsEmbarkation());
        res.setIsDisembarkation(stop.getIsDisembarkation());
        res.setDisembarkationDayNumber(stop.getDisembarkationDayNumber());
        res.setDisembarkationStartTime(stop.getDisembarkationStartTime());
        res.setDisembarkationMinutes(stop.getDisembarkationMinutes());
        return res;
    }

    public TripPlanEntryResponse mapToEntryResponse(TripPlanEntry entry) {
        TripPlanEntryResponse res = new TripPlanEntryResponse();
        res.setEntryId(entry.getEntryId());
        res.setClientKey(entry.getClientKey());
        if (entry.getDay() != null) {
            res.setDayId(entry.getDay().getDayId());
            res.setDayNumber(entry.getDay().getDayNumber());
        }
        res.setKind(entry.getKind());
        if (entry.getStop() != null) {
            res.setStopId(entry.getStop().getStopId());
            res.setStopClientKey(entry.getStop().getClientKey());
        }
        res.setSourceActivityId(entry.getSourceActivityId());
        if (entry.getSourceActivityId() != null && onboardActivityRepository != null) {
            onboardActivityRepository
                    .findById(entry.getSourceActivityId())
                    .ifPresent(act -> res.setSourceActivityTitle(act.getActivityName()));
        }

        res.setSourceExcursionId(entry.getSourceExcursionId());
        if (entry.getSourceExcursionId() != null && shoreExcursionRepository != null) {
            shoreExcursionRepository
                    .findById(entry.getSourceExcursionId())
                    .ifPresent(
                            exc -> {
                                res.setSourceExcursionTitle(exc.getExcursionName());
                                if (exc.getSupplier() != null) {
                                    res.setSupplierId(exc.getSupplier().getSupplierId());
                                    res.setSupplierName(exc.getSupplier().getSupplierName());
                                }
                            });
        }

        res.setServiceId(entry.getServiceId());
        res.setSeriesClientKey(entry.getSeriesClientKey());
        if (entry.getDestination() != null) {
            res.setDestinationId(entry.getDestination().getDestinationId());
            res.setDestinationName(entry.getDestination().getDestinationName());
        } else if (entry.getKind() != TripPlanEntryKind.SHORE_EXCURSION
                && entry.getStop() != null
                && entry.getStop().getPort() != null
                && entry.getStop().getPort().getDestination() != null) {
            res.setDestinationId(entry.getStop().getPort().getDestination().getDestinationId());
            res.setDestinationName(entry.getStop().getPort().getDestination().getDestinationName());
        }
        res.setTitle(entry.getTitle());
        res.setStartDayNumber(entry.getStartDayNumber());
        res.setPlannedStartTime(entry.getPlannedStartTime());
        res.setEndDayNumber(entry.getEndDayNumber());
        res.setPlannedEndTime(entry.getPlannedEndTime());
        res.setTimeZoneId(entry.getTimeZoneId());
        res.setLocationText(entry.getLocationText());

        if (entry.getCategory() != null) {
            res.setCategory(entry.getCategory());
            res.setCategoryName(entry.getCategory().getDisplayName());
            res.setCategoryIcon(entry.getCategory().getIcon());
        }

        if (entry.getDeck() != null) {
            res.setDeckId(entry.getDeck().getDeckId());
            res.setDeckNumber(entry.getDeck().getDeckNumber());
            res.setDeckName(entry.getDeck().getDeckName());
            if (entry.getDeck().getShip() != null) {
                res.setReferenceShipId(entry.getDeck().getShip().getShipId());
                res.setReferenceShipName(entry.getDeck().getShip().getShipName());
            }
        }
        if (entry.getCabin() != null) {
            res.setCabinId(entry.getCabin().getCabinId());
            res.setCabinNumber(entry.getCabin().getCabinNumber());
            res.setRoomName(entry.getCabin().getRoomName());
            if (res.getReferenceShipId() == null && entry.getCabin().getShip() != null) {
                res.setReferenceShipId(entry.getCabin().getShip().getShipId());
                res.setReferenceShipName(entry.getCabin().getShip().getShipName());
            }
            res.setLocationType("FUNCTIONAL_ROOM");
            String disp =
                    (entry.getDeck() != null
                                    ? "Tầng "
                                            + entry.getDeck().getDeckNumber()
                                            + " ("
                                            + entry.getDeck().getDeckName()
                                            + ") - "
                                    : "")
                            + "Phòng "
                            + entry.getCabin().getCabinNumber()
                            + (entry.getCabin().getRoomName() != null
                                    ? " (" + entry.getCabin().getRoomName() + ")"
                                    : "");
            res.setDisplayLocation(disp);
        } else if (entry.getDeck() != null) {
            res.setLocationType("VENUE_OPEN_AREA");
            String disp =
                    "Tầng "
                            + entry.getDeck().getDeckNumber()
                            + " ("
                            + entry.getDeck().getDeckName()
                            + ")"
                            + (entry.getLocationText() != null
                                    ? " - " + entry.getLocationText()
                                    : "");
            res.setDisplayLocation(disp);
        } else if (entry.getLocationText() != null) {
            res.setLocationType("GENERAL");
            res.setDisplayLocation(entry.getLocationText());
        }

        res.setMeetingPoint(entry.getMeetingPoint());
        res.setNotes(entry.getNotes());
        return res;
    }

    private String computeContentHash(TripScheduleVersion version) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            sb.append(version.getTrip().getTripId())
                    .append("|")
                    .append(version.getVersionNumber())
                    .append("|");
            if (version.getTrip().getEarliestDeparture() != null) {
                sb.append("departureWindow(")
                        .append(version.getTrip().getEarliestDeparture())
                        .append(",")
                        .append(version.getTrip().getLatestDeparture())
                        .append(");");
            }
            for (TripPlanDay day : version.getDays()) {
                sb.append("D(")
                        .append(day.getDayNumber())
                        .append(":")
                        .append(day.getDayType())
                        .append(":")
                        .append(day.getShipTimeZoneId());
                if (day.getDeparturePort() != null || day.getPlannedDepartureTime() != null)
                    sb.append(":departure:")
                            .append(
                                    day.getDeparturePort() == null
                                            ? ""
                                            : day.getDeparturePort().getPortId())
                            .append(":")
                            .append(day.getPlannedDepartureTime());
                sb.append(");");
            }
            for (TripPlanStop stop : version.getStops()) {
                sb.append("S(")
                        .append(stop.getClientKey())
                        .append(",")
                        .append(stop.getStopOrder())
                        .append(",")
                        .append(stop.getPort() != null ? stop.getPort().getPortId() : "")
                        .append(",")
                        .append(stop.getArrivalDayNumber())
                        .append(",")
                        .append(stop.getDepartureDayNumber())
                        .append(",").append(stop.getPlannedArrivalTime())
                        .append(",").append(stop.getPlannedDepartureTime())
                        .append(",").append(stop.getAllAboardDayNumber()).append(":").append(stop.getAllAboardTime())
                        .append(",").append(stop.getIsDisembarkation())
                        .append(",").append(stop.getDisembarkationDayNumber())
                        .append(":").append(stop.getDisembarkationStartTime())
                        .append(":").append(stop.getDisembarkationMinutes())
                        .append(");");
                for (var visit :
                        stop.getVisits().stream()
                                .sorted(
                                        Comparator.comparing(
                                                DestinationVisit
                                                        ::getSequence))
                                .toList())
                    sb.append("V(")
                            .append(stop.getClientKey())
                            .append(":")
                            .append(visit.getClientKey())
                            .append(":")
                            .append(visit.getDestination().getDestinationId())
                            .append(":")
                            .append(visit.getSequence())
                            .append(");");
            }
            for (TripPlanEntry entry : version.getEntries()) {
                sb.append("E(")
                        .append(entry.getClientKey())
                        .append(",")
                        .append(entry.getKind())
                        .append(",")
                        .append(entry.getStartDayNumber())
                        .append(",")
                        .append(entry.getPlannedStartTime())
                        .append(");");
            }
            byte[] hash = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    private static boolean invalidTerminalCallType(Boolean terminal, CruiseStopCallType type) {
        return Boolean.TRUE.equals(terminal) && type != null && type != CruiseStopCallType.NORMAL;
    }

    private record DepartureConflict(String code, String message) {}

    /** Verifies a stop arrival falls strictly after Day 1 departure in compatible port clocks. */
    private static DepartureConflict checkDepartureStopSequence(
            LocalTime day1DepartureTime,
            String day1Zone,
            Integer arrivalDayNumber,
            LocalTime stopArrivalTime,
            String stopZone,
            String portName) {
        if (day1DepartureTime == null || arrivalDayNumber == null || stopArrivalTime == null) {
            return null;
        }
        if (!samePortClock(day1Zone, stopZone)) {
            return null;
        }
        long dep1Sec = toTimelineSeconds(1, day1DepartureTime, true);
        long arrSec = toTimelineSeconds(arrivalDayNumber, stopArrivalTime, false);
        if (arrSec > dep1Sec) {
            return null;
        }
        return new DepartureConflict(
                arrSec < dep1Sec ? "INVALID_DEPARTURE_STOP_SEQUENCE" : "NON_POSITIVE_TRANSIT_TIME",
                arrSec < dep1Sec
                        ? "Giờ tàu đến cảng '" + portName + "' (Ngày " + arrivalDayNumber
                                + " " + stopArrivalTime
                                + ") phải sau giờ khởi hành Ngày 1 (" + day1DepartureTime + ")."
                        : "Thời gian di chuyển từ cảng khởi hành Ngày 1 (" + day1DepartureTime
                                + ") đến cảng '" + portName + "' phải lớn hơn 0.");
    }

    private static boolean samePortClock(String firstZone, String secondZone) {
        if (firstZone == null || secondZone == null) {
            return true;
        }
        String canonicalA = normalizeClockZone(firstZone);
        String canonicalB = normalizeClockZone(secondZone);
        return canonicalA != null && canonicalA.equals(canonicalB);
    }

    private static String normalizeClockZone(String zone) {
        try {
            String id = ZoneId.of(zone.trim()).getId();
            if (Set.of("Asia/Kuala_Lumpur", "Asia/Kuching", "Asia/Singapore", "Singapore").contains(id)) {
                return "PORT_CLOCK_UTC_PLUS_08";
            }
            return id;
        } catch (Exception ex) {
            return null;
        }
    }

    private static long toTimelineSeconds(int dayNumber, LocalTime time, boolean isEnd) {
        long base = (dayNumber - 1) * 86400L;
        if (time != null) {
            return base + time.toSecondOfDay();
        }
        return isEnd ? base + 86400L : base;
    }

    @Transactional(readOnly = true)
    public Page<EligibleTripSourceResponse> getEligibleSources(
            UUID tripId, String keyword, Pageable pageable) {
        String kw =
                (keyword != null && !keyword.isBlank())
                        ? "%" + keyword.trim().toLowerCase() + "%"
                        : "";
        Page<TripScheduleVersion> page =
                versionRepository.findEligibleSourceVersions(tripId, kw, pageable);
        return page.map(this::mapToEligibleSourceResponse);
    }

    /**
     * T04: Enforce the exact same canonical disembarkation eligibility gate on GET /eligible-sources/{sourceId}
     * as on GET /eligible-sources (without blocking historical read-only version lookup).
     */
    @Transactional(readOnly = true)
    public void assertEligibleSourceVersion(UUID versionId) {
        TripScheduleVersion v = versionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "SOURCE_UNAVAILABLE", "Mẫu lịch trình chưa khả dụng."));
        if (v.getStatus() != TripScheduleVersionStatus.PUBLISHED) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "SOURCE_UNAVAILABLE", "Mẫu lịch trình chưa khả dụng.");
        }
        if (v.getTrip() == null || v.getTrip().getStatus() == TripStatus.ARCHIVED) {
            throw new BusinessException(HttpStatus.NOT_FOUND, "SOURCE_UNAVAILABLE", "Mẫu lịch trình đã lưu trữ.");
        }
        List<TripPlanStop> stops = v.getStops() == null ? List.of() : v.getStops().stream()
                .sorted(Comparator.comparing(TripPlanStop::getStopOrder, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        if (stops.isEmpty()) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DISEMBARKATION_PLAN_REQUIRED",
                    "Mẫu lịch trình chưa có điểm dừng hợp lệ để tạo chuyến mới.");
        }
        TripPlanStop finalStop = stops.get(stops.size() - 1);
        TemplateDisembarkationPolicy.validate(finalStop, true);
        if (!Boolean.TRUE.equals(finalStop.getIsDisembarkation())
                || finalStop.getDisembarkationDayNumber() == null
                || finalStop.getDisembarkationStartTime() == null
                || finalStop.getDisembarkationMinutes() == null
                || finalStop.getDisembarkationMinutes() <= 0) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "DISEMBARKATION_PLAN_REQUIRED",
                    "Mẫu lịch trình thiếu kế hoạch trả khách hợp lệ ở cảng cuối; không đủ điều kiện chọn làm nguồn tạo chuyến mới.");
        }
    }

    private EligibleTripSourceResponse mapToEligibleSourceResponse(TripScheduleVersion v) {
        Trip trip = v.getTrip();
        List<TripPlanStop> stops =
                v.getStops() != null ? new ArrayList<>(v.getStops()) : new ArrayList<>();
        stops.sort(
                Comparator.comparing(
                        TripPlanStop::getStopOrder,
                        Comparator.nullsLast(Comparator.naturalOrder())));

        TripPlanStop firstStop = stops.isEmpty() ? null : stops.get(0);
        TripPlanStop lastStop = stops.isEmpty() ? null : stops.get(stops.size() - 1);

        Port originPort =
                v.getDays().stream()
                        .filter(day -> Integer.valueOf(1).equals(day.getDayNumber()))
                        .map(TripPlanDay::getDeparturePort)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(firstStop == null ? null : firstStop.getPort());

        var originFacts =
                v.getDays().stream()
                        .filter(d -> Integer.valueOf(1).equals(d.getDayNumber()))
                        .map(TripPlanDay::getDeparturePortFacts)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(firstStop == null ? null : firstStop.getPortFacts());
        List<String> stopSummaries =
                stops.stream()
                        .filter(s -> s.getPort() != null)
                        .map(
                                s ->
                                        s.getPortFacts() == null
                                                ? "Chưa lưu thông tin cảng tại thời điểm chốt"
                                                : String.format(
                                                        "%s (%s)",
                                                        s.getPortFacts().portName(),
                                                        s.getPortFacts().portCode()))
                        .toList();

        return EligibleTripSourceResponse.builder()
                .versionId(v.getVersionId())
                .versionNumber(v.getVersionNumber())
                .revision(v.getRevision())
                .publishedAt(v.getPublishedAt())
                .tripId(trip != null ? trip.getTripId() : null)
                .tripCode(trip != null ? trip.getTripCode() : null)
                .tripName(trip != null ? trip.getName() : null)
                .durationDays(trip != null ? trip.getDurationDays() : null)
                .durationNights(trip != null ? trip.getDurationNights() : null)
                .earliestDeparture(trip != null ? trip.getEarliestDeparture() : null)
                .latestDeparture(trip != null ? trip.getLatestDeparture() : null)
                .plannedScope(trip != null ? trip.getPlannedScope() : null)
                .countryCodes(CountryScopeValidator.resolveAllowedCountries(trip))
                .domesticRegions(trip != null ? trip.getDomesticRegions() : Collections.emptyList())
                .departurePortId(originPort == null ? null : originPort.getPortId())
                .departurePortName(originFacts == null ? null : originFacts.portName())
                .departurePortCode(originFacts == null ? null : originFacts.portCode())
                .returnPortId(
                        lastStop != null && lastStop.getPort() != null
                                ? lastStop.getPort().getPortId()
                                : null)
                .returnPortName(
                        lastStop == null || lastStop.getPortFacts() == null
                                ? null
                                : lastStop.getPortFacts().portName())
                .returnPortCode(
                        lastStop == null || lastStop.getPortFacts() == null
                                ? null
                                : lastStop.getPortFacts().portCode())
                .totalStops(stops.size())
                .stopsSummary(stopSummaries)
                .build();
    }
}
