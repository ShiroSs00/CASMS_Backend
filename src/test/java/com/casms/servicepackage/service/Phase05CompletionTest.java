package com.casms.servicepackage.service;

import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackageEntitlementService;
import com.casms.identity.entity.User;
import com.casms.identity.enums.Role;
import com.casms.identity.repository.UserRepository;
import com.casms.pos.PosLedgerService;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.servicepackage.entity.ServiceRequest;
import com.casms.servicepackage.entity.ServiceSchedule;
import com.casms.servicepackage.entity.ServiceUsage;
import com.casms.servicepackage.enums.ServiceRequestStatus;
import com.casms.servicepackage.repository.*;
import com.casms.ship.entity.Cruise;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.service.CruisePlanOperationsAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Phase05CompletionTest {
    @Mock ServiceRequestRepository requests;
    @Mock ServiceRepository services;
    @Mock ServiceUsageRepository usages;
    @Mock UserRepository users;
    @Mock ServiceUsageQuotaService quotas;
    @Mock CruisePackageEntitlementService entitlements;
    @Mock PosLedgerService ledger;
    @InjectMocks ServiceRequestService commands;

    private ServiceRequest fixture() {
        var service = new com.casms.servicepackage.entity.Service(); service.setServiceId(UUID.randomUUID()); service.setUnitCode("NEW_UNIT");
        var cruise = new Cruise(); cruise.setCruiseId(UUID.randomUUID()); cruise.setStatus(CruiseStatus.IN_PROGRESS);
        cruise.setDepartureDatetime(Instant.now().minusSeconds(7200)); cruise.setReturnDatetime(Instant.now().plusSeconds(7200));
        var booking = new Booking(); booking.setBookingStatus(BookingStatus.Confirmed); booking.setCruise(cruise);
        var slot = new ServiceSchedule(); slot.setServiceScheduleId(UUID.randomUUID()); slot.setService(service); slot.setCruise(cruise);
        slot.setStartsAt(Instant.now().minusSeconds(3600)); slot.setEndsAt(Instant.now().minusSeconds(60));
        var request = new ServiceRequest(); request.setServiceRequestId(UUID.randomUUID()); request.setService(service);
        request.setBooking(booking); request.setServiceSchedule(slot); request.setQuantity(2); request.setStatus(ServiceRequestStatus.ACCEPTED);
        request.setFulfillmentUnitCodeSnapshot("PURCHASED_UNIT");
        return request;
    }

    @Test void noShowConsumesOnceAndDoesNotRefundOrCreateNewCharge() {
        var request = fixture(); var actor = UUID.randomUUID(); var user = new User(); user.setUserId(actor);
        when(requests.lockById(request.getServiceRequestId())).thenReturn(Optional.of(request));
        when(services.findByIdForUpdate(request.getService().getServiceId())).thenReturn(Optional.of(request.getService()));
        when(users.findById(actor)).thenReturn(Optional.of(user));
        commands.markNoShow(request.getServiceRequestId(), actor);
        commands.markNoShow(request.getServiceRequestId(), actor);
        assertEquals(ServiceRequestStatus.NO_SHOW, request.getStatus()); assertNotNull(request.getNoShowAt());
        assertNull(request.getCompletedAt());
        var usage = ArgumentCaptor.forClass(ServiceUsage.class); verify(usages,times(1)).save(usage.capture());
        assertEquals(2, usage.getValue().getQuantity()); assertEquals("PURCHASED_UNIT",usage.getValue().getUnitCodeSnapshot());
        assertEquals(request.getServiceSchedule().getStartsAt(),usage.getValue().getUsedAt());
        assertTrue(usage.getValue().getNote().startsWith("NO_SHOW")); verifyNoInteractions(ledger);
    }

    @Test void noShowAfterCompletedCruiseStillConsumesTheOriginalReservationDay() {
        var request=fixture();request.getBooking().getCruise().setStatus(CruiseStatus.COMPLETED);
        var actor=UUID.randomUUID();when(requests.lockById(request.getServiceRequestId())).thenReturn(Optional.of(request));
        when(services.findByIdForUpdate(request.getService().getServiceId())).thenReturn(Optional.of(request.getService()));
        when(users.findById(actor)).thenReturn(Optional.of(new User()));
        commands.markNoShow(request.getServiceRequestId(),actor);
        verify(quotas).requireAvailable(request,request.getServiceSchedule().getStartsAt());
    }

    @Test void noShowBeforeSlotEndOrAfterServingHasStartedIsRejected() {
        var request=fixture();when(requests.lockById(request.getServiceRequestId())).thenReturn(Optional.of(request));
        request.getServiceSchedule().setEndsAt(Instant.now().plusSeconds(60));
        assertEquals("SERVICE_NO_SHOW_TOO_EARLY",assertThrows(BusinessException.class,()->commands.markNoShow(request.getServiceRequestId(),UUID.randomUUID())).getCode());
        request.setStatus(ServiceRequestStatus.IN_PROGRESS);
        assertEquals("SERVICE_NO_SHOW_INVALID_STATE",assertThrows(BusinessException.class,()->commands.markNoShow(request.getServiceRequestId(),UUID.randomUUID())).getCode());
        verifyNoInteractions(usages,ledger);
    }

    @Test void noShowCannotBeCancelledOrCompletedToRefundOrConsumeAgain() {
        var request=fixture();request.setStatus(ServiceRequestStatus.NO_SHOW);
        when(requests.lockById(request.getServiceRequestId())).thenReturn(Optional.of(request));
        assertThrows(IllegalStateException.class,()->commands.transition(request.getServiceRequestId(),UUID.randomUUID(),"cancel"));
        assertThrows(IllegalStateException.class,()->commands.transition(request.getServiceRequestId(),UUID.randomUUID(),"complete"));
        verifyNoInteractions(usages,ledger);
    }

    @Test void catalogueUnitChangesCannotChangeThePurchasedFulfillmentUnit() {
        var request=fixture();request.setFareBenefitSnapshotId(UUID.randomUUID());
        assertEquals("PURCHASED_UNIT",request.getFareFulfillmentUnitCode());
        request.getService().setUnitCode("DIFFERENT_UNIT");
        assertEquals("PURCHASED_UNIT",request.getFareFulfillmentUnitCode());
    }

    @Test void allPreparationPhasesAreRejectedIncludingLegacyRequests() {
        var cruise=new Cruise();
        for(var state:CruiseStatus.values()) {
            cruise.setStatus(state);
            if(state==CruiseStatus.PUBLISHED||state==CruiseStatus.IN_PROGRESS) assertDoesNotThrow(()->ServiceRequestService.requireBookingPhase(cruise));
            else assertEquals("SERVICE_BOOKING_NOT_OPEN",assertThrows(BusinessException.class,()->ServiceRequestService.requireBookingPhase(cruise)).getCode());
        }
    }

    @Test void staffListIsBoundedByCruiseScopeAndNeverFallsBackToFindAll() {
        var principal=mock(CasmsPrincipal.class);var cruises=mock(CruisePlanOperationsAccess.class);
        when(principal.isStaff()).thenReturn(true);when(cruises.visibleCruises()).thenReturn(Set.of());
        var scope=new ServiceRequestScope(requests,cruises);
        assertTrue(scope.list(principal).isEmpty());verify(requests,never()).findAll();
        var id=UUID.randomUUID();when(cruises.visibleCruises()).thenReturn(Set.of(id));
        scope.list(principal);verify(requests).findByBooking_Cruise_CruiseIdIn(Set.of(id));
        when(cruises.visibleCruises()).thenReturn(null);
        assertThrows(AccessDeniedException.class,()->scope.requireCruise(id,principal));
    }

    @Test void onboardStaffCannotReadAnotherEmployeesRequest() {
        var principal=mock(CasmsPrincipal.class);var cruises=mock(CruisePlanOperationsAccess.class);
        var actor=UUID.randomUUID();when(principal.hasRole(any(Role.class))).thenAnswer(call -> call.getArgument(0) == Role.ONBOARD_STAFF);when(principal.getUserId()).thenReturn(actor);
        var request=fixture();var scope=new ServiceRequestScope(requests,cruises);
        assertThrows(AccessDeniedException.class,()->scope.require(request,principal));
        when(requests.isAssignedWork(request.getServiceRequestId(),actor)).thenReturn(true);
        assertDoesNotThrow(()->scope.require(request,principal));
    }
}
