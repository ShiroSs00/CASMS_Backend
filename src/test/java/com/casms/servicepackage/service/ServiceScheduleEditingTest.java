package com.casms.servicepackage.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.activity.repository.SupplierRepository;
import com.casms.common.exception.BusinessException;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.dto.ServiceOperatingWindow;
import com.casms.servicepackage.enums.ServiceOperatingPeriod;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.servicepackage.repository.*;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.CruiseStop;
import com.casms.ship.entity.Itinerary;
import com.casms.ship.entity.Ship;
import com.casms.ship.dto.PortFacts;
import com.casms.ship.repository.*;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalTime;
import java.util.*;

class ServiceScheduleEditingTest {
    private final ServiceRepository services = mock(ServiceRepository.class);
    private final ServiceScheduleRepository schedules = mock(ServiceScheduleRepository.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CruiseRepository cruises = mock(CruiseRepository.class);
    private final CruiseStopRepository stops = mock(CruiseStopRepository.class);
    private final ServiceScheduleManagementService subject =
            new ServiceScheduleManagementService(
                    services,
                    schedules,
                    cruises,
                    stops,
                    mock(SupplierRepository.class),
                    jdbc,
                    mock(ShipServiceAvailability.class),
                    new ServiceOperatingHours("06:00", "18:00", "22:00"),
                    mock(ItineraryDayRepository.class));
    private final UUID id = UUID.randomUUID(), cruiseId = UUID.randomUUID();

    private ServiceSchedule existing() {
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        ServiceSchedule window = new ServiceSchedule();
        window.setCruise(cruise);
        when(schedules.lockById(id)).thenReturn(Optional.of(window));
        return window;
    }

    @Test
    void linkedRequestsBlockBothEditAndDeleteBeforeAnyMutation() {
        existing();
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id))).thenReturn(true);
        assertThrows(BusinessException.class, () -> subject.remove(id, cruiseId));
        assertThrows(
                BusinessException.class,
                () ->
                        subject.update(
                                UUID.randomUUID(),
                                cruiseId,
                                null,
                                null,
                                Instant.now(),
                                Instant.now().plusSeconds(60),
                                "Dining",
                                5,
                                id));
        verify(schedules, never()).delete(any());
        verify(schedules, never()).save(any());
        verifyNoInteractions(services);
    }

    @Test
    void foreignCruiseCannotDeleteWindow() {
        existing();
        assertThrows(BusinessException.class, () -> subject.remove(id, UUID.randomUUID()));
        verifyNoInteractions(jdbc, services);
        verify(schedules, never()).delete(any());
    }

    @Test
    void unusedWindowCanBeDeletedInItsCruise() {
        var window = existing();
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(id))).thenReturn(false);
        subject.remove(id, cruiseId);
        verify(schedules).delete(window);
    }

    private Service scheduledService() {
        Service service = new Service();
        service.setRequiresSchedule(true);
        service.setStatus(ServiceStatus.ACTIVE);
        when(services.findById(id)).thenReturn(Optional.of(service));
        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setDepartureDatetime(Instant.parse("2026-12-01T00:00:00Z"));
        cruise.setReturnDatetime(Instant.parse("2026-12-04T00:00:00Z"));
        cruise.setShip(new Ship());
        when(cruises.findById(cruiseId)).thenReturn(Optional.of(cruise));
        when(schedules.save(any())).thenAnswer(call -> call.getArgument(0));
        return service;
    }

    private ServiceOperatingWindow hours(String start, String end) {
        return new ServiceOperatingWindow(LocalTime.parse(start), LocalTime.parse(end));
    }

    private ServiceSchedule create(String start, String end, UUID stopId) {
        return subject.create(id, cruiseId, stopId, null, Instant.parse(start), Instant.parse(end), "Nhà hàng", 20, 2, true);
    }

    @Test
    void rejectsServingWindowOutsideConfiguredHoursBeforeSave() {
        var service = scheduledService();
        service.setOperatingWindows(List.of(hours("08:00", "10:00")));
        var error = assertThrows(BusinessException.class,
                () -> create("2026-12-01T02:30:00Z", "2026-12-01T04:00:00Z", null));
        assertEquals("SERVICE_OUTSIDE_OPERATING_HOURS", error.getCode());
        verify(schedules, never()).save(any());
    }

    @Test
    void explicitEmptyWindowsOverrideRestrictedLegacyPeriods() {
        var service = scheduledService();
        service.setOperatingWindows(List.of());
        service.setOperatingPeriods(Set.of(ServiceOperatingPeriod.DAYTIME));
        assertNotNull(create("2026-12-01T16:00:00Z", "2026-12-01T17:00:00Z", null));
    }

    @Test
    void nullWindowsKeepLegacyPeriodRestriction() {
        var service = scheduledService();
        service.setOperatingWindows(null);
        service.setOperatingPeriods(Set.of(ServiceOperatingPeriod.DAYTIME));
        var error = assertThrows(BusinessException.class,
                () -> create("2026-12-01T16:00:00Z", "2026-12-01T17:00:00Z", null));
        assertEquals("SERVICE_OUTSIDE_OPERATING_HOURS", error.getCode());
    }

    @Test
    void permitsOvernightWindowWithinRecurringHours() {
        var service = scheduledService();
        service.setOperatingWindows(List.of(hours("22:00", "02:00")));
        var saved = create("2026-12-01T16:00:00Z", "2026-12-01T18:30:00Z", null);
        assertEquals(2, saved.getRequiredStaffCount());
    }

    @Test
    void shoreScheduleUsesCapturedPortClock() {
        var service = scheduledService();
        service.setOperatingWindows(List.of(hours("08:00", "10:00")));
        UUID stopId = UUID.randomUUID();
        var stop = new CruiseStop();
        var itinerary = new Itinerary();
        itinerary.setCruise(cruises.findById(cruiseId).orElseThrow());
        stop.setItinerary(itinerary);
        stop.setPlannedArrival(Instant.parse("2026-12-01T00:00:00Z"));
        stop.setPlannedDeparture(Instant.parse("2026-12-01T08:00:00Z"));
        stop.setPortFacts(new PortFacts(UUID.randomUUID(), "PORT", "Cảng", "JP", "Asia/Tokyo", null, Instant.now()));
        when(stops.findById(stopId)).thenReturn(Optional.of(stop));
        // 09:00–10:00 Tokyo, versus 07:00–08:00 on the default ship clock.
        assertNotNull(create("2026-12-01T00:00:00Z", "2026-12-01T01:00:00Z", stopId));
    }

    @Test
    void editingAlsoChecksCurrentOperatingHours() {
        var service = scheduledService();
        var current = existing();
        service.setOperatingWindows(List.of(hours("08:00", "10:00")));
        var error = assertThrows(BusinessException.class, () -> subject.update(id, cruiseId, null, null,
                Instant.parse("2026-12-01T02:00:00Z"), Instant.parse("2026-12-01T04:00:00Z"), "Nhà hàng", 20, 2, id, true));
        assertEquals("SERVICE_OUTSIDE_OPERATING_HOURS", error.getCode());
        assertNull(current.getStartsAt());
        verify(schedules, never()).save(any());
    }
}
