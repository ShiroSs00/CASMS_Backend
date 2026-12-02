package com.casms.checkin.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.casms.booking.entity.Booking;
import com.casms.booking.entity.BookingContract;
import com.casms.booking.entity.BookingPassenger;
import com.casms.booking.entity.CabinAssignment;
import com.casms.booking.enums.BookingContractStatus;
import com.casms.booking.enums.BookingPassengerParticipationStatus;
import com.casms.booking.enums.BookingStatus;
import com.casms.booking.repository.BookingContractRepository;
import com.casms.booking.repository.BookingPassengerRepository;
import com.casms.booking.repository.BookingRepository;
import com.casms.booking.repository.CabinAssignmentRepository;
import com.casms.checkin.entity.CruiseCheckin;
import com.casms.checkin.enums.CruiseCheckinStatus;
import com.casms.checkin.repository.CruiseCheckinRepository;
import com.casms.common.exception.BusinessException;
import com.casms.identity.entity.Passenger;
import com.casms.identity.entity.User;
import com.casms.payment.entity.Payment;
import com.casms.payment.enums.PaymentMethod;
import com.casms.payment.enums.PaymentOperationType;
import com.casms.payment.enums.PaymentStatus;
import com.casms.payment.repository.InstallmentRepository;
import com.casms.payment.repository.PaymentRepository;
import com.casms.payment.repository.RefundRepository;
import com.casms.ship.entity.Cabin;
import com.casms.ship.entity.Cruise;
import com.casms.ship.entity.Deck;
import com.casms.ship.entity.Ship;
import com.casms.ship.enums.CabinStatus;
import com.casms.ship.repository.CruiseRepository;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@ExtendWith(MockitoExtension.class)
class CheckinServiceTest {
    @Mock private CruiseCheckinRepository checkinRepository;
    @Mock private BookingPassengerRepository bookingPassengerRepository;
    @Mock private BookingRepository bookingRepository;
    @Mock private BookingContractRepository bookingContractRepository;
    @Mock private CabinAssignmentRepository cabinAssignmentRepository;
    @Mock private InstallmentRepository installmentRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private RefundRepository refundRepository;
    @Mock private CruiseRepository cruises;
    @InjectMocks private CheckinService service;

