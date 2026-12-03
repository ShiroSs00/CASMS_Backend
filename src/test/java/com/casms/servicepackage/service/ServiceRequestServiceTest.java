package com.casms.servicepackage.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.identity.repository.PassengerRepository;
import com.casms.identity.repository.UserRepository;
import com.casms.pos.PosLedgerService;
import com.casms.servicepackage.entity.Service;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.repository.ServiceRepository;
import com.casms.servicepackage.repository.ServiceRequestRepository;
import com.casms.servicepackage.repository.ServiceScheduleRepository;
import com.casms.servicepackage.repository.ServiceUsageRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;
import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.servicepackage.enums.ServiceStatus;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.service.PortCallBookingPolicy;
import java.time.Instant;

@ExtendWith(MockitoExtension.class)
class ServiceRequestServiceTest {
    @Mock ServiceRequestRepository requests;
    @Mock ServiceRepository services;
    @Mock BookingPassengerRepository bookingPassengers;
    @Mock PassengerRepository passengers;
    @Mock UserRepository users;
    @Mock ServiceScheduleRepository schedules;
    @Mock PosLedgerService posLedger;
    @Mock ServiceUsageQuotaService usageQuotas;
    @Mock ServiceUsageRepository usages;
    @Mock CruisePackageEntitlementService fareEntitlements;
    @Mock ShipServiceAvailability shipServices;
    @Mock PortCallBookingPolicy portCallBooking;
    @Mock ServiceOperatingHours operatingHours;
    @InjectMocks ServiceRequestService service;

    @Test
    void lifecycle_assignStartComplete_recordsUsageAndMakesRetryIdempotent() {
        UUID id = UUID.randomUUID(), staffId = UUID.randomUUID();
        ServiceRequest r = new ServiceRequest();
        r.setStatus(ServiceRequestStatus.REQUESTED);
        r.setServiceRequestId(id);
        var catalog = new Service(); catalog.setServiceId(UUID.randomUUID()); catalog.setStatus(ServiceStatus.ACTIVE); r.setService(catalog);
        r.setQuantity(1);
        var cruise = new Cruise();
        cruise.setStatus(CruiseStatus.IN_PROGRESS);
        cruise.setDepartureDatetime(Instant.now().minusSeconds(3600));
        cruise.setReturnDatetime(Instant.now().plusSeconds(3600));
        var booking = new Booking();
        booking.setBookingStatus(BookingStatus.Confirmed); booking.setCruise(cruise); r.setBooking(booking);
        when(services.findByIdForUpdate(catalog.getServiceId())).thenReturn(Optional.of(catalog));
        when(usages.findByOperationIdentity(any())).thenReturn(Optional.empty());
        User staff = new User();
        staff.setUserId(staffId);
        staff.setStatus(com.casms.identity.enums.UserStatus.ACTIVE);
        when(requests.isEligibleAssignee(id, staffId)).thenReturn(true);
        when(requests.lockById(id)).thenReturn(Optional.of(r));
        when(users.findById(staffId)).thenReturn(Optional.of(staff));
        service.transition(id, staffId, "assign");
        service.transition(id, staffId, "accept");
        service.transition(id, staffId, "start");
        service.transition(id, staffId, "complete");
        assertEquals(ServiceRequestStatus.COMPLETED, r.getStatus());
        assertNotNull(r.getCompletedAt());
        assertSame(r, service.transition(id, staffId, "complete"));
        verify(usages, times(1)).save(any());
    }

    @Test
    void updatePending_rejectsAnotherPassengersRequest() {
        UUID id = UUID.randomUUID(), userId = UUID.randomUUID();
        User owner = new User();
        owner.setUserId(UUID.randomUUID());
        Passenger passenger = new Passenger();
        passenger.setUser(owner);
        ServiceRequest r = new ServiceRequest();
        r.setPassenger(passenger);
        r.setStatus(ServiceRequestStatus.REQUESTED);
        when(requests.lockById(id)).thenReturn(Optional.of(r));
        assertThrows(
                AccessDeniedException.class,
                () -> service.updatePending(id, userId, false, 2, "change"));
    }

