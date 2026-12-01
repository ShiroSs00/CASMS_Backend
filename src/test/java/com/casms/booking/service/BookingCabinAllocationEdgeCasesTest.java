package com.casms.booking.service;

import com.casms.booking.dto.request.InitialCabinAllocationRequest;
import com.casms.booking.entity.Booking;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.common.exception.BusinessException;
import com.casms.cruisepackage.service.CruisePackagePurchaseSnapshotService;
import com.casms.identity.entity.User;
import com.casms.identity.repository.UserRepository;
import com.casms.security.principal.CasmsPrincipal;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CruiseStatus;
import com.casms.ship.repository.CabinRepository;
import com.casms.ship.repository.CruiseRepository;
import com.casms.ship.service.CruiseAuditService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BookingCabinAllocationEdgeCasesTest {
    @Mock BookingRepository bookingRepository;
    @Mock BookingPassengerRepository bookingPassengerRepository;
    @Mock CabinAssignmentRepository cabinAssignmentRepository;
    @Mock CabinRepository cabinRepository;
    @Mock CruiseRepository cruiseRepository;
    @Mock UserRepository userRepository;
    @Mock CruisePackagePurchaseSnapshotService snapshots;
    @Mock FareHoldInventory fareHoldInventory;
    @Mock BookingService bookingService;
    @Mock CruiseAuditService cruiseAuditService;

    @InjectMocks BookingCabinAllocationService service;

    @Test
    void allocationOptions_reportsCanAllocateFalse_whenCruiseAlreadyCompletedOrCancelled() {
        UUID bookingId = UUID.randomUUID();
        UUID cruiseId = UUID.randomUUID();
        UUID shipId = UUID.randomUUID();

        Ship ship = new Ship();
        ship.setShipId(shipId);
        ship.setShipName("Test Ship");

        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setShip(ship);
        cruise.setStatus(CruiseStatus.COMPLETED);
        cruise.setDepartureDatetime(Instant.now().minusSeconds(7200));

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingReference("BK-COMP-1");
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setCruise(cruise);

        CasmsPrincipal agent = mock(CasmsPrincipal.class);
        when(bookingRepository.findById(bookingId)).thenReturn(Optional.of(booking));
        when(bookingPassengerRepository.findByBookingBookingId(bookingId)).thenReturn(List.of());
        when(cabinRepository.findByShipShipIdOrderByDeckDeckNumberAscCabinNumberAsc(shipId)).thenReturn(List.of());

        var opts = service.getOptions(bookingId, agent);
        assertFalse(opts.canAllocate(), "Completed cruise must not allow initial cabin allocation");
        verify(bookingService).requireAssignedCruise(cruiseId, agent);
    }

    @Test
    void allocateInitialCabin_rejectsWhenBookingNotConfirmed() {
        UUID bookingId = UUID.randomUUID();
        UUID cruiseId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        Cruise cruise = new Cruise();
        cruise.setCruiseId(cruiseId);
        cruise.setStatus(CruiseStatus.PUBLISHED);

        Booking booking = new Booking();
        booking.setBookingId(bookingId);
        booking.setBookingStatus(BookingStatus.Draft);
        booking.setCruise(cruise);

        CasmsPrincipal agent = mock(CasmsPrincipal.class);
        when(agent.getUserId()).thenReturn(actorId);
        when(bookingRepository.findByIdForUpdate(bookingId)).thenReturn(Optional.of(booking));
        when(cruiseRepository.findByIdForUpdate(cruiseId)).thenReturn(Optional.of(cruise));

        BusinessException ex = assertThrows(BusinessException.class, () ->
                service.allocateInitialCabin(bookingId, "grp-1", new InitialCabinAllocationRequest(UUID.randomUUID(), "test"), agent));
        assertEquals("BOOKING_NOT_CONFIRMED_FOR_ALLOCATION", ex.getCode());
        verify(bookingService).requireAssignedCruise(cruiseId, agent);
    }
}
