package com.casms.servicepackage.service;

import com.casms.servicepackage.entity.CruiseServiceOperationalWindow;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.CruiseServiceOperationalWindowRepository;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CruiseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FixedServiceSlotServiceTest {
    private final ZoneId shipZone = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void fourteenHoursProduceFourteenSixtyMinuteSlots() {
        var start = Instant.parse("2026-12-03T01:00:00Z");
        var end = Instant.parse("2026-12-03T15:00:00Z");
        var slots = FixedServiceSlotService.split(start, end, Duration.ofMinutes(60), shipZone);
        assertEquals(14, slots.size());
        assertEquals(start, slots.getFirst().startsAt());
        assertEquals(end, slots.getLast().endsAt());
    }

    @Test
    void ninetyMinuteSlotsDiscardTheRemainder() {
        var start = Instant.parse("2026-12-03T01:00:00Z");
        var end = Instant.parse("2026-12-03T15:00:00Z");
        var slots = FixedServiceSlotService.split(start, end, Duration.ofMinutes(90), shipZone);
        assertEquals(9, slots.size());
        assertEquals(end.minus(Duration.ofMinutes(30)), slots.getLast().endsAt());
    }

    @Test
    void crossMidnightWindowRestartsAtBusinessMidnight() {
        var start = Instant.parse("2026-12-03T15:30:00Z");
        var end = Instant.parse("2026-12-03T19:30:00Z");
        var slots = FixedServiceSlotService.split(start, end, Duration.ofMinutes(90), shipZone);
        assertEquals(2, slots.size());
        assertEquals(Instant.parse("2026-12-03T17:00:00Z"), slots.get(1).startsAt());
        assertEquals(Instant.parse("2026-12-03T18:30:00Z"), slots.getLast().endsAt());
    }

    @Test
    void regenerationKeepsBookedIntervalAndReplacesOnlyConflictingUnusedRows() {
        var cruises = mock(CruiseRepository.class);
        var windows = mock(CruiseServiceOperationalWindowRepository.class);
        var schedules = mock(ServiceScheduleRepository.class);
        var requests = mock(ServiceRequestRepository.class);
        var management = mock(ServiceScheduleManagementService.class);
        var jdbc = mock(JdbcTemplate.class);
        var generator = new FixedServiceSlotService(cruises, windows, schedules, requests, management, jdbc,
                mock(ShipServiceAvailability.class));

        var cruise = new Cruise();
        cruise.setCruiseId(UUID.randomUUID());
        cruise.setStatus(CruiseStatus.PUBLISHED);
        var service = new Service();
        service.setServiceId(UUID.randomUUID());
        service.setStatus(ServiceStatus.ACTIVE);
        service.setRequiresSchedule(true);
        service.setDurationMinutes(90);
        service.setCapacity(3);
        var window = new CruiseServiceOperationalWindow();
        window.setOperationalWindowId(UUID.randomUUID());
        window.setCruise(cruise);
        window.setService(service);
        var tomorrow = Instant.now().atZone(shipZone).toLocalDate().plusDays(1);
        Instant start = tomorrow.atTime(8, 0).atZone(shipZone).toInstant();
        window.setStartsAt(start);
        window.setEndsAt(start.plus(Duration.ofHours(3)));

        var historical = schedule(window, start, 60, 2);
        var obsolete = schedule(window, start.plus(Duration.ofHours(1)), 60, 2);
        var replacement = schedule(window, start.plus(Duration.ofMinutes(90)), 90, 3);
        UUID cruiseId = cruise.getCruiseId();
        UUID windowId = window.getOperationalWindowId();
        when(cruises.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));
        when(windows.lockById(windowId)).thenReturn(Optional.of(window));
        when(schedules.lockByOperationalWindowId(windowId)).thenReturn(List.of(historical, obsolete));
        when(requests.existsByServiceSchedule_ServiceScheduleId(historical.getServiceScheduleId())).thenReturn(true);
        when(schedules.findOverlappingSlots(cruiseId, service.getServiceId(), start, window.getEndsAt()))
                .thenReturn(List.of(historical));
        when(management.createFixed(window, replacement.getStartsAt(), replacement.getEndsAt(), "Room", 3))
                .thenReturn(replacement);
        when(schedules.findByOperationalWindowIdOrderByStartsAtAsc(windowId)).thenReturn(List.of(historical, replacement));

        var result = generator.generate(cruiseId, windowId, "Room", true);

        verify(schedules).deleteAll(List.of(obsolete));
        assertEquals(List.of(historical.getServiceScheduleId(), replacement.getServiceScheduleId()),
                result.stream().map(FixedServiceSlotService.SlotView::id).toList());
        assertEquals(List.of(2, 3), result.stream().map(FixedServiceSlotService.SlotView::capacity).toList());
    }

    private static ServiceSchedule schedule(CruiseServiceOperationalWindow window, Instant start, int minutes,
            int capacity) {
        var slot = new ServiceSchedule();
        slot.setServiceScheduleId(UUID.randomUUID());
        slot.setOperationalWindowId(window.getOperationalWindowId());
        slot.setService(window.getService());
        slot.setCruise(window.getCruise());
        slot.setStartsAt(start);
        slot.setEndsAt(start.plus(Duration.ofMinutes(minutes)));
        slot.setCapacity(capacity);
        slot.setStatus("DRAFT");
        return slot;
    }
}