    @Test
    void transition_rejectsStartingBeforeAcceptance() {
        UUID id = UUID.randomUUID(), staffId = UUID.randomUUID();
        ServiceRequest r = new ServiceRequest();
        r.setStatus(ServiceRequestStatus.REQUESTED);
        User staff = new User();
        staff.setUserId(staffId);
        r.setAssignedUser(staff);
        when(requests.lockById(id)).thenReturn(Optional.of(r));
        assertThrows(IllegalStateException.class, () -> service.transition(id, staffId, "start"));
    }

    @Test
    void create_rejectsQuantityBeyondRemainingCapacity() {
        UUID userId = UUID.randomUUID(),
                serviceId = UUID.randomUUID(),
                passengerId = UUID.randomUUID();
        User user = new User();
        user.setUserId(userId);
        Passenger passenger = new Passenger();
        passenger.setPassengerId(passengerId);
        passenger.setUser(user);
        Service catalogService = new Service();
        catalogService.setServiceId(serviceId);
        catalogService.setCapacity(5);
        catalogService.setStatus(ServiceStatus.ACTIVE);
        when(passengers.findByUser_UserId(userId)).thenReturn(Optional.of(passenger));
        when(services.findByIdForUpdate(serviceId)).thenReturn(Optional.of(catalogService));
        when(requests.sumActiveQuantity(eq(serviceId), any())).thenReturn(4L);

        assertThrows(
                IllegalStateException.class,
                () -> service.create(userId, serviceId, null, 2, "demo"));
        verify(services).findByIdForUpdate(serviceId);
        verify(requests, never()).save(any());
    }

    @Test
    void updatePending_rechecksCapacityAgainstOtherRequests() {
        UUID requestId = UUID.randomUUID(),
                userId = UUID.randomUUID(),
                serviceId = UUID.randomUUID();
        Service catalogService = new Service();
        catalogService.setServiceId(serviceId);
        catalogService.setCapacity(5);
        ServiceRequest request = new ServiceRequest();
        request.setStatus(ServiceRequestStatus.REQUESTED);
        request.setService(catalogService);
        request.setQuantity(3);
        // A valid confirmed passenger is needed before the capacity branch can be exercised.
        catalogService.setStatus(ServiceStatus.ACTIVE);
        var cruise = new Cruise(); cruise.setCruiseId(UUID.randomUUID()); cruise.setStatus(CruiseStatus.PUBLISHED);
        var booking = new Booking(); booking.setCruise(cruise); booking.setBookingStatus(BookingStatus.Confirmed);
        var bookingPassenger = new com.casms.booking.entity.BookingPassenger();
        bookingPassenger.setBooking(booking);
        bookingPassenger.setParticipationStatus(com.casms.booking.enums.BookingPassengerParticipationStatus.Active);
        request.setBooking(booking); request.setBookingPassenger(bookingPassenger);
        when(requests.lockById(requestId)).thenReturn(Optional.of(request));
        when(services.findByIdForUpdate(serviceId)).thenReturn(Optional.of(catalogService));
        when(requests.sumActiveQuantity(eq(serviceId), any())).thenReturn(4L);

        assertThrows(
                IllegalStateException.class,
                () -> service.updatePending(requestId, userId, true, 5, "update"));
    }

    @Test
    void create_rejectsScheduleWhenLastSlotsAreAlreadyReserved() {
        UUID userId = UUID.randomUUID(),
                serviceId = UUID.randomUUID(),
                scheduleId = UUID.randomUUID();
        User user = new User();
        user.setUserId(userId);
        Passenger passenger = new Passenger();
        passenger.setUser(user);
        Service catalogService = new Service();
        catalogService.setServiceId(serviceId);
        catalogService.setStatus(ServiceStatus.ACTIVE);
        catalogService.setRequiresSchedule(true);
        ServiceSchedule schedule = new ServiceSchedule();
        schedule.setServiceScheduleId(scheduleId);
        schedule.setService(catalogService);
        schedule.setCapacity(4);
        schedule.setStatus("OPEN");
        when(passengers.findByUser_UserId(userId)).thenReturn(Optional.of(passenger));
        when(services.findByIdForUpdate(serviceId)).thenReturn(Optional.of(catalogService));
        when(schedules.lockById(scheduleId)).thenReturn(Optional.of(schedule));
        when(requests.sumActiveQuantityForSchedule(eq(scheduleId), any())).thenReturn(3L);

        assertThrows(
                IllegalStateException.class,
                () -> service.create(userId, serviceId, null, scheduleId, 2, "demo", "request-1"));
        verify(schedules).lockById(scheduleId);
        verify(requests, never()).save(any());
    }

