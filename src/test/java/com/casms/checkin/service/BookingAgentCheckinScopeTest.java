package com.casms.checkin.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.ship.entity.Cruise;
import com.casms.ship.repository.CruiseRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;

class BookingAgentCheckinScopeTest {
    private final CruiseCheckinRepository records = mock(CruiseCheckinRepository.class);
    private final BookingPassengerRepository passengers = mock(BookingPassengerRepository.class);
    private final CruiseRepository cruises = mock(CruiseRepository.class);
    private final CheckinService service = new CheckinService(records, passengers,
            mock(BookingRepository.class),
            mock(BookingContractRepository.class), mock(CabinAssignmentRepository.class),
            mock(InstallmentRepository.class),
            mock(PaymentRepository.class), mock(RefundRepository.class), cruises);
    private final UUID passengerId = UUID.randomUUID(), actor = UUID.randomUUID();
    private BookingPassenger passenger;

    @BeforeEach void setup() {
        Cruise cruise = new Cruise(); cruise.setCruiseId(UUID.randomUUID());
        Booking booking = new Booking(); booking.setCruise(cruise); booking.setBookingStatus(BookingStatus.Confirmed);
        passenger = new BookingPassenger(); passenger.setBookingPassengerId(passengerId);
        passenger.setBooking(booking); passenger.setParticipationStatus(BookingPassengerParticipationStatus.Active);
    }

    @Test void unassignedAgentCannotReadStatusOrEmergencyContact() {
        when(passengers.findById(passengerId)).thenReturn(Optional.of(passenger));
        assertThrows(AccessDeniedException.class, () -> service.getStatus(passengerId, actor, true, actor));
        verifyNoInteractions(records);
    }

    @Test void unassignedAgentCannotStartOrCompleteAfterPassengerLock() {
        when(passengers.lockById(passengerId)).thenReturn(Optional.of(passenger));
        assertThrows(AccessDeniedException.class, () -> service.startCheckin(passengerId, "Liên hệ", "+84901234567", actor, true, actor));
        assertThrows(AccessDeniedException.class, () -> service.completeCheckin(passengerId, actor, true, actor));
        verifyNoInteractions(records);
    }

    @Test void assignedStaffStartingAgainDoesNotRegressBoardingReady() {
        when(cruises.exists(any(Specification.class))).thenReturn(true);
        when(passengers.lockById(passengerId)).thenReturn(Optional.of(passenger));
        CruiseCheckin saved = new CruiseCheckin(); saved.setBookingPassenger(passenger);
        saved.setCheckinStatus(CruiseCheckinStatus.BoardingReady);
        when(records.findByBookingPassenger_BookingPassengerId(passengerId)).thenReturn(Optional.of(saved));
        assertSame(saved, service.startCheckin(passengerId, null, null, actor, true, actor));
        assertEquals(CruiseCheckinStatus.BoardingReady, saved.getCheckinStatus());
        verify(records, never()).save(any());
    }

    @Test void cancelledPassengerCannotBeStartedByStaff() {
        when(cruises.exists(any(Specification.class))).thenReturn(true);
        when(passengers.lockById(passengerId)).thenReturn(Optional.of(passenger));
        passenger.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);
        assertThrows(com.casms.common.exception.BusinessException.class,
                () -> service.startCheckin(passengerId, "Liên hệ", "+84901234567", actor, true, actor));
        verifyNoInteractions(records);
    }
}
