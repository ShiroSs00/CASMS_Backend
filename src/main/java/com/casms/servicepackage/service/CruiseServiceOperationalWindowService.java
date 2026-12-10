package com.casms.servicepackage.service;

import com.casms.common.exception.BusinessException;
import com.casms.servicepackage.dto.OperationalWindowDtos;
import com.casms.servicepackage.entity.CruiseServiceOperationalWindow;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.CruiseServiceOperationalWindowRepository;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.enums.CruiseStopStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseStopRepository;
import com.casms.ship.repository.ItineraryDayRepository;
import com.casms.ship.util.PortTimeZoneHelper;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Manages CruiseServiceOperationalWindow records (OQ-09 Option B).
 * Strictly separated from ServiceSchedule (Reservation Slots):
 * - Supports both scheduled and walk-in services without creating fake Reservation Slots.
 * - Does NOT require physical location, area placement, or POS configuration.
 * - Preserves cruise/port timezone semantics, operating hours, and half-open [start, end) non-overlap.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class CruiseServiceOperationalWindowService {
    private final CruiseServiceOperationalWindowRepository windows;
    private final ServiceRepository services;
    private final CruiseRepository cruises;
    private final CruiseStopRepository stops;
    private final ItineraryDayRepository itineraryDays;
    private final ServiceOperatingHours operatingHours;
    private final com.casms.servicepackage.repository.ServiceScheduleRepository schedules;

    @Transactional(readOnly = true)
    public List<OperationalWindowDtos.OperationalWindowView> listByCruise(UUID cruiseId) {
        return windows.findActiveByCruiseId(cruiseId).stream().map(this::toView).toList();
    }

    @Transactional(readOnly = true)
    public List<OperationalWindowDtos.OperationalWindowView> listByService(UUID serviceId) {
        return windows.findActiveByServiceId(serviceId).stream().map(this::toView).toList();
    }

    public OperationalWindowDtos.OperationalWindowView create(
            UUID cruiseId, OperationalWindowDtos.OperationalWindowInput input, UUID actorUserId) {
        var entity = new CruiseServiceOperationalWindow();
        entity.setCreatedBy(actorUserId);
        return toView(configure(entity, cruiseId, input, null));
    }

    public OperationalWindowDtos.OperationalWindowView update(
            UUID cruiseId, UUID windowId, OperationalWindowDtos.OperationalWindowInput input) {
        var existing = lockForCruise(windowId, cruiseId);
        if (schedules.existsByOperationalWindowId(windowId)
                && (!existing.getStartsAt().equals(input.startsAt()) || !existing.getEndsAt().equals(input.endsAt())
                    || !existing.getService().getServiceId().equals(input.serviceId())
                    || !java.util.Objects.equals(existing.getCruiseStop() == null ? null : existing.getCruiseStop().getCruiseStopId(),
                            input.cruiseStopId()))) {
            throw fixedSlotsExist();
        }
        return toView(configure(existing, cruiseId, input, windowId));
    }

    public void remove(UUID cruiseId, UUID windowId) {
        var existing = lockForCruise(windowId, cruiseId);
        if (schedules.existsByOperationalWindowId(windowId)) throw fixedSlotsExist();
        windows.delete(existing);
    }

    private static BusinessException fixedSlotsExist() {
        return new BusinessException(HttpStatus.CONFLICT, "OPERATIONAL_WINDOW_HAS_FIXED_SLOTS",
                "Khung vận hành đã có lượt đặt và không thể đổi thời gian, dịch vụ, cảng hoặc xóa.");
    }

    private CruiseServiceOperationalWindow lockForCruise(UUID windowId, UUID cruiseId) {
        var existing = windows.lockById(windowId)
                .orElseThrow(() -> new EntityNotFoundException("Operational window not found: " + windowId));
        if (existing.getCruise() == null || !existing.getCruise().getCruiseId().equals(cruiseId)) {
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_CRUISE_SCOPE",
                    "Khung giờ vận hành thuộc chuyến khởi hành khác.");
        }
        return existing;
    }

    private CruiseServiceOperationalWindow configure(
            CruiseServiceOperationalWindow target,
            UUID cruiseId,
            OperationalWindowDtos.OperationalWindowInput input,
            UUID excludeId) {
        Instant startsAt = input.startsAt();
        Instant endsAt = input.endsAt();
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "OPERATIONAL_WINDOW_INVALID_TIME",
                    "Giờ kết thúc khung vận hành phải sau giờ bắt đầu.");
        }
        if (input.requiredStaffCount() != null && input.requiredStaffCount() < 1) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "OPERATIONAL_WINDOW_INVALID_STAFF",
                    "Số nhân sự thực hiện khung vận hành phải lớn hơn hoặc bằng 1.");
        }
        var cruise = cruises.findById(cruiseId)
                .orElseThrow(() -> new EntityNotFoundException("Cruise not found: " + cruiseId));
        var service = services.findById(input.serviceId())
                .orElseThrow(() -> new EntityNotFoundException("Service not found: " + input.serviceId()));
        if (service.getStatus() != ServiceStatus.ACTIVE) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "OPERATIONAL_WINDOW_SERVICE_INACTIVE",
                    "Chỉ được cấu hình khung giờ vận hành cho dịch vụ đang hoạt động.");
        }
        if (cruise.getDepartureDatetime() != null && startsAt.isBefore(cruise.getDepartureDatetime())
                || cruise.getReturnDatetime() != null && endsAt.isAfter(cruise.getReturnDatetime())) {
            throw new BusinessException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "OPERATIONAL_WINDOW_OUTSIDE_CRUISE",
                    "Khung giờ vận hành phải nằm trong khoảng thời gian khởi hành và kết thúc chuyến.");
        }

        CruiseStop stop = null;
        if (input.cruiseStopId() != null) {
            stop = stops.findById(input.cruiseStopId())
                    .orElseThrow(() -> new EntityNotFoundException("Cruise stop not found: " + input.cruiseStopId()));
            var stopCruise = stop.getItinerary() == null ? null : stop.getItinerary().getCruise();
            if (stopCruise == null || !cruiseId.equals(stopCruise.getCruiseId())) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "OPERATIONAL_WINDOW_STOP_MISMATCH",
                        "Lần ghé cảng không thuộc chuyến khởi hành này.");
            }
            if (stop.getStatus() == CruiseStopStatus.OMITTED
                    || stop.getStatus() == CruiseStopStatus.SUBSTITUTED) {
                throw new BusinessException(
                        HttpStatus.CONFLICT,
                        "OPERATIONAL_WINDOW_STOP_CLOSED",
                        "Không thể cấu hình khung giờ vận hành tại lần ghé cảng đã bỏ hoặc thay thế.");
            }
            if (stop.getPlannedArrival() != null && startsAt.isBefore(stop.getPlannedArrival())
                    || stop.getPlannedDeparture() != null && endsAt.isAfter(stop.getPlannedDeparture())) {
                throw new BusinessException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "OPERATIONAL_WINDOW_OUTSIDE_STOP",
                        "Khung giờ vận hành tại cảng phải nằm trong khoảng thời gian ghé cảng.");
            }
        }

        requireOperatingHours(service, cruise, stop, startsAt, endsAt);

        if (windows.existsOverlappingActiveWindow(cruiseId, service.getServiceId(), startsAt, endsAt, excludeId)) {
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "OPERATIONAL_WINDOW_OVERLAP",
                    "Khung giờ vận hành bị chồng lấn với một khung giờ khác của cùng dịch vụ trong chuyến.");
        }

        target.setCruise(cruise);
        target.setService(service);
        target.setCruiseStop(stop);
        target.setStartsAt(startsAt);
        target.setEndsAt(endsAt);
        int effectiveStaff = input.requiredStaffCount() != null
                ? input.requiredStaffCount()
                : (service.getDefaultRequiredStaff() != null && service.getDefaultRequiredStaff() >= 1
                        ? service.getDefaultRequiredStaff()
                        : 1);
        target.setRequiredStaffCount(effectiveStaff);
        target.setStatus("ACTIVE");
        target.setNotes(input.notes() == null || input.notes().isBlank() ? null : input.notes().trim());
        Instant now = Instant.now();
        if (target.getCreatedAt() == null) target.setCreatedAt(now);
        target.setUpdatedAt(now);
        return windows.save(target);
    }

    private void requireOperatingHours(
            com.casms.servicepackage.entity.Service service,
            Cruise cruise,
            CruiseStop stop,
            Instant startsAt,
            Instant endsAt) {
        if (!ServiceOperatingHours.isRestricted(service.getOperatingWindows(), service.getOperatingPeriods())) {
            return;
        }
        var facts = stop == null ? null : stop.getPortFacts();
        var zone = facts == null
                ? itineraryDays.findByItineraryCruiseCruiseIdOrderByDayNumberAsc(cruise.getCruiseId()).stream()
                        .filter(day -> day.getDate() != null && day.getShipTimeZoneId() != null)
                        .filter(day -> day.getDate().equals(startsAt.atZone(
                                PortTimeZoneHelper.resolveZone(day.getShipTimeZoneId())).toLocalDate()))
                        .map(day -> PortTimeZoneHelper.resolveZone(day.getShipTimeZoneId()))
                        .findFirst().orElse(PortTimeZoneHelper.SHIP_TIME_ZONE)
                : PortTimeZoneHelper.resolveZone(facts.timeZoneId());
        operatingHours.requireOpen(service.getOperatingWindows(), service.getOperatingPeriods(), startsAt, endsAt, zone);
    }

    private OperationalWindowDtos.OperationalWindowView toView(CruiseServiceOperationalWindow w) {
        var stop = w.getCruiseStop();
        var facts = stop == null ? null : stop.getPortFacts();
        String portName = facts != null ? facts.portName()
                : (stop != null && stop.getPort() != null ? stop.getPort().getPortName() : null);
        String timeZoneId = facts != null ? facts.timeZoneId()
                : (stop != null && stop.getPort() != null ? stop.getPort().getTimeZoneId()
                        : PortTimeZoneHelper.SHIP_TIME_ZONE.getId());
        return new OperationalWindowDtos.OperationalWindowView(
                w.getOperationalWindowId(),
                w.getCruise().getCruiseId(),
                w.getCruise().getCruiseName(),
                w.getService().getServiceId(),
                w.getService().getServiceName(),
                w.getService().isRequiresSchedule(),
                stop == null ? null : stop.getCruiseStopId(),
                portName,
                timeZoneId,
                w.getStartsAt(),
                w.getEndsAt(),
                w.getRequiredStaffCount() == null ? 1 : w.getRequiredStaffCount(),
                w.getStatus(),
                w.getNotes());
    }
}
