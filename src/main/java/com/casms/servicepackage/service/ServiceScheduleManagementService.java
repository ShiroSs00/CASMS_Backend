package com.casms.servicepackage.service;

import com.casms.activity.enums.SupplierStatus;
import com.casms.activity.enums.SupplierVerificationStatus;
import com.casms.activity.repository.SupplierRepository;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.ship.enums.CruiseStopStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.repository.CruiseStopRepository;
import com.casms.ship.repository.ItineraryDayRepository;
import com.casms.ship.util.PortTimeZoneHelper;

import jakarta.persistence.EntityNotFoundException;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.util.UUID;
import com.casms.common.exception.BusinessException;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStop;
import org.springframework.http.HttpStatus;

/**
 * Manages Reservation Slots persisted in {@link ServiceSchedule}.
 * Per OQ-09 Option B (FLOW-04), Cruise Service Operational Windows are managed separately
 * by {@link CruiseServiceOperationalWindowService} without requiring physical location or fake slots.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ServiceScheduleManagementService {
    private final ServiceRepository services;
    private final ServiceScheduleRepository schedules;
    private final CruiseRepository cruises;
    private final CruiseStopRepository stops;
    private final SupplierRepository suppliers;
    private final JdbcTemplate jdbc;
    private final ShipServiceAvailability shipServices;
    private final ServiceOperatingHours operatingHours;
    private final ItineraryDayRepository itineraryDays;

    public ServiceSchedule create(
            UUID serviceId,
            UUID cruiseId,
            UUID cruiseStopId,
            UUID supplierId,
            Instant startsAt,
            Instant endsAt,
            String location,
            Integer capacity) {
        return create(serviceId, cruiseId, cruiseStopId, supplierId, startsAt, endsAt, location, capacity, null, false);
    }

    public ServiceSchedule create(
            UUID serviceId, UUID cruiseId, UUID cruiseStopId, UUID supplierId, Instant startsAt,
            Instant endsAt, String location, Integer capacity, boolean stagedProgram) {
        return create(serviceId, cruiseId, cruiseStopId, supplierId, startsAt, endsAt, location, capacity, null, stagedProgram);
    }

    public ServiceSchedule create(
            UUID serviceId, UUID cruiseId, UUID cruiseStopId, UUID supplierId, Instant startsAt,
            Instant endsAt, String location, Integer capacity, Integer requiredStaffCount, boolean stagedProgram) {
        return configure(
                new ServiceSchedule(),
                serviceId,
                cruiseId,
                cruiseStopId,
                supplierId,
                startsAt,
                endsAt,
                location,
                capacity,
                requiredStaffCount,
                stagedProgram);
    }

    ServiceSchedule createFixed(com.casms.servicepackage.entity.CruiseServiceOperationalWindow window,
            Instant startsAt, Instant endsAt, String location, int capacity) {
        var schedule = new ServiceSchedule();
        schedule.setOperationalWindowId(window.getOperationalWindowId());
        schedule.setStatus("DRAFT");
        return configure(schedule, window.getService().getServiceId(), window.getCruise().getCruiseId(),
                window.getCruiseStop() == null ? null : window.getCruiseStop().getCruiseStopId(),
                null, startsAt, endsAt, location, capacity, window.getRequiredStaffCount(), true);
    }

    public ServiceSchedule update(
            UUID serviceId,
            UUID cruiseId,
            UUID cruiseStopId,
            UUID supplierId,
            Instant startsAt,
            Instant endsAt,
            String location,
            Integer capacity,
            UUID id) {
        return update(serviceId, cruiseId, cruiseStopId, supplierId, startsAt, endsAt, location, capacity, null, id, false);
    }

    public ServiceSchedule update(
            UUID serviceId, UUID cruiseId, UUID cruiseStopId, UUID supplierId, Instant startsAt,
            Instant endsAt, String location, Integer capacity, UUID id, boolean stagedProgram) {
        return update(serviceId, cruiseId, cruiseStopId, supplierId, startsAt, endsAt, location, capacity, null, id, stagedProgram);
    }

    public ServiceSchedule update(
            UUID serviceId, UUID cruiseId, UUID cruiseStopId, UUID supplierId, Instant startsAt,
            Instant endsAt, String location, Integer capacity, Integer requiredStaffCount, UUID id, boolean stagedProgram) {
        lockCruise(cruiseId);
        var schedule = editable(id, cruiseId);
        return configure(
                schedule,
                serviceId,
                cruiseId,
                cruiseStopId,
                supplierId,
                startsAt,
                endsAt,
                location,
                capacity,
                requiredStaffCount,
                stagedProgram);
    }

    public void remove(UUID id, UUID cruiseId) {
        lockCruise(cruiseId);
        schedules.delete(editable(id, cruiseId));
    }

    private ServiceSchedule editable(UUID id, UUID cruiseId) {
        var schedule = schedules.lockById(id).orElseThrow(() -> missing("Service schedule", id));
        if (schedule.getCruise() == null || !schedule.getCruise().getCruiseId().equals(cruiseId))
            throw new BusinessException(
                    HttpStatus.FORBIDDEN,
                    "CROSS_CRUISE_SCOPE",
                    "Schedule belongs to another Cruise");
        if (schedule.getOperationalWindowId() != null) {
            throw new BusinessException(HttpStatus.CONFLICT, "FIXED_SLOT_MANAGED",
                    "Lượt đặt cố định phải được quản lý theo khung vận hành.");
        }
        requireNoSupply(id);
        requireNoRequests(id);
        return schedule;
    }

    private void requireNoSupply(UUID id) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT FROM "CruiseSupplyAssignment"
                    WHERE service_schedule_id=? AND status<>'CANCELLED')
                """, Boolean.class, id))) {
            throw new BusinessException(HttpStatus.CONFLICT, "SERVICE_SCHEDULE_HAS_SUPPLY",
                    "Hủy lựa chọn nguồn cung trước khi sửa hoặc xóa lịch dịch vụ.");
        }
    }

    private void requireNoRequests(UUID id) {
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM \"ServiceRequest\" WHERE"
                            + " service_schedule_id=?)",
                        Boolean.class,
                        id)))
            throw new BusinessException(
                    HttpStatus.CONFLICT,
                    "SERVICE_WINDOW_HAS_REQUESTS",
                    "Khung phục vụ đã có yêu cầu dịch vụ, không thể sửa hoặc xóa trực tiếp.");
    }

    /** The caller holds the cruise lock and has already shifted its port calls and itinerary days. */
    public void shiftForCruise(Cruise cruise, Duration shift) {
        if (shift.isZero()) return;
        var windows = schedules.lockByCruiseId(cruise.getCruiseId());
        // Validate the entire set before mutating any managed window.
        for (var window : windows) {
            if (window.getOperationalWindowId() != null) {
                throw new BusinessException("FIXED_SLOT_SOURCE_WINDOW_LOCKED",
                        "Chuyến có lượt đặt phải được xử lý cùng khung vận hành trước khi dời lịch.");
            }
            requireNoSupply(window.getServiceScheduleId());
            requireNoRequests(window.getServiceScheduleId());
            var start = window.getStartsAt().plus(shift);
            var end = window.getEndsAt().plus(shift);
            if (!end.isAfter(start) || start.isBefore(cruise.getDepartureDatetime()) || end.isAfter(cruise.getReturnDatetime()))
                throw new BusinessException("SERVICE_OUTSIDE_CRUISE", "Lịch phục vụ không nằm trong thời gian chuyến sau thay đổi.");
            var stop = window.getCruiseStop();
            if (stop != null && (stop.getItinerary() == null || stop.getItinerary().getCruise() == null
                    || !cruise.getCruiseId().equals(stop.getItinerary().getCruise().getCruiseId())
                    || start.isBefore(stop.getPlannedArrival()) || end.isAfter(stop.getPlannedDeparture())))
                throw new BusinessException("SERVICE_OUTSIDE_PORT_CALL", "Lịch phục vụ không nằm trong lần ghé cảng sau thay đổi.");
            requireOperatingHours(window.getService(), cruise, stop, start, end);
        }
        for (var window : windows) {
            window.setStartsAt(window.getStartsAt().plus(shift));
            window.setEndsAt(window.getEndsAt().plus(shift));
            window.setUpdatedAt(Instant.now());
        }
        schedules.saveAllAndFlush(windows);
    }

    private ServiceSchedule configure(
            ServiceSchedule schedule,
            UUID serviceId,
            UUID cruiseId,
            UUID cruiseStopId,
            UUID supplierId,
            Instant startsAt,
            Instant endsAt,
            String location,
            Integer capacity,
            Integer requiredStaffCount,
            boolean stagedProgram) {
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt))
            throw new IllegalArgumentException("Schedule end time must be after start time");
        if (location == null || location.isBlank() || location.length() > 250)
            throw new IllegalArgumentException("A schedule location is required");
        if (capacity == null || capacity < 1)
            throw new IllegalArgumentException("Schedule capacity must be positive");
        if (requiredStaffCount != null && requiredStaffCount < 1)
            throw new IllegalArgumentException("Số nhân viên phục vụ phải từ 1 trở lên.");

        var service = services.findById(serviceId).orElseThrow(() -> missing("Service", serviceId));
        if (!service.isRequiresSchedule())
            throw new IllegalStateException("Service is not configured for scheduled reservations");
        var cruise =
                cruiseId == null
                        ? null
                        : cruises.findById(cruiseId).orElseThrow(() -> missing("Cruise", cruiseId));
        if (cruise != null
                && (startsAt.isBefore(cruise.getDepartureDatetime())
                        || endsAt.isAfter(cruise.getReturnDatetime())))
            throw new IllegalArgumentException(
                    "Serving window must fit Cruise departure and return");
        var stop =
                cruiseStopId == null
                        ? null
                        : stops.findById(cruiseStopId)
                                .orElseThrow(() -> missing("Cruise stop", cruiseStopId));
        if (stop != null) {
            var stopCruise = stop.getItinerary().getCruise();
            if (cruise != null && !cruise.getCruiseId().equals(stopCruise.getCruiseId()))
                throw new IllegalArgumentException(
                        "Cruise stop does not belong to the selected cruise");
            if (startsAt.isBefore(stop.getPlannedArrival())
                    || endsAt.isAfter(stop.getPlannedDeparture()))
                throw new IllegalArgumentException(
                        "Shore service schedule must fit within the cruise stop window");
            if (stop.getStatus() == CruiseStopStatus.OMITTED
                    || stop.getStatus() == CruiseStopStatus.SUBSTITUTED)
                throw new IllegalStateException(
                        "Cannot schedule a service at an omitted or substituted cruise stop");
            cruise = stopCruise;
        }
        var supplier =
                supplierId == null
                        ? null
                        : suppliers
                                .findById(supplierId)
                                .orElseThrow(() -> missing("Supplier", supplierId));
        if (cruise == null)
            throw new IllegalArgumentException(
                    "A cruise or cruise stop is required to assign a service");
        if (schedule.getOperationalWindowId() == null) {
            lockCruise(cruise.getCruiseId());
            if (schedules.hasOverlappingSharedResource(cruise.getCruiseId(), serviceId, startsAt, endsAt, false)) {
                throw new BusinessException(HttpStatus.CONFLICT, "FIXED_SLOT_SHARED_CAPACITY",
                        "Một dịch vụ khác đang sử dụng cùng khu vực hoặc POS trong khoảng giờ này.");
            }
            if (schedules.findOverlappingSlots(cruise.getCruiseId(), serviceId, startsAt, endsAt).stream()
                    .anyMatch(existing -> existing.getOperationalWindowId() != null)) {
                throw new BusinessException(HttpStatus.CONFLICT, "FIXED_SLOT_OVERLAP",
                        "Khoảng giờ chồng lấn với lượt đặt cố định đã tồn tại.");
            }
        }
        if (stagedProgram) {
            if (cruise.getShip() == null || service.getStatus() != ServiceStatus.ACTIVE)
                throw new IllegalArgumentException("Staged programs require an assigned ship and an active service");
        } else {
            shipServices.requireService(cruise.getCruiseId(), serviceId);
        }
        if (supplier != null
                && (supplier.getStatus() != SupplierStatus.ACTIVE
                        || supplier.getVerificationStatus() != SupplierVerificationStatus.VERIFIED))
            throw new IllegalStateException(
                    "Service schedule supplier must be active and verified");

        requireOperatingHours(service, cruise, stop, startsAt, endsAt);

        if (schedule.getScheduleCode() == null)
            schedule.setScheduleCode(
                    "SS-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase());
        schedule.setService(service);
        schedule.setCruise(cruise);
        schedule.setCruiseStop(stop);
        schedule.setSupplier(supplier);
        schedule.setStartsAt(startsAt);
        schedule.setEndsAt(endsAt);
        schedule.setLocation(location.trim());
        schedule.setCapacity(capacity);
        int effectiveStaff = requiredStaffCount != null
                ? requiredStaffCount
                : (schedule.getServiceScheduleId() != null && schedule.getRequiredStaffCount() != null && schedule.getRequiredStaffCount() >= 1
                        ? schedule.getRequiredStaffCount()
                        : (service.getDefaultRequiredStaff() != null && service.getDefaultRequiredStaff() >= 1 ? service.getDefaultRequiredStaff() : 1));
        schedule.setRequiredStaffCount(effectiveStaff);
        if (schedule.getOperationalWindowId() == null) schedule.setStatus("OPEN");
        if (schedule.getCreatedAt() == null) schedule.setCreatedAt(Instant.now());
        schedule.setUpdatedAt(Instant.now());
        return schedules.save(schedule);
    }

    private void requireOperatingHours(com.casms.servicepackage.entity.Service service,
            Cruise cruise, CruiseStop stop, Instant startsAt, Instant endsAt) {
        if (!ServiceOperatingHours.isRestricted(service.getOperatingWindows(), service.getOperatingPeriods())) return;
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

    private void lockCruise(UUID cruiseId) {
        if (cruiseId != null) cruises.findByIdForUpdate(cruiseId);
    }

    private static EntityNotFoundException missing(String type, UUID id) {
        return new EntityNotFoundException(type + " not found: " + id);
    }
}
