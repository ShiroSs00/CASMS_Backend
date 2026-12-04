package com.casms.servicepackage.service;

import com.casms.common.exception.BusinessException;
import com.casms.servicepackage.entity.CruiseServiceOperationalWindow;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.CruiseServiceOperationalWindowRepository;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.util.PortTimeZoneHelper;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FixedServiceSlotService {
    private static final int MAX_SLOTS = 500;
    private static final List<ServiceRequestStatus> HOLDING_STATUSES = List.of(
            ServiceRequestStatus.REQUESTED, ServiceRequestStatus.ACCEPTED, ServiceRequestStatus.IN_PROGRESS);

    private final CruiseRepository cruises;
    private final CruiseServiceOperationalWindowRepository windows;
    private final ServiceScheduleRepository schedules;
    private final ServiceRequestRepository requests;
    private final ServiceScheduleManagementService scheduleManagement;
    private final JdbcTemplate jdbc;
    private final ShipServiceAvailability shipServices;

    public record SlotView(UUID id, Instant startsAt, Instant endsAt, String timeZoneId, int capacity,
            long reserved, long remaining, String status, boolean available, String blocker) {}

    record SlotTime(Instant startsAt, Instant endsAt) {}

    @Transactional(readOnly = true)
    public List<SlotView> preview(UUID cruiseId, UUID windowId) {
        var window = requireWindow(cruiseId, windows.findById(windowId).orElseThrow(() -> missing(windowId)));
        return slots(window, null, false);
    }

    @Transactional
    public List<SlotView> generate(UUID cruiseId, UUID windowId, String location) {
        return generate(cruiseId, windowId, location, false);
    }

    @Transactional
    public List<SlotView> generate(UUID cruiseId, UUID windowId, String location, boolean regenerate) {
        Cruise cruise = cruises.findByIdForUpdate(cruiseId)
                .orElseThrow(() -> new EntityNotFoundException("Cruise not found: " + cruiseId));
        if (cruise.getStatus() == CruiseStatus.CANCELLED || cruise.getStatus() == CruiseStatus.COMPLETED) {
            throw conflict("FIXED_SLOT_CRUISE_INACTIVE", "Chuyến đã kết thúc hoặc bị hủy.");
        }
        var window = requireWindow(cruiseId, windows.lockById(windowId).orElseThrow(() -> missing(windowId)));
        return slots(window, location, regenerate);
    }

    @Transactional(readOnly = true)
    public List<SlotView> list(UUID cruiseId, UUID windowId) {
        var window = requireWindow(cruiseId, windows.findById(windowId).orElseThrow(() -> missing(windowId)));
        return schedules.findByOperationalWindowIdOrderByStartsAtAsc(windowId).stream()
                .map(slot -> slotView(window, slot)).toList();
    }

    @Transactional
    public SlotView setOpen(UUID cruiseId, UUID windowId, UUID slotId, boolean open) {
        return setOpen(cruiseId, windowId, slotId, open, null);
    }

    @Transactional
    public SlotView setOpen(UUID cruiseId, UUID windowId, UUID slotId, boolean open, Integer slotCapacity) {
        var cruise = cruises.findByIdForUpdate(cruiseId)
                .orElseThrow(() -> new EntityNotFoundException("Cruise not found: " + cruiseId));
        var window = requireWindow(cruiseId, windows.lockById(windowId).orElseThrow(() -> missing(windowId)));
        var slot = schedules.lockById(slotId)
                .orElseThrow(() -> new EntityNotFoundException("Service schedule not found: " + slotId));
        if (!windowId.equals(slot.getOperationalWindowId()) || !cruiseId.equals(slot.getCruise().getCruiseId())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "CROSS_CRUISE_SCOPE",
                    "Lượt đặt không thuộc khung vận hành này.");
        }
        if ("CANCELLED".equals(slot.getStatus())) {
            throw conflict("FIXED_SLOT_CANCELLED", "Lượt đặt đã hủy.");
        }
        if (!open && slotCapacity != null) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FIXED_SLOT_ALLOCATION_REQUIRES_OPEN",
                    "Chỉ cấu hình công suất khi mở lượt đặt.");
        }
        if (open) {
            int allocation = slotCapacity == null ? slot.getCapacity() : slotCapacity;
            requireCanOpen(cruise, window, slot, allocation);
            requireMutableCapacity(slot, allocation);
            if (schedules.hasOverlappingSharedResource(cruiseId, slot.getService().getServiceId(),
                    slot.getStartsAt(), slot.getEndsAt(), false)) {
                throw conflict("FIXED_SLOT_SHARED_CAPACITY",
                        "Một dịch vụ khác đang sử dụng cùng khu vực hoặc POS trong khoảng giờ này.");
            }
            slot.setCapacity(allocation);
        }
        slot.setStatus(open ? "OPEN" : "CLOSED");
        slot.setUpdatedAt(Instant.now());
        return slotView(window, slot);
    }

    private void requireCanOpen(Cruise cruise, CruiseServiceOperationalWindow window, ServiceSchedule slot,
            int allocation) {
        var service = window.getService();
        if (!bookablePhase(cruise)
                || !slot.getStartsAt().isAfter(Instant.now().plus(noticeMinutes(service), ChronoUnit.MINUTES))
                || slot.isNeedsRevalidation()
                || slot.getStartsAt().isBefore(window.getStartsAt()) || slot.getEndsAt().isAfter(window.getEndsAt())
                || service.getStatus() != ServiceStatus.ACTIVE || !service.isRequiresSchedule()
                || service.getCapacity() == null || allocation < 1 || allocation > service.getCapacity()) {
            throw conflict("FIXED_SLOT_NOT_BOOKABLE", "Chuyến, dịch vụ hoặc thời gian chưa đủ điều kiện mở lượt đặt.");
        }
        UUID cruiseId = cruise.getCruiseId();
        UUID serviceId = service.getServiceId();
        shipServices.requireServiceForRequest(cruiseId, serviceId);
        UUID area = jdbc.queryForList("""
                SELECT sp.area_id FROM "StaffingRequest" r
                JOIN "StaffingServicePlacement" sp ON sp.request_id=r.request_id
                JOIN "StaffingActiveArea" a ON a.request_id=r.request_id AND a.area_id=sp.area_id
                JOIN "AreaServiceAssignment" ass ON ass.area_object_id=sp.area_id AND ass.service_id=sp.service_id
                WHERE r.request_id=(SELECT request_id FROM "StaffingRequest" WHERE cruise_id=?
                    ORDER BY requested_at DESC, request_id DESC LIMIT 1)
                    AND sp.service_id=? AND a.terminal_id IS NOT NULL
                """, UUID.class, cruiseId, serviceId).stream().findFirst().orElse(null);
        if (area == null) {
            throw conflict("FIXED_SLOT_PLACEMENT_REQUIRED", "Cần bố trí khu vực phục vụ hợp lệ trước khi mở lượt đặt.");
        }
    }

    private void requireMutableCapacity(ServiceSchedule slot, int allocation) {
        long currentHolds = requests.sumActiveQuantityForSchedule(slot.getServiceScheduleId(), HOLDING_STATUSES);
        if (allocation < currentHolds) {
            throw conflict("FIXED_SLOT_CAPACITY_BELOW_RESERVED", "Công suất không được thấp hơn số chỗ đã giữ.");
        }

        if (allocation != slot.getCapacity() && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM \"ServiceRequest\" WHERE service_schedule_id=?)",
                Boolean.class, slot.getServiceScheduleId()))) {
            throw conflict("FIXED_SLOT_CAPACITY_HAS_HISTORY", "Lượt đã từng có yêu cầu giữ nguyên công suất.");
        }

    }

    private SlotView slotView(CruiseServiceOperationalWindow window, ServiceSchedule slot) {
        return view(new SlotTime(slot.getStartsAt(), slot.getEndsAt()), zone(window), slot.getCapacity(), slot,
                noticeMinutes(window.getService()));
    }

    private static int noticeMinutes(com.casms.servicepackage.entity.Service service) {
        return service.getAdvanceNoticeMinutes() == null ? 0 : service.getAdvanceNoticeMinutes();
    }

    private static ZoneId zone(CruiseServiceOperationalWindow window) {
        var facts = window.getCruiseStop() == null ? null : window.getCruiseStop().getPortFacts();
        String zone = facts == null ? window.getService().getUsageTimeZone() : facts.timeZoneId();
        return zone == null || zone.isBlank() ? PortTimeZoneHelper.SHIP_TIME_ZONE : PortTimeZoneHelper.resolveZone(zone);
    }

    private List<SlotView> slots(CruiseServiceOperationalWindow window, String location, boolean regenerate) {
        var service = window.getService();
        Integer capacity = service.getCapacity();
        Integer minutes = service.getDurationMinutes();
        if (!service.isRequiresSchedule() || service.getStatus() != ServiceStatus.ACTIVE
                || capacity == null || capacity < 1 || minutes == null || minutes < 1) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FIXED_SLOT_CATALOG_INCOMPLETE",
                    "Dịch vụ đặt trước đang hoạt động cần có thời lượng và công suất dương.");
        }
        ZoneId zone = zone(window);
        var times = split(window.getStartsAt(), window.getEndsAt(), Duration.ofMinutes(minutes), zone);
        Instant now = Instant.now();
        UUID windowId = window.getOperationalWindowId();
        var kept = regenerate ? replaceObsoleteSlots(windowId, times, capacity, now) : List.<ServiceSchedule>of();
        var existing = new ArrayList<>(schedules.findOverlappingSlots(window.getCruise().getCruiseId(),
                service.getServiceId(), window.getStartsAt(), window.getEndsAt()));
        if (regenerate) {
            // Include cancelled rows of this source: the historical key remains reserved.
            existing.removeIf(slot -> windowId.equals(slot.getOperationalWindowId()));
            existing.addAll(kept);
        }
        var result = new ArrayList<SlotView>(times.size());
        for (var time : times) {
            List<ServiceSchedule> overlapping = existing.stream()
                    .filter(s -> overlaps(s, time))
                    .toList();
            if (regenerate && overlapping.stream().anyMatch(slot ->
                    windowId.equals(slot.getOperationalWindowId())
                    && (!matches(slot, time) || "CANCELLED".equals(slot.getStatus())))) {
                if (overlapping.stream().anyMatch(slot ->
                        !Objects.equals(slot.getOperationalWindowId(), window.getOperationalWindowId()))) {
                    throw conflict("FIXED_SLOT_OVERLAP", "Khoảng giờ chồng lấn với lượt đặt ngoài khung vận hành.");
                }
                continue;
            }
            ServiceSchedule saved = null;
            if (!overlapping.isEmpty()) {
                var first = overlapping.getFirst();
                if (overlapping.size() != 1 || !Objects.equals(first.getOperationalWindowId(), window.getOperationalWindowId())
                        || !matches(first, time)) {
                    throw conflict("FIXED_SLOT_OVERLAP", "Khoảng giờ chồng lấn với lượt đặt đã tồn tại.");
                }
                saved = first;
            } else if (location != null && time.startsAt().isAfter(now)) {
                saved = scheduleManagement.createFixed(window, time.startsAt(), time.endsAt(), location, capacity);
            }
            result.add(view(time, zone, capacity, saved, noticeMinutes(service)));
        }
        if (regenerate) {
            schedules.flush();
            return schedules.findByOperationalWindowIdOrderByStartsAtAsc(window.getOperationalWindowId()).stream()
                    .map(slot -> slotView(window, slot)).toList();
        }
        return List.copyOf(result);
    }

    private List<ServiceSchedule> replaceObsoleteSlots(UUID windowId, List<SlotTime> times, int capacity, Instant now) {
        var kept = new ArrayList<ServiceSchedule>();
        var obsolete = new ArrayList<ServiceSchedule>();
        for (var slot : schedules.lockByOperationalWindowId(windowId)) {
            if (obsolete(slot, times, capacity, now)
                    && !requests.existsByServiceSchedule_ServiceScheduleId(slot.getServiceScheduleId())) {
                obsolete.add(slot);
            } else {
                kept.add(slot);
            }
        }
        if (!obsolete.isEmpty()) {
            // Flush deletions before creating replacement rows with the same source/window start.
            schedules.deleteAll(obsolete);
            schedules.flush();
        }
        return kept;
    }

    static boolean obsolete(ServiceSchedule slot, List<SlotTime> times, int capacity, Instant now) {
        if (!slot.getStartsAt().isAfter(now) || "CANCELLED".equals(slot.getStatus())) return false;
        return times.stream().noneMatch(time -> matches(slot, time))
                || slot.getCapacity() > capacity
                || "DRAFT".equals(slot.getStatus()) && slot.getCapacity() != capacity;
    }

    private static boolean overlaps(ServiceSchedule slot, SlotTime time) {
        return slot.getStartsAt().isBefore(time.endsAt()) && slot.getEndsAt().isAfter(time.startsAt());
    }

    private static boolean matches(ServiceSchedule slot, SlotTime time) {
        return slot.getStartsAt().equals(time.startsAt()) && slot.getEndsAt().equals(time.endsAt());
    }

    private static boolean bookablePhase(Cruise cruise) {
        return cruise != null && (cruise.getStatus() == CruiseStatus.PUBLISHED
                || cruise.getStatus() == CruiseStatus.IN_PROGRESS);
    }

    private SlotView view(SlotTime time, ZoneId zone, int capacity, ServiceSchedule saved, int notice) {
        if (saved == null) {
            String blocker = time.startsAt().isAfter(Instant.now()) ? "NOT_GENERATED" : "PAST";
            return new SlotView(null, time.startsAt(), time.endsAt(), zone.getId(), capacity, 0, capacity,
                    "PREVIEW", false, blocker);
        }
        long reserved = requests.sumActiveQuantityForSchedule(saved.getServiceScheduleId(), HOLDING_STATUSES);
        long remaining = Math.max(0L, saved.getCapacity() - reserved);
        String blocker = !time.startsAt().isAfter(Instant.now()) ? "PAST"
                : !time.startsAt().isAfter(Instant.now().plus(notice, ChronoUnit.MINUTES)) ? "NOTICE_EXPIRED"
                : saved.isNeedsRevalidation() ? "NEEDS_REVALIDATION"
                : !"OPEN".equals(saved.getStatus()) ? saved.getStatus()
                : !bookablePhase(saved.getCruise()) ? "CRUISE_NOT_BOOKABLE"
                : saved.getService().getStatus() != ServiceStatus.ACTIVE || !saved.getService().isRequiresSchedule()
                        ? "SERVICE_NOT_BOOKABLE"
                : remaining == 0 ? "FULL" : null;
        return new SlotView(saved.getServiceScheduleId(), time.startsAt(), time.endsAt(), zone.getId(),
                saved.getCapacity(), reserved, remaining, saved.getStatus(), blocker == null, blocker);
    }

    static List<SlotTime> split(Instant start, Instant end, Duration duration, ZoneId zone) {
        var slots = new ArrayList<SlotTime>();
        for (Instant cursor = start; cursor.isBefore(end);) {
            var nextDay = cursor.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant();
            var boundary = nextDay.isBefore(end) ? nextDay : end;
            for (Instant slotEnd = cursor.plus(duration); !slotEnd.isAfter(boundary); slotEnd = cursor.plus(duration)) {
                if (slots.size() >= MAX_SLOTS) {
                    throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "FIXED_SLOT_BATCH_LIMIT",
                            "Chia khung vận hành thành các đợt tối đa 500 lượt.");
                }
                slots.add(new SlotTime(cursor, slotEnd));
                cursor = slotEnd;
            }
            cursor = boundary;
        }
        return List.copyOf(slots);
    }

    private static CruiseServiceOperationalWindow requireWindow(UUID cruiseId, CruiseServiceOperationalWindow window) {
        if (!cruiseId.equals(window.getCruise().getCruiseId())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "CROSS_CRUISE_SCOPE",
                    "Khung vận hành thuộc chuyến khác.");
        }
        if (!"ACTIVE".equals(window.getStatus())) {
            throw conflict("FIXED_SLOT_WINDOW_INACTIVE", "Khung vận hành chưa hoạt động.");
        }
        return window;
    }

    private static EntityNotFoundException missing(UUID windowId) {
        return new EntityNotFoundException("Operational window not found: " + windowId);
    }

    private static BusinessException conflict(String code, String message) {
        return new BusinessException(HttpStatus.CONFLICT, code, message);
    }
}