    @Test
    void passengerCanStartOwnCheckin() {
        UUID userId = UUID.randomUUID();
        BookingPassenger bookingPassenger = bookingPassenger(userId);
        when(bookingPassengerRepository.lockById(bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.of(bookingPassenger));
        when(checkinRepository.findByBookingPassenger_BookingPassengerId(
                        bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.empty());
        when(checkinRepository.save(any(CruiseCheckin.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CruiseCheckin result =
                service.startCheckin(
                        bookingPassenger.getBookingPassengerId(), null, null, userId, false);

        assertSame(bookingPassenger, result.getBookingPassenger());
        verify(checkinRepository).save(any(CruiseCheckin.class));
    }

    @Test
    void passengerCannotStartAnotherPassengersCheckin() {
        BookingPassenger bookingPassenger = bookingPassenger(UUID.randomUUID());
        when(bookingPassengerRepository.lockById(bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.of(bookingPassenger));

        UUID callerId = UUID.randomUUID();
        assertThrows(
                AccessDeniedException.class,
                () ->
                        service.startCheckin(
                                bookingPassenger.getBookingPassengerId(),
                                null,
                                null,
                                callerId,
                                false));
        verify(checkinRepository, never()).save(any());
    }

    @Test
    void authorizedStaffCanReadAnotherPassengersCheckin() {
        UUID userId = UUID.randomUUID();
        BookingPassenger bookingPassenger = bookingPassenger(UUID.randomUUID());
        CruiseCheckin checkinRecord = new CruiseCheckin();
        checkinRecord.setBookingPassenger(bookingPassenger);
        when(bookingPassengerRepository.findById(bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.of(bookingPassenger));
        when(checkinRepository.findByBookingPassenger_BookingPassengerId(
                        bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.of(checkinRecord));

        assertSame(
                checkinRecord, service.getStatus(bookingPassenger.getBookingPassengerId(), userId, true));
    }

    @Test
    void unauthorizedStatusReadRejectedBeforeCheckingRecordExistence() {
        BookingPassenger bookingPassenger = bookingPassenger(UUID.randomUUID());
        when(bookingPassengerRepository.findById(bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.of(bookingPassenger));

        assertThrows(
                AccessDeniedException.class,
                () -> service.getStatus(bookingPassenger.getBookingPassengerId(), UUID.randomUUID(), false));
        verifyNoInteractions(checkinRepository);
    }

    @Test
    void authorizedStatusReadWhenAbsentReturnsCheckinRecordNotFoundCode() {
        UUID owner = UUID.randomUUID();
        BookingPassenger bookingPassenger = bookingPassenger(owner);
        when(bookingPassengerRepository.findById(bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.of(bookingPassenger));
        when(checkinRepository.findByBookingPassenger_BookingPassengerId(
                        bookingPassenger.getBookingPassengerId()))
                .thenReturn(Optional.empty());

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.getStatus(bookingPassenger.getBookingPassengerId(), owner, false));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        assertEquals("CHECKIN_RECORD_NOT_FOUND", ex.getCode());
    }

    @ParameterizedTest
    @ValueSource(longs = {10801, 10800, 10799, 0})
    void onlineStartAndCompletionRespectDepartureWindow(long secondsBeforeDeparture) {
        UUID owner = UUID.randomUUID();
        var passenger = bookingPassenger(owner);
        UUID id = passenger.getBookingPassengerId();
        Instant now = Instant.parse("2030-02-01T09:00:00Z");
        passenger.getBooking().getCruise().setDepartureDatetime(now.plusSeconds(secondsBeforeDeparture));
        when(bookingPassengerRepository.lockById(id)).thenReturn(Optional.of(passenger));
        var checkin = new CruiseCheckin();
        checkin.setBookingPassenger(passenger);
        checkin.setCheckinStatus(CruiseCheckinStatus.InProgress);
        checkin.setEmergencyContactName("Test contact");
        checkin.setEmergencyContactPhone("0900000000");
        when(checkinRepository.findByBookingPassenger_BookingPassengerId(id))
                .thenReturn(Optional.of(checkin));
        when(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(id))
                .thenReturn(Optional.of(validCabinAssignment(passenger)));

        try (var clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clock.when(Instant::now).thenReturn(now);
            if (secondsBeforeDeparture > 10800 || secondsBeforeDeparture == 0) {
                var start = assertThrows(BusinessException.class,
                        () -> service.startCheckin(id, null, null, owner, false));
                var complete = assertThrows(BusinessException.class,
                        () -> service.completeCheckin(id, owner, false));
                assertEquals("CHECKIN_WINDOW_CLOSED", start.getCode());
                assertEquals("CHECKIN_WINDOW_CLOSED", complete.getCode());
                verify(checkinRepository, never()).save(any());
                verifyNoInteractions(bookingContractRepository);
            } else {
                var contract = new BookingContract();
                contract.setStatus(BookingContractStatus.Accepted);
                when(bookingContractRepository.findByBookingBookingId(passenger.getBooking().getBookingId()))
                        .thenReturn(Optional.of(contract));
                when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(
                                passenger.getBooking().getBookingId()))
                        .thenReturn(List.of());
                when(checkinRepository.save(checkin)).thenReturn(checkin);

                assertEquals(CruiseCheckinStatus.InProgress,
                        service.startCheckin(id, null, null, owner, false).getCheckinStatus());
                assertEquals(CruiseCheckinStatus.BoardingReady,
                        service.completeCheckin(id, owner, false).getCheckinStatus());
                assertEquals(now, checkin.getCompletedAt());
            }
        }
    }

    @Test
    void missingDepartureTimeReturnsScheduleUnavailable() {
        UUID owner = UUID.randomUUID();
        var passenger = bookingPassenger(owner);
        passenger.getBooking().getCruise().setDepartureDatetime(null);
        UUID id = passenger.getBookingPassengerId();
        when(bookingPassengerRepository.lockById(id)).thenReturn(Optional.of(passenger));

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.startCheckin(id, "Contact", "+84912345678", owner, false));
        assertEquals("CHECKIN_SCHEDULE_UNAVAILABLE", ex.getCode());
    }

    @Test
    void missingConfirmedAmountDoesNotFallBackToRequestedAmount() {
        UUID owner = UUID.randomUUID();
        var passenger = bookingPassenger(owner);
        passenger.getBooking().setAgreedFareAmount(new BigDecimal("5000000"));
        passenger.getBooking().setCurrency("VND");
        UUID id = passenger.getBookingPassengerId();
        when(bookingPassengerRepository.lockById(id)).thenReturn(Optional.of(passenger));
        var checkin = new CruiseCheckin();
        checkin.setBookingPassenger(passenger);
        checkin.setCheckinStatus(CruiseCheckinStatus.InProgress);
        checkin.setEmergencyContactName("Test contact");
        checkin.setEmergencyContactPhone("+84900000000");
        when(checkinRepository.findByBookingPassenger_BookingPassengerId(id))
                .thenReturn(Optional.of(checkin));
        when(cabinAssignmentRepository.findByBookingPassengerBookingPassengerIdAndValidToIsNull(id))
                .thenReturn(Optional.of(validCabinAssignment(passenger)));
        var contract = new BookingContract();
        contract.setStatus(BookingContractStatus.Accepted);
        when(bookingContractRepository.findByBookingBookingId(passenger.getBooking().getBookingId()))
                .thenReturn(Optional.of(contract));
        when(installmentRepository.findByBookingBookingIdOrderBySequenceNoAsc(
                        passenger.getBooking().getBookingId()))
                .thenReturn(List.of());
        Payment missingConfirmed = new Payment();
        missingConfirmed.setBooking(passenger.getBooking());
        missingConfirmed.setStatus(PaymentStatus.Confirmed);
        missingConfirmed.setOperationType(PaymentOperationType.Collect);
        missingConfirmed.setPaymentMethod(PaymentMethod.Cash);
        missingConfirmed.setInternalReceiptReference("RCPT-1");
        missingConfirmed.setCurrency("VND");
        missingConfirmed.setConfirmedAt(Instant.now().minusSeconds(60));
        missingConfirmed.setRequestedAmount(new BigDecimal("5000000"));
        missingConfirmed.setConfirmedAmount(null);
        when(paymentRepository.findForBookingReadOnly(passenger.getBooking().getBookingId()))
                .thenReturn(List.of(missingConfirmed));
        when(refundRepository.findForBooking(passenger.getBooking().getBookingId()))
                .thenReturn(List.of());

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.completeCheckin(id, owner, false));
        assertEquals("PRE_DEPARTURE_PAYMENT_INCOMPLETE", ex.getCode());
    }

    @Test
    void inactivePassengerCannotStartOrReuseCompletedCheckin() {
        UUID owner = UUID.randomUUID();
        var passenger = bookingPassenger(owner);
        passenger.setParticipationStatus(BookingPassengerParticipationStatus.Cancelled);
        UUID id = passenger.getBookingPassengerId();
        when(bookingPassengerRepository.lockById(id)).thenReturn(Optional.of(passenger));
        var checkin = new CruiseCheckin();
        checkin.setCheckinStatus(CruiseCheckinStatus.BoardingReady);
        when(checkinRepository.findByBookingPassenger_BookingPassengerId(id)).thenReturn(Optional.of(checkin));

        assertEquals("CHECKIN_PASSENGER_INELIGIBLE", assertThrows(BusinessException.class,
                () -> service.startCheckin(id, null, null, owner, false)).getCode());
        assertEquals("CHECKIN_PASSENGER_INELIGIBLE", assertThrows(BusinessException.class,
                () -> service.completeCheckin(id, owner, false)).getCode());
        verify(checkinRepository, never()).save(any());
    }

    private CabinAssignment validCabinAssignment(BookingPassenger passenger) {
        Ship ship = passenger.getBooking().getCruise().getShip();
        Deck deck = new Deck();
        deck.setShip(ship);
        Cabin cabin = new Cabin();
        cabin.setCabinId(UUID.randomUUID());
        cabin.setDeck(deck);
        cabin.setStatus(CabinStatus.AVAILABLE);
        CabinAssignment ca = new CabinAssignment();
        ca.setBookingPassenger(passenger);
        ca.setCabin(cabin);
        return ca;
    }

    private BookingPassenger bookingPassenger(UUID ownerId) {
        User owner = new User();
        owner.setUserId(ownerId);
        Passenger passenger = new Passenger();
        passenger.setUser(owner);
        BookingPassenger bookingPassenger = new BookingPassenger();
        bookingPassenger.setBookingPassengerId(UUID.randomUUID());
        bookingPassenger.setPassenger(passenger);
        bookingPassenger.setParticipationStatus(BookingPassengerParticipationStatus.Active);
        Ship ship = new Ship();
        ship.setShipId(UUID.randomUUID());
        var cruise = new Cruise();
        cruise.setShip(ship);
        cruise.setDepartureDatetime(Instant.now().plusSeconds(3600));
        var booking = new Booking();
        booking.setBookingId(UUID.randomUUID());
        booking.setBookingStatus(BookingStatus.Confirmed);
        booking.setCurrency("VND");
        booking.setCruise(cruise);
        bookingPassenger.setBooking(booking);
        return bookingPassenger;
    }
}