    @Test
    void startRejectsFutureExpiredAndPreparationButAllowsActiveClosedSlot() {
        UUID id=UUID.randomUUID(), employeeId=UUID.randomUUID();
        var employee=new User();employee.setUserId(employeeId);
        var catalog=new Service();catalog.setStatus(ServiceStatus.ACTIVE);
        var cruise=new Cruise();cruise.setStatus(CruiseStatus.IN_PROGRESS);
        cruise.setDepartureDatetime(Instant.now().minusSeconds(7200));cruise.setReturnDatetime(Instant.now().plusSeconds(7200));
        var booking=new Booking();booking.setBookingStatus(BookingStatus.Confirmed);booking.setCruise(cruise);
        var slot=new ServiceSchedule();slot.setStartsAt(Instant.now().plusSeconds(3600));slot.setEndsAt(Instant.now().plusSeconds(7200));
        var r=new ServiceRequest();r.setServiceRequestId(id);r.setStatus(ServiceRequestStatus.ACCEPTED);
        r.setAssignedUser(employee);r.setService(catalog);r.setBooking(booking);r.setServiceSchedule(slot);
        when(requests.lockById(id)).thenReturn(Optional.of(r));
        assertEquals("SERVICE_START_OUTSIDE_WINDOW",assertThrows(com.casms.common.exception.BusinessException.class,()->service.transition(id,employeeId,"start")).getCode());
        assertEquals(ServiceRequestStatus.ACCEPTED,r.getStatus());
        slot.setStartsAt(Instant.now().minusSeconds(7200));slot.setEndsAt(Instant.now().minusSeconds(1));
        assertEquals("SERVICE_START_OUTSIDE_WINDOW",assertThrows(com.casms.common.exception.BusinessException.class,()->service.transition(id,employeeId,"start")).getCode());
        slot.setStartsAt(Instant.now().minusSeconds(60));slot.setEndsAt(Instant.now().plusSeconds(3600));
        cruise.setStatus(CruiseStatus.PUBLISHED);
        assertEquals("SERVICE_START_NOT_ALLOWED",assertThrows(com.casms.common.exception.BusinessException.class,()->service.transition(id,employeeId,"start")).getCode());
        cruise.setStatus(CruiseStatus.IN_PROGRESS);slot.setStatus("CLOSED");
        when(requests.isEligibleAssignee(id,employeeId)).thenReturn(true);
        service.transition(id,employeeId,"start");
        assertEquals(ServiceRequestStatus.IN_PROGRESS,r.getStatus());
    }

    @Test
    void explicitAssignmentRequiresSelectedActiveCruiseEmployee() {
        UUID id=UUID.randomUUID(), employeeId=UUID.randomUUID();
        var r=new ServiceRequest();r.setServiceRequestId(id);r.setStatus(ServiceRequestStatus.REQUESTED);
        var employee=new User();employee.setUserId(employeeId);employee.setStatus(com.casms.identity.enums.UserStatus.ACTIVE);
        when(requests.lockById(id)).thenReturn(Optional.of(r));
        assertEquals("SERVICE_ASSIGNEE_REQUIRED",assertThrows(com.casms.common.exception.BusinessException.class,()->service.assignRequest(id,null)).getCode());
        when(users.findById(employeeId)).thenReturn(Optional.of(employee));
        assertEquals("SERVICE_ASSIGNEE_INELIGIBLE",assertThrows(com.casms.common.exception.BusinessException.class,()->service.assignRequest(id,employeeId)).getCode());
        assertNull(r.getAssignedUser());
        when(requests.isEligibleAssignee(id,employeeId)).thenReturn(true);
        service.assignRequest(id,employeeId);assertEquals(employeeId,r.getAssignedUser().getUserId());
        employee.setStatus(com.casms.identity.enums.UserStatus.LOCKED);
        assertEquals("SERVICE_ASSIGNEE_INELIGIBLE",assertThrows(com.casms.common.exception.BusinessException.class,()->service.assignRequest(id,employeeId)).getCode());
    }
}
